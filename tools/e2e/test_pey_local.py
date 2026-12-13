"""Pruebas del doble Pey y del reporte, solo con Python y sockets locales."""

import base64
import contextlib
import hashlib
import hmac
import io
import json
import os
import pathlib
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, HTTPServer
from unittest.mock import patch

import pey_payment_flow_e2e as e2e


STACK = e2e.STACK_DIR
KEY_A = "pey_test_clinic_a_A001"
KEY_B = "pey_test_clinic_b_B002"


class FakePeyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        directory = tempfile.TemporaryDirectory()
        cls.addClassCleanup(directory.cleanup)
        cls.log = pathlib.Path(directory.name) / "fake_pey.log"
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        cls.base = f"http://127.0.0.1:{port}"
        # Inyecta solo el bind para ejecutar también el doble original durante el rojo.
        runner = """
import http.server, runpy, sys
script = sys.argv.pop(1)
server = http.server.ThreadingHTTPServer
http.server.ThreadingHTTPServer = lambda address, handler: server(('127.0.0.1', int(sys.argv[2])), handler)
runpy.run_path(script, run_name='__main__')
"""
        process = subprocess.Popen([sys.executable, "-c", runner, str(STACK / "fake_pey.py"), str(cls.log), str(port)],
                                   env={**os.environ, "FAKE_PEY_KEYS": f"{KEY_A}, {KEY_B}"})
        cls.addClassCleanup(process.wait, timeout=5)
        cls.addClassCleanup(process.terminate)
        for _ in range(100):
            try:
                with socket.create_connection(("127.0.0.1", port), timeout=0.2):
                    return
            except OSError:
                if process.poll() is not None:
                    break
                time.sleep(0.02)
        raise RuntimeError("el doble local no arrancó")

    def call(self, method, path, key=None, body=None):
        headers = {"Authorization": f"Bearer {key}"} if key else {}
        return e2e.http(method, self.base + path, body, headers)

    def test_unknown_key_returns_401_before_parsing_or_dispatch(self):
        for method, path, body in (("GET", "/transaction/missing", None),
                                   ("GET", "/transaction/codi/qr/missing", None),
                                   ("POST", "/codi/qr", b"invalid"),
                                   ("POST", "/codi/pn", b"{}"),
                                   ("POST", "/missing", b"{}")):
            with self.subTest(method=method, path=path):
                self.assertEqual(self.call(method, path, "pey_test_unknown_Z999", body)[0], 401)

    def test_valid_keys_return_404_for_unknown_transactions(self):
        for key in (KEY_A, KEY_B):
            with self.subTest(fingerprint=key[-4:]):
                self.assertEqual(self.call("GET", "/transaction/missing", key)[0], 404)
                self.assertEqual(self.call("GET", "/transaction/codi/qr/missing", key)[0], 404)

    def test_two_keys_issue_qr_and_log_only_fingerprints(self):
        with patch.object(e2e, "FAKE_PEY_LOG", self.log):
            log = e2e.PeyLog()
        intent = "e2e00000-0000-4000-8000-000000000001"
        post = ('{"amount":150.50,"expiration":900,"generateImage":true,'
                f'"metadata":{{"intentId":"{intent}"}}}}').encode()
        for key in (KEY_A, KEY_B):
            with self.subTest(fingerprint=key[-4:]):
                status, raw = self.call("POST", "/codi/qr", key, post)
                self.assertEqual(status, 201)
                qr = json.loads(raw)
                self.assertTrue(qr.get("qrImage"))
                self.assertTrue(qr["qrString"].endswith("-AMOUNT-150.5"))
                status, raw = self.call("GET", "/transaction/codi/qr/" + qr["id"] + "?nextToken=test", key)
                self.assertEqual((status, json.loads(raw)), (200, {"items": []}))
                other = KEY_B if key == KEY_A else KEY_A
                self.assertEqual(self.call("GET", "/transaction/codi/qr/" + qr["id"], other)[0], 404)
                self.assertTrue(f" key={key[-4:]}" in self.log.read_text(), "falta la huella en el log")
                self.assertFalse(key in self.log.read_text(), "el log contiene una clave completa")
        with patch.object(e2e, "FAKE_PEY_LOG", self.log):
            self.assertEqual([row["key_hint"] for row in log.posts_for(intent)], ["A001", "B002"])

    def test_push_and_authenticated_bad_request(self):
        status, raw = self.call("POST", "/codi/pn", KEY_B, b"{}")
        self.assertEqual(status, 200)
        self.assertIn("transactionId", json.loads(raw))
        self.assertEqual(self.call("POST", "/codi/qr", KEY_A, b"invalid")[0], 400)
        self.assertEqual(self.call("POST", "/missing", KEY_A, b"{}")[0], 404)


class StrictReportTest(unittest.TestCase):
    def test_strict_reports_known_regression_as_failure(self):
        report = e2e.Report(False)
        report.strict = True
        with contextlib.redirect_stdout(io.StringIO()) as output:
            report.gap("regresión histórica", False, "H1")
        self.assertEqual(report.failed, 1)
        self.assertEqual(len(report.gaps), 0)
        self.assertIn("FAIL", output.getvalue())


class WebhookSenderTest(unittest.TestCase):
    def receive(self, sender_args, response_status=200):
        received = {}

        class Receiver(BaseHTTPRequestHandler):
            def do_POST(self):
                received.update(path=self.path, headers=self.headers,
                                body=self.rfile.read(int(self.headers["Content-Length"])))
                self.send_response(response_status)
                self.end_headers()

            def log_message(self, *_args):
                pass

        with HTTPServer(("127.0.0.1", 0), Receiver) as server:
            worker = threading.Thread(target=server.serve_forever)
            worker.start()
            try:
                url = f"http://127.0.0.1:{server.server_port}/api/v1/public/payments/pey/webhook"
                result = subprocess.run([sys.executable, str(STACK / "send_webhook.py"), url, "{}"] + sender_args,
                                        capture_output=True, timeout=5)
            finally:
                server.shutdown()
                worker.join()
        return received, result

    def assert_signature(self, received, secret):
        headers = received["headers"]
        signed = f"{headers['webhook-id']}.{headers['webhook-timestamp']}.".encode() + received["body"]
        expected = "v1," + base64.b64encode(hmac.digest(secret, signed, hashlib.sha256)).decode()
        self.assertTrue(hmac.compare_digest(headers["webhook-signature"], expected), "firma incorrecta")

    def test_url_key_and_secret_arguments(self):
        key = "k" * 43
        secret = b"secreto inventado de prueba local"
        encoded = "whsec_" + base64.b64encode(secret).decode()
        received, result = self.receive(["msg_e2e_sender", "--secret", encoded, "--webhook-key", key])
        self.assertEqual(result.returncode, 0)
        self.assertEqual(received.get("path"), "/api/v1/public/payments/pey/webhook/" + key)
        self.assert_signature(received, secret)

    def test_default_secret_keeps_positional_url_and_reports_http_failure(self):
        received, result = self.receive([], response_status=401)
        self.assertEqual(result.returncode, 1)
        self.assertEqual(result.stdout.strip(), b"401")
        self.assertEqual(received.get("path"), "/api/v1/public/payments/pey/webhook")
        encoded = (STACK / "test-webhook-secret.txt").read_text().strip()
        self.assert_signature(received, base64.b64decode(encoded.removeprefix("whsec_")))


if __name__ == "__main__":
    unittest.main()
