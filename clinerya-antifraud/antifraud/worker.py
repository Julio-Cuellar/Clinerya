"""Passive RabbitMQ worker for POST_WEBHOOK fraud assessment requests."""

import json
import os
from typing import Any

import aio_pika

from antifraud.models import AssessmentRequested
from antifraud.rules import assess_post, completed_event


INPUT_QUEUE = "fraud.assessment.requested"
OUTPUT_ROUTING_KEY = "fraud.assessment.completed"


async def process_delivery(message: Any, exchange: Any) -> None:
    """Publish confirmed output before acknowledging the input delivery."""
    request = AssessmentRequested.model_validate_json(message.body)
    result = assess_post(request)
    completed = completed_event(request, result)
    outgoing = aio_pika.Message(
        body=completed.model_dump_json().encode("utf-8"),
        content_type="application/json",
        delivery_mode=aio_pika.DeliveryMode.PERSISTENT,
    )
    confirmed = await exchange.publish(outgoing, routing_key=OUTPUT_ROUTING_KEY, mandatory=True)
    if confirmed is False:
        raise RuntimeError("Broker did not confirm antifraud result publication")
    await message.ack()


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

