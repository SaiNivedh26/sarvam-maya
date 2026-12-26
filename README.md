# Sarvam Maya

A voice co-pilot for live phone calls. Maya joins an ordinary call, follows the conversation,
and replies or suggests what to say next in your own cloned voice.

## Features

**Calls**

- **Default phone app** (Android): answer, hang up, mute and speaker controls.
- **Maya joins by herself**: as soon as you dial or answer, she rings your phone through Twilio and the app merges the calls.
- **Live transcripts** with Sarvam Saaras, including code-mixed speech.
- **Auto replies**: your mic is muted and Maya answers the other person by herself.
- **Suggestions**: tap **Talk myself** to take over and pick from three suggested lines.
- **How they seem**: the call screen shows the other person's mood, and replies adapt to it.
- **Stop AI**: cuts off speech immediately.

**People**

- **Your contacts and call history**: open **From your phone** to search contacts and recent calls, and tap one to add them.
- **Who they are to you**: set a relationship such as mother, friend or manager, and Maya changes her tone to match.
- **A page for each person**: past calls, what each was about, and a **Call** button.
- **Notes after a call**: say what mattered, check it, and Maya keeps it for the next call.

**Your voice and language**

- **Your own voice**: record a short clip in the app, then preview or delete the cloned voice.
- **Language mixes**: Tanglish, Manglish, Hinglish, Tenglish, Kanglish, Benglish or your own, with a separate choice for each person.
- **Show Maya how you talk**: answer three everyday situations by voice or text, and she copies your wording.
- **Your style**: interests and example lines shape the replies.

## How it works

```
Phone (Kotlin app) <--WebSocket--> Python server <--> Sarvam (speech to text, LLM, voice cloning)
        |                               |
        +------- merged call ------- Twilio media stream
```

Replies are written by `deepseekv4.1-flash-1214` on Sarvam and streamed as 8 kHz audio into the call.
API keys stay on the computer running the server.

### Natural replies

- **The call as turns**: the model gets the conversation as back-and-forth messages, reacts first, then adds something of its own in a few words.
- **Spoken language**: casual spoken forms and example exchanges guide the wording, together with your own saved lines.
- **One reply per turn**: Maya listens while she speaks, and ignores her own echo and a bare "okay" or "ஆமா".
- **Clean-up before speaking**: hesitation sounds, repeated pet words like "டா" and back-to-back questions are trimmed.

### Natural voice

- **Recording clean-up**: long pauses are shortened, sound between words is silenced and background noise is removed before cloning.
- **Pace**: speech runs at 1.15 times normal speed and shifts slightly with the other person's mood.
- **One accent for the whole call**, chosen from the language mix.

| Folder | Contents |
| --- | --- |
| `server/` | FastAPI server: Twilio webhooks, media stream, app socket, replies, notes, voice cloning |
| `android/` | Kotlin app |

## Progress

What we tried, and what each step improved. Figures come from small test runs on the same lines before and after.

| Area | What we tried | Before | Now |
| --- | --- | --- | --- |
| Speaking pace | Moved call audio from Sarvam's voice websocket to its HTTP stream, which follows the pace setting | 4.12 s a line | 2.65 s a line |
| Silent gaps | Same change | 1.46 s a line | 0.70 s a line |
| Expression | Same change, measured as pitch movement | 1.23 semitones | 1.45 semitones |
| Repeated or extra words | Shortened pauses in the recording and removed "..." and hyphens from the text | 7 of 16 lines | 1 of 16 lines |
| Reply writing time | Turned off the model's thinking step | about 2 s | 0.5 to 0.8 s in most turns |
| Repeated "டா" | Rewrote the examples and capped it in code | in most replies | none in an 11-turn replay |
| Adding Maya to a call | Requested as soon as you dial, then answered and merged by the app | two taps | no taps |

Other choices made along the way:

- **Voice**: compared nine versions of the cloned voice side by side at phone quality, then picked one by ear.
- **Reply model**: compared Sarvam-hosted models on the same conversation for casual wording and speed, then picked `deepseekv4.1-flash-1214`.
- **Prompt**: compared a rule list, a short briefing and real conversation turns. The briefing with real turns flowed best.
- **Casual wording**: tested Sarvam's colloquial translation, and kept direct replies because they suit friends better and arrive sooner.

## Requirements

- Python 3.12
- JDK 21, Gradle 9.2 and the Android SDK (platform 34)
- An Android 12+ phone with USB debugging
- A Sarvam API key
- A Twilio account with a voice number, your mobile as a verified or callable number,
  and voice permission for your country
- [cloudflared](https://github.com/cloudflare/cloudflared/releases) saved as `tools/cloudflared.exe`

## Setup

Create `.env` in the project root:

```
sarvam_api_key=...
twilio_sid=...
twilio_auth_token=...
twilio_number=+1XXXXXXXXXX
target_number=+91XXXXXXXXXX
```

`target_number` is your own mobile, the only number the server calls.

Install the server's packages:

```powershell
python -m venv .venv
```

```powershell
.venv\Scripts\python.exe -m pip install -r server\requirements.txt pytest httpx
```

## Run

Start the tunnel and server. This also points the Twilio number at the server.

```powershell
.venv\Scripts\python.exe -X utf8 server\run.py
```

Build the app (set `sdk.dir` in `android/local.properties` or set `ANDROID_HOME`):

```powershell
gradle -p android :app:assembleDebug
```

Install it:

```powershell
adb install -r android\app\build\outputs\apk\debug\app-debug.apk
```

Pair it with the server (debug builds):

```powershell
adb shell am start -n com.sarvammaya.app/.MainActivity --es url (Get-Content server\data\public_url) --es token (Get-Content .pairing_token)
```

The tunnel address changes on every start, so pair again after restarting the server.

## Use

1. In the app, tap **Make Maya my phone app**.
2. Tap **My voice**, choose the mix you talk in and record 10 to 15 seconds in a quiet room, in the lively tone you want Maya to have.
3. Under **Show Maya how you talk**, answer the three situations and tap **Save how I talk**.
4. Tap **People**, then **From your phone**, to add someone. Set who they are to you and how you talk with them.
5. Fill in your preferences and tap **Save preferences**.
6. Make or answer a call. Maya joins it by herself; tap **Talk myself** to take over.

To restore the Twilio number's earlier webhook:

```powershell
.venv\Scripts\python.exe server\run.py --restore
```

## Tests

```powershell
.venv\Scripts\python.exe -m pytest server\test_server.py
```

```powershell
gradle -p android :app:testDebugUnitTest
```
