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


LOUD = b"\x00" * 160  # 20 ms at full volume


def talker(monkeypatch, reply, spoken, wait=0.0):
    """An assistant whose model says [reply] and whose voice only notes what it was asked to say."""
    import asyncio
    from types import SimpleNamespace as NS

    import assistant
    sent = []

    async def model(**_):
        async def chunks():
            for piece in reply:
                await asyncio.sleep(wait)
                yield NS(choices=[NS(delta=NS(content=piece))])
        return chunks()

    async def voice(**kw):
        spoken.append(kw["text"])
        yield b"\x00\x60" * 640  # 40 ms

    async def send(m):
        sent.append(m)
    helper = assistant.Assistant(send, send, "sid")
    helper.client = NS(chat=NS(completions_v2=model), voice_cloning=NS(convert_stream=voice))
    helper.auto = True
    monkeypatch.setattr(assistant.voice_clone, "saved", lambda *_: {"voice_id": "v"})
    monkeypatch.setattr(assistant, "load_profile", lambda: {"mix": "Tanglish"})
    return helper, sent


def test_auto_mode_speaks_one_reply_and_stop_ai_ends_it(monkeypatch):
    import asyncio
    spoken = []

    async def run():
        helper, sent = talker(monkeypatch, ["feeling: happy\n", "ஆமா, super! Work ", "எப்டி போகுது?"], spoken)
        await helper._reply()  # nothing heard yet: stays quiet
        helper.heard({"final": True, "text": "it rained"})
        await asyncio.sleep(0.6)
        assert helper.speaking and helper.lines[-1] == "You: ஆமா, super! Work எப்டி போகுது?"
        assert [m["event"] for m in sent if "event" in m] == ["media", "media", "mark"]
        helper.played()
        await helper._reply()  # the same turn is not answered twice
        helper.heard({"final": True, "text": "so much"})
        await helper.stop_ai()
        await asyncio.sleep(0.6)

    asyncio.run(run())
    assert spoken == ["ஆமா, super!", "Work எப்டி போகுது?"]  # the first sentence didn't wait for the second


def test_a_reply_is_dropped_unheard_if_they_go_on(monkeypatch):
    import asyncio

    async def run():
        helper, sent = talker(monkeypatch, ["feeling: calm\n", "அப்டியா?"], [])
        helper.heard({"final": True, "text": "நான் போனேன்"})
        await asyncio.sleep(0.15)
        helper.heard({"final": False, "text": "அப்புறம்"})
        await asyncio.sleep(0.5)
        assert not sent and helper.lines == ["Them: நான் போனேன்"]
        helper.heard({"final": True, "text": "அப்புறம் வந்து"})  # not the end of a thought: wait longer
        await asyncio.sleep(0.6)
        assert not sent
        await asyncio.sleep(0.6)
        assert helper.speaking
        helper.heard({"final": False, "text": "இல்ல இல்ல நான் சொல்றேன்"})  # talking over her
        await asyncio.sleep(0.05)
        assert not helper.speaking and sent[-1]["event"] == "clear"

    asyncio.run(run())


def test_joining_mid_call_never_starts_over(monkeypatch):
    import asyncio
    import assistant
    drop = assistant.drop_how_are_you
    assert drop("வேலை தான் போயிட்டு இருக்கு. நீங்க எப்படி இருக்கீங்க?") == "வேலை தான் போயிட்டு இருக்கு."
    assert drop("How are you?") == "" and drop("எப்படி போச்சு?") == "எப்படி போச்சு?"

    async def run(speaks):
        spoken = []
        helper, _ = talker(monkeypatch, ["feeling: calm\n", "சரி."], spoken)
        monkeypatch.setattr(assistant, "OPENING_WAIT", 0.05)
        helper.joined, helper.opening = assistant.JOINED.format(ago=""), "ஆ சொல்லு."
        await helper.start()
        if speaks:
            helper.heard({"final": True, "text": "hello?"})
        await asyncio.sleep(0.6)
        return spoken
    assert asyncio.run(run(False)) == ["ஆ சொல்லு."]
    assert asyncio.run(run(True)) == ["சரி."]
    assert "never greet" in assistant.prompt({}, ["Them: hi"], "Tanglish", assistant.ONE, joined=assistant.JOINED.format(ago=""))[0]["content"]


# ----- notes -----
OLD = {"id": "a1", "kind": "ask", "line": "How is your knee?", "about": "Her knee hurts", "created": "2026-12-20"}


def note_reply(cards, summary="She is well.", feeling="happy"):
    import json

    return json.dumps({"memory": {"summary": summary, "feeling": feeling}, "cards": cards})


def post_note(monkeypatch=None, reply="[]", auth=True, **fields):
    from types import SimpleNamespace as NS

    import assistant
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
    import assistant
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


# ----- language mix and relationship -----
def test_mix_and_tone_follow_the_person():
    import assistant
    profile = {"mix": "English", "examples": "default lines"}
    assistant.set_person({"relationship": "my manager", "mix": "Tanglish", "examples": "சொல்லுங்க sir"})
    context = assistant.build_context(profile, [])
    assert "Tamil and English mixed" in context and "சொல்லுங்க sir" in context
    assert "default lines" not in context and "professional" in context
    assistant.set_person({})
    context = assistant.build_context(profile, [])
    assert "relaxed Indian English" in context and "default lines" in context
    assert "How to talk to them" not in context
    assistant.person.clear()


def test_custom_mix_and_note_language():
    import assistant
    import notes
    assert "Tamil, Hindi and English" in assistant.speak_as("Tamil, Hindi and English")
    assert notes.line_language("Manglish") == "Malayalam mixed with English (Manglish)"
    assert notes.line_language("") == "English"


def test_example_transcription_needs_the_app():
    assert client.post("/clone/transcribe", files={"file": ("a.wav", b"x")}).status_code == 401


# ----- natural speech -----
def test_line_is_cleaned_for_the_voice():
    import assistant
    assert assistant.speakable("ம்ம்... சொல்லு, TV-ல என்ன...") == "ம்ம், சொல்லு, TVல என்ன."
    assert assistant.speakable("Really? ... okay") == "Really? okay"
    assert assistant.speakable("e-mail me") == "e-mail me"


def test_reference_loses_long_pauses():
    import array, io, wave
    import voice_clone
    tone, gap = [3000, -3000] * 4000, [0] * 16000  # half a second of sound, one of quiet, at 16 kHz
    raw = io.BytesIO()
    with wave.open(raw, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(16000)
        w.writeframes(array.array("h", gap + tone + gap + tone + gap).tobytes())
    with wave.open(io.BytesIO(voice_clone.tighten(raw.getvalue()))) as w:
        assert 1.4 < w.getnframes() / 16000 < 1.8
    assert voice_clone.tighten(b"not audio") == b"not audio"


def test_fillers_echo_and_casual_prompt():
    import assistant
    assert assistant.only_filler("ஆமா. okay!") and not assistant.only_filler("ஆமா, நாளைக்கு வரேன்")
    assert assistant.is_echo("சும்மா தான் இருக்கேன், நீ என்ன பண்ற", "சும்மா தான் இருக்கேன். நீ என்ன பண்ற?")
    assert not assistant.is_echo("நாளைக்கு என்ன plan?", "சும்மா தான் இருக்கேன். நீ என்ன பண்ற?")
    assert not assistant.casual.guide("English")


def test_room_sound_between_words_is_silenced():
    import array, io, wave
    import voice_clone
    tone, hum = [3000, -3000] * 4000, [100, -100] * 4000
    raw = io.BytesIO()
    with wave.open(raw, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(16000)
        w.writeframes(array.array("h", tone + hum + tone).tobytes())
    with wave.open(io.BytesIO(voice_clone.hush(raw.getvalue()))) as w:
        out = array.array("h", w.readframes(w.getnframes()))
    assert out[100] == 3000 and out[12000] == 0 and len(out) == 24000


def test_reply_does_not_open_with_a_hesitation():
    import assistant
    assert assistant.clean_line("ம்ம், சாப்டேன் டா.") == "சாப்டேன் டா."
    assert assistant.clean_line("Haha, ஆ சும்மா தான்.") == "சும்மா தான்."
    for kept in ("ஆமா டா, சாப்டேன்.", "Umbrella எடுத்துக்கோ.", "அய்யோ, என்னாச்சு?", "Hmm"):
        assert assistant.clean_line(kept) == kept


def test_call_goes_to_the_model_as_turns_and_questions_do_not_pile_up():
    import assistant
    turns = assistant.as_chat(["Them: hi", "Them: there", "You: hello. how are you?"])
    assert [t["role"] for t in turns] == ["user", "assistant", "user"]
    assert turns[0]["content"] == "hi\nthere"
    assert assistant.asked(["You: saptiya?", "Them: yes"]) and not assistant.asked(["Them: saptiya?"])
    assert assistant.drop_question("Nothing much, just home. You?") == "Nothing much, just home."
    assert assistant.drop_question("Really? What happened?") == "Really? What happened?"


def test_pet_words_are_rare():
    from assistant import ease_pet_words as ease
    assert ease("சும்மா தான்டா, வீட்ல இருக்கேன் டா.", []) == "சும்மா தான்டா, வீட்ல இருக்கேன்."
    assert ease("என்னடா ஆச்சு?", ["You: சாப்டேன் டா.", "Them: ok"]) == "என்ன ஆச்சு?"
    assert ease("டா, சொல்லு டா", ["You: வா டா"]) == "சொல்லு"
    for whole in ("டேட்டா இல்ல.", "ஆமாண்டா.", "எப்படி இருக்க?", "பாட்டி வந்தாங்க."):
        assert ease(whole, ["You: வா டா"]) == whole


def test_a_line_is_spoken_at_the_chosen_pace(monkeypatch):
    import asyncio, base64
    import assistant
    asked, sent = {}, []

    async def stream(**kw):
        asked.update(kw)
        yield b"\x00\x60" * 640

    async def send(m):
        sent.append(m)

    async def run():
        a = assistant.Assistant(send, send, "sid")
        monkeypatch.setattr(a.client.voice_cloning, "convert_stream", stream, raising=False)
        await a._speak("hello")
        return a.lines
    monkeypatch.setattr(assistant.voice_clone, "saved", lambda *_: {"voice_id": "v"})
    assert asyncio.run(run()) == ["You: hello"]
    assert asked["pace"] == assistant.PACE and asked["output_audio_codec"] == "linear16"
    assert len(base64.b64decode(sent[0]["media"]["payload"])) == 320 and sent[-1]["event"] == "mark"


def loud(seconds):
    import audioop
    import math
    import struct
    n = int(seconds * 8000)
    return audioop.lin2ulaw(struct.pack(f"<{n}h", *(int(6000 * math.sin(i * .4)) for i in range(n))), 2)


def test_she_waits_while_they_make_a_sound_and_stops_when_talked_over(monkeypatch):
    import asyncio

    async def run():
        helper, sent = talker(monkeypatch, ["feeling: calm\n", "one two three four five six."], [])
        helper.heard({"final": True, "text": "I went there"})
        for _ in range(8):  # the captions are done but the voice goes on
            helper.hearing(loud(0.1))
            await asyncio.sleep(0.1)
        assert not sent
        helper.hearing(b"\xff" * 5600)
        await asyncio.sleep(0.2)
        assert helper.speaking
        helper.hearing(loud(0.5))  # an "mm" doesn't stop her
        helper.hearing(b"\xff" * 2400)
        await asyncio.sleep(0.05)
        assert helper.speaking
        helper.hearing(loud(0.8))
        await asyncio.sleep(0.05)
        assert not helper.speaking and sent[-1]["event"] == "clear"
        await helper.close()

    asyncio.run(run())


def test_a_bare_mm_leaves_them_the_floor(monkeypatch):
    import asyncio
    import assistant
    assert assistant.only_filler("ആ.") and assistant.only_filler("മ്മ്.") and not assistant.only_filler("ആ?")

    async def run():
        monkeypatch.setattr(assistant, "PICK_UP", 0.8)
        helper, sent = talker(monkeypatch, ["feeling: calm\n", "one two."], [])
        helper.answered = helper.turns = 1
        helper.lines = ["You: okay then."]
        helper.heard({"final": True, "text": "ആ."})
        await asyncio.sleep(0.6)
        assert not sent
        await asyncio.sleep(0.5)
        assert sent
        helper.speaking, helper.lines = False, ["You: കഴിച്ചോ?"]
        sent.clear()
        helper.heard({"final": True, "text": "ആ."})  # here it is the answer
        await asyncio.sleep(0.6)
        assert sent
        await helper.close()

    asyncio.run(run())


def test_amma_is_not_said_in_every_line(monkeypatch):
    import assistant
    monkeypatch.setattr(assistant, "person", {"relationship": "Mother", "name": "Moms"})
    before = ["You: അമ്മേ, കേൾക്കുന്നുണ്ടോ?"]
    ease = assistant.ease_names
    assert ease("അമ്മേ, ചായ കുടിച്ചോ, അമ്മേ?", []) == "അമ്മേ, ചായ കുടിച്ചോ?"
    assert ease("ഞാൻ നന്നായിരിക്കുന്നു, അമ്മേ.", before) == "ഞാൻ നന്നായിരിക്കുന്നു."
    assert ease("ശരി അമ്മേ. എങ്കിൽ ഒന്നു വിശ്രമിക്കൂ.", before) == "ശരി. എങ്കിൽ ഒന്നു വിശ്രമിക്കൂ."
    assert ease("അമ്മയ്ക്ക് സുഖമാണോ?", before) == "അമ്മയ്ക്ക് സുഖമാണോ?" and ease("അമ്മേ?", before) == "അമ്മേ?"
    monkeypatch.setattr(assistant, "person", {"relationship": "Grandparent", "name": "Ammuma"})
    assert ease("അമ്മുമ്മ കഴിച്ചോ?", ["You: അതെ അമ്മുമ്മ."]) == "കഴിച്ചോ?" and ease("Amma എവിടെ?", before) == "Amma എവിടെ?"


def test_someone_who_cannot_hear_gets_her_louder_and_slower():
    import assistant
    assert all(assistant.missed_it(t) for t in ("ஆ?", "Hello", "ഏ?", "Hello hello?", "கேக்கல", "सुनाई नहीं दे रहा", "I can't hear you"))
    assert not any(assistant.missed_it(t) for t in ("ஆ", "சாப்பிட்டியா?", "ആ, അതെ.", "என்ன பண்ற?", "Okay", "Hello, how was work today"))


def test_elders_get_the_respectful_you(monkeypatch):
    import assistant
    for who, wanted in (("Grandparent", True), ("Father", True), ("Friend", False), ("Sibling", False)):
        monkeypatch.setattr(assistant, "person", {"relationship": who, "name": "A"})
        assert (assistant.ELDER in assistant.build_context({}, [])) == wanted


def test_what_the_owner_calls_them_is_the_only_name_used(monkeypatch):
    import assistant
    assistant.set_person({"name": "Appa", "relationship": "Grandparent", "calls": "thatha", "mix": "Tanglish"})
    try:
        about = assistant.build_context({}, [])
        assert "I call them thatha" in about and assistant.ELDER in about
        assert assistant.ease_names("சரி, அப்பா. நல்லா இருக்கு.", []) == "சரி. நல்லா இருக்கு."
        assert assistant.ease_names("நல்லா இருக்கு, அப்பா.", []) == "நல்லா இருக்கு."
        assert assistant.ease_names("சொல்லுங்க தாத்தா.", []) == "சொல்லுங்க தாத்தா."
        assert assistant.ease_names("அப்பா எங்க இருக்காங்க?", []) == "அப்பா எங்க இருக்காங்க?"
    finally:
        assistant.person.clear()


def test_a_line_they_only_made_a_sound_over_is_finished(monkeypatch):
    import asyncio
    spoken = []
    helper, sent = talker(monkeypatch, ["feeling: calm\n", "நாளைக்கு காலைல தான் ஊருக்கு போறேன்."], spoken)

    async def run():
        helper.lines = ["Them: எப்போ போற?"]
        helper.turns, helper.answered, helper.speaking = 1, 1, True
        helper.saying, helper._sent, helper._playing_from = "நாளைக்கு காலைல தான் போறேன்.", 80000, __import__("time").monotonic()
        helper.lines.append(f"You: {helper.saying}")
        helper._cut()
        helper.heard({"text": "ஆ", "final": True})
        await asyncio.sleep(0.2)
        first = list(spoken)
        helper._again, helper.speaking, helper._playing_from = True, True, __import__("time").monotonic()
        helper._cut()
        return first, helper.unfinished
    first, left = asyncio.run(run())
    assert first == ["நாளைக்கு காலைல தான் போறேன்."] and left == ""  # said again once, not for ever


def test_a_sound_after_a_question_does_not_cancel_the_answer(monkeypatch):
    import asyncio
    spoken = []
    helper, _ = talker(monkeypatch, ["feeling: calm\n", "இன்னும் முடியல."], spoken)

    async def run():
        helper.answered, helper.turns = 1, 1
        helper.heard({"text": "காலேஜ் முடிஞ்சிருச்சா?", "final": True})
        task = helper._suggest_task
        helper.heard({"text": "ஆ", "final": False})
        helper.heard({"text": "ஆ.", "final": True})
        same = helper._suggest_task is task and not task.cancelled()
        await asyncio.sleep(0.6)
        return same
    assert asyncio.run(run()) and spoken == ["இன்னும் முடியல."]


def test_hellos_before_a_real_question_are_left_out():
    import assistant
    lines = ["You: சரி", "Them: ஆ?", "Them: Hello", "Them: என்னைக்கு ஊருக்கு போற?"]
    assert assistant.as_chat(lines)[-1]["content"] == "என்னைக்கு ஊருக்கு போற?"
    assert "ஆ?" in assistant.as_chat(lines[:2])[-1]["content"]
