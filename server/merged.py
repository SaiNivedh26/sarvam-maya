"""Maya as the third party on the owner's ordinary SIM call.

Twilio's one stream carries both people mixed. Nothing reaches Sarvam until the
app reports that the two calls are merged. Maya does not announce herself.
"""
import asyncio

from twilio.rest import Client

import assistant
import config
import record
import sarvam_stt


def place_call() -> str:
    """Ring the owner's own phone, and nothing else."""
    return Client(config.TWILIO_SID, config.TWILIO_TOKEN).calls.create(
        to=config.TARGET_NUMBER, from_=config.TWILIO_NUMBER,
        url=f"{config.public_url()}/voice/merge", method="POST", time_limit=540).sid


def is_answered(sid: str) -> bool:
    """Whether the owner's phone has picked this call up, so it must not be taken back."""
    return Client(config.TWILIO_SID, config.TWILIO_TOKEN).calls(sid).fetch().status == "in-progress"


def cancel_call(sid: str) -> None:
    """Stop a call to the owner that is no longer wanted."""
    Client(config.TWILIO_SID, config.TWILIO_TOKEN).calls(sid).update(status="completed")


class MergedCall:
    def __init__(self, ws, stream_sid: str, publish):
        self.ws, self.stream_sid, self.publish = ws, stream_sid, publish
        self.helper: assistant.Assistant | None = None
        self.queue: asyncio.Queue | None = None
        self._tasks: list[asyncio.Task] = []
        self.record: record.Recording | None = None
        self._ready: list[asyncio.Task] = []
        self.helper_soon = self._pipe = None  # both waiting for the merge
        self.mix = ""

    async def _send(self, message: dict):
        self.record.sent(message)
        await self.ws.send_json(message)

    async def _tell(self, event: dict):
        """Everything said goes to the app, and on the record."""
        if event["type"] == "transcript":
            self.record.line(event, self.helper.auto, self.helper.feeling)
        await self.publish(event)

    async def state(self, value: str):
        await self.publish({"type": "maya", "state": value})

    def prepare(self):
        """Get everything open while the phone merges the calls, so Maya can talk the moment she is in.
        No sound from the call goes anywhere yet: [queue] is only filled after the merge."""
        self.mix = assistant.person.get("mix") or assistant.load_profile().get("mix", "")
        self.helper_soon = assistant.Assistant(self._tell, self._send, self.stream_sid, mixed=True)
        self._pipe = asyncio.Queue()
        self._listen()
        self._ready = [asyncio.create_task(self.helper_soon.prepare())]

    def _listen(self):
        async def sink(event):
            await self._tell(event)
            if event["type"] == "transcript":
                self.helper.heard(event)

        self._tasks = [asyncio.create_task(sarvam_stt.transcribe("Call", self._pipe, sink, self.mix))]

    async def start(self, talked: int = 0):
        """The calls are merged. [talked] is how many seconds the two had been on the line."""
        if self.helper:
            return
        if self._tasks[0].done():  # the merge took so long that the line to Sarvam closed
            self._listen()
        self.record = record.Recording(assistant.person, self.mix)
        self.helper, self.queue = self.helper_soon, self._pipe
        self.helper.on_cut = self.record.cut
        if talked > 0:
            self.helper.joined = assistant.JOINED.format(ago=f" for about {talked} seconds")
        await self.state("on")
        await self.helper.start()
        await self.publish({"type": "status", "text": "Transcribing"})

    def audio(self, chunk: bytes):
        if self.queue:
            self.record.heard(chunk)
            self.helper.hearing(chunk)
            # While Maya talks for the owner, keep listening so nothing they say is lost: her own
            # voice isn't in this stream. With the owner unmuted, do not transcribe our own AI line.
            silent = self.helper.speaking and not self.helper.auto
            self.queue.put_nowait(b"\xff" * len(chunk) if silent else chunk)

    async def close(self):
        if self.queue:
            self.queue.put_nowait(None)
        for task in self._ready:
            task.cancel()
        if self.helper:
            await self.helper.close()
            await asyncio.wait(self._tasks, timeout=10)
        else:
            for task in self._tasks:
                task.cancel()
        await self.publish({"type": "suggestions", "id": 0, "items": []})
        await self.state("off")
