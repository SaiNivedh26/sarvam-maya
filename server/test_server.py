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


# ----- notes -----
OLD = {"id": "a1", "kind": "ask", "line": "How is your knee?", "about": "Her knee hurts", "created": "2026-12-20"}


def note_reply(cards, summary="She is well.", feeling="happy"):
    import json

    return json.dumps({"memory": {"summary": summary, "feeling": feeling}, "cards": cards})


def post_note(monkeypatch=None, reply="[]", auth=True, **fields):
    from types import SimpleNamespace as NS

    import notes

    if monkeypatch:
        answer = NS(choices=[NS(message=NS(content=reply))])
        monkeypatch.setattr(notes, "sarvam", lambda: NS(chat=NS(completions_v2=lambda **_: answer)))
    headers = {"Authorization": f"Bearer {config.pairing_token()}"} if auth else {}
    return client.post("/notes", headers=headers, data={"today": "2026-12-26", **fields})


def test_notes_need_token_and_one_input():
    assert post_note(auth=False, text="hi").status_code == 401
    assert post_note().status_code == 400
    headers = {"Authorization": f"Bearer {config.pairing_token()}"}
    both = client.post("/notes", headers=headers, data={"today": "2026-12-26", "text": "hi"},
                       files={"file": ("a.wav", b"x", "audio/wav")})
    assert both.status_code == 400
    assert post_note(text="hi", today="soon").status_code == 400
    assert post_note(text="hi", cards="{").status_code == 400


def test_notes_carry_open_cards_and_date_new_ones(monkeypatch):
    import json

    reply = note_reply([{"keep": "a1", "line": "reworded"},
                        {"kind": "tell", "line": "I got the job!", "about": "New job"}])
    made = post_note(monkeypatch, reply, text="secret words", cards=json.dumps([OLD])).json()
    cards = made["cards"]
    assert made["memory"] == {"date": "2026-12-26", "summary": "She is well.", "feeling": "happy"}
    assert cards[0] == OLD
    assert cards[1]["created"] == "2026-12-26" and cards[1]["id"] not in ("", "a1")


@pytest.mark.parametrize("reply", ["", "sorry", "[1]", "{}", '{"cards": []}', '{"memory": {"summary": "x"}, "cards": [1]}',
                                   note_reply([{"kind": "joke", "line": "x", "about": "y"}]),
                                   note_reply([{"kind": "ask", "line": " ", "about": "y"}]), note_reply([])[:-1]])
def test_notes_reject_malformed_replies(monkeypatch, caplog, reply):
    res = post_note(monkeypatch, reply, text="secret words")
    assert res.status_code == 502
    assert "secret" not in caplog.text


def test_notes_limit_and_unknown_card():
    import notes

    many = [{"kind": "ask", "line": f"q{n}", "about": ""} for n in range(9)]
    memory, cards = notes.read_reply(note_reply(many, "", "furious"), [OLD], "2026-12-26")
    assert memory is None  # nothing worth remembering
    assert notes.read_reply(note_reply([], "Hi", "furious"), [], "2026-12-26")[0]["feeling"] == ""
    assert len(cards) == 5 and len({c["id"] for c in cards}) == 5
    with pytest.raises(ValueError):
        notes.read_reply(note_reply([{"keep": "made-up"}]), [OLD], "2026-12-26")


# ----- memory of a person -----
def test_person_reaches_the_reply_and_is_cleared():
    import assistant

    with client.websocket_connect("/app", headers={"authorization": f"Bearer {config.pairing_token()}"}) as ws:
        ws.send_json({"type": "person", "name": "Amma", "relationship": "my mother",
                      "memories": [{"date": "2026-12-20", "summary": "Her knee hurts.", "feeling": "worried"}, "junk"],
                      "cards": [{"kind": "ask", "line": "How is your knee?"}]})
        ws.send_json({"type": "person?"})  # unknown types are ignored
    context = assistant.build_context({"relationship": "my boss"}, ["Them: Hello"])
    assert "Amma, my mother" in context and "my boss" not in context
    assert "2026-12-20: Her knee hurts. They seemed worried." in context
    assert "Ask: How is your knee?" in context
    assistant.set_person({"type": "person", "memories": "bad"})
    assert "Nothing saved." in assistant.build_context({}, [])
    assistant.person.clear()


def test_feeling_is_read_and_never_spoken():
    import assistant

    assert assistant.split_feeling("feeling: sad\nOh no, Amma.") == ("sad", "Oh no, Amma.")
    assert assistant.split_feeling("Feeling: furious\nHey") == ("", "Hey")
    assert assistant.split_feeling("Hey there") == ("", "Hey there")
    assert assistant.parse_suggestions('feeling: happy\n["Nice!", "Wow"]') == ["Nice!", "Wow"]
