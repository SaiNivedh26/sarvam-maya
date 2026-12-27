"""How the owner says things, not only which words: Maya's voice is built from their real talk.

The clone copies the performance of its recording, but plays it back flatter than it was. So every take is tuned: its
melody is widened just enough that what comes out moves as much as the owner does. Each mood gets its own version.
What the owner says aloud in the app is kept on this computer and becomes a take once there is enough of it.
"""
import asyncio
import audioop
import io
import json
import logging
import re
import unicodedata
import threading
import time
import uuid
import wave

import httpx
import numpy as np
import parselmouth
from parselmouth.praat import call
from sarvamai import AsyncSarvamAI

import cloud
import config

log = logging.getLogger("maya.delivery")
SPOKEN = config.DATA_DIR / "spoken"  # the owner's own answers, as sound. Never leaves this computer except to be cloned
INDEX = SPOKEN / "index.json"
RATE = 24000
ENOUGH, MOST = 7.0, 14.0  # seconds of one mood that make a take. Sarvam wants 10 to 15 and refuses under 5
STEPS = (1.0, 1.4, 1.8, 2.2)  # how much wider the melody of the recording is made
# semitones between the low and high end of a line. A flat read of 6 is what people call robotic
RANGE = {"everyday": (8.5, 10.5), "lively": (10.5, 13.0), "soft": (6.5, 8.5)}
LINES = {
    "ta-IN": ["ஏய் super! எப்போ நடந்துச்சு இது?", "ஐயோ, என்ன ஆச்சு?", "சொல்லு சொல்லு, என்ன விஷயம்?",
              "ஒன்னும் இல்ல, சும்மா வேலை பாத்துட்டு இருக்கேன்.", "அப்டியா? செம்ம news!", "நாளைக்கு பாக்கலாம், இப்ப கொஞ்சம் வேலை இருக்கு."],
    "ml-IN": ["ഏഹ് super! എപ്പോഴാ ഇത്?", "അയ്യോ, എന്ത് പറ്റി?", "പറ പറ, എന്താ കാര്യം?", "ഒന്നുമില്ല, വെറുതെ ഇരിക്കുവാ.",
              "ആണോ? അടിപൊളി news!", "നാളെ നോക്കാം, ഇപ്പോ കുറച്ച് പണി ഉണ്ട്."],
    "hi-IN": ["अरे वाह! कब हुआ ये?", "अरे, क्या हो गया?", "बोलो बोलो, क्या बात है?", "कुछ नहीं, बस काम कर रहा हूँ।",
              "सच में? क्या news है!", "कल देखते हैं, अभी थोड़ा काम है।"],
    "te-IN": ["అబ్బ super! ఎప్పుడు జరిగింది?", "అయ్యో, ఏమైంది?", "చెప్పు చెప్పు, ఏంటి విషయం?", "ఏం లేదు, పని చేస్తున్నా.",
              "అవునా? మంచి news!", "రేపు చూద్దాం, ఇప్పుడు కొంచెం పని ఉంది."],
    "kn-IN": ["ಏ super! ಯಾವಾಗ ಆಯ್ತು ಇದು?", "ಅಯ್ಯೋ, ಏನಾಯ್ತು?", "ಹೇಳು ಹೇಳು, ಏನ್ ವಿಷ್ಯ?", "ಏನಿಲ್ಲ, ಸುಮ್ನೆ ಕೆಲ್ಸ ಮಾಡ್ತಿದ್ದೀನಿ.",
              "ಹೌದಾ? ಒಳ್ಳೆ news!", "ನಾಳೆ ನೋಡೋಣ, ಈಗ ಸ್ವಲ್ಪ ಕೆಲ್ಸ ಇದೆ."],
    "bn-IN": ["আরে super! কবে হলো এটা?", "ইস, কী হয়েছে?", "বলো বলো, কী ব্যাপার?", "কিছু না, একটু কাজ করছি।",
              "তাই? দারুণ news!", "কাল দেখি, এখন একটু কাজ আছে।"],
    "en-IN": ["Oh wow! When did that happen?", "Oh no, what happened?", "Tell me, tell me, what is it?", "Nothing much, just working.",
              "Really? That's great news!", "Let's see tomorrow, I've got some work now."],
}
working = threading.Lock()  # one take at a time: two at once would overwrite each other's choice


# ----- sound -----
def sound(clip: bytes) -> parselmouth.Sound:
    """A 16-bit WAV as one channel."""
    with wave.open(io.BytesIO(clip)) as w:
        if w.getsampwidth() != 2:
            raise ValueError("not 16-bit")
        data = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, w.getnchannels()).mean(axis=1)
        return parselmouth.Sound(data / 32768, w.getframerate())


def wav(s: parselmouth.Sound) -> bytes:
    if s.sampling_frequency != RATE:
        s = s.resample(RATE)
    out = io.BytesIO()
    with wave.open(out, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes((np.clip(s.values[0], -1, 0.999) * 32767).astype("<i2").tobytes())
    return out.getvalue()


def moves(s: parselmouth.Sound) -> float:
    """How far the melody travels, in semitones, leaving out the odd stray note."""
    f = s.to_pitch(0.01, 75, 500).selected_array["frequency"]
    f = f[f > 0]
    if len(f) < 20:
        return 0.0
    notes = 12 * np.log2(f / np.median(f))
    notes = notes[abs(notes) < 12]  # an octave off is a mistake in reading the pitch
    return float(np.percentile(notes, 95) - np.percentile(notes, 5))


def widen(s: parselmouth.Sound, by: float) -> parselmouth.Sound:
    """The same words by the same person at the same speed, with ups and downs [by] times as big."""
    if by == 1.0:
        return s
    parts = call(s, "To Manipulation", 0.01, 75, 400)
    tier = call(parts, "Extract pitch tier")
    points = call(tier, "Get number of points")
    if not points:
        return s
    middle = float(np.median([call(tier, "Get value at index", i + 1) for i in range(points)]))
    call(tier, "Formula", f"{middle}*(self/{middle})^{by}")
    call([tier, parts], "Replace pitch tier")
    return call(parts, "Get resynthesis (overlap-add)")


# ----- her tone, line by line -----
SPEECH = 16000
SPEEDS = config.DATA_DIR / "speeds.json"
PEAK = 0.9
MOOD_MOVES = {"lively": 2.0, "soft": -1.5}  # semitones more or less movement than everyday talk


async def spoken(c: AsyncSarvamAI, text: str, voice_id: str, language: str, pace: float) -> bytes:
    """One line in this voice, whole: 16-bit sound at [SPEECH]. It arrives nearly all at once, so waiting costs little."""
    made = b"".join([x async for x in c.voice_cloning.convert_stream(
        text=text, voice_id=voice_id, language_code=language, output_audio_codec="linear16",
        speech_sample_rate=SPEECH, pace=pace)])
    made = made[44:] if made[:4] == b"RIFF" else made
    return made[:len(made) // 2 * 2]


def syllables(text: str) -> int:
    """Roughly how many beats a line has, in any Indian script or English. Vowel signs belong to their letter."""
    beats = 0
    for word in text.split():
        letters = [c for c in word if "\u0900" <= c <= "\u0d7f"]
        if letters:  # each letter is a beat, unless a virama takes its vowel away
            beats += max(1, sum(unicodedata.category(c) == "Lo" for c in letters) - sum(unicodedata.combining(c) == 9 for c in letters))
        else:
            beats += len(re.findall(r"[aeiouy]+", word.lower()))
    return beats


def talking(x: np.ndarray, rate: int) -> np.ndarray:
    """The loudness of each 20 ms with speech in it."""
    step = rate // 50
    level = np.sqrt(np.mean(x[:len(x) // step * step].reshape(-1, step) ** 2, axis=1)) if len(x) >= step else np.zeros(0)
    return level[level > max(0.004, float(np.percentile(level, 95)) * 0.12)] if len(level) else level


READINGS = 12  # lines that settle how fast a voice usually talks
LEAST_READINGS = 4
EVEN = 0.07  # a line this much faster or slower than asked is just life
speeds: dict[str, list[float]] = {}


def even(x: np.ndarray, text: str, pace: float, who: str) -> float:
    """How much to stretch a line so she keeps the speed that was asked for: the voice rushes some lines and drags others.

    [who] is a voice in one mix. Its own first lines say what its usual speed is, so no language needs a number here."""
    beats, long = syllables(text), len(talking(x, SPEECH)) * 0.02
    if beats < 5 or long < 0.4:
        return 1.0
    if not speeds:
        try:
            speeds.update(json.loads(SPEEDS.read_text(encoding="utf-8")))
        except (OSError, ValueError):
            pass
    known = speeds.setdefault(who, [])
    if len(known) < READINGS:
        known.append(round(beats / long / pace, 2))
        SPEEDS.write_text(json.dumps(speeds), encoding="utf-8")
    if len(known) < LEAST_READINGS:
        return 1.0
    off = beats / long / (float(np.median(known)) * pace)
    return min(1.35, max(0.8, off)) if abs(off - 1) > EVEN else 1.0


def louder(ulaw: bytes, volume: float) -> bytes:
    """The line at [volume] dB on average, with its peaks held down so that nothing cracks."""
    x = np.frombuffer(audioop.ulaw2lin(ulaw, 2), dtype="<i2") / 32768
    if not len(talking(x, 8000)):
        return ulaw
    # phones barely carry the lowest tones, so spend the loudness where words are understood
    f = np.fft.rfftfreq(len(x), 1 / 8000)
    x = np.fft.irfft(np.fft.rfft(x) * np.clip((f - 60) / 120, 0, 1) * (1 + 0.4 * np.clip((f - 1200) / 800, 0, 1)), len(x))
    y = x
    for _ in range(3):  # holding peaks down makes it quieter, so come back to the level asked for
        now = float(np.sqrt(np.mean(talking(y, 8000) ** 2)))
        y = y * min(4.0, 10 ** (volume / 20) / max(now, 1e-4))
        near = np.lib.stride_tricks.sliding_window_view(np.pad(np.abs(y), 64, mode="edge"), 129).max(axis=1)
        hold = np.minimum(1, PEAK / np.maximum(near, 1e-6))
        y = y * np.convolve(np.pad(hold, 32, mode="edge"), np.ones(65) / 65, mode="valid")
    return audioop.lin2ulaw((np.clip(y, -0.98, 0.98) * 32767).astype("<i2").tobytes(), 2)


def perform(made: bytes, text: str, mine: dict, who: str, mood: float = 0.0) -> bytes:
    """A line from [spoken] the way a call plays it: her tone, speed, pauses and volume. [mine] is from rhythm.of."""
    slow = 1.0
    try:
        slow = even(np.frombuffer(made, dtype="<i2") / 32768, text, mine["pace"], who)
    except Exception as exc:
        log.error("speed check failed: %s", type(exc).__name__)
    tight = Tight(text, mine["pause"])
    sound = tight.feed(phone(made, mine["melody"] + mood, mine["pitch"], slow))
    sound += tight.end()
    try:
        return louder(sound, mine["volume"])
    except Exception as exc:  # a quiet line is better than none
        log.error("volume failed: %s", type(exc).__name__)
        return sound


def shape(s: parselmouth.Sound, melody: float, pitch: float = 0.0, slow: float = 1.0) -> parselmouth.Sound:
    """The same line with its ups and downs brought to about [melody] semitones, and all of it [pitch] semitones higher
    and [slow] times as long.

    It follows the tune the voice already chose, so questions still rise and any language keeps its own shape."""
    now = moves(s)
    if not now:
        return s
    by = min(max(melody / now, 0.6), 2.2)
    if abs(by - 1) < 0.05 and not pitch and slow == 1:
        return s
    parts = call(s, "To Manipulation", 0.01, 75, 400)
    tier = call(parts, "Extract pitch tier")
    points = call(tier, "Get number of points")
    if not points:
        return s
    middle = float(np.median([call(tier, "Get value at index", i + 1) for i in range(points)]))
    far = melody * 0.75  # one wrong note, made bigger, would squeak
    call(tier, "Formula", f"{middle}*2^((max(-{far}, min({far}, {by}*12*log2(self/{middle}))) + {pitch})/12)")
    call([tier, parts], "Replace pitch tier")
    if slow != 1:
        length = call(parts, "Extract duration tier")
        call(length, "Add point", s.duration / 2, slow)
        call([length, parts], "Replace duration tier")
    return call(parts, "Get resynthesis (overlap-add)")


def phone(pcm: bytes, melody: float, pitch: float = 0.0, slow: float = 1.0) -> bytes:
    """A line from [spoken], shaped, as the phone line carries it: 8 kHz mu-law."""
    try:
        s = parselmouth.Sound(np.frombuffer(pcm, dtype="<i2") / 32768, SPEECH)
        try:
            s = shape(s, melody, pitch, slow)
        except parselmouth.PraatError:  # too short to have a tune
            pass
        data = (np.clip(s.resample(8000, 20).values[0], -1, 0.999) * 32767).astype("<i2").tobytes()
    except Exception as exc:  # a flat line is better than none
        log.error("shaping failed: %s", type(exc).__name__)
        data = audioop.ratecv(pcm, 2, 1, SPEECH, 8000, None)[0]
    return audioop.lin2ulaw(data, 2)


# ----- a take, tuned -----
def client() -> AsyncSarvamAI:
    return AsyncSarvamAI(api_subscription_key=config.SARVAM_API_KEY)


async def heard_range(c: AsyncSarvamAI, voice_id: str, language: str, pace: float, few: asyncio.Semaphore) -> float:
    """How far this voice really moves on everyday lines."""
    async def one(text):
        async with few:
            made = await spoken(c, text, voice_id, language, pace)
        return moves(parselmouth.Sound(np.frombuffer(made, dtype="<i2") / 32768, SPEECH))
    return float(np.mean(await asyncio.gather(*(one(t) for t in LINES.get(language, LINES["en-IN"])))))


async def tune(clip: bytes, language: str, pace: float) -> dict:
    """A version of this recording for each mood: {mood: {voice_id, range}}. The ones not chosen are deleted."""
    c, few = client(), asyncio.Semaphore(6)
    original = sound(clip)

    async def make(step):
        file = await asyncio.to_thread(lambda: wav(widen(original, step)))
        made = await c.voice_cloning.create_voice(
            file=("reference.wav", file, "audio/wav"), name="maya-tuned", language=language, style="conversational",
            remove_background_noise=False)  # the recording was cleaned when it was first saved
        return made.data.voice_id
    made = await asyncio.gather(*(make(s) for s in STEPS), return_exceptions=True)
    ids = [v for v in made if isinstance(v, str)]
    chosen = {}
    try:
        measured = await asyncio.gather(*(heard_range(c, v, language, pace, few) for v in ids), return_exceptions=True)
        ranges = {v: r for v, r in zip(ids, measured) if isinstance(r, float) and r > 0}
        own = moves(original)
        for mood, (low, high) in RANGE.items() if ranges else ():
            aim = min(max(own, low), high)
            best = min(ranges, key=lambda v: abs(ranges[v] - aim))
            chosen[mood] = {"voice_id": best, "range": round(ranges[best], 1)}
    finally:
        used = {m["voice_id"] for m in chosen.values()}
        await asyncio.gather(*(c.voice_cloning.delete_voice(v) for v in ids if v not in used), return_exceptions=True)
    return chosen


async def tune_take(voice_id: str, language: str, clip: bytes | None = None) -> dict:
    """Tune one of the owner's takes and use the result wherever that take is used."""
    import assistant
    import voice_clone
    c = client()
    if clip is None:
        about = (await c.voice_cloning.get_voice(voice_id)).data
        about = getattr(about, "voice", about)
        async with httpx.AsyncClient(timeout=40) as web:
            clip = (await web.get(about.reference_audio_url)).content
    made = await tune(clip, language, assistant.PACE)
    if not made:
        return {}
    b = voice_clone.book()
    old = b.setdefault("tuned", {}).get(voice_id, {})
    b["tuned"][voice_id] = made
    voice_clone.keep(b)
    gone = {m["voice_id"] for m in old.values()}
    await asyncio.gather(*(c.voice_cloning.delete_voice(v) for v in gone), return_exceptions=True)
    log.info("tuned a take: %s", {mood: m["range"] for mood, m in made.items()})
    return made


# ----- what the owner says aloud -----
def index() -> list[dict]:
    try:
        return json.loads(INDEX.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return []


def keep(clip: bytes, mix: str, mood: str, about: str) -> dict | None:
    """Save one spoken answer. A new answer to the same moment replaces the old one."""
    import voice_clone
    try:
        s = sound(voice_clone.hush(voice_clone.tighten(clip)))
    except (wave.Error, EOFError, ValueError):
        return None
    if s.duration < 0.8:
        return None
    SPOKEN.mkdir(exist_ok=True)
    made = {"id": str(uuid.uuid4()), "mix": mix, "mood": mood, "about": about[:160], "at": int(time.time()),
            "seconds": round(s.duration, 1), "range": round(moves(s), 1)}
    (SPOKEN / f"{made['id']}.wav").write_bytes(wav(s))
    kept = []
    for old in index():
        if about and (old["mix"], old["about"]) == (mix, made["about"]):
            (SPOKEN / f"{old['id']}.wav").unlink(missing_ok=True)
        else:
            kept.append(old)
    INDEX.write_text(json.dumps([*kept, made], ensure_ascii=False), encoding="utf-8")
    return made


def forget(mix: str = "") -> None:
    """Delete the kept answers of a mix, or all of them."""
    left = [c for c in index() if mix and c["mix"] != mix]
    for c in index():
        if c not in left:
            (SPOKEN / f"{c['id']}.wav").unlink(missing_ok=True)
    if SPOKEN.exists():
        INDEX.write_text(json.dumps(left, ensure_ascii=False), encoding="utf-8")


def seconds(mix: str, mood: str) -> float:
    return sum(c["seconds"] for c in index() if (c["mix"], c["mood"]) == (mix, mood))


def join(mix: str, mood: str) -> bytes | None:
    """The owner's liveliest answers in one mood, one after another, or None until there is enough."""
    clips = [c for c in index() if (c["mix"], c["mood"]) == (mix, mood)]
    # for a soft take the gentlest are right; otherwise the ones with the most life in them
    clips.sort(key=lambda c: c["range"], reverse=mood != "soft")
    out, total = [], 0.0
    for c in clips:
        if total + c["seconds"] > MOST:
            continue
        out.append(sound((SPOKEN / f"{c['id']}.wav").read_bytes()).values[0])
        level = np.sqrt(np.mean(out[-1] ** 2)) or 1
        out[-1] = np.clip(out[-1] * (0.08 / level), -0.7, 0.7)  # the same loudness, however close the phone was
        out.append(np.zeros(int(RATE * 0.15)))
        total += c["seconds"]
    return wav(parselmouth.Sound(np.concatenate(out), RATE)) if total >= ENOUGH else None


async def rebuild(mix: str, mood: str, language: str) -> dict | None:
    """Make her voice from what the owner has said aloud, and start using it. None until there is enough."""
    import voice_clone
    clip = await asyncio.to_thread(join, mix, mood)
    if not clip:
        return None
    c = client()
    made = await c.voice_cloning.create_voice(file=("reference.wav", clip, "audio/wav"), name="maya-owner", language=language,
                                              style="conversational", remove_background_noise=True)
    new = made.data.voice_id
    b = voice_clone.book()
    old = next((v for v, t in b["takes"].items() if t.get("spoken") and (t["mix"], t["mood"]) == (mix, mood)), None)
    b["takes"][new] = {"mix": mix, "mood": mood, "consented_at": int(time.time()), "spoken": True}
    b["use"].setdefault(mix, {})[mood] = new
    stale = [m["voice_id"] for m in b.get("tuned", {}).pop(old, {}).values()] + [old] if old else []
    b["takes"].pop(old, None)
    voice_clone.keep(b)
    await asyncio.gather(*(c.voice_cloning.delete_voice(v) for v in stale), return_exceptions=True)
    tuned = await tune_take(new, language, clip)
    answers = sum((x["mix"], x["mood"]) == (mix, mood) for x in index())
    await tell("voice", f"Her {mood} voice in {mix} is now made from {answers} things you said aloud, so she copies how you say them.")
    return tuned


async def tell(kind: str, text: str, call_id: str = "") -> None:
    """Put one change where the owner can see it."""
    await cloud.ask("POST", "/changes", {"kind": kind, "text": text, "call_id": call_id})


def in_background(work) -> None:
    """Run slow voice work without keeping the app waiting."""
    def run():
        with working:
            try:
                asyncio.run(work())
            except Exception as exc:
                log.error("voice work failed: %s: %s", type(exc).__name__, str(getattr(exc, "body", "") or exc)[:200])
    threading.Thread(target=run, daemon=True).start()


# ----- pauses -----
class Tight:
    """Takes the dead air out of her voice as it streams: 8 kHz mu-law in, the same without stuck gaps out.

    The voice pauses by itself where the line has a comma or a full stop, and those pauses stay: without them she
    recites. A line gets as many of them as it has marks, so a gap in the middle of a thought is still cut."""
    STEP = 160  # 20 ms
    KEEP = 7  # 140 ms between words is a breath; longer sounds stuck

    def __init__(self, text: str = "", pause: int = 440):
        self.longest = max(self.KEEP, pause // 20)  # at a mark
        self.rest, self.quiet, self.started = b"", 0, False
        self.pauses = len(re.findall(r"[,.!?।]+(?=\s+\S)", text))

    def feed(self, chunk: bytes) -> bytes:
        self.rest += chunk
        out = bytearray()
        while len(self.rest) >= self.STEP:
            frame, self.rest = self.rest[:self.STEP], self.rest[self.STEP:]
            # mu-law stores loudness upside down: the 7 low bits are 127 for silence and 0 for full scale
            loud = sum(127 - (b & 127) for b in frame) / self.STEP
            if loud > 12:
                if self.quiet > self.KEEP and self.started:
                    self.pauses -= 1
                self.started, self.quiet = True, 0
            else:
                self.quiet += 1
                if not self.started or self.quiet > (self.longest if self.pauses > 0 else self.KEEP):
                    continue
            out += frame
        return bytes(out)

    def end(self) -> bytes:
        rest, self.rest = self.rest, b""
        return rest if self.started and self.quiet == 0 else b""
