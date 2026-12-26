# Call memory: remember people, keep calls going

Status: approved. Part 1 is being built first.

Items marked **(my call)** were decided by Claude, not by the owner. Change any of them.

## Why

Calls with family run dry. Nobody stops caring; they run out of things to say, so calls get shorter and rarer. The hackathon track is **Call Family More**.

Today Maya can reply for you in your cloned voice, but she knows little: one shared profile and the last 12 lines of the current call. She does not know who is on the phone or what you discussed last time.

**The change:** Maya remembers what mattered to each person and gives *you* something to say next.

## Goals

- After a call, turn a short voice note into a few things to ask or tell that person next time.
- Show those cards on the next call with the same person.
- Later, let Maya listen to a call, notice silence, and light up the right card.
- Have something that can be shown to judges after Part 1 alone.

## Not goals

- Detecting whether someone understood you (the "haan haan" idea). It can follow later.
- Contacts sync, a dial keypad, reminders, accounts, or a cloud database.
- Better auto replies. Auto mode stays as it is and is not the headline.

## This has failed if

- Maya talks to family *instead of* you.
- A card states something nobody said.
- Someone is transcribed on a merged call without being told and agreeing.

## Approaches

| | How Maya learns | Trade-off |
|---|---|---|
| A. Listen live | Joins the call and writes notes from it | Most impressive, but relies on Twilio and a successful call merge |
| B. Voice note after | You speak for a few seconds after hanging up | Works on every call; cannot notice silence |
| **C. Both, B first (picked by the owner)** | Same notes, filled either way | More work, but B stands alone if time runs out |

---

## Part 1: voice notes after calls

### What you see

**1. When a call ends**

```
 How was the call?
 +91 98xxx xxxxx  ·  12 min

 What did you two talk about?

          ( Record )
   Type instead          Skip
```

The first time with a number, the screen also asks for a name ("Amma"), who they are to you ("my mother") and the language you speak together (English, Hindi, Tamil, Malayalam or other).

**2. Check before saving**

```
 For next time with Amma

 Ask    How is your knee now?            x
 Ask    How did Ravi's exam go?          x
 Tell   I start the new job on Monday    x

            [ Save ]
```

Tap a line to edit it; x removes it. Nothing is stored until you tap **Save**.

**3. On the next call**, below the number on the On call screen:

```
 Amma  ·  last call Sunday

 Ask    How is your knee now?
 Ask    How did Ravi's exam go?
 Tell   I start the new job on Monday
```

You say these yourself. Tapping a card ticks it off.

**4. People**, a new entry on Home: everyone you have notes for. Opening a person shows their cards, a **Call** button, and **Delete** for one card or everything.

### Rules

- The screen appears only after a call that was actually answered. It does not appear for missed or declined calls, Maya's own number, or hidden numbers.
- A person is matched by the last 10 digits of the number, as `Calls.isMaya` already does.
- Cards appear only **after you answer**, never while ringing. The app shows over the lock screen, so a ringing phone on a table would expose private notes. **(my call)**
- The after-call screen does not show over the lock screen. If the phone is locked, it waits until you unlock. **(my call)**
- On a call with Maya added, the person is the other caller, never Maya. `CallService` must note who that is while the calls are still open.
- At most 5 open cards per person. **(my call)**
- An unticked card is carried over. It is dropped or reworded if your new note shows it was covered.
- A ticked card is removed when the call ends.
- Recording is up to 25 seconds, with an early **Done** button. Sarvam's direct transcription is for clips under 30 seconds. **(my call)**
- The **Call** button is included because the app is the default phone app yet currently has no way to start a call. **(my call)**

### How it works

```
Phone                                      Server
record note ──── POST /notes ───────────>  Saaras: speech to text
  audio or text, open cards,               gemma4: words to cards
  name, relationship, language, today
review and save <──── cards ─────────────  keeps nothing
stored on the phone
```

- **Phone storage:** one JSON file in the app's private storage. The phone is the only place notes are saved. To write cards, the words of a note go to the server and Sarvam; the server saves nothing. The phone number is never sent to the server or Sarvam.
- **Card:** `id`, `kind` (`ask` or `tell`), `line` (what to say, at most 14 words), `about` (the fact behind it), `created` (date).
- **Request:** multipart; needs the pairing token like `/clone`. Either `file` or `text`, not both.
- **Response:** `{"heard": "...", "cards": [...]}`. `heard` lets you see what was understood. `cards` is the full new list, which replaces the open cards once you save. A carried-over card keeps its `id`.
- **Transcription:** `saaras:v4`, mode `codemix`, language `unknown` unless a language is set for the person.
- **Writing cards:** `gemma4`, already used for replies, with a JSON reply that the server validates. Anything malformed is rejected, not repaired by guesswork.
- **Prompt rules:** use only facts in the note or the open cards; keep names, dates and numbers exactly; turn relative days ("tomorrow") into dates using today's date; phrase lines for the *next* call; return no cards rather than invent one.
- **Not logged:** audio, words, names or numbers. Timing only, as the current code does.

### Code it touches

| File | Change |
|---|---|
| `server/notes.py` (new) | `/notes` route, prompt, validation |
| `server/main.py` | include the router |
| `People.kt` (new) | load, save, match and delete people and cards |
| `Recorder.kt` (new) | `capture()` moved out of `VoiceActivity`, with a length and early stop |
| `NoteActivity.kt` (new) | after-call and review screens |
| `PeopleActivity.kt` (new) | list, person page, Call, Delete |
| `CallService.kt` | remember that a call was answered and with whom; open the note screen when the last call ends |
| `MainActivity.kt` | cards on the call screen; People on Home |

New screens use the existing illustrated style and helpers in `Style.kt`.

### When something fails

| Problem | What happens |
|---|---|
| Server not reachable | "Can't reach Maya." The recording stays in memory so you can retry, or type cards by hand |
| Nothing heard | "I couldn't hear that." Record again or type |
| No useful facts | "Nothing to remember this time." Old cards stay |
| Microphone refused | Go to typing |
| Another call arrives | The note screen gives way; the recording is discarded |

---

## Added while building: Maya remembers past calls and feelings

Asked for by the owner on 26 December 2026.

- Each note also makes a **memory**: a short summary with real dates, and how the person seemed (happy, excited, calm, loving, lonely, tired, worried, sad, upset, or not sure). The owner checks and edits it with the cards. The phone keeps the last 20 per person.
- **Adding Maya** sends her that person's name, relationship, open cards and last 6 memories, never the number. The server holds them in memory and clears them when the call ends. This is "Knowing who is on the call" from Part 2, brought forward.
- **Replies:** she brings back a memory only when it fits, says so when she does not remember, and never agrees to plans.
- **Feelings:** she judges how the person seems from their words, not from the sound of their voice. Her words change, and so does her speed: slower for sad, quicker for excited. Sarvam's cloned voice has no emotion setting.
- **Person page:** past calls with a coloured dot for each feeling, newest first.
- Memories still come only from the owner's own note. Making them from the live call stays in Part 2, after the other person has been asked.

---

## Part 2: Maya listens live

Starts only when Part 1 works on a real phone.

### Telling the other person

Today `merged.py` says "Maya does not announce herself", and transcription begins as soon as the calls merge. That changes:

1. After the merge, Maya says in that person's language: "Hello, I'm Maya, an AI helper. May I listen to this call to help remember it?"
2. Your screen shows **They said yes** and **Remove Maya**.
3. Nothing is sent to Sarvam until you tap **They said yes**. **Remove Maya** hangs up her side and your call continues.

The announcement is a fixed text in English, Hindi, Tamil and Malayalam. A native speaker must check each one before use. For "other", Maya uses English.

### Noticing silence

- If nobody has spoken for **4 seconds**, the server sends `{"type": "dry"}`. **(my call; tune it on real calls)**
- Any new speech, including a partial transcript, sends `{"type": "flowing"}`.
- The timer does not run while Maya is speaking or before consent.
- On `dry`, the app lights up the next unticked card. If none are left, it uses the first live suggestion.
- Cards are for you to say. Tapping one never makes Maya speak. Lines Maya *can* speak keep a separate label, "Maya can say".

### Knowing who is on the call

When you add Maya, the app sends that person's name, relationship and open cards. The server keeps them in memory for that call only and adds them to the reply context, replacing the shared "who are you usually calling" value.

### Notes without a voice note

When the call ends, the server writes cards from the call using the same code as Part 1, sends them to the phone, then clears the transcript. You see the same review screen. Both voices arrive as one mixed stream, so Maya may confuse who said what; that is why you review before saving. If this fails, the Part 1 voice note is offered instead.

---

## Checks

**Automatic, server:** `/notes` rejects a missing token; rejects both or neither of audio and text; rejects malformed model replies; limits cards; never logs words. In Part 2: no audio reaches Sarvam before consent; `dry` fires once per silence and never while Maya speaks.

**Automatic, phone:** number matching, card limit, carry-over and ticking, as plain Kotlin tests. These need JUnit, a new test-only dependency.

**By hand:** ten written sample notes across English, Hindi and Tamil, with these targets **(my call)**:

| Check | Target |
|---|---|
| Names, dates and numbers kept | 10 of 10 |
| Cards with an invented fact | 0 |
| Wait from Done to cards | Under 6 seconds |

Then one real call on a real phone, with someone who has agreed. Report real results to judges, including misses.

## Demo, about 2 minutes

1. **Problem (15s).** "We don't stop caring. We run out of things to say."
2. **First call ends (35s).** Speak a note: "Amma's knee is hurting, Ravi has an exam on Friday." Cards appear.
3. **Next call (40s).** Amma rings. Answer, and the cards are there. Ask about her knee.
4. **Silence (20s, Part 2 only).** Stop talking. A card lights up.
5. **Close (10s).** "Maya doesn't call your mother for you. She makes sure you never run out of reasons to."

Record a full working run as backup, and say so if you play it.

## Order of work

1. `/notes` on the server, tested with the ten samples
2. Storage, recorder and the after-call screens
3. Cards on the call screen
4. People page and Call button. **Part 1 can be demoed here**
5. Announcement and consent
6. Silence detection and lighting up cards
7. Notes from a live call

If time is short, stop after any step from 3 onwards and still have a complete story. Step 5 must come before 6 and 7.

## Left to the builder

Exact prompt wording, layout details within the existing style, and animation of the lit card.
