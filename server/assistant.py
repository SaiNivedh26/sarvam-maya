"""Writes replies for one call and speaks them in the owner's voice.

A line is spoken when the owner taps it, or by itself while the owner has auto mode on.
Only text this server wrote can be spoken.
"""
import asyncio
import base64
import json
import logging
import re
import time

from sarvamai import AsyncSarvamAI
from sarvamai.types.flush_signal import FlushSignal
from sarvamai.types.voice_cloning_configure_connection import (
    VoiceCloningConfigureConnection, VoiceCloningConfigureConnectionData)
from sarvamai.types.voice_cloning_send_text import VoiceCloningSendText, VoiceCloningSendTextData

import config
import voice_clone

log = logging.getLogger("maya.ai")
PROFILE = config.DATA_DIR / "profile.json"
LULL = 0.6  # extra quiet after their last line before suggesting
AUTO_LULL = 0.4  # shorter when Maya answers by herself
MODEL = "gemma4"  # the most phone-like of the fast models compared

STYLE = """You are me, on a live phone call with someone I know well.
How I talk: relaxed Indian English, short, with contractions, the way people really speak.
Default to English. Mix in words from another language only as much as my own examples below do,
and always write in English letters. Never add Hindi fillers such as yaar, arre or accha.
Rules:
- Answer them first if they asked something. Otherwise react to their exact detail.
- Ask at most one easy question, and not on every turn. Never repeat one already asked.
- No formal, written or assistant-like phrases.
- The words are read aloud, so punctuate for feeling: use ? ! commas and ... and open with a
  natural sound like Oh, Hmm or Haha when it fits. Don't overdo it.
- Never invent facts, memories or news about me. Never agree to a plan, date, payment or
  promise for me: stall naturally, like "Hmm, let me check and tell you."
- Do not assume anything from gender or region.
- Lines marked Heard may come from either of us. Work out who said what from context."""

ONE = "\nReply with only the words I say next: one turn, at most 18 words."
THREE = ("\nOffer three different things I could say next, each under 14 words."
         "\nReply with only a JSON array of three strings.")


def clean_line(reply: str) -> str:
    """The model's single reply without quotes or a speaker label."""
    lines = (reply or "").strip().splitlines()
    line = re.sub(r"^(You|Me)\s*:\s*", "", lines[0].strip()) if lines else ""
    return line.strip('"“” ')[:200]


SCRIPTS = [("\u0900", "\u097f", "hi-IN"), ("\u0980", "\u09ff", "bn-IN"), ("\u0a00", "\u0a7f", "pa-IN"),
           ("\u0a80", "\u0aff", "gu-IN"), ("\u0b00", "\u0b7f", "od-IN"), ("\u0b80", "\u0bff", "ta-IN"),
           ("\u0c00", "\u0c7f", "te-IN"), ("\u0c80", "\u0cff", "kn-IN"), ("\u0d00", "\u0d7f", "ml-IN")]


def language_of(text: str) -> str:
    """The Indian script with the most letters, else Indian English."""
    counts = {code: sum(a <= ch <= b for ch in text) for a, b, code in SCRIPTS}
    best = max(counts, key=counts.get)
    return best if counts[best] else "en-IN"


def parse_suggestions(reply: str) -> list[str]:
    """The lines finished so far in a (possibly still streaming) JSON array."""
    start = (reply or "").find("[")
    if start < 0:
        return []
    items = []
    for quoted in re.findall(r'"(?:[^"\\\n]|\\.)*"', reply[start:]):
        try:
            line = json.loads(quoted).strip()
        except ValueError:
            continue
        if 0 < len(line) <= 200:
            items.append(line)
    return items[:3]


def load_profile() -> dict:
    return json.loads(PROFILE.read_text(encoding="utf-8")) if PROFILE.exists() else {}


def save_profile(relationship: str, interests: str, style: str = "") -> None:
    PROFILE.write_text(json.dumps({"relationship": relationship[:80], "interests": interests[:200],
                                   "style": style[:600]}), encoding="utf-8")


class Assistant:
    def __init__(self, publish, twilio_send, stream_sid: str, mixed: bool = False):
        # mixed: one stream carries both people, so a line may be from either side
        self.label = "Heard" if mixed else "Them"
        self.publish, self.twilio_send, self.stream_sid = publish, twilio_send, stream_sid
        self.client = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)
        self.lines: list[str] = []
        self.suggestions: list[str] = []
        self.set_id = 0
        self.speaking = False
        self.auto = False
        self._tts = self._tts_cm = None
        self._speak_task = self._suggest_task = None
        self._tts_lock = asyncio.Lock()

    # ----- suggestions -----
    async def start(self):
        await self._connect_tts()  # warm before the first tap
        self._suggest_task = asyncio.create_task(self._suggest(0))

    def heard(self, event: dict):
        """A transcript of the other person. New speech cancels a pending suggestion."""
        if self._suggest_task:
            self._suggest_task.cancel()
        if event["final"]:
            # with the owner's mic muted, every line is the other person's
            self.lines.append(f"{'Them' if self.auto else self.label}: {event['text']}")
            self._suggest_task = asyncio.create_task(self._suggest(AUTO_LULL if self.auto else LULL))

    async def _suggest(self, wait: float):
        await asyncio.sleep(wait)
        auto = self.auto
        # never cut off the reply that is still playing
        for _ in range(200):
            if not (auto and self.speaking):
                break
            await asyncio.sleep(0.1)
        if auto and not self.lines:
            return  # let them speak first
        p = load_profile()
        context = (f"Who I'm talking to: {p.get('relationship') or 'not said'}\n"
                   f"My interests (use only if it fits): {p.get('interests') or 'not said'}\n"
                   f"Examples of how I talk: {p.get('style') or 'none given'}\n\nThe call so far:\n"
                   + ("\n".join(self.lines[-12:]) or "Nothing yet. Give openers."))
        started = time.monotonic()
        reply, items, set_id = "", [], self.set_id + 1
        try:
            stream = await self.client.chat.completions_v2(
                model=MODEL, max_tokens=250, temperature=0.7, top_p=0.95, stream=True,
                messages=[{"role": "system", "content": STYLE + (ONE if auto else THREE)},
                          {"role": "user", "content": context}])
            async for chunk in stream:
                if not chunk.choices or not chunk.choices[0].delta.content:
                    continue
                reply += chunk.choices[0].delta.content
                if auto:
                    continue
                ready = parse_suggestions(reply)
                if len(ready) > len(items):  # show each line as soon as it is complete
                    if not items:
                        log.info("first suggestion in %.2fs", time.monotonic() - started)
                    items = ready
                    self.suggestions, self.set_id = items, set_id
                    await self.publish({"type": "suggestions", "id": set_id, "items": items})
        except Exception as exc:
            log.error("suggestions failed: %s: %s", type(exc).__name__, str(exc)[:200])
            return
        if not auto:
            log.info("%d suggestions done in %.2fs", len(items), time.monotonic() - started)
        elif self.auto and (line := clean_line(reply)):  # still on after the wait
            log.info("auto reply ready in %.2fs", time.monotonic() - started)
            self.suggestions, self.set_id = [line], set_id
            await self.publish({"type": "suggestions", "id": set_id, "items": []})
            await self.speak(set_id, 0)

    # ----- speaking -----
    async def _connect_tts(self):
        voice = voice_clone.saved()
        if not voice:
            await self.publish({"type": "status", "text": "No cloned voice saved"})
            return
        try:
            self._tts_cm = self.client.voice_cloning_streaming.connect()
            self._tts = await self._tts_cm.__aenter__()
            self._voice_id = voice["voice_id"]
        except Exception as exc:
            self._tts = None
            log.error("voice socket failed: %s: %s", type(exc).__name__, str(exc)[:200])

    async def _drop_tts(self):
        cm, self._tts, self._tts_cm = self._tts_cm, None, None
        if cm:
            try:
                await cm.__aexit__(None, None, None)
            except Exception:
                pass

    async def speak(self, set_id: int, index: int) -> bool:
        if set_id != self.set_id or not 0 <= index < len(self.suggestions):
            return False
        await self.stop()
        self.speaking = True
        self._speak_task = asyncio.create_task(self._speak(self.suggestions[index]))
        return True

    async def _speak(self, text: str):
        tapped = time.monotonic()
        async with self._tts_lock:
            sent = False
            for attempt in (1, 2):  # an idle socket may have closed
                try:
                    if not self._tts:
                        await self._connect_tts()
                    if not self._tts:
                        break
                    await self._tts.configure(VoiceCloningConfigureConnection(data=VoiceCloningConfigureConnectionData(
                        voice_id=self._voice_id, target_language_code=language_of(text),
                        output_audio_codec="mulaw", speech_sample_rate=8000)))
                    await self._tts.convert(VoiceCloningSendText(data=VoiceCloningSendTextData(text=text)))
                    await self._tts.flush(FlushSignal())
                    while True:
                        msg = await asyncio.wait_for(self._tts.recv(), 10)
                        if msg.type == "audio":
                            if not sent:
                                log.info("tap to first audio %.2fs", time.monotonic() - tapped)
                                sent = True
                            await self.twilio_send({"event": "media", "streamSid": self.stream_sid,
                                                    "media": {"payload": msg.data.audio}})
                        elif msg.type == "event":
                            break
                        else:
                            raise RuntimeError(f"voice error: {msg}")
                    break
                except Exception as exc:
                    log.error("speak attempt %d failed: %s: %s", attempt, type(exc).__name__, str(exc)[:200])
                    await self._drop_tts()
                    if sent:
                        break
        if sent:
            self.lines.append(f"You: {text}")
            await self.publish({"type": "transcript", "speaker": "You (AI)", "text": text, "final": True})
            # Twilio echoes this once the audio has actually played
            await self.twilio_send({"event": "mark", "streamSid": self.stream_sid, "mark": {"name": "spoken"}})
        else:
            self.speaking = False
            await self.publish({"type": "status", "text": "Could not speak that line"})

    def played(self):
        if not self._speak_task or self._speak_task.done():
            self.speaking = False

    async def stop(self):
        """Stop AI: cancel synthesis and empty Twilio's playback buffer."""
        task, self._speak_task = self._speak_task, None
        if task and not task.done():
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)
            await self._drop_tts()  # discard audio still in flight
        if self.speaking:
            self.speaking = False
            await self.twilio_send({"event": "clear", "streamSid": self.stream_sid})

    async def stop_ai(self):
        """The owner's Stop AI: no more auto replies, nothing pending, silence now."""
        self.auto = False
        if self._suggest_task:
            self._suggest_task.cancel()
        await self.stop()

    async def close(self):
        for task in (self._suggest_task, self._speak_task):
            if task:
                task.cancel()
        await self._drop_tts()
