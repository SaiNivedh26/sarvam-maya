"""Makes the clips the web demo plays, once, with Sarvam's stock voices. Reads the key from .env; the site never needs it.

    python web/voices.py          make missing clips
    python web/voices.py --check  also hear every clip back with Saaras
"""
import base64, concurrent.futures, json, pathlib, sys
import httpx

HERE = pathlib.Path(__file__).parent
KEY = next(l.split('=', 1)[1].strip().strip('"\'') for l in (HERE.parent / '.env').read_text().splitlines() if l.startswith('sarvam_api_key'))
API = httpx.Client(base_url='https://api.sarvam.ai', headers={'api-subscription-key': KEY}, timeout=60)


def make(job):
    name, text, speaker, language = job
    file = HERE / 'voice' / f'{name}.mp3'
    if not file.exists():
        made = API.post('/text-to-speech', json={'text': text, 'language_code': language, 'model': 'bulbul:v4-flash', 'speaker': speaker,
                                                 'output_audio_codec': 'mp3', 'speech_sample_rate': 24000})
        made.raise_for_status()
        file.write_bytes(base64.b64decode(made.json()['audios'][0]))
    if '--check' not in sys.argv:
        return name
    heard = API.post('/speech-to-text', data={'model': 'saaras:v4', 'mode': 'codemix', 'language_code': language},
                     files={'file': (file.name, file.read_bytes(), 'audio/mpeg')})
    return f"{name}\n  said  {text}\n  heard {heard.json().get('transcript', heard.text)}"


jobs = []
for who, call in json.loads((HERE / 'calls.json').read_text(encoding='utf-8')).items():
    for i, turn in enumerate(call['turns']):
        jobs.append((f'{who}-{i}', turn['say'], call['voice'], call['language']))
        jobs += [(f'{who}-{i}-{j}', r['say'], call['yours'], call['language']) for j, r in enumerate(turn.get('replies', []))]
jobs += [(f'tape-{mix}', t['say'], t['voice'], t['language']) for mix, t in json.loads((HERE / 'tapes.json').read_text(encoding='utf-8')).items()]
sys.stdout.reconfigure(encoding='utf-8')
with concurrent.futures.ThreadPoolExecutor(4) as pool:
    print(*pool.map(make, jobs), sep='\n')
