/** The owner's cloned voice: make it from a recording, hear it, choose it, delete it. */
import * as W from './words.js';
import * as sarvam from './sarvam.js';
import * as style from './style.js';
import { MOODS, ENOUGH, aFewAtATime, forgetClips, keepClip, seconds, tidyClip } from './delivery.js';
import { pcmWav } from './sound.js';
import { settle } from './hearing.js';
import { answer } from './reply.js';
import { language } from './talk.js';
import { Refused } from './store.js';

const nowSeconds = () => Math.floor(Date.now() / 1000);
const field = (form, name, limit = 80) => String(form.get(name) ?? '').slice(0, limit);
const bytesOf = async (form, limit) => {
  const file = form.get('file');
  if (!(file instanceof Blob) || !file.size) throw new Refused(400, 'No recording');
  return new Uint8Array(await file.slice(0, limit).arrayBuffer());
};
async function trying(me, what, work) {
  try { return await work(); } catch (e) {
    if (e instanceof Refused) throw e;
    me.log(`${what} failed`, e);
    throw new Refused(502, `${what} failed${e instanceof sarvam.SarvamError ? `: ${e.message}` : '. Try again.'}`);
  }
}
/** Only takes this person made are ever theirs to use, although every voice lives in one Sarvam account. */
const owned = (me, id) => { if (!Object.hasOwn(me.data.voices.takes, id)) throw new Refused(404, 'That voice is gone'); };

const routes = {
  'GET ': (me) => { const v = me.voice(); return { exists: Boolean(v), language: v?.language ?? null }; },

  /** All the owner's takes, with what each is used for in this mix. */
  'GET /voices': async (me, { query }) => {
    const b = me.data.voices, mix = query.get('mix') ?? '', use = b.use[mix] ?? {}, ids = Object.keys(b.takes);
    const found = (await aFewAtATime(ids.map((id) => () => sarvam.getVoice(me, id)))).filter((v) => v?.status === 'active');
    if (ids.length && !found.length) throw new Refused(502, 'Loading voices failed. Try again.');
    // what is really heard in this mix: its own take, or the main voice until it has one
    const everyday = found.some((v) => v.id === use.everyday) ? use.everyday : me.voice()?.take;
    return {
      voices: found.map((v) => ({
        id: v.id, name: b.takes[v.id].spoken ? 'From your answers' : v.name === 'maya-owner' ? '' : v.name, language: v.language,
        made: Date.parse(v.created_at), seconds: Math.round(v.sample_duration_seconds ?? 0), mix: b.takes[v.id].mix ?? '', mood: b.takes[v.id].mood ?? 'everyday',
        using: Object.keys(MOODS).filter((m) => (m === 'everyday' ? everyday : use[m]) === v.id),
      })).sort((a, z) => z.made - a.made),
    };
  },

  'POST ': async (me, { form }) => {
    const lang = field(form, 'language'), mix = field(form, 'mix'), mood = field(form, 'mood') || 'everyday';
    if (field(form, 'consent') !== 'true') throw new Refused(400, 'Consent is required');
    if (!(lang in W.SAMPLES) || !(mood in MOODS)) throw new Refused(400, 'Unsupported language');
    const clip = tidyClip(await bytesOf(form, 5_000_000));
    if (!clip) throw new Refused(400, 'That recording can’t be used');
    // noise removal, or a TV in the room ends up in the voice
    const id = await trying(me, 'Voice cloning', () => sarvam.createVoice(me, pcmWav(clip.x, clip.rate), 'maya-owner', lang, true));
    const b = me.data.voices;
    b.takes[id] = { mix, mood, consented_at: nowSeconds() };
    (b.use[mix] ??= {})[mood] = id;
    if (mood === 'everyday' || !b.main) b.main = { voice_id: id, language: lang }; // the newest everyday take is also the main voice
    me.keep('voices');
    await me.job({ do: 'tune', voice: id, language: lang });
    return { exists: true, language: lang, id };
  },
  'POST /use': (me, { form }) => {
    const id = field(form, 'voice_id', 100), mood = field(form, 'mood') || 'everyday';
    if (!(mood in MOODS)) throw new Refused(400, 'Unknown mood');
    owned(me, id);
    (me.data.voices.use[field(form, 'mix')] ??= {})[mood] = id;
    me.keep('voices');
    return { ok: true };
  },

  /** What the owner said, in the words they really used. With consent, how they said it goes into Maya's voice. */
  'POST /transcribe': async (me, { form }) => {
    const clip = await bytesOf(form, 2_000_000), mix = field(form, 'mix'), mood = field(form, 'mood') || 'everyday', lang = W.CODES[language(mix)];
    let heard;
    try {
      // codemix keeps spoken forms and English letters but can invent the English, so the plain one checks it
      heard = settle(...await Promise.all(['transcribe', 'codemix'].map((mode) => sarvam.transcribe(me, clip, mode, lang ?? 'unknown'))));
    } catch (e) {
      me.log('example transcription failed', e); // never the words
      throw new Refused(502, "Couldn't hear that. Try again, or type it.");
    }
    if (!heard) throw new Refused(422, "I couldn't hear that. Try again, or type it.");
    const reply = { text: heard.slice(0, 200) };
    if (field(form, 'consent') === 'true' && mood in MOODS && await keepClip(me, clip, mix, mood, field(form, 'about', 160))) {
      const have = seconds(me, mix, mood);
      reply.voice = Math.min(100, Math.round((have / ENOUGH) * 100)); // how close this mood is to a voice of its own
      if (have >= ENOUGH) await me.job({ do: 'rebuild', mix, mood, language: lang ?? 'en-IN' });
    }
    return reply;
  },
  /** Learn how the owner talks from their answers, and say what was noticed so they can check it. */
  'POST /style': async (me, { form }) => {
    const made = await style.learn(me, field(form, 'mix'), field(form, 'examples', 2500)), answers = made.answers ?? 0;
    return { ready: answers >= style.ENOUGH, answers, need: style.ENOUGH, english: Math.round((made.english ?? 0) * 100), words: made.words ?? 0, forms: Object.values(made.forms ?? {}).slice(0, 8) };
  },
  /** A blind set for a native speaker: Maya's replies and the owner's own, shuffled. Nothing from a real call is in it. */
  'POST /check': async (me, { form }) => {
    const mix = field(form, 'mix');
    const pairs = shuffle(field(form, 'examples', 2500).split('\n').filter((l) => l.includes(': ')).map((l) => [l.slice(0, l.indexOf(': ')).trim(), l.slice(l.indexOf(': ') + 2).trim()]).filter(([, a]) => a));
    if (pairs.length < style.ENOUGH) throw new Refused(409, 'Finish the setup in this language first.');
    const some = pairs.slice(0, 8), made = await aFewAtATime(some.map(([m]) => () => answer(me, mix, `(${m})`)));
    if (made.some((m) => typeof m !== 'string' || !m)) throw new Refused(502, "Couldn't get Maya's replies. Try again.");
    // four of the owner's among eight, so raters can't tell which are Maya's, and the owner's score is the yardstick
    return { items: shuffle([...some.map(([m], i) => ({ moment: m, text: made[i], maya: true })), ...shuffle(some).slice(0, 4).map(([m, a]) => ({ moment: m, text: a, maya: false }))]) };
  },
  'DELETE /spoken': async (me, { query }) => { await forgetClips(me, (query.get('mix') ?? '').slice(0, 80)); return { ok: true }; },

  /** An everyday line, spoken the way it is on a call: same words' style, pace and accent. */
  'POST /preview': async (me, { form }) => {
    let id = field(form, 'voice_id', 100), lang = field(form, 'language');
    if (id) { owned(me, id); id = me.data.voices.tuned[id]?.everyday?.voice_id ?? id; } else {
      const voice = me.voice();
      if (!voice) throw new Refused(404, 'No saved voice');
      id = voice.id; lang ||= voice.language;
    }
    const known = lang in W.SAMPLES ? lang : 'en-IN';
    const made = await trying(me, 'Preview', () => sarvam.spokenMp3(me, W.SAMPLES[known], id, known, 1.15));
    return new Response(made, { headers: { 'content-type': 'audio/mpeg' } });
  },
};
export const shuffle = (list) => {
  const out = [...list];
  for (let i = out.length - 1; i > 0; i--) { const j = crypto.getRandomValues(new Uint32Array(1))[0] % (i + 1); [out[i], out[j]] = [out[j], out[i]]; }
  return out;
};

async function remove(me, id) {
  owned(me, id);
  await trying(me, 'Delete', () => sarvam.deleteVoice(me, id));
  const b = me.data.voices, tuned = new Set(Object.values(b.tuned[id] ?? {}).map((m) => m.voice_id));
  delete b.takes[id]; delete b.tuned[id];
  for (const use of Object.values(b.use)) for (const m of Object.keys(use)) if (use[m] === id) delete use[m];
  if (b.main?.voice_id === id) { // never silently mute: Maya can't answer a call without a voice
    const left = Object.keys(b.takes).at(-1);
    b.main = left ? { voice_id: left, language: W.CODES[language(b.takes[left].mix)] ?? b.main.language } : null;
  }
  me.keep('voices');
  await aFewAtATime([...tuned].map((v) => () => sarvam.deleteVoice(me, v)));
  return { ok: true };
}
export function clone(me, method, path, about) {
  const one = method === 'DELETE' && /^\/voices\/([\w-]{1,100})$/.exec(path);
  return one ? remove(me, one[1]) : routes[`${method} ${path}`]?.(me, about);
}
