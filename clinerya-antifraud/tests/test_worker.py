import json
import asyncio
from contextlib import suppress
from pathlib import Path
from unittest.mock import AsyncMock

import pytest

from antifraud import worker
from antifraud.worker import process_delivery


CONTRACT = Path(__file__).parents[2] / "docs" / "contracts" / "antifraud"


def fixture(name):
    return json.loads((CONTRACT / "fixtures" / name).read_text())


def test_worker_publishes_confirmed_mandatory_before_ack():
    message = AsyncMock()
    message.body = json.dumps(fixture("fraud-assessment-requested.review.json")).encode()
    message.processed = []
    exchange = AsyncMock()

    async def publish(*args, **kwargs):
        message.processed.append("publish")
        return True

    async def ack():
        message.processed.append("ack")

    exchange.publish.side_effect = publish
    message.ack.side_effect = ack
    asyncio.run(process_delivery(message, exchange))
    assert exchange.publish.call_args.kwargs["mandatory"] is True
    assert message.processed == ["publish", "ack"]
    published = json.loads(exchange.publish.call_args.args[0].body)
    assert published["eventId"] == "4d2cf424-fcda-5cd4-bfbf-044a954f001f"
    assert published["decision"] == "REVIEW"


def test_worker_sends_persistent_publish_failures_to_dlq(monkeypatch):
    message = AsyncMock()
    message.body = json.dumps(fixture("fraud-assessment-requested.allow.json")).encode()
    exchange = AsyncMock()
    exchange.publish.side_effect = RuntimeError("broker publish failed")
    async def no_wait(_delay):
        return None
    monkeypatch.setattr(worker.asyncio, "sleep", no_wait)
    asyncio.run(process_delivery(message, exchange))
    assert exchange.publish.await_count == 4
    message.reject.assert_awaited_once_with(requeue=False)
    message.ack.assert_not_awaited()


def test_worker_rejects_poison_message_to_dlq_without_blocking_queue():
    message = AsyncMock()
    message.body = b'{"unexpected":"invalid"}'
    exchange = AsyncMock()
    asyncio.run(process_delivery(message, exchange))
    message.reject.assert_awaited_once_with(requeue=False)
    message.ack.assert_not_awaited()
    exchange.publish.assert_not_awaited()


def test_worker_rejects_unprocessable_valid_message_to_dlq(monkeypatch):
    message = AsyncMock()
    message.body = json.dumps(fixture("fraud-assessment-requested.allow.json")).encode()
    exchange = AsyncMock()
    monkeypatch.setattr(worker, "assess_post", lambda _request: (_ for _ in ()).throw(RuntimeError("rule failure")))
    asyncio.run(process_delivery(message, exchange))
    message.reject.assert_awaited_once_with(requeue=False)
    message.ack.assert_not_awaited()
    exchange.publish.assert_not_awaited()


def test_worker_retries_publish_with_bounded_backoff_then_dlqs(monkeypatch):
    message = AsyncMock()
    message.body = json.dumps(fixture("fraud-assessment-requested.allow.json")).encode()
    exchange = AsyncMock()
    exchange.publish.side_effect = RuntimeError("temporary broker failure")
    delays = []

    async def sleep(delay):
        delays.append(delay)

    monkeypatch.setattr(worker.asyncio, "sleep", sleep)
    monkeypatch.setattr(worker, "RETRY_BACKOFF_SECONDS", (0.01, 0.02))
    asyncio.run(process_delivery(message, exchange))
    assert exchange.publish.await_count == 3
    assert delays == [0.01, 0.02]
    message.reject.assert_awaited_once_with(requeue=False)
    message.ack.assert_not_awaited()


def test_worker_redelivery_keeps_completed_event_identity():
    payload = fixture("fraud-assessment-requested.review.json")
    bodies = []
    for _ in range(2):
        message = AsyncMock()
        message.body = json.dumps(payload).encode()
        exchange = AsyncMock()
        exchange.publish.return_value = True
        asyncio.run(process_delivery(message, exchange))
        bodies.append(json.loads(exchange.publish.call_args.args[0].body))
    assert bodies[0]["eventId"] == bodies[1]["eventId"] == "4d2cf424-fcda-5cd4-bfbf-044a954f001f"
    assert bodies[0]["correlationEventId"] == bodies[1]["correlationEventId"]


def test_worker_uses_passive_queue_and_exchange(monkeypatch):
    consumed = asyncio.Event()
    calls = []

    class Queue:
        async def consume(self, callback, no_ack):
            calls.append(("consume", no_ack, callback))
            consumed.set()

    class Channel:
        async def get_queue(self, name, ensure):
            calls.append(("queue", name, ensure))
            return Queue()

        async def get_exchange(self, name, ensure):
            calls.append(("exchange", name, ensure))
            return object()

    class Connection:
        async def __aenter__(self):
            return self

        async def __aexit__(self, *_exc):
            return False

        async def channel(self, **kwargs):
            calls.append(("channel", kwargs))
            return Channel()

    async def connect(_url):
        return Connection()

    monkeypatch.setattr(worker.aio_pika, "connect_robust", connect)
    monkeypatch.setenv("RABBITMQ_URL", "amqp://unit-test")
    monkeypatch.setenv("ANTIFRAUD_EXCHANGE", "payments-test")

    async def exercise():
        task = asyncio.create_task(worker.run_worker())
        await asyncio.wait_for(consumed.wait(), timeout=2)
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task

    asyncio.run(exercise())
    assert ("queue", "payments.fraud.assessment.requested", False) in calls
    assert ("exchange", "payments-test", False) in calls
    consume = next(call for call in calls if call[0] == "consume")
    assert consume[1] is False
    assert callable(consume[2])

