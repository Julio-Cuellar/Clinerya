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


def test_worker_does_not_ack_when_publish_fails():
    message = AsyncMock()
    message.body = json.dumps(fixture("fraud-assessment-requested.allow.json")).encode()
    exchange = AsyncMock()
    exchange.publish.side_effect = RuntimeError("broker publish failed")
    with pytest.raises(RuntimeError):
        asyncio.run(process_delivery(message, exchange))
    message.ack.assert_not_awaited()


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
    assert ("queue", "fraud.assessment.requested", False) in calls
    assert ("exchange", "payments-test", False) in calls
    consume = next(call for call in calls if call[0] == "consume")
    assert consume[1] is False
    assert callable(consume[2])

