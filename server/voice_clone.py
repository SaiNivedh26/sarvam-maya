"""The owner's cloned voice: create, preview, delete. App requests only."""
import array
import base64
import io
import json
import logging
import secrets
import time
import wave

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, Response, UploadFile
from sarvamai import SarvamAI

import config

log = logging.getLogger("maya.voice")
STORE = config.DATA_DIR / "voice.json"
SAMPLES = {
    "en-IN": "Hi, this is my cloned voice. It is good to hear from you.",
    "hi-IN": "Hello! यह मेरी cloned voice है। आपसे बात करके बहुत अच्छा लगा।",
    "ta-IN": "Hello! இது என் cloned voice. உங்களோட பேசுறது ரொம்ப happy.",
    "ml-IN": "Hello! ഇത് എന്റെ cloned voice ആണ്. നിങ്ങളോട് സംസാരിക്കുന്നതിൽ ഒരുപാട് happy.",
    "te-IN": "Hello! ఇది నా cloned voice. మీతో మాట్లాడటం చాలా happy.",
    "kn-IN": "Hello! ಇದು ನನ್ನ cloned voice. ನಿಮ್ಮ ಜೊತೆ ಮಾತಾಡೋದು ತುಂಬಾ happy.",
    "bn-IN": "Hello! এটা আমার cloned voice। আপনার সাথে কথা বলে খুব ভালো লাগছে।",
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


def saved() -> dict | None:
    return json.loads(STORE.read_text()) if STORE.exists() else None


def fail(what: str, exc: Exception) -> HTTPException:
    body = getattr(exc, "body", None) or str(exc)
    log.error("%s failed: %s %s", what, type(exc).__name__, str(body)[:300])
    return HTTPException(502, f"{what} failed: {str(body)[:200]}")


def remove() -> None:
    if voice := saved():
        try:
            sarvam().voice_cloning.delete_voice(voice["voice_id"])
        except Exception as exc:
            raise fail("Delete", exc)
        STORE.unlink()


@router.get("")
def status():
    voice = saved()
    return {"exists": bool(voice), "language": voice and voice["language"]}


@router.post("")
def create(file: UploadFile = File(...), language: str = Form(...), consent: str = Form("")):
    if consent != "true":
        raise HTTPException(400, "Consent is required")
    if language not in SAMPLES:
        raise HTTPException(400, "Unsupported language")
    audio = io.BytesIO(hush(tighten(file.file.read(5_000_000))))
    try:
        created = sarvam().voice_cloning.create_voice(
            file=("reference.wav", audio, "audio/wav"), name="maya-owner", language=language,
            style="conversational",
            remove_background_noise=True,  # or a TV in the room ends up in the voice
        )
    except Exception as exc:
        raise fail("Voice cloning", exc)
    remove()  # only one saved voice at a time
    STORE.write_text(json.dumps({"voice_id": created.data.voice_id, "language": language,
                                 "consented_at": int(time.time())}))
    return {"exists": True, "language": language}


@router.post("/transcribe")
def transcribe(file: UploadFile = File(...)):
    """How the owner said an example line, in the mix they really use. Stores nothing."""
    audio = io.BytesIO(file.file.read(2_000_000))
    try:
        heard = sarvam().speech_to_text.transcribe(
            file=("example.wav", audio, "audio/wav"), model="saaras:v4", mode="codemix",
            language_code="unknown").transcript.strip()
    except Exception as exc:
        log.error("example transcription failed: %s", type(exc).__name__)  # never the words
        raise HTTPException(502, "Couldn't hear that. Try again, or type it.")
    if not heard:
        raise HTTPException(422, "I couldn't hear that. Try again, or type it.")
    return {"text": heard[:200]}


@router.post("/preview")
def preview():
    voice = saved()
    if not voice:
        raise HTTPException(404, "No saved voice")
    try:
        res = sarvam().voice_cloning.convert(
            voice_id=voice["voice_id"], text=SAMPLES[voice["language"]],
            language_code=voice["language"], output_audio_codec="wav", speech_sample_rate=16000,
        )
        data = getattr(res, "audio_b64", None) or res.audio
    except Exception as exc:
        raise fail("Preview", exc)
    return Response(base64.b64decode(data), media_type="audio/wav")


@router.delete("")
def delete():
    remove()
    return {"exists": False, "language": None}
