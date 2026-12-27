/** Everything asked of Sarvam: her words, her voice, and what was said. The key never leaves the Worker. */
import { GRADER } from './words.js';
import { SPEECH, joinBytes } from './sound.js';

const HOST = 'https://api.sarvam.ai';
const SOON = 60_000;
const LATE_WORDS = 450; // ms. The first words of a reply usually take 250

export class SarvamError extends Error {}

async function call(me, path, { signal, limit = SOON, ...init } = {}) {
  const late = AbortSignal.timeout(limit);
  const res = await fetch(HOST + path, {
    ...init, headers: { 'api-subscription-key': me.env.SARVAM_KEY, ...init.headers }, signal: signal ? AbortSignal.any([signal, late]) : late,
  });
  if (res.ok) return res;
  let why = '';
  try { why = (await res.json()).error?.message ?? ''; } catch { /* not JSON */ }
  throw new SarvamError(why.slice(0, 200) || `Sarvam said ${res.status}`);
}
/**
 * Now and then a request hangs for seconds while the same one, asked again, is answered at once. So one that is late,
 * after [late] ms, or that fails, is asked again, and the first answer counts. At most [most] are asked.
 */
export function promptly(work, late, signal, most = 3) {
  return new Promise((yes, no) => {
    const asked = [];
    let timer, open = 0, over = false;
    const end = (tell, value, winner) => {
      if (over) return;
      over = true; clearTimeout(timer); signal?.removeEventListener('abort', stop);
      for (const a of asked) if (a !== winner) a.abort();
      tell(value);
    };
    const stop = () => end(no, signal.reason);
    const again = () => {
      clearTimeout(timer);
      if (over || asked.length >= most) return;
      const mine = new AbortController();
      asked.push(mine); open++;
      timer = setTimeout(again, late);
      work(mine.signal).then((v) => end(yes, v, mine), (e) => { open--; if (asked.length < most) again(); else if (!open) end(no, e); });
    };
    if (signal?.aborted) return no(signal.reason);
    signal?.addEventListener('abort', stop);
    again();
  });
}
function form(fields) {
  const f = new FormData();
  for (const [k, v] of Object.entries(fields)) if (v !== undefined) f.append(k, ...(v instanceof Blob ? [v, 'reference.wav'] : [String(v)]));
  return f;
}
const wavFile = (bytes) => new Blob([bytes], { type: 'audio/wav' });

// ----- words -----
function chatBody(messages, { model, max = 250, temperature = 0.7, top_p, stream, think = 'none' }) {
  // left unset, the reasoning effort is silence for seconds, or no reply
  return JSON.stringify({ model, messages, max_tokens: max, temperature, top_p, stream, reasoning_effort: think });
}
export async function chat(me, messages, options) {
  const { signal, limit, ...rest } = options;
  const res = await call(me, '/v2/chat/completions', { method: 'POST', body: chatBody(messages, rest), headers: { 'content-type': 'application/json' }, signal, limit });
  return (await res.json()).choices?.[0]?.message?.content ?? '';
}
/** One question with one answer. */
export const ask = (me, prompt, content, max, model = GRADER) => chat(me, [{ role: 'system', content: prompt }, { role: 'user', content }], { model, max, temperature: 0.1 });

/** The reply as it is written, piece by piece. */
export async function* chatStream(me, messages, options) {
  const { signal, ...rest } = options, body = chatBody(messages, { ...rest, stream: true });
  // answered means the first words are here
  const { reader, first, own } = await promptly(async (mine) => {
    const res = await call(me, '/v2/chat/completions', { method: 'POST', body, headers: { 'content-type': 'application/json', accept: 'text/event-stream' }, signal: mine });
    const from = res.body.pipeThrough(new TextDecoderStream()).getReader();
    return { reader: from, first: await from.read(), own: mine };
  }, LATE_WORDS, signal);
  const halt = () => reader.cancel().catch(() => {});
  signal?.addEventListener('abort', halt);
  let left = '';
  for (let next = first; !next.done && !own.aborted; next = await reader.read()) {
    signal?.throwIfAborted();
    const piece = next.value;
    const lines = (left + piece).split('\n');
    left = lines.pop();
    for (const line of lines) {
      if (!line.startsWith('data:')) continue;
      const data = line.slice(5).trim();
      if (data === '[DONE]') return;
      const said = JSON.parse(data).choices?.[0]?.delta?.content;
      if (said) yield said;
    }
  }
}

// ----- voice -----
/** One line in this voice, whole: 16-bit sound at 16 kHz. It arrives nearly all at once, so waiting costs little. */
export async function spoken(me, text, voice, language, pace, signal) {
  const res = await call(me, '/voices/clone/stream', {
    method: 'POST', signal, limit: 25_000,
    body: form({ text, voice_id: voice, language_code: language, output_audio_codec: 'linear16', speech_sample_rate: SPEECH, pace }),
  });
  const made = new Uint8Array(await res.arrayBuffer());
  const wav = made.length > 44 && String.fromCharCode(...made.subarray(0, 4)) === 'RIFF';
  return joinBytes(made.subarray(wav ? 44 : 0)); // its own memory, starting on an even byte
}
export async function spokenMp3(me, text, voice, language, pace) {
  return (await call(me, '/voices/clone/stream', {
    method: 'POST', body: form({ text, voice_id: voice, language_code: language, output_audio_codec: 'mp3', speech_sample_rate: 16000, pace }),
  })).arrayBuffer();
}
export async function createVoice(me, clip, name, language, clean) {
  const res = await call(me, '/voices/create', { method: 'POST', body: form({ name, language, style: 'conversational', remove_background_noise: clean, file: wavFile(clip) }) });
  return (await res.json()).data.voice_id;
}
export const getVoice = async (me, id) => (await (await call(me, `/voices/${encodeURIComponent(id)}`)).json()).data;
export const deleteVoice = async (me, id) => { await (await call(me, `/voices/delete/${encodeURIComponent(id)}`, { method: 'DELETE' })).body?.cancel(); };

// ----- hearing -----
export async function transcribe(me, clip, mode, language) {
  const f = new FormData();
  f.append('model', 'saaras:v4'); f.append('mode', mode); f.append('language_code', language);
  f.append('file', wavFile(clip), 'example.wav');
  return ((await (await call(me, '/speech-to-text', { method: 'POST', body: f })).json()).transcript ?? '').trim();
}
/** The live line to Sarvam's hearing. [silence] in ms ends a turn. */
export async function openEar(me, language, silence) {
  const query = new URLSearchParams({
    model: 'saaras:v4',
    language_code: language, // left to guess, it writes Tamil as Kannada, or in English letters
    mode: 'codemix', // keeps English words in English letters, and spoken forms like வீட்ல
    encoding: 'mulaw', sample_rate: '8000',
    silence_duration_ms: String(silence),
  });
  const res = await fetch(`${HOST}/speech-to-text-realtime/ws?${query}`, { headers: { upgrade: 'websocket', 'api-subscription-key': me.env.SARVAM_KEY } });
  if (!res.webSocket) throw new SarvamError(`Sarvam said ${res.status}`);
  res.webSocket.accept();
  return res.webSocket;
}
