"""Passive RabbitMQ worker for POST_WEBHOOK fraud assessment requests."""

import asyncio
import json
import logging
import os
from typing import Any

import aio_pika
from pydantic import ValidationError

from antifraud.models import AssessmentRequested
from antifraud.metrics import record_dlq, record_error, record_evaluation
from antifraud.rules import assess_post, completed_event


INPUT_QUEUE = "payments.fraud.assessment.requested"
OUTPUT_ROUTING_KEY = "fraud.assessment.completed"
RETRY_BACKOFF_SECONDS = (0.25, 1.0, 4.0)
logger = logging.getLogger("antifraud.worker")


async def process_delivery(message: Any, exchange: Any) -> None:
    """Publish confirmed output before ACK; bounded failures are rejected to broker DLQ."""
    try:
        request = AssessmentRequested.model_validate_json(message.body)
    except (ValidationError, ValueError, UnicodeDecodeError):
        record_error("invalid_message")
        record_dlq()
        logger.warning("antifraud delivery rejected", extra={"safe_event": "invalid_message_to_dlq"})
        await message.reject(requeue=False)
        return

    try:
        result = assess_post(request)
        completed = completed_event(request, result)
        outgoing = aio_pika.Message(
            body=completed.model_dump_json().encode("utf-8"),
            content_type="application/json",
            delivery_mode=aio_pika.DeliveryMode.PERSISTENT,
        )
    except Exception:
        record_error("evaluation_failure")
        record_dlq()
        logger.error("antifraud delivery could not be processed", extra={"safe_event": "evaluation_to_dlq"})
        await message.reject(requeue=False)
        return
    record_evaluation("POST_WEBHOOK", result.decision)
    for attempt in range(len(RETRY_BACKOFF_SECONDS) + 1):
        try:
            confirmed = await exchange.publish(outgoing, routing_key=OUTPUT_ROUTING_KEY, mandatory=True)
            if confirmed is False:
                raise RuntimeError("Broker did not confirm antifraud result publication")
            await message.ack()
            return
        except Exception:
            record_error("publish_failure")
            if attempt == len(RETRY_BACKOFF_SECONDS):
                record_dlq()
                logger.error("antifraud result sent to DLQ after bounded retries", extra={"safe_event": "publish_to_dlq"})
                await message.reject(requeue=False)
                return
            await asyncio.sleep(RETRY_BACKOFF_SECONDS[attempt])


async def run_worker() -> None:
    """Consume an already-declared queue; queue/exchange are never declared here."""
    url = os.environ["RABBITMQ_URL"]
    exchange_name = os.environ["ANTIFRAUD_EXCHANGE"]
    connection = await aio_pika.connect_robust(url)
    async with connection:
        channel = await connection.channel(publisher_confirms=True, on_return_raises=True)
        queue = await channel.get_queue(INPUT_QUEUE, ensure=False)
        exchange = await channel.get_exchange(exchange_name, ensure=False)
        await queue.consume(lambda message: process_delivery(message, exchange), no_ack=False)
        await __import__("asyncio").get_running_loop().create_future()


if __name__ == "__main__":
    import asyncio

    asyncio.run(run_worker())

