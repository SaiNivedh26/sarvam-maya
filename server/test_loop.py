"""The feedback loop, the call record and the voices for each mix. No network."""
import asyncio
import base64
import io
import json
import time
import os
import wave

os.environ["PUBLIC_URL"] = "https://example.test"

import numpy as np
import parselmouth
import pytest

import assistant
import casual
import cloud
import delivery
import loop
import record
import rhythm
import style
import voice_clone


@pytest.fixture(autouse=True)
def nothing_saved(monkeypatch, tmp_path):
    monkeypatch.setattr(casual, "STORE", tmp_path / "lessons.json")
    monkeypatch.setattr(voice_clone, "STORE", tmp_path / "voice.json")
    monkeypatch.setattr(voice_clone, "BOOK", tmp_path / "voices.json")
    monkeypatch.setattr(style, "STORE", tmp_path / "styles.json")
    monkeypatch.setattr(rhythm, "STORE", tmp_path / "rhythm.json")
    monkeypatch.setattr(delivery, "SPEEDS", tmp_path / "speeds.json")
    monkeypatch.setattr(delivery, "speeds", {})
    monkeypatch.setattr(delivery, "SPOKEN", tmp_path / "spoken")
    monkeypatch.setattr(delivery, "INDEX", tmp_path / "spoken" / "index.json")


def lesson(**changes):
    return {"id": "1", "mix": "Tanglish", "kind": "swap", "before": "விரைவாக", "after": "சீக்கிரம்", "source": "grader",
            "status": "live", "seen": 1, "changed": 1, **changes}


def show(mix="Tanglish", answers=6, **forms):
    """The owner has finished setup in a mix, with these short forms: {book: mine}."""
    style.STORE.write_text(json.dumps({mix: {"answers": answers, "english": 0.3, "words": 6, "forms": forms}}), encoding="utf-8")


def learn(*lessons):
    casual.STORE.write_text(json.dumps(lessons), encoding="utf-8")


# ----- casual words -----
def test_only_the_owners_own_forms_are_used_and_longer_words_stay_whole():
    line = "நான் வருகிறேன், நன்றாக இல்லை."
    assert casual.loosen(line, "Tanglish") == line  # nobody has shown her how they talk
    show(**{"வருகிறேன்": "வரேன்", "இல்லை": "இல்ல"})
    assert casual.loosen(line, "Tanglish") == "நான் வரேன், நன்றாக இல்ல."
    assert casual.loosen("இல்லையா?", "Tanglish") == "இல்லையா?"
    assert casual.loosen(line, "Hinglish") == line


def test_she_is_plain_until_shown_and_then_only_like_the_owner():
    assert "simple, neutral" in casual.guide("Tanglish") and "No slang" in casual.guide("Tanglish")
    show(answers=3)
    assert "simple, neutral" in casual.guide("Tanglish")
    show(**{"வருகிறேன்": "வரேன்"})
    assert "வரேன் (never வருகிறேன்)" in casual.guide("Tanglish") and "About 30%" in casual.guide("Tanglish")
    assert "simple, neutral" in casual.guide("Hinglish")


def test_what_setup_teaches_is_checked_against_what_was_said(monkeypatch):
    asked = []

    async def ask(*_, **__):
        asked.append(1)
        return json.dumps({"forms": [{"book": "சாப்பிட்டேன்", "mine": "சாப்டேன்"}, {"book": "மிகவும்", "mine": "ரொம்ப"}, "junk"]})
    monkeypatch.setattr(loop, "ask", ask)
    examples = "\n".join(f"Moment {n}: ஆமா, நான் சாப்டேன் bro" for n in range(6))
    made = asyncio.run(style.learn("Tanglish", examples))
    assert made["forms"] == {"சாப்பிட்டேன்": "சாப்டேன்"}  # ரொம்ப was never said
    assert made["english"] == 0.25 and made["answers"] == 6
    asyncio.run(style.learn("Tanglish", examples))
    assert len(asked) == 1  # nothing new to read
    asyncio.run(style.learn("Tanglish", ""))
    assert style.of("Tanglish") == {}


def test_she_meets_the_listener_halfway():
    assert style.listener(["Hello"]) == ""
    assert "hardly any English" in style.listener(["நீ என்ன பண்ற?", "சாப்டியா இல்லையா?"])
    assert "mostly English" in style.listener(["What are you doing now?", "Did you eat yet?"])
    assert style.pace_for([5, 5]) == 1.0 and 0.9 <= style.pace_for([3, 3, 3]) < 1 == style.pace_for([9, 9, 9])


@pytest.mark.parametrize("live,final,kept", [
    ("என்ன சாப்பிட்டா", "என்ன software?", "என்ன சாப்பிட்டா?"),
    ("வாழ்க்கை அப்படியே போயிட்டு இருக்கு", "Gold கை free போயிட்டு இருக்கு.", "வாழ்க்கை அப்படியே போயிட்டு இருக்கு."),
    ("சாப்பிட்டாச்சா", "soft-ஆ?", "சாப்பிட்டாச்சா?"),
    ("ஆர்டிபிஷியலான வாய்ஸ்", "artificial-ஆன voice.", "artificial-ஆன voice."),
    ("கம்பெனி எப்படி இருக்க", "Company எப்படி இருக்கு?", "Company எப்படி இருக்கு?"),
    ("என்ன சாஃப்ட்வேர் யூஸ் பண்ற", "என்ன software use பண்ற?", "என்ன software use பண்ற?"),
    ("वीकेंड पे ऑफिस है", "Weekend पे office है।", "Weekend पे office है।"),
    ("ഇന്ന് മീറ്റിംഗ് ഉണ്ട്", "ഇന്ന് meeting ഉണ്ട്.", "ഇന്ന് meeting ഉണ്ട്."),
    ("என்ன", "என்ன software வேணும் இப்போ?", "என்ன software வேணும் இப்போ?"),
])
def test_english_that_was_never_said_is_not_believed(live, final, kept):
    import sarvam_stt
    assert sarvam_stt.settle(live, final) == kept


def test_only_live_lessons_of_the_same_language_are_used():
    learn(lesson(), lesson(kind="example", before="Hi", after="சொல்லு"), lesson(kind="example", before="Yo", after="off", status="off"))
    assert casual.loosen("விரைவாக வா", "Tamil") == "சீக்கிரம் வா"
    guide = casual.guide("Tanglish")
    assert "Them: Hi -> சொல்லு" in guide and "Them: Yo" not in guide
    assert "சொல்லு" not in casual.guide("Hinglish")


def test_lines_spelled_in_english_letters_and_stray_scripts_are_caught():
    assert casual.spelled_out("Arre, kyun nahi kar raha?", "Hinglish")
    assert not casual.spelled_out("Super, what happened then?", "Hinglish")
    assert casual.loosen("কী বলছিল আমার درباره?", "Benglish") == "কী বলছিল আমার?"


def test_a_mood_label_is_never_spoken():
    assert assistant.clean_line("calm: கேக்குது, சொல்லு.") == "கேக்குது, சொல்லு."


# ----- the loop -----
def test_bad_grades_are_dropped():
    line = "நான் office வருகிறேன்"
    reply = json.dumps({"score": 2, "better": "office வரேன்", "words": [
        {"from": "வருகிறேன்", "to": "வரேன்"}, {"from": "a b", "to": "c"}, {"from": "office", "to": "ஆபீஸ்"},
        {"from": "செய்கிறேன்", "to": "பண்றேன்"}]}, ensure_ascii=False)  # the last isn't in the line
    assert loop.read_grade(reply, line) == {"score": 2, "better": "office வரேன்", "words": [("வருகிறேன்", "வரேன்")]}
    for bad in ("sorry", '{"score": 11}', "[1]", '{"better": "x"}'):
        assert loop.read_grade(bad, line) is None
    assert loop.read_grade('{"score": 5, "better": "x"}', line)["better"] == ""


def test_a_grader_that_only_likes_the_first_reply_does_not_count(monkeypatch):
    async def first(*_):
        return "1"

    async def knows(_, content, *__):
        return "1" if "Reply 1: new" in content else "2"
    monkeypatch.setattr(loop, "ask", first)
    assert asyncio.run(loop.duel("Tanglish", "Hi", "old", "new")) == 0
    monkeypatch.setattr(loop, "ask", knows)
    assert asyncio.run(loop.duel("Tanglish", "Hi", "old", "new")) == 1
    assert asyncio.run(loop.duel("Tanglish", "Hi", "new", "old")) == -1


@pytest.mark.parametrize("result,status", [((9, 2), "suggested"), ((5, 3), "rejected"), ((0, 0), "rejected")])
def test_only_clear_winners_go_live(monkeypatch, result, status):
    sent = []

    async def store(method, path, data=None, **_):
        sent.append((path, data["status"]))

    async def trial(*_):
        return result
    monkeypatch.setattr(cloud, "ask", store)
    monkeypatch.setattr(loop, "trial", trial)
    waiting = [lesson(id=str(n), kind="example", status="waiting") for n in range(3)]
    asyncio.run(loop.test_lessons(waiting))
    assert [s for _, s in sent] == [status] * 3
    sent.clear()
    asyncio.run(loop.test_lessons(waiting[:1] + [lesson(status="waiting", seen=1), lesson(status="off", seen=9)]))
    assert sent == []  # seen too little, or switched off by the owner


# ----- the record of a call -----
def test_recording_keeps_both_sides_in_time():
    rec = record.Recording({"call": ""}, "Tanglish")
    rec.heard(b"\xff" * 8000)
    rec.sent({"event": "media", "media": {"payload": base64.b64encode(b"\x00" * 8000).decode()}})
    rec.heard(b"\xff" * 4000)
    rec.sent({"event": "clear"})  # stopped half way through her line
    rec.line({"speaker": "You (AI)", "text": "hi", "final": True}, True, "happy")
    rec.line({"speaker": "Call", "text": "he", "final": False}, True, "")
    rec.heard(b"\xff" * 8000)
    rec.line({"speaker": "Call", "text": "hello", "final": True}, True, "")
    assert [(l["who"], l["at"], l["feeling"]) for l in rec.lines] == [("Maya", 1000, "happy"), ("Them", 1500, "")]
    sound = rec.sound()
    assert sound[:4] == b"RIFF" and len(sound) == 58 + 20000
    assert sound[58] == 0xff and sound[58 + 9000] == 0x00 and sound[58 + 13000] == 0xff
    with pytest.raises(wave.Error):  # mu-law, which Python's own reader doesn't take
        wave.open(io.BytesIO(sound))


def test_receipt_reads_actions_and_survives_a_bad_reply(monkeypatch):
    reply = {"memory": {"summary": "He has an interview.", "feeling": "excited"}, "cards": [],
             "actions": [{"who": "me", "what": "Send the resume"}, {"who": "dog", "what": "x"}, "junk"]}

    async def ask(*_):
        return json.dumps(reply)
    told = []

    async def publish(event):
        told.append(event)

    async def off(*_, **__):
        return None
    monkeypatch.setattr(loop, "ask", ask)
    monkeypatch.setattr(cloud, "ask", off)
    rec = record.Recording({}, "")
    rec.line({"speaker": "Call", "text": "send your resume", "final": True}, True, "")
    asyncio.run(record.finish(rec, publish))
    assert told[0]["actions"] == [{"who": "me", "what": "Send the resume"}] and told[0]["feeling"] == "excited"
    reply["memory"] = "bad"
    asyncio.run(record.finish(rec, publish))
    assert told[1]["type"] == "receipt" and "summary" not in told[1]  # still prints, without a summary


# ----- voices -----
def test_the_take_follows_the_mix_and_the_mood():
    assert voice_clone.saved("Tanglish") is None
    voice_clone.STORE.write_text(json.dumps({"voice_id": "main", "language": "ta-IN"}))
    voice_clone.keep({"takes": {}, "use": {"Manglish": {"everyday": "m", "soft": "s"}}})
    assert voice_clone.saved("Tanglish", "sad")["voice_id"] == "main"
    assert voice_clone.saved("Manglish", "happy")["voice_id"] == "m"
    assert voice_clone.saved("Manglish", "sad")["voice_id"] == "s"


def test_a_suggestion_that_repeats_them_is_dropped():
    assert loop.echoes("ஹலோ, என்ன பண்ற?", "Hello, என்ன பண்ற?")
    assert not loop.echoes("சும்மா தான் இருக்கேன், நீ என்ன பண்ற?", "Hello, என்ன பண்ற?")
    assert not loop.echoes("", "Hello, என்ன பண்ற?")


# ----- how the owner says it -----
def hum(seconds: float, swing: float, rate: int = 16000) -> bytes:
    """A voice-like buzz whose melody goes [swing] semitones up and down."""
    import numpy as np
    t = np.arange(int(seconds * rate)) / rate
    phase = 2 * np.pi * np.cumsum(130 * 2 ** (swing / 24 * np.sin(2 * np.pi * 1.5 * t))) / rate
    made = sum(np.sin(phase * n) / n for n in range(1, 12)) * 0.15
    out = io.BytesIO()
    with wave.open(out, "wb") as w:
        w.setparams((1, 2, rate, 0, "NONE", ""))
        w.writeframes((made * 32767).astype("<i2").tobytes())
    return out.getvalue()


def test_a_flat_voice_is_made_to_move():
    flat = delivery.sound(hum(3, 4))
    wide = delivery.widen(flat, 2.0)
    assert delivery.moves(wide) > 1.6 * delivery.moves(flat)
    assert abs(wide.duration - flat.duration) < 0.05  # the same speed


def test_spoken_answers_become_a_voice_once_there_is_enough():
    assert delivery.keep(b"not sound", "Tanglish", "everyday", "x") is None
    assert delivery.keep(hum(4, 6), "Tanglish", "everyday", "They ask if you have eaten")
    delivery.keep(hum(4, 5), "Tanglish", "lively", "They got great news")
    assert delivery.join("Tanglish", "everyday") is None
    delivery.keep(hum(4, 6), "Tanglish", "everyday", "They ask if you have eaten")  # said again: replaces the first
    assert delivery.seconds("Tanglish", "everyday") < 5
    delivery.keep(hum(4, 6), "Tanglish", "everyday", "You have to hang up")
    assert 7 < delivery.sound(delivery.join("Tanglish", "everyday")).duration < 10
    delivery.forget()
    assert delivery.index() == [] and not list(delivery.SPOKEN.glob("*.wav"))


def test_the_tuned_version_of_the_mood_is_spoken():
    voice_clone.STORE.write_text(json.dumps({"voice_id": "main", "language": "ta-IN"}))
    assert voice_clone.saved("Tanglish", "happy")["voice_id"] == "main"  # not tuned yet
    voice_clone.keep({"use": {}, "takes": {}, "tuned": {"main": {"everyday": {"voice_id": "e"}, "lively": {"voice_id": "l"}}}})
    assert [voice_clone.saved("Tanglish", f)["voice_id"] for f in ("calm", "excited", "sad")] == ["e", "l", "main"]


def test_dead_air_inside_a_line_is_taken_out():
    word, quiet = b"\x10" * 1600, b"\xff" * 8000
    tight = delivery.Tight()
    made = b"".join(tight.feed((quiet + word + quiet + word + quiet)[i:i + 700]) for i in range(0, 27200, 700)) + tight.end()
    assert len(made) == 3200 + 2 * delivery.Tight.KEEP * 160


def test_pauses_stay_only_where_the_line_has_marks():
    word, quiet = b"\x10" * 1600, b"\xff" * 8000

    def seconds_of_pause(text):
        tight = delivery.Tight(text)
        return len(tight.feed(word + quiet + word + quiet + word) + tight.end()) - 4800
    keep, pause = delivery.Tight.KEEP * 160, 440 * 8
    assert seconds_of_pause("one two three.") == 2 * keep
    assert seconds_of_pause("one, two three.") == pause + keep
    assert seconds_of_pause("one, two. three?") == 2 * pause


def test_a_way_of_pausing_takes_over_only_on_a_clear_win():
    mine = {**rhythm.of("Hinglish"), "pause": 300}
    tested = {"pause": 440, "pace": 1.25, "marks": "light"}
    votes = [("pause", 1), ("pause", 1), ("pause", 0), ("pace", 1), ("pace", 1), ("pace", -1), ("marks", 1)]
    now, changed = rhythm.decide(mine, tested, votes)
    assert (now["pause"], now["pace"], now["marks"]) == (440, 1.15, "full") and changed == ["Her pauses are longer"]
    assert ["pause", 300] in now["lost"] and ["pace", 1.25] in now["lost"]
    assert ["marks", "light"] not in now["lost"]  # one vote says nothing
    assert rhythm.rival({**mine, **now}, "pause") is None and rhythm.rival({**mine, **now}, "pace") == 1.05


def test_pauses_shown_in_one_mix_stay_in_it():
    rhythm.teach("Tenglish", "avunu, nenu vastha.")
    rhythm.teach("Tenglish", "avunu nenu, vastha.")
    assert rhythm.of("Tenglish")["shown"] == ["avunu nenu, vastha."]
    assert "avunu nenu, vastha." in rhythm.guide("Tenglish") and "avunu" not in rhythm.guide("Hinglish")
    rhythm.keep("Tenglish", marks="light")
    assert "So use few" in rhythm.guide("Tenglish") and "breathe" in rhythm.guide("Hinglish")
    rhythm.start_over("Tenglish")
    assert rhythm.of("Tenglish")["shown"] == []


def test_a_blind_test_counts_votes_for_the_right_side(monkeypatch):
    async def tell(*_):
        pass
    monkeypatch.setattr(delivery, "tell", tell)
    pairs = [{"what": "pause", "first": f} for f in ("new", "now", "new")]
    rhythm.sessions["x"] = {"mix": "Hinglish", "mine": {**rhythm.of("Hinglish"), "pause": 300}, "take": "t", "pairs": pairs, "lines": [], "tested": {"pause": 440}}
    made = asyncio.run(rhythm.result("x", "ab-"))
    assert made["changed"] == ["Her pauses are longer"] and rhythm.of("Hinglish")["pause"] == 440
    assert rhythm.of("Hinglish")["take"] == "t" and "x" not in rhythm.sessions


def test_a_settled_mix_can_be_tested_again(monkeypatch):
    class Fake:
        saved = {"voice_id": "v", "take": "t"}

        def __init__(self, mix):
            pass

    async def answer(mix, them):
        return f"Nothing much {them}, how are you?"

    async def pair(voice, mine, what, other, line):
        return {"what": what, "line": line, "now": b"n", "new": b"o"}
    monkeypatch.setattr(rhythm, "Voice", Fake)
    monkeypatch.setattr(assistant, "answer", answer)
    monkeypatch.setattr(rhythm, "pair", pair)
    rhythm.keep("English", take="t", lost=[["melody", 8], ["melody", 12], ["pitch", -1], ["pitch", 1], ["marks", "light"], ["pause", 300], ["pace", 1.25], ["pace", 1.05]])
    made = asyncio.run(rhythm.test("English", "one\ntwo\nthree"))
    assert len(made["pairs"]) == 9 and not any("," in p["text"] for p in made["pairs"])


def test_only_lines_in_the_mixs_own_script_are_compared():
    assert rhythm.fit("ఇంకా లేదు, నువ్వు తిన్నావా bro?", "Tenglish") and rhythm.fit("Nothing much, how are you?", "English")
    assert not rhythm.fit("Nenu kuda miss chestunnanu, chala rojulu.", "Tenglish")
    assert not rhythm.fit("Sorry, நான் call చేయలేదు ఇప్పుడు.", "Tenglish") and not rhythm.fit("ఇంకా లేదు నువ్వు తిన్నావా?", "Tenglish")


def test_asking_again_never_takes_back_a_call_that_was_answered(monkeypatch):
    import config
    import main
    import merged
    from fastapi.testclient import TestClient
    placed, cancelled, answered = [], [], []
    monkeypatch.setattr(merged, "place_call", lambda: placed.append(1) or f"CA{len(placed)}")
    monkeypatch.setattr(merged, "cancel_call", cancelled.append)
    monkeypatch.setattr(merged, "is_answered", lambda sid: sid in answered)
    monkeypatch.setattr(main, "pending_call", None)
    with TestClient(main.app).websocket_connect("/app", headers={"Authorization": f"Bearer {config.pairing_token()}"}) as ws:
        for n in range(3):
            if n == 2:
                answered.append("CA2")
            ws.send_json({"type": "join"})
        ws.send_json({"type": "speak"})
        for _ in range(100):
            if len(placed) == 2 and cancelled:
                break
            time.sleep(0.02)
        time.sleep(0.2)
    assert len(placed) == 2 and cancelled == ["CA1"]


def test_the_listening_test_needs_the_apps_key():
    import main
    from fastapi.testclient import TestClient
    client = TestClient(main.app)
    assert client.get("/rhythm?mix=Hinglish").status_code == 401 and client.delete("/rhythm?mix=Hinglish").status_code == 401
    assert all(client.post(f"/rhythm/{p}", data={"mix": "a", "text": "b", "id": "c", "votes": "a", "moments": "d", "melody": 8, "pitch": 0}).status_code == 401
               for p in ("test", "result", "say", "teach", "hear", "tone"))


def test_review_measures_the_wait_and_the_liveliness():
    import audioop
    import review
    rec = record.Recording({}, "Tanglish")
    voice = audioop.lin2ulaw(hum(2, 8, 8000)[44:], 2)
    rec.theirs = bytearray(voice + b"\xff" * 24000)
    rec.mine = bytearray(b"\xff" * (16000 + 9600) + voice)
    rec.lines = [{"n": 0, "who": "Them", "text": "a", "at": 100}, {"n": 1, "who": "Maya", "text": "b", "at": 3200}]
    found = review.measure(rec)
    assert abs(found["wait"] - 1.2) <= 0.1 and 6 < found["range"] < 10


def test_a_bookish_suggestion_is_not_learned(monkeypatch):
    async def ask(*_, **__):
        return json.dumps({"score": 2, "better": "ஆமா, நான் சாப்பிட்டேன்.", "words": [{"from": "சாப்டேன்", "to": "சாப்பிட்டேன்"}]}, ensure_ascii=False)
    show(**{"சாப்பிட்டேன்": "சாப்டேன்"})
    monkeypatch.setattr(loop, "ask", ask)
    made = asyncio.run(loop.grade([{"n": 0, "who": "Them", "text": "Food?"}, {"n": 1, "who": "Maya", "text": "நான் சாப்டேன்."}], "Tanglish", "Friend"))
    assert made[0]["better"] == "" and made[0]["words"] == []


def test_a_flat_line_gets_ups_and_downs_and_keeps_its_length():
    flat = np.frombuffer(hum(2, 4)[44:], dtype="<i2")
    s = parselmouth.Sound(flat / 32768, 16000)
    more, high = delivery.shape(s, 10), delivery.shape(s, delivery.moves(s), 2)
    assert delivery.moves(s) < 5 and 7 < delivery.moves(more) < 11 and abs(more.duration - s.duration) < 0.02
    middle = lambda x: float(np.median([f for f in x.to_pitch(0.01, 75, 500).selected_array["frequency"] if f > 0]))
    assert abs(12 * np.log2(middle(high) / middle(s)) - 2) < 0.3
    assert abs(len(delivery.phone(flat.tobytes(), 10)) - len(flat) // 2) < 10
    assert delivery.phone(b"\x00\x60" * 40, 10)  # too short for a tune, but still heard


def test_the_owner_sets_the_tone_for_one_mix(monkeypatch):
    from fastapi import HTTPException
    told = []

    async def tell(kind, text, call_id=""):
        told.append(text)
    monkeypatch.setattr(delivery, "tell", tell)
    rhythm.keep("Tenglish", lost=[["melody", 12], ["pace", 1.25]])
    asyncio.run(rhythm.tone("Tenglish", 12, -1, None, None))
    assert (rhythm.of("Tenglish")["melody"], rhythm.of("Tenglish")["pitch"]) == (12, -1) and rhythm.of("Hinglish")["melody"] == 10
    assert rhythm.of("Tenglish")["lost"] == [["pace", 1.25]] and len(told) == 2
    with pytest.raises(HTTPException):
        asyncio.run(rhythm.tone("Tenglish", 40, 0, None, None))


def test_quiet_lines_are_raised_without_cracking():
    import audioop
    quiet = audioop.lin2ulaw((np.frombuffer(hum(2, 8, 8000)[44:], dtype="<i2") * 0.2).astype("<i2").tobytes(), 2)

    def level(ulaw):
        x = np.frombuffer(audioop.ulaw2lin(ulaw, 2), dtype="<i2") / 32768
        return 20 * np.log10(np.sqrt(np.mean(delivery.talking(x, 8000) ** 2))), abs(x).max()
    for asked in (-18, -15):
        made = delivery.louder(quiet, asked)
        assert len(made) == len(quiet) and abs(level(made)[0] - asked) < 1.5 and level(made)[1] <= 0.98
    assert delivery.louder(b"\xff" * 1600, -12) == b"\xff" * 1600  # silence stays silent


def test_a_rushed_line_is_brought_back_to_the_usual_speed():
    x = np.frombuffer(hum(2, 6)[44:], dtype="<i2") / 32768
    line = "சாப்பிட்டியா நீ இப்போ"
    assert delivery.syllables("சாப்பிட்டியா") == 4 and delivery.syllables("weekend plan") == 3
    for _ in range(5):
        assert delivery.even(x, line, 1.0, "v") == 1.0
    assert delivery.even(x[:20000], line, 1.0, "v") > 1.2 and delivery.even(x, line, 0.85, "v") > 1.1
    assert delivery.even(x[:20000], line, 1.0, "another voice") == 1.0
    s = parselmouth.Sound(x, 16000)
    assert abs(delivery.shape(s, 6, 0, 1.2).duration / s.duration - 1.2) < 0.03


def test_speed_and_volume_are_set_by_the_owner(monkeypatch):
    async def tell(*_):
        pass
    monkeypatch.setattr(delivery, "tell", tell)
    made = asyncio.run(rhythm.tone("Tanglish", None, None, 0.95, -12))
    mine = rhythm.of("Tanglish")
    assert (mine["pace"], mine["volume"], mine["melody"]) == (0.95, -12, 10) and len(made["changed"]) == 2
