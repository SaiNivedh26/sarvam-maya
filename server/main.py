"""Twilio webhooks, Twilio media stream and the app's WebSocket."""
import asyncio
import base64
import logging
import secrets

from fastapi import Depends, FastAPI, HTTPException, Request, Response, WebSocket, WebSocketDisconnect
from sarvamai import SarvamAI
from twilio.request_validator import RequestValidator
from twilio.twiml.voice_response import Gather, VoiceResponse

import assistant
import cloud
import config
import loop
import merged
import notes
import record
import rhythm
import sarvam_stt
import style
import voice_clone

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(name)s %(message)s")
log = logging.getLogger("maya")
app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
app.include_router(voice_clone.router)
app.include_router(notes.router)
app.include_router(rhythm.router, dependencies=[Depends(voice_clone.require_app)])

PROMPTS = {
    "outbound": "This is Sarvam Maya. This call is transcribed by A I, and some lines may be spoken "
                "by A I in a cloned voice. Press 1 to accept, or 2 to decline.",
    "incoming": "This call can be transcribed by A I. Press 1 to accept, or 2 to decline.",
    "start": "Thank you. Transcription has started. Please speak now.",
}

app_clients: set[WebSocket] = set()
pending_call: str | None = None  # the call to the owner asked for last
history: list[dict] = []  # current call's finished lines, memory only
stream_tokens: dict[str, str] = {}  # one-time token -> call mode
live: assistant.Assistant | None = None  # the call AI can speak into
maya: merged.MergedCall | None = None  # Maya merged into a SIM call
after: set[asyncio.Task] = set()  # work that goes on once a call is over


def later(work) -> None:
    """Run something nobody waits for. Kept in [after], or Python may drop it half done."""
    task = asyncio.create_task(work)
    after.add(task)
    task.add_done_callback(after.discard)


async def publish(event: dict) -> None:
    if event.get("type") != "maya" and (event.get("type") != "transcript" or event["final"]):
        history.append(event)
        del history[:-200]
    for ws in list(app_clients):
        try:
            await ws.send_json(event)
        except Exception:
            app_clients.discard(ws)


def prompt_audio(name: str) -> bytes:
    """Sarvam TTS, cached on disk as 8 kHz wav."""
    path = config.DATA_DIR / f"{name}.wav"
    if not path.exists():
        client = SarvamAI(api_subscription_key=config.SARVAM_API_KEY)
        res = client.text_to_speech.convert(
            text=PROMPTS[name], model="bulbul:v4-flash", language_code="en-IN",
            speaker="ishita_en_customer", speech_sample_rate=8000,
        )
        path.write_bytes(base64.b64decode(res.audios[0]))
    return path.read_bytes()


@app.get("/health")
def health():
    return {"ok": True}


@app.get("/audio/{name}.wav")
def audio(name: str):
    if name not in PROMPTS:
        raise HTTPException(404)
    return Response(prompt_audio(name), media_type="audio/wav")


async def twilio_form(request: Request) -> dict:
    """Reject anything not signed by Twilio with our auth token."""
    form = dict(await request.form())
    url = config.public_url() + request.url.path
    if request.url.query:
        url += "?" + request.url.query
    signature = request.headers.get("X-Twilio-Signature", "")
    if not RequestValidator(config.TWILIO_TOKEN).validate(url, form, signature):
        raise HTTPException(403)
    return form


def twiml(response: VoiceResponse) -> Response:
    return Response(str(response), media_type="application/xml")


@app.post("/voice/merge")
async def voice_merge(request: Request):
    await twilio_form(request)
    history.clear()
    token = secrets.token_urlsafe(24)
    stream_tokens[token] = "merge"
    res = VoiceResponse()
    ws_url = config.public_url().replace("https://", "wss://") + "/media"
    res.connect().stream(url=ws_url).parameter(name="token", value=token)
    return twiml(res)


@app.post("/voice/{mode}")
async def voice(mode: str, request: Request):
    if mode not in ("outbound", "incoming"):
        raise HTTPException(404)
    await twilio_form(request)
    history.clear()
    assistant.person.clear()  # a practice call is with nobody the owner saved
    await publish({"type": "status", "text": "Waiting for consent"})
    res = VoiceResponse()
    action = f"{config.public_url()}/consent/{mode}"
    gather = Gather(num_digits=1, timeout=10, action=action, action_on_empty_result=True)
    gather.play(f"{config.public_url()}/audio/{mode}.wav")
    res.append(gather)
    return twiml(res)


@app.post("/consent/{mode}")
async def consent(mode: str, request: Request):
    if mode not in ("outbound", "incoming"):
        raise HTTPException(404)
    form = await twilio_form(request)
    accepted = form.get("Digits") == "1"
    res = VoiceResponse()
    token = secrets.token_urlsafe(24)
    ws_url = config.public_url().replace("https://", "wss://") + "/media"
    await publish({"type": "status", "text": "Consent given" if accepted else "Consent declined: no transcript"})

    if mode == "incoming":  # listen only, and connect the caller either way
        if accepted:
            stream_tokens[token] = mode
            res.start().stream(url=ws_url, track="both_tracks").parameter(name="token", value=token)
        res.dial(caller_id=config.TWILIO_NUMBER, time_limit=540).number(config.TARGET_NUMBER)
    elif accepted:  # two-way stream, so a tapped line can be played into the call
        stream_tokens[token] = mode
        res.play(f"{config.public_url()}/audio/start.wav")
        res.connect().stream(url=ws_url).parameter(name="token", value=token)
    else:
        res.hangup()
    return twiml(res)


@app.websocket("/media")
async def media(ws: WebSocket):
    """Twilio's audio. Nothing reaches Sarvam without a token issued on consent."""
    global live, maya
    await ws.accept()
    merge = None
    queues: dict[str, asyncio.Queue] = {}
    tasks: list[asyncio.Task] = []
    helper = None
    try:
        while True:
            msg = await ws.receive_json()
            if msg["event"] == "start":
                mode = stream_tokens.pop(msg["start"].get("customParameters", {}).get("token", ""), None)
                if mode is None:
                    await ws.close(1008)
                    return
                if mode == "merge":  # listen to nothing until the app reports the merge
                    merge = maya = merged.MergedCall(ws, msg["start"]["streamSid"], publish)
                    merge.prepare()
                    await merge.state("ready")
                    continue
                if mode == "incoming":
                    speakers, sink = {"inbound": "Them", "outbound": "You"}, publish
                else:  # practice call: the person on the phone plays the other side
                    speakers = {"inbound": "Them"}
                    helper = live = assistant.Assistant(publish, ws.send_json, msg["start"]["streamSid"])

                    async def sink(event, helper=helper):
                        await publish(event)
                        if event["type"] == "transcript":
                            helper.heard(event)

                for track, speaker in speakers.items():
                    queues[track] = asyncio.Queue()
                    tasks.append(asyncio.create_task(sarvam_stt.transcribe(speaker, queues[track], sink, assistant.load_profile().get("mix", ""))))
                await publish({"type": "status", "text": "Transcribing"})
                if helper:
                    tasks.append(asyncio.create_task(helper.start()))
            elif msg["event"] == "media" and merge:
                merge.audio(base64.b64decode(msg["media"]["payload"]))
            elif msg["event"] == "mark" and merge and merge.helper:
                merge.helper.played()
            elif msg["event"] == "media":
                if queue := queues.get(msg["media"]["track"]):
                    audio = base64.b64decode(msg["media"]["payload"])
                    # do not transcribe our own AI line echoing back
                    queue.put_nowait(b"\xff" * len(audio) if helper and helper.speaking else audio)
            elif msg["event"] == "mark" and helper:
                helper.played()
            elif msg["event"] == "stop":
                break
    except WebSocketDisconnect:
        pass
    finally:
        if merge:
            maya = None
            assistant.person.clear()
            await merge.close()
            if merge.record:
                later(record.finish(merge.record, publish))
        if helper:
            live = None
            await helper.close()
            await publish({"type": "suggestions", "id": 0, "items": []})
        for queue in queues.values():
            queue.put_nowait(None)
        if tasks:
            await asyncio.wait(tasks, timeout=10)
            await publish({"type": "status", "text": "Transcription ended"})


async def cancel_pending():
    global pending_call
    sid, pending_call = pending_call, None
    if not sid:
        return
    try:
        await asyncio.to_thread(merged.cancel_call, sid)
    except Exception as exc:
        log.error("cancel failed: %s", type(exc).__name__)


@app.websocket("/app")
async def app_socket(ws: WebSocket):
    global pending_call
    offered = ws.headers.get("authorization", "")
    if not secrets.compare_digest(offered.encode(), f"Bearer {config.pairing_token()}".encode()):
        await ws.close(1008)
        return
    await ws.accept()
    if cloud.ready() and config.CLOUD_APP_KEY:  # the paired phone reads the private store directly
        await ws.send_json({"type": "cloud", "url": config.CLOUD_URL, "key": config.CLOUD_APP_KEY})
    for event in history:
        await ws.send_json(event)
    current = maya.helper if maya else live
    if current and current.suggestions:
        await ws.send_json({"type": "suggestions", "id": current.set_id, "items": current.suggestions})
    app_clients.add(ws)
    try:
        while True:
            msg = await ws.receive_json()
            if msg.get("type") == "profile":
                assistant.save_profile(str(msg.get("relationship", "")), str(msg.get("interests", "")),
                                       str(msg.get("style", "")), str(msg.get("mix", "")),
                                       str(msg.get("examples", "")))
                later(style.learn(str(msg.get("mix", ""))[:80], str(msg.get("examples", ""))[:assistant.MOST_EXAMPLES]))
            elif msg.get("type") == "person":
                assistant.set_person(msg)
            elif msg.get("type") == "learn" and cloud.ready():  # the owner corrected something
                later(loop.learn())
            elif msg.get("type") == "cancel" and not maya:
                await cancel_pending()
            elif msg.get("type") == "join" and not maya:
                try:
                    if pending_call and await asyncio.to_thread(merged.is_answered, pending_call):
                        continue  # the phone picked up while it was asking again
                    await cancel_pending()  # never two calls ringing the owner
                    pending_call = await asyncio.to_thread(merged.place_call)
                except Exception as exc:
                    log.error("join failed: %s: %s", type(exc).__name__, str(exc)[:200])
                    await publish({"type": "maya", "state": "failed"})
            elif msg.get("type") == "merged" and maya:
                await maya.start(int(msg.get("talked") or 0))
            elif msg.get("type") in ("auto", "speak", "stop"):
                helper = maya.helper if maya else live
                if not helper:
                    continue
                if msg["type"] == "auto":
                    helper.auto = msg.get("on") is True
                elif msg["type"] == "speak":
                    await helper.speak(int(msg.get("id", -1)), int(msg.get("index", -1)))
                else:
                    await helper.stop_ai()
    except WebSocketDisconnect:
        pass
    finally:
        app_clients.discard(ws)
