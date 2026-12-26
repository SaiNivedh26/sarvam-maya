"""Security checks: signatures, consent gate, pairing token."""
import os

os.environ["PUBLIC_URL"] = "https://example.test"

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect
from twilio.request_validator import RequestValidator

import config
import main

client = TestClient(main.app)


def signed(path, form):
    sig = RequestValidator(config.TWILIO_TOKEN).compute_signature("https://example.test" + path, form)
    return client.post(path, data=form, headers={"X-Twilio-Signature": sig})


def test_unsigned_webhook_rejected():
    assert client.post("/voice/incoming", data={"CallSid": "x"}).status_code == 403


@pytest.mark.parametrize("digit", ["2", "", "9"])
def test_no_consent_no_stream(digit):
    for mode in ("incoming", "outbound"):
        body = signed(f"/consent/{mode}", {"Digits": digit}).text
        assert "<Stream" not in body


def test_consent_streams_and_dials_only_target():
    body = signed("/consent/incoming", {"Digits": "1"}).text
    assert 'track="both_tracks"' in body and config.TARGET_NUMBER in body


def test_media_without_token_never_reaches_sarvam(monkeypatch):
    started = []
    monkeypatch.setattr(main.sarvam_stt, "transcribe", lambda *a: started.append(a))
    with client.websocket_connect("/media") as ws:
        ws.send_json({"event": "start", "start": {"customParameters": {"token": "forged"}}})
        with pytest.raises(WebSocketDisconnect):
            ws.receive_json()
    assert not started


def test_app_socket_needs_pairing_token():
    with pytest.raises(WebSocketDisconnect):
        with client.websocket_connect("/app", headers={"Authorization": "Bearer wrong"}) as ws:
            ws.receive_json()


def test_voice_routes_need_token_and_consent():
    assert client.get("/clone").status_code == 401
    auth = {"Authorization": f"Bearer {config.pairing_token()}"}
    res = client.post("/clone", headers=auth, data={"language": "en-IN"},
                      files={"file": ("a.wav", b"x", "audio/wav")})
    assert res.status_code == 400


def test_only_suggested_lines_can_be_spoken_and_stop_clears():
    import asyncio
    import assistant

    sent = []

    async def run():
        async def nothing(_):
            pass

        async def twilio(msg):
            sent.append(msg["event"])

        helper = assistant.Assistant(nothing, twilio, "sid")
        helper.suggestions, helper.set_id = ["one"], 3
        assert not await helper.speak(2, 0)  # stale set
        assert not await helper.speak(3, 1)  # no such line
        helper.speaking = True
        await helper.stop()

    asyncio.run(run())
    assert sent == ["clear"]


def test_outbound_consent_opens_two_way_stream():
    body = signed("/consent/outbound", {"Digits": "1"}).text
    assert "<Connect><Stream" in body


def test_language_and_parsing():
    import assistant

    assert assistant.language_of("வாவ், சூப்பர் garden!") == "ta-IN"
    assert assistant.language_of("Oh nice") == "en-IN"
    assert assistant.parse_suggestions('ok ["a", "b", "c", "d"]') == ["a", "b", "c"]
    assert assistant.parse_suggestions("no list") == []


def test_suggestions_parse_while_streaming():
    import assistant

    assert assistant.parse_suggestions('["Oh, \\"nice\\"!", "Who pla') == ['Oh, "nice"!']


def test_merged_call_sends_nothing_to_sarvam_before_merge():
    import asyncio
    import merged

    async def run():
        async def nothing(_):
            pass

        call = merged.MergedCall(None, "sid", nothing)
        call.audio(b"\x00" * 160)
        assert call.queue is None and call.helper is None

    asyncio.run(run())


def test_auto_mode_speaks_one_reply_and_stop_ai_ends_it(monkeypatch):
    import asyncio
    from types import SimpleNamespace as NS

    import assistant

    spoken = []

    async def fake_speak(self, text):
        spoken.append(text)

    async def reply(**_):
        async def chunks():
            yield NS(choices=[NS(delta=NS(content='You: "Aama, super da."'))])
        return chunks()

    async def run():
        async def nothing(_):
            pass

        helper = assistant.Assistant(nothing, nothing, "sid")
        helper.client = NS(chat=NS(completions_v2=reply))
        monkeypatch.setattr(assistant.Assistant, "_speak", fake_speak)
        helper.auto = True
        await helper._suggest(0)  # nothing heard yet: stays quiet
        helper.lines = ["Them: it rained"]
        await helper._suggest(0)
        await helper._speak_task
        helper.heard({"final": True, "text": "so much"})
        await helper.stop_ai()
        await asyncio.sleep(0.6)

    asyncio.run(run())
    assert spoken == ["Aama, super da."]
