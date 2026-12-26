# Sarvam Maya

A voice co-pilot for live phone calls. Maya joins an ordinary call, follows the conversation,
and replies or suggests what to say next in your own cloned voice.

## Features

- **Default phone app** (Android): answer, hang up, mute and speaker controls.
- **Add Maya to a call**: Maya rings your phone through Twilio and the app merges the calls.
- **Live transcripts** with Sarvam Saaras, including code-mixed speech.
- **Auto replies**: your mic is muted and Maya answers the other person by herself.
- **Suggestions**: tap **Talk myself** to take over and pick from three suggested lines.
- **Your own voice**: record a short clip in the app, then preview or delete the cloned voice.
- **Your style**: relationship, interests and example lines shape the replies.
- **Stop AI**: cuts off speech immediately.

## How it works

```
Phone (Kotlin app) <--WebSocket--> Python server <--> Sarvam (speech to text, LLM, voice cloning)
        |                               |
        +------- merged call ------- Twilio media stream
```

Replies are written by `gemma4` on Sarvam and streamed as 8 kHz audio into the call.
API keys stay on the computer running the server.

| Folder | Contents |
| --- | --- |
| `server/` | FastAPI server: Twilio webhooks, media stream, app socket, voice cloning |
| `android/` | Kotlin app |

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
2. Tap **My voice** and record your voice.
3. Fill in your preferences and tap **Save preferences**.
4. During a call, tap **Add Maya**.

To restore the Twilio number's earlier webhook:

```powershell
.venv\Scripts\python.exe server\run.py --restore
```

## Tests

```powershell
.venv\Scripts\python.exe -m pytest server\test_server.py
```
