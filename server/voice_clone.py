"""The owner's cloned voice: create, preview, delete. App requests only."""
import base64
import io
import json
import logging
import secrets
import time

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, Response, UploadFile
from sarvamai import SarvamAI

import config

log = logging.getLogger("maya.voice")
STORE = config.DATA_DIR / "voice.json"
SAMPLES = {
    "en-IN": "Hi, this is my cloned voice. It is good to hear from you.",
    "hi-IN": "नमस्ते, यह मेरी क्लोन की हुई आवाज़ है। आपसे बात करके अच्छा लगा।",
    "ta-IN": "வணக்கம், இது என் குளோன் செய்யப்பட்ட குரல். உங்களோட பேசுறது சந்தோஷம்.",
    "ml-IN": "നമസ്കാരം, ഇത് എന്റെ ക്ലോൺ ചെയ്ത ശബ്ദമാണ്. നിങ്ങളോട് സംസാരിക്കുന്നതിൽ സന്തോഷം.",
}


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
    audio = io.BytesIO(file.file.read(5_000_000))
    try:
        created = sarvam().voice_cloning.create_voice(
            file=("reference.wav", audio, "audio/wav"), name="maya-owner", language=language,
            style="conversational",
            remove_background_noise=False,  # cleanup can flatten a voice recorded in a quiet room
        )
    except Exception as exc:
        raise fail("Voice cloning", exc)
    remove()  # only one saved voice at a time
    STORE.write_text(json.dumps({"voice_id": created.data.voice_id, "language": language,
                                 "consented_at": int(time.time())}))
    return {"exists": True, "language": language}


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
