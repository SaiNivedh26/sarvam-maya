/** Everything asked of Sarvam: her words, her voice, and what was said. The key never leaves the Worker. */
import { GRADER } from './words.js';
import { scriptOf } from './talk.js';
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

/** How likely the answer to a yes/no [question] about [state] is yes, from 0 to 1. */
export async function decide(me, state, question) {
  const res = await call(me, '/v2/systemone', {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ model: 'sarvam-prism', state, questions: { it: { type: 'noul', instructions: question } } }),
  });
  const sure = (await res.json()).answers?.it?.noul;
  if (typeof sure !== 'number') throw new SarvamError('No decision');
  return sure;
}
/** What a line means in English. */
export async function translate(me, text) {
  const res = await call(me, '/translate', {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ input: text.slice(0, 1000), source_language_code: 'auto', target_language_code: 'en-IN', model: 'mayura:v1', mode: 'modern-colloquial' }),
  });
  return ((await res.json()).translated_text ?? '').trim();
}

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
/** Read aloud by one of Sarvam's own voices, not the owner's, in the language it is written in. */
export async function readAloud(me, text) {
  const res = await call(me, '/text-to-speech', {
    method: 'POST', headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ text: text.slice(0, 2500), language_code: scriptOf(text), model: 'bulbul:v4-flash', output_audio_codec: 'mp3', speech_sample_rate: 24000 }),
  });
  return Uint8Array.from(atob((await res.json()).audios[0]), (c) => c.charCodeAt(0));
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
/** A spoken note as the owner meant it: no umms, their corrections taken in, and [names] spelled their way. '' if it couldn't be tidied. */
export async function dictate(me, clip, names) {
  const vocabulary = names.length ? JSON.stringify(names.map((word) => ({ word }))) : undefined;
  const f = form({ language_code: 'auto', mode: 'codemix', vocabulary });
  f.append('file', wavFile(clip), 'note.wav');
  const made = await (await call(me, '/v2/dictate', { method: 'POST', body: f })).json();
  return made.degraded ? '' : (made.text ?? '').trim();
}

/** What a picture of a paper says, as [schema] asks for it. */
export async function readPaper(me, picture, schema) {
  const f = form({ schema: JSON.stringify(schema) });
  f.append('file', new Blob([picture], { type: 'image/jpeg' }), 'paper.jpg');
  const job = `/doc-ai/v1/job/${encodeURIComponent((await (await call(me, '/doc-ai/v1/job/extract', { method: 'POST', body: f })).json()).job_id)}`;
  for (let tries = 0; tries < 25; tries++) {
    await new Promise((r) => setTimeout(r, tries < 5 ? 1000 : 1800));
    const { status } = await (await call(me, `${job}/status`)).json();
    if (status === 'completed' || status === 'partially_completed') return (await (await call(me, `${job}/results`)).json()).result;
    if (!['pending', 'running'].includes(status)) break;
  }
  throw new SarvamError('The paper could not be read');
}

/** One question to an agent of ours on Sarvam, answered in the shape it was made with. The conversation is deleted. */
export async function agent(me, id, question) {
  const ask = async (method, path, data) => {
    const res = await fetch(`https://chat.sarvamclaw.sarvam.ai/v1/${path}`, {
      method, headers: { authorization: `Bearer ${me.env.SARVAM_KEY}`, 'x-panja-origin': 'managed_agents', 'content-type': 'application/json' },
      body: data && JSON.stringify(data), signal: AbortSignal.timeout(20_000),
    });
    if (!res.ok) throw new SarvamError(`The agent said ${res.status}`);
    return res.status === 204 ? null : res.json();
  };
  const talk = `conversations/${(await ask('POST', 'conversations', { agentId: id })).id}`;
  try {
    const { responseId } = await ask('POST', 'responses', { id: talk.slice(14), agentId: id, stream: false, message: { id: crypto.randomUUID(), role: 'user', parts: [{ type: 'text', text: question }] } });
    for (let tries = 0; tries < 30; tries++) {
      await new Promise((r) => setTimeout(r, 900));
      const { status } = await ask('GET', `${talk}/responses/${responseId}/status`);
      if (!['in_progress', 'queued'].includes(status)) return (await ask('GET', `${talk}/responses/${responseId}`)).structuredOutput;
    }
    throw new SarvamError('The agent took too long');
  } finally {
    await ask('DELETE', talk).catch((e) => me.log('an agent’s conversation was left behind', e));
  }
}

/** A talk with an agent that uses apps, as [me] and nobody else. Always end it: that deletes it. */
export async function conversation(me, id) {
  const ask = (method, path, data, time) => fetch(`https://chat.sarvamclaw.sarvam.ai/v1/${path}`, {
    method, headers: { authorization: `Bearer ${me.env.SARVAM_KEY}`, 'x-panja-origin': 'managed_agents', 'content-type': 'application/json' },
    body: data && JSON.stringify(data), signal: AbortSignal.timeout(time),
  });
  const begun = await ask('POST', 'conversations', { agentId: id, endUserId: me.id }, 20_000);
  if (!begun.ok) throw new SarvamError(`The agent said ${begun.status}`);
  const talk = (await begun.json()).id, off = me.off ?? [];
  return {
    /** Gives back all that happened. */
    async say(question) {
      const events = [];
      const res = await ask('POST', 'responses', { id: talk, agentId: id, message: { id: crypto.randomUUID(), role: 'user', parts: [{ type: 'text', text: question }] } }, 100_000);
      if (!res.ok) throw new SarvamError(`The agent said ${res.status}`);
      let rest = '';
      for await (const part of res.body.pipeThrough(new TextDecoderStream())) {
        const lines = (rest + part).split('\n');
        rest = lines.pop();
        for (const line of lines) {
          if (!line.startsWith('data:') || line.includes('[DONE]')) continue;
          let event;
          try { event = JSON.parse(line.slice(5)); } catch { continue; }
          // an app they took out of Maya is not used, whatever the agent thinks
          const used = event.toolName && off.find((app) => event.toolName.toLowerCase().replace(/[^a-z]/g, '').startsWith(app));
          if (used) return [...events, { type: 'off', data: { app: used } }];
          if (event.type?.startsWith('data-')) events.push(event);
          if (event.type === 'data-approval-request') return events; // nobody is there to allow it, so it isn't done
        }
      }
      return events;
    },
    end: () => ask('DELETE', `conversations/${talk}`, undefined, 20_000).then((r) => { if (!r.ok) throw new SarvamError(`The agent said ${r.status}`); }).catch((e) => me.log('an agent’s conversation was left behind', e)),
  };
}
/** One question, and all that happened. */
export async function converse(me, id, question) {
  const talk = await conversation(me, id);
  try { return await talk.say(question); } finally { await talk.end(); }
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
