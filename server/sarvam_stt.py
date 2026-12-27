"""Live Sarvam transcription for one side of a call.

Each turn is written twice by Sarvam: live, in the language's own script, and once more at the end with English words
in English letters. That second pass sometimes invents the English: "என்ன சாப்பிட்டா" became "என்ன software?". So an
English word is believed only when it sounds like what was heard live.
"""
import asyncio
import base64
import difflib
import logging
import re
import time

from sarvamai import AsyncSarvamAI, RealtimeAudioInput, RealtimeEnd

import casual
import config
import style

log = logging.getLogger("maya.stt")
CHUNK = 800  # 100 ms of 8 kHz mu-law
SILENCE = 300  # ms of quiet that end a turn. Less splits long words in two. A reply is held back a little longer in case they go on
CODES = {"Tamil": "ta-IN", "Malayalam": "ml-IN", "Hindi": "hi-IN", "Telugu": "te-IN", "Kannada": "kn-IN", "Bengali": "bn-IN"}
# consonants by their place in a script's block, which is the same in every Indian script
INDIC = dict(zip(range(0x15, 0x3A), "kkkkn" "ccccn" "ttttn" "ttttnn" "ppppm" "yrrlllv" "sss"))  # ka to sa
LATIN = {"b": "p", "f": "p", "g": "k", "q": "k", "j": "c", "z": "s", "d": "t", "w": "v", "x": "ks"}


def bones(word: str) -> str:
    """The consonants of a word, roughly, whatever script it is in: company and கம்பெனி are both "kmpn"."""
    word = word.lower()
    if word.isascii():
        word = re.sub(r"c(?=[eiy])", "s", word.replace("ph", "f").replace("sh", "s").replace("ch", "j").replace("ck", "k").replace("th", "t"))
        word = word.replace("c", "k")
        out = "".join(LATIN.get(c, c) for c in word if c.isalpha() and c not in "aeiouh")
    else:
        word = re.sub("\u0d31\u0d4d\u0d31", "\u0d1f", word)  # Malayalam writes the t of "meeting" as a double r
        word = re.sub(r"[\u0902\u0982\u0c02\u0c82\u0d02](?=.)", "\u0928", word)  # the dot that stands for n
        out = "".join(INDIC.get((ord(c) - 0x900) % 0x80, "") for c in word if 0x900 <= ord(c) < 0xD80)
    out = out.replace("y", "").replace("c", "s")  # ச is both, and so is "ch" to a tired ear
    return re.sub(r"(.)\1+", r"\1", out)


def settle(live: str, final: str) -> str:
    """The line to believe: [final], unless one of its English words was never said."""
    heard = style.tokens(live)
    if not heard or len(heard) < 0.6 * len(final.split()):
        return final  # the live line stopped short, so there is nothing to check against
    sounds = [bones(w) for w in heard] + [bones(a + b) for a, b in zip(heard, heard[1:])]
    for word in style.tokens(final.replace("-", "")):  # with its ending: soft-ஆ was really சாப்பிட்டாச்சா
        english = re.search(r"[A-Za-z]{2,}", word)
        b = english and "".join(bones(part) for part in re.findall(r"[A-Za-z]+|[^A-Za-z]+", word))
        if b and english[0].lower() not in live.lower() and not any(
                difflib.SequenceMatcher(None, b, s).ratio() >= 0.86 for s in sounds):
            end = final.rstrip()[-1:]
            return live.rstrip(" .,!?") + (end if end in ".!?।" else "")
    return final


async def listen(speaker: str, audio: asyncio.Queue, publish, language: str) -> None:
    """One session: read mu-law bytes from `audio` (None ends it) and publish transcripts."""
    client = AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)
    async with client.speech_to_text_realtime_streaming.connect(
        model="saaras:v4",
        language_code=language,  # left to guess, it writes Tamil as Kannada, or in English letters
        mode="codemix",  # keeps English words in English letters, and spoken forms like வீட்ல
        encoding="mulaw", sample_rate="8000", silence_duration_ms=str(SILENCE),
    ) as ws:
        ended_at = 0.0

        async def send():
            buf = bytearray()
            while (frame := await audio.get()) is not None:
                buf += frame
                if len(buf) >= CHUNK:
                    await ws.send_realtime_audio_input(RealtimeAudioInput(audio=base64.b64encode(bytes(buf)).decode()))
                    buf.clear()
            await ws.send_realtime_end(RealtimeEnd())

        async def receive():
            nonlocal ended_at
            async for msg in ws:
                if msg.event == "vad.speech_end":
                    ended_at = time.monotonic()
                elif msg.event in ("transcript.partial", "transcript.final"):
                    if msg.text.strip():
                        await publish({"type": "transcript", "speaker": speaker, "text": msg.text,
                                       "final": msg.event == "transcript.final", "ended": ended_at,
                                       "language": getattr(msg, "language", None)})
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


async def transcribe(speaker: str, audio: asyncio.Queue, publish, mix: str = "") -> None:
    """Read mu-law bytes from `audio` (None ends it) and publish transcripts."""
    language = CODES.get(casual.language(mix)) or ("en-IN" if mix == "English" else "auto")
    live = ""

    async def tell(event):
        nonlocal live
        ended = event.pop("ended")
        if not event["final"]:
            live = event["text"]
        else:
            text, live = settle(live, event["text"]), ""
            # timing only, never the words
            log.info("%s: final %.2fs after speech end%s", speaker, time.monotonic() - ended, ", kept the live words" if text != event["text"] else "")
            event = {**event, "text": text}
        await publish(event)
    try:
        await listen(speaker, audio, tell, language)
    except Exception as exc:  # report, do not take the call down
        log.error("%s: transcription failed: %s: %s", speaker, type(exc).__name__, str(exc)[:200])
        await publish({"type": "status", "text": f"Transcription failed for {speaker}"})
