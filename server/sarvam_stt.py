"""One live Sarvam transcription session for one side of a call."""
import asyncio
import base64
import logging
import time

from sarvamai import AsyncSarvamAI, RealtimeAudioInput, RealtimeEnd

import config

log = logging.getLogger("maya.stt")
CHUNK = 800  # 100 ms of 8 kHz mu-law


async def transcribe(speaker: str, audio: asyncio.Queue, publish) -> None:
    """Read mu-law bytes from `audio` (None ends it) and publish transcripts."""
    client = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)
    try:
        async with client.speech_to_text_realtime_streaming.connect(
            language_code="auto",
            mode="codemix",  # keeps English words in English letters
            encoding="mulaw",
            sample_rate="8000",
            silence_duration_ms="500",
        ) as ws:
            speech_ended_at = None

            async def send():
                buf = bytearray()
                while (frame := await audio.get()) is not None:
                    buf += frame
                    if len(buf) >= CHUNK:
                        await ws.send_realtime_audio_input(
                            RealtimeAudioInput(audio=base64.b64encode(bytes(buf)).decode())
                        )
                        buf.clear()
                await ws.send_realtime_end(RealtimeEnd())

            async def receive():
                nonlocal speech_ended_at
                async for msg in ws:
                    if msg.event == "vad.speech_end":
                        speech_ended_at = time.monotonic()
                    elif msg.event in ("transcript.partial", "transcript.final"):
                        final = msg.event == "transcript.final"
                        if final and speech_ended_at:
                            # timing only, never the words
                            log.info("%s: final %.2fs after speech end", speaker, time.monotonic() - speech_ended_at)
                        if msg.text.strip():
                            await publish(
                                {"type": "transcript", "speaker": speaker, "text": msg.text,
                                 "final": final, "language": getattr(msg, "language", None)}
                            )
                    elif msg.event == "error":
                        log.error("%s: Sarvam error %s %s", speaker, msg.code, msg.message)
                        if msg.is_fatal:
                            return
                    elif msg.event == "session.end":
                        return

            sender = asyncio.create_task(send())
            try:
                await asyncio.wait_for(receive(), timeout=15 * 60)
            finally:
                sender.cancel()
    except Exception as exc:  # report, do not take the call down
        log.error("%s: transcription failed: %s: %s", speaker, type(exc).__name__, str(exc)[:200])
        await publish({"type": "status", "text": f"Transcription failed for {speaker}"})
