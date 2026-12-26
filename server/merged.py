"""Maya as the third party on the owner's ordinary SIM call.

Twilio's one stream carries both people mixed. Nothing reaches Sarvam until the
app reports that the two calls are merged. Maya does not announce herself.
"""
import asyncio

from twilio.rest import Client

import assistant
import config
import sarvam_stt


def place_call() -> None:
    """Ring the owner's own phone, and nothing else."""
    Client(config.TWILIO_SID, config.TWILIO_TOKEN).calls.create(
        to=config.TARGET_NUMBER, from_=config.TWILIO_NUMBER,
        url=f"{config.public_url()}/voice/merge", method="POST", time_limit=540)


class MergedCall:
    def __init__(self, ws, stream_sid: str, publish):
        self.ws, self.stream_sid, self.publish = ws, stream_sid, publish
        self.helper: assistant.Assistant | None = None
        self.queue: asyncio.Queue | None = None
        self._tasks: list[asyncio.Task] = []

    async def state(self, value: str):
        await self.publish({"type": "maya", "state": value})

    async def start(self):
        if self.helper:
            return
        self.helper = assistant.Assistant(self.publish, self.ws.send_json, self.stream_sid, mixed=True)
        self.queue = asyncio.Queue()

        async def sink(event):
            await self.publish(event)
            if event["type"] == "transcript":
                self.helper.heard(event)

        self._tasks = [asyncio.create_task(sarvam_stt.transcribe("Call", self.queue, sink)),
                       asyncio.create_task(self.helper.start())]
        await self.state("on")
        await self.publish({"type": "status", "text": "Transcribing"})

    def audio(self, chunk: bytes):
        if self.queue:
            # do not transcribe our own AI line
            silent = self.helper.speaking
            self.queue.put_nowait(b"\xff" * len(chunk) if silent else chunk)

    async def close(self):
        if self.queue:
            self.queue.put_nowait(None)
        if self.helper:
            await self.helper.close()
            await asyncio.wait(self._tasks, timeout=10)
        await self.publish({"type": "suggestions", "id": 0, "items": []})
        await self.state("off")
