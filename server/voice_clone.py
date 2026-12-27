"""The owner's cloned voice: create, preview, delete. App requests only."""
import array
import asyncio
import io
import json
import logging
import random
import secrets
import time
import wave
from concurrent.futures import ThreadPoolExecutor

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, Response, UploadFile
from sarvamai import SarvamAI

import casual
import config
import delivery
import sarvam_stt
import style

log = logging.getLogger("maya.voice")
STORE = config.DATA_DIR / "voice.json"
BOOK = config.DATA_DIR / "voices.json"  # which take to use for each language mix and mood
# The clone has no emotion setting: it copies the mood of its recording. So each mood gets its own take.
MOODS = {"everyday": (), "lively": ("happy", "excited"), "soft": ("sad", "lonely", "worried", "tired", "upset", "loving")}
SAMPLES = {
    "en-IN": "Hey! Nothing much, just got home. What's up with you?",
    "hi-IN": "अरे! कुछ नहीं, बस अभी घर आए। तुम बताओ, क्या चल रहा है?",
    "ta-IN": "ஹே! ஒன்னும் இல்ல, இப்ப தான் வீட்டுக்கு வந்தேன். நீ சொல்லு, என்ன பண்ற?",
    "ml-IN": "ഏയ്! ഒന്നുമില്ല, ഇപ്പോ വീട്ടിൽ എത്തിയതേ ഉള്ളൂ. നീ പറ, എന്താ പരിപാടി?",
    "te-IN": "హే! ఏం లేదు, ఇప్పుడే ఇంటికి వచ్చా. నువ్వు చెప్పు, ఏం చేస్తున్నావ్?",
    "kn-IN": "ಏ! ಏನಿಲ್ಲ, ಈಗಷ್ಟೇ ಮನೆಗ್ ಬಂದೆ. ನೀನ್ ಹೇಳು, ಏನ್ ಮಾಡ್ತಿದ್ಯಾ?",
    "bn-IN": "আরে! কিছু না, এই বাড়ি ফিরলাম। তুমি বলো, কী করছো?",
}


def tighten(clip: bytes, keep: float = 0.2, longest: float = 14.5) -> bytes:
    """A reference recording with short pauses that ends at one.

    The voice copies the reference's long pauses, and a clip cut mid-sentence makes it repeat or
    add words at the end of a line. Anything that isn't 16-bit mono WAV is returned unchanged.
    """
    try:
        with wave.open(io.BytesIO(clip)) as w:
            if (w.getnchannels(), w.getsampwidth()) != (1, 2):
                return clip
            rate = w.getframerate()
            samples = array.array("h", w.readframes(w.getnframes()))
    except (wave.Error, EOFError, ValueError):
        return clip
    step = rate // 50  # 20 ms
    frames = [samples[i:i + step] for i in range(0, len(samples), step)]
    loud = [(sum(x * x for x in f) / len(f)) ** 0.5 for f in frames]
    if not loud:
        return clip
    floor = max(150, sorted(loud)[int(len(loud) * 0.95)] * 0.08)
    spoken = [i for i, level in enumerate(loud) if level > floor]
    if not spoken:
        return clip
    out, quiet = array.array("h"), 0
    for i in range(max(0, spoken[0] - 3), min(len(frames), spoken[-1] + 6)):
        quiet = 0 if loud[i] > floor else quiet + 1
        if quiet <= keep * 50:
            out.extend(frames[i])
    # Sarvam wants 10 to 15 seconds. Cut mid-speech, by the recording or by us: go back to the last pause
    cut = len(out) > longest * rate
    del out[int(longest * rate):]
    if cut or loud[-1] > floor:
        for end in range(len(out) - step, len(out) // 2, -step):
            piece = out[end:end + step]
            if (sum(x * x for x in piece) / len(piece)) ** 0.5 <= floor:
                del out[end:]
                break
    out.extend([0] * int(rate * 0.3))
    made = io.BytesIO()
    with wave.open(made, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(out.tobytes())
    return made.getvalue()


def hush(clip: bytes) -> bytes:
    """Silence everything between words, so a TV or people nearby aren't copied there."""
    try:
        with wave.open(io.BytesIO(clip)) as w:
            if (w.getnchannels(), w.getsampwidth()) != (1, 2):
                return clip
            rate = w.getframerate()
            samples = array.array("h", w.readframes(w.getnframes()))
    except (wave.Error, EOFError, ValueError):
        return clip
    step = rate // 50  # 20 ms
    frames = [samples[i:i + step] for i in range(0, len(samples), step)]
    loud = [(sum(x * x for x in f) / len(f)) ** 0.5 for f in frames]
    if not loud:
        return clip
    floor = sorted(loud)[int(len(loud) * 0.95)] * 0.12
    out = array.array("h")
    for i, frame in enumerate(frames):
        spoken = any(level > floor for level in loud[max(0, i - 4):i + 5])  # keep word edges
        out.extend(frame if spoken else [0] * len(frame))
    made = io.BytesIO()
    with wave.open(made, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(out.tobytes())
    return made.getvalue()


def require_app(request: Request) -> None:
    offered = request.headers.get("authorization", "")
    if not secrets.compare_digest(offered.encode(), f"Bearer {config.pairing_token()}".encode()):
        raise HTTPException(401)


router = APIRouter(prefix="/clone", dependencies=[Depends(require_app)])


def sarvam() -> SarvamAI:
    return SarvamAI(api_subscription_key=config.SARVAM_API_KEY)


def book() -> dict:
    return json.loads(BOOK.read_text(encoding="utf-8")) if BOOK.exists() else {"use": {}, "takes": {}}


def keep(b: dict) -> None:
    BOOK.write_text(json.dumps(b, ensure_ascii=False), encoding="utf-8")


def mood_of(feeling: str) -> str:
    return next((mood for mood, feelings in MOODS.items() if feeling in feelings), "everyday")


def saved(mix: str = "", feeling: str = "") -> dict | None:
    """The voice to speak with: this mix's take for the mood, its everyday take, or the owner's main voice."""
    b, mood = book(), mood_of(feeling)
    use = b["use"].get(mix, {})
    main = json.loads(STORE.read_text()) if STORE.exists() else None
    take = use.get(mood) or use.get("everyday") or (main and main["voice_id"])
    if not take:
        return None
    # the version of that take tuned for the mood. Until it is ready, the take as it was recorded
    voice = b.get("tuned", {}).get(take, {}).get(mood, {}).get("voice_id") or take
    return {"voice_id": voice, "take": take, "language": (main or {}).get("language", "en-IN")}


def mine() -> list:
    """Every voice cloned in this Sarvam account, newest first."""
    try:
        found = sarvam().voice_cloning.list_voices(limit=50).data.voices
    except Exception as exc:
        raise fail("Loading voices", exc)
    return sorted((v for v in found if v.source == "cloned" and v.status == "active" and v.name != "maya-tuned"), key=lambda v: v.created_at, reverse=True)


def check(voice_id: str) -> None:
    if voice_id not in {v.id for v in mine()}:
        raise HTTPException(404, "That voice is gone")


def fail(what: str, exc: Exception) -> HTTPException:
    body = getattr(exc, "body", None) or str(exc)
    log.error("%s failed: %s %s", what, type(exc).__name__, str(body)[:300])
    return HTTPException(502, f"{what} failed: {str(body)[:200]}")


@router.get("")
def status():
    voice = saved()
    return {"exists": bool(voice), "language": voice and voice["language"]}


@router.get("/voices")
def voices(mix: str = ""):
    """All the owner's takes, with what each is used for in this mix."""
    b, main = book(), saved()
    use = b["use"].get(mix, {})
    found = mine()
    listed = {v.id for v in found}
    # what is really heard in this mix: its own take, or the main voice until it has one
    everyday = use.get("everyday") if use.get("everyday") in listed else main and main["take"]
    return {"voices": [{
        "id": v.id, "name": "From your answers" if b["takes"].get(v.id, {}).get("spoken") else "" if v.name == "maya-owner" else v.name, "language": v.language,
        "made": int(v.created_at.timestamp() * 1000), "seconds": round(v.sample_duration_seconds or 0),
        "mix": b["takes"].get(v.id, {}).get("mix", ""), "mood": b["takes"].get(v.id, {}).get("mood", "everyday"),
        "using": [m for m in MOODS if (everyday if m == "everyday" else use.get(m)) == v.id]} for v in found]}


@router.post("")
def create(file: UploadFile = File(...), language: str = Form(...), consent: str = Form(""),
           mix: str = Form(""), mood: str = Form("everyday")):
    if consent != "true":
        raise HTTPException(400, "Consent is required")
    if language not in SAMPLES or mood not in MOODS:
        raise HTTPException(400, "Unsupported language")
    clip = hush(tighten(file.file.read(5_000_000)))
    audio = io.BytesIO(clip)
    try:
        created = sarvam().voice_cloning.create_voice(
            file=("reference.wav", audio, "audio/wav"), name="maya-owner", language=language,
            style="conversational",
            remove_background_noise=True,  # or a TV in the room ends up in the voice
        )
    except Exception as exc:
        raise fail("Voice cloning", exc)
    voice_id = created.data.voice_id
    b = book()
    b["takes"][voice_id] = {"mix": mix[:80], "mood": mood, "consented_at": int(time.time())}
    b["use"].setdefault(mix[:80], {})[mood] = voice_id
    keep(b)
    if mood == "everyday" or not STORE.exists():  # the newest everyday take is also the main voice
        STORE.write_text(json.dumps({"voice_id": voice_id, "language": language, "consented_at": int(time.time())}))
    delivery.in_background(lambda: delivery.tune_take(voice_id, language))
    return {"exists": True, "language": language, "id": voice_id}


@router.post("/use")
def choose(voice_id: str = Form(...), mix: str = Form(...), mood: str = Form("everyday")):
    if mood not in MOODS:
        raise HTTPException(400, "Unknown mood")
    check(voice_id)
    b = book()
    b["use"].setdefault(mix[:80], {})[mood] = voice_id
    keep(b)
    return {"ok": True}


@router.post("/transcribe")
def transcribe(file: UploadFile = File(...), mix: str = Form(""), mood: str = Form("everyday"), about: str = Form(""),
               consent: str = Form("")):
    """What the owner said, in the words they really used. With consent, how they said it goes into Maya's voice."""
    from assistant import MIX_CODES
    clip = file.file.read(2_000_000)
    mix = mix[:80]
    language = MIX_CODES.get(casual.language(mix))
    def write(mode):
        return sarvam().speech_to_text.transcribe(file=("example.wav", io.BytesIO(clip), "audio/wav"), model="saaras:v4",
                                                  mode=mode, language_code=language or "unknown").transcript.strip()
    try:
        # codemix keeps spoken forms and English letters but can invent the English, so the plain one checks it
        with ThreadPoolExecutor(2) as two:
            plain, mixed = two.map(write, ("transcribe", "codemix"))
        heard = sarvam_stt.settle(plain, mixed)
    except Exception as exc:
        log.error("example transcription failed: %s", type(exc).__name__)  # never the words
        raise HTTPException(502, "Couldn't hear that. Try again, or type it.")
    if not heard:
        raise HTTPException(422, "I couldn't hear that. Try again, or type it.")
    reply = {"text": heard[:200]}
    if consent == "true" and mood in MOODS and delivery.keep(clip, mix, mood, about):
        have = delivery.seconds(mix, mood)
        reply["voice"] = min(100, round(have / delivery.ENOUGH * 100))  # how close this mood is to a voice of its own
        if have >= delivery.ENOUGH:
            delivery.in_background(lambda: delivery.rebuild(mix, mood, language or "en-IN"))
    return reply


@router.post("/style")
async def learn_style(mix: str = Form(...), examples: str = Form("")):
    """Learn how the owner talks from their answers, and say what was noticed so they can check it."""
    made = await style.learn(mix[:80], examples[:assistant_limit()])
    return {"ready": made.get("answers", 0) >= style.ENOUGH, "answers": made.get("answers", 0), "need": style.ENOUGH,
            "english": round(made.get("english", 0) * 100), "words": made.get("words", 0),
            "forms": list(made.get("forms", {}).values())[:8]}


def assistant_limit() -> int:
    from assistant import MOST_EXAMPLES
    return MOST_EXAMPLES


@router.post("/check")
async def native_check(mix: str = Form(...), examples: str = Form("")):
    """A blind set for a native speaker: Maya's replies and the owner's own, shuffled, to the same everyday moments.
    Nothing from a real call is in it."""
    import assistant
    pairs = [(m.strip(), a.strip()) for line in examples[:assistant.MOST_EXAMPLES].splitlines() for m, _, a in [line.partition(": ")] if a.strip()]
    if len(pairs) < style.ENOUGH:
        raise HTTPException(409, "Finish the setup in this language first.")
    pairs = random.sample(pairs, min(8, len(pairs)))
    made = await asyncio.gather(*(assistant.answer(mix, f"({m})") for m, _ in pairs), return_exceptions=True)
    if any(isinstance(m, Exception) or not m for m in made):
        raise HTTPException(502, "Couldn't get Maya's replies. Try again.")
    # four of the owner's among eight, so raters can't tell which are Maya's, and the owner's score is the yardstick
    items = [{"moment": m, "text": t, "maya": True} for (m, _), t in zip(pairs, made)]
    items += [{"moment": m, "text": a, "maya": False} for m, a in random.sample(pairs, 4)]
    random.shuffle(items)
    return {"items": items}


@router.delete("/spoken")
def forget(mix: str = ""):
    """Delete the recordings of spoken answers. Voices already made from them are deleted like any other take."""
    delivery.forget(mix[:80])
    return {"ok": True}


@router.post("/preview")
def preview(voice_id: str = Form(""), language: str = Form("")):
    """An everyday line, spoken the way it is on a call: same words' style, pace and accent."""
    from assistant import PACE
    voice = saved()
    if voice_id:
        check(voice_id)  # and play it the way it is heard on a call
        voice_id = book().get("tuned", {}).get(voice_id, {}).get("everyday", {}).get("voice_id") or voice_id
    elif voice:
        voice_id, language = voice["voice_id"], language or voice["language"]
    else:
        raise HTTPException(404, "No saved voice")
    try:
        sound = b"".join(sarvam().voice_cloning.convert_stream(
            voice_id=voice_id, text=SAMPLES.get(language, SAMPLES["en-IN"]),
            language_code=language if language in SAMPLES else "en-IN",
            output_audio_codec="mp3", speech_sample_rate=16000, pace=PACE))
    except Exception as exc:
        raise fail("Preview", exc)
    return Response(sound, media_type="audio/mpeg")


@router.delete("/voices/{voice_id}")
def delete(voice_id: str):
    check(voice_id)
    try:
        sarvam().voice_cloning.delete_voice(voice_id)
    except Exception as exc:
        raise fail("Delete", exc)
    b = book()
    b["takes"].pop(voice_id, None)
    for tuned in {m["voice_id"] for m in b.get("tuned", {}).pop(voice_id, {}).values()}:
        try:
            sarvam().voice_cloning.delete_voice(tuned)
        except Exception as exc:
            log.error("deleting a tuned voice failed: %s", type(exc).__name__)
    for use in b["use"].values():
        for mood in [m for m, v in use.items() if v == voice_id]:
            del use[mood]
    keep(b)
    if (main := json.loads(STORE.read_text()) if STORE.exists() else None) and main["voice_id"] == voice_id:
        STORE.unlink()
        if left := mine():  # never silently mute: Maya can't answer a call without a voice
            STORE.write_text(json.dumps({"voice_id": left[0].id, "language": left[0].language, "consented_at": int(time.time())}))
    return {"ok": True}
