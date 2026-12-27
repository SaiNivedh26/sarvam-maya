# Sarvam Maya

A voice co-pilot for live phone calls. Maya joins an ordinary call, follows the conversation,
and replies or suggests what to say next in your own cloned voice.

## Features

**Home**

- **A phone you can dial**: a rotary dial that turns, matches your contacts as you type and calls from the middle.
- **Your week**: minutes talked each day and who you haven't called in a while, worked out on the phone.

**Calls**

- **Default phone app** (Android): answer, hang up, mute and speaker controls.
- **Maya joins by herself**: as soon as you dial or answer, she rings your phone through Twilio and the app merges the calls. If a ring gets lost, the app answers her next one.
- **Live transcripts** with Sarvam Saaras, including code-mixed speech.
- **Auto replies**: your mic is muted and Maya answers the other person by herself.
- **Suggestions**: tap **Talk myself** to take over and pick from three suggested lines.
- **How they seem**: the call screen shows the other person's mood, and replies adapt to it.
- **Stop AI**: cuts off speech immediately.
- **Works anywhere**: Maya runs online, so the phone only needs internet. The app reconnects by itself after the phone puts it to sleep.

**People**

- **Your contacts and call history**: open **From your phone** to search contacts and recent calls, and tap one to add them.
- **Who they are to you**: set a relationship such as mother, friend or manager, and Maya changes her tone to match.
- **A page for each person**: past calls, what each was about, and a **Call** button.
- **A receipt after every call**: it prints out of a little printer with the summary, their mood, what you promised and what to ask next time. Keep it, add a note or throw it away.
- **Notes after a call**: say what mattered, check it, and Maya keeps it for the next call.

**Your voice and language**

- **A voice profile for each mix**: every take you record is listed, to hear, use or delete.
- **Everyday, lively and soft takes**: Maya picks the one that fits how the other person feels.
- **Easy to read aloud**: passages are mixed the way people talk and spelled in English letters, like "Naan weekend call panren, okay va?"
- **Language mixes**: Tanglish, Manglish, Hinglish, Tenglish, Kanglish, Benglish or your own, with a separate choice for each person.
- **Teach Maya by talking**: the first time you open the app, answer ten everyday questions out loud. She learns your words, how much English you use and the sound of your voice, then shows you what she noticed.
- **Yours alone**: your answers and corrections shape only your Maya.

**Feedback loop**

- **Every call Maya spoke on**: play the recording, read it, and tap any line to hear it.
- **A score for sounding like a friend**: another model marks each of her lines and suggests a more casual one.
- **Tell her what you'd say**: your wording is used from the next call.
- **Say it, don't type it**: speak a correction, and she keeps the way you said it as well as the words.
- **Would you say this?**: lines that won a blind test wait for your OK before she uses them.
- **What changed**: how quickly she answers and how lively she sounds, before and after, with every lesson on its own switch.
- **Speed, volume, tone and pitch**: choose how fast and how loud she talks, how much her voice rises and falls, and how high it is, and hear each choice straight away. It works on the sound itself, so it fits every language.
- **Listening test**: hear lines two ways without knowing which is new, and pick the one that sounds like you. Her tone, pitch, pauses, punctuation and speed follow your ear, in any language and any voice.
- **Where you'd pause**: tap the words you'd pause after, hear it, and she places her pauses the same way.
- **Native check**: hand the phone to a native speaker, who scores her replies mixed with your real answers without knowing which is which. A language passes with three people at 4 of 5 or more.

**Accounts**

- **Sign in with Google**: each person has their own profile, voice, people, calls and lessons, and sees nobody else's.
- **By invitation**: only people the admin allows get in. Everyone else is told to contact the admin.
- **Your things follow you**: sign in on another phone and your people, notes, answers and voice are there.
- **Admin dashboard**: allow, block or delete people, set the number Maya rings for each, verify their phone, and see what is left on the phone line. It never shows what anyone said.

**Updates**

- **A download page**: get the app from Maya's own page, with its checksum.
- **From inside the app**: Maya notices a new version, asks, checks the download and installs it.

## Flow diagram

From setting up your voice, through a live call, to what Maya learns afterwards:

![How Sarvam Maya works: setup, during a call, and the feedback loop after it](docs/maya-flow.svg)

## How it works

The Kotlin app talks to a Cloudflare Worker, which connects the call's audio from Twilio to Sarvam's speech to text,
language models and voice cloning.

Replies are written by `deepseekv4.1-flash-1214` on Sarvam and streamed as 8 kHz audio into the call.
Every person has their own Durable Object, which holds their settings and runs their live call. Calls, lessons and people
are kept in D1, recordings and app versions in R2. It all fits Cloudflare's free plan.

- **Keys** are Worker secrets. None of them is in the app or this repository.
- **Google** confirms who someone is, for this app only. The Worker then gives the phone its own sign-in and keeps only a hash of it.
- **Access** is checked on every request, so blocking someone works at once, even with the app open.
- **Twilio** requests must carry a valid signature, and a call's sound can connect only once, with a ticket that lasts two minutes.
- **The dashboard** has its own password, a limit on tries and a sign-in that ends after 12 hours.

### Learning to talk casually

1. After a call, a second model scores each of Maya's lines and writes how a friend would have said it.
2. Problems that keep coming up in one language become a candidate lesson for that language only.
3. The lesson is tried on lines from your other calls, judged blind in both orders, and is suggested to you only on a clear win.
4. She starts using it when you say yes. Your own corrections skip the test, and any lesson can be switched off.

### Natural replies

- **The call as turns**: the model gets the conversation as back-and-forth messages, reacts first, then adds something of its own in a few words.
- **Your way of talking**: her wording comes from your own answers, not from a built-in list. In a mix you haven't taught her, she keeps to simple, neutral speech.
- **Meets the listener halfway**: she follows how much English they use and how fast they talk, and uses simpler words if they seem lost.
- **Joins mid-call**: she has a short opening line ready before the calls merge, and skips the hello you already said.
- **Checks what she heard**: an English word is believed only if it sounds like what was said.
- **One reply per turn**: Maya listens while she speaks, and ignores her own echo and a bare "okay" or "ஆமா".
- **Clean-up before speaking**: hesitation sounds, repeated pet words like "டா" and back-to-back questions are trimmed.

### Natural voice

- **Recording clean-up**: long pauses are shortened, sound between words is silenced and background noise is removed before cloning.
- **Ups and downs**: the melody in your recording is widened a little before cloning, so it isn't flattened on the phone.
- **Tone that moves**: every line's ups and downs are measured and widened to match everyday talk before it plays, following the tune the voice already chose.
- **Louder and slower when it's needed**: when someone says "hello?" or that they can't hear, Maya repeats herself in fewer words, louder and slower, for the rest of the call.
- **The name you use**: set what you call each person, such as Thatha, Acha or Sir, and Maya calls them that and nothing else.
- **Finishes what she was saying**: if someone only says "mm" or "what?" over her, she says the line again instead of dropping it.
- **Respect for elders**: grandparents, fathers and in-laws always get the respectful "you".
- **Even speed, clear volume**: a rushed line is brought back to the speed you chose, and quiet lines are raised without cracking.
- **Faster, same tone**: speeding her up doesn't change her pitch, and every line stays close to her usual voice.
- **Pauses where you'd breathe**: replies are punctuated for speaking, and a comma or full stop is a pause you can hear.
- **Overlapping steps**: a second, quicker listener lets her start writing and voicing a reply before their words are confirmed, and she drops it if they said something else or go on.
- **No long silences**: her voices are warmed up before the calls merge, and a request that hangs is asked again at once.
- **Pace**: speech runs at 1.15 times normal speed and shifts slightly with the other person's mood.
- **One accent for the whole call**, chosen from the language mix.

| Folder | Contents |
| --- | --- |
| `worker/` | Cloudflare Worker: live calls, replies, voice, learning, accounts, dashboard and download page |
| `android/` | Kotlin app |
| `server/`, `cloud/` | The earlier version, which runs on your own computer |

## Progress

How Maya has grown, from the point of view of someone using her:

| | At first | Now |
| --- | --- | --- |
| **Joining a call** | You added her and merged the calls yourself | She joins by herself when you dial or answer |
| **Her voice** | Your voice, but slow and with long pauses | Your voice at an everyday talking speed, with its ups and downs |
| **How she talks** | Polite, written-sounding lines | Your own words and short forms, learned from your answers |
| **Languages** | Mostly English | Tanglish, Manglish, Hinglish and more, chosen for each person |
| **Conversation** | Answered line by line, often with another question | Reacts first, takes turns and says it more simply if they didn't follow |
| **Knowing people** | Every caller was the same | Knows who they are to you and what you last talked about |
| **After a call** | A blank note to fill in | A printed receipt with the summary and what to do next |
| **Answering** | A long quiet gap before each reply | Replies while the conversation is still warm |
| **Getting better** | The same wording every time | Learns from your spoken corrections and shows what changed |
| **Where she runs** | On one computer that had to stay on | Online, for everyone you invite |
| **A new phone** | Set up from scratch | Sign in and carry on |
| **Getting started** | Typed each person in | Picks up your phone's contacts and recent calls |

## Requirements

- Python 3.12
- JDK 21, Gradle 9.2 and the Android SDK (platform 34)
- An Android 12+ phone
- A Sarvam API key
- A Twilio account with a voice number and voice permission for your country
- A Cloudflare account (the free plan is enough), and Node 22.19+ for `wrangler`
- A Google Cloud project with an OAuth client of type Android, for the package `com.sarvammaya.app` and the SHA-1 of your signing key

## Setup

Create `.env` in the project root:

```
sarvam_api_key=...
twilio_sid=...
twilio_auth_token=...
twilio_number=+1XXXXXXXXXX
maya_app_url=<your Worker's address>
```

Put the OAuth client's JSON file in `gcp-oauth/`. Git ignores both.

```powershell
python -m venv .venv
```

```powershell
.venv\Scripts\python.exe -m pip install python-dotenv httpx
```

Create the database and the file store from `worker/`, and put the database id in `wrangler.jsonc`:

```powershell
npx wrangler d1 create maya-app
```

```powershell
npx wrangler r2 bucket create maya-app-files
```

## Run

Put Maya online. The first time, this also makes the dashboard's username and password and saves them in `.env`:

```powershell
.venv\Scripts\python.exe worker\deploy.py
```

Build the app and offer it on the download page and to every phone that has it (`GRADLE` is the path to Gradle if it isn't on `PATH`):

```powershell
.venv\Scripts\python.exe worker\publish.py 0.12 "What is new"
```

Then open `/admin` on your Worker's address, and allow people with their Google email and phone number.
On a Twilio trial account, tap **Verify phone** once for each person.

## Use

1. Download the app from your Worker's address, sign in with Google, and tap **Make Maya my phone app**.
2. Answer the ten questions out loud in a quiet room, the way you would on the phone. To do it again or add a mix, open **My voice**.
3. Tap **Hear her** to check how she sounds. You can also record a take of 10 to 15 seconds under **My voice**.
4. Tap **People**, then **From your phone**, to add someone. Set who they are to you and how you talk with them.
5. Make or answer a call. Maya joins it by herself; tap **Talk myself** to take over.
6. Afterwards, keep the receipt, and open **Feedback loop** to correct anything she said.

## Tests

```powershell
node --test worker/test/
```

```powershell
.venv\Scripts\python.exe worker\check.py
```

```powershell
gradle -p android :app:testReleaseUnitTest
```
