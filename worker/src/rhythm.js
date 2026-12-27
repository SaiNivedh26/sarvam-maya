/**
 * How Maya sounds: her tone, pitch, pauses, punctuation, speed and volume, tuned by ear for each mix. The owner hears the
 * same line two ways without knowing which is which, and picks one. The other way differs in a single thing, and takes
 * over only when it clearly wins, so any language and voice can be tuned without anything about it being written here.
 */
import * as W from './words.js';
import * as style from './style.js';
import * as talk from './talk.js';
import { ask, spoken } from './sarvam.js';
import { VOICE_PACE, aFewAtATime, perform } from './delivery.js';
import { fromUlaw, pcmWav } from './sound.js';
import { answer } from './reply.js';
import { shuffle } from './voice.js';
import { Refused } from './store.js';

// melody: semitones between the low and high end of a line. People talking to friends move 8 to 11. pitch: semitones up or
// down. volume: how loud she is on average, in dB. The voice comes back at about -21, quieter than people on a phone
export const START = { melody: 10, pitch: 0, marks: 'full', pause: 440, pace: 1.15, volume: -15 };
// the voice itself rarely stops for longer than 440 ms, so there is nothing above it to compare
const STEPS = { melody: [6, 8, 10, 12], pitch: [-2, -1, 0, 1, 2], marks: ['light', 'full'], pause: [150, 300, 440], pace: [0.85, 0.95, 1.05, 1.15, 1.25] };
const ALL = { ...STEPS, volume: [-21, -18, -15, -12] }; // volume isn't in the listening test, where louder always wins
const AT_ONCE = 3, PAIRS = 3, CLEAR = 2, MOST_SHOWN = 8; // things in one test, lines for each, and how many more must win
const SAID = {
  melody: ['Her voice is steadier', 'Her voice goes up and down more'], pitch: ['Her voice is a little lower', 'Her voice is a little higher'],
  marks: ['She pauses less often', 'She pauses more often'], pause: ['Her pauses are shorter', 'Her pauses are longer'],
  pace: ['She talks a little slower', 'She talks a little faster'], volume: ['She is quieter', 'She is louder'],
};
const said = (what, from, to) => SAID[what][ALL[what].indexOf(to) > ALL[what].indexOf(from) ? 1 : 0];
const wav = (ulaw) => pcmWav(fromUlaw(ulaw), 8000);
const base64 = (bytes) => { let s = ''; for (let i = 0; i < bytes.length; i += 8000) s += String.fromCharCode(...bytes.subarray(i, i + 8000)); return btoa(s); };

export function save(me, mix, changed) {
  me.data.rhythm[mix] = { ...me.rhythm(mix), ...changed };
  me.keep('rhythm');
}
/** The next setting to try for one thing, or undefined when both neighbours have lost. */
export function rival(mine, what) {
  const steps = STEPS[what], at = steps.indexOf(steps.includes(mine[what]) ? mine[what] : START[what]);
  return [steps[at + 1], steps[at - 1]].find((s) => s !== undefined && !mine.lost.some(([w, o]) => w === what && o === s));
}
const settled = (mine) => !Object.keys(STEPS).some((w) => rival(mine, w) !== undefined);
/** The settings after a test, and what changed. A vote is [what, 1 for the other way, -1 for now, 0 for no difference]. */
export function decide(mine, tested, votes) {
  const now = Object.fromEntries(Object.keys(START).map((k) => [k, mine[k]])), changed = [];
  let lost = [...mine.lost];
  for (const [what, other] of Object.entries(tested)) {
    const cast = votes.filter(([w]) => w === what).map(([, v]) => v);
    if (cast.length < CLEAR) continue; // too few answers to say anything
    if (cast.reduce((a, b) => a + b, 0) >= CLEAR) {
      changed.push(said(what, now[what], other));
      lost = [...lost.filter(([w]) => w !== what), [what, now[what]]];
      now[what] = other;
    } else lost.push([what, other]);
  }
  return [{ ...now, lost }, changed];
}
/** Whether a line can be compared: long enough, with a mark inside, and in this mix's own script and no other. */
export function fit(line, mix) {
  const code = W.CODES[talk.language(mix)], scripts = W.SCRIPTS.filter(([a, b]) => [...line.replaceAll('।', '')].some((c) => c >= a && c <= b)).map((s) => s[2]);
  return /[,.!?।]+(?=\s+\S)/.test(line) && talk.words(line).length >= 4 && (!code || (scripts.length === 1 && scripts[0] === code));
}
const sameWords = (a, b) => style.tokens(a).join(' ') === style.tokens(b).join(' ');
/** The same words with more marks, or the line itself when the model changed a word. */
async function fuller(me, line) {
  const made = (await ask(me, 'Add commas and full stops to this spoken line where a person would breathe. Keep every word and its order. Reply with only the line.', line, 200, W.READER))
    .trim().replace(/^["“”]+|["“”]+$/g, '');
  return sameWords(made, line) ? made : line;
}

/** Says lines the way a call would. */
function speaker(me, mix) {
  const voice = me.voice(mix);
  if (!voice) throw new Refused(409, 'Record your voice first, under My voice.');
  return {
    take: voice.take, id: voice.id,
    say: (text) => spoken(me, talk.speakable(text), voice.id, talk.voiceLanguage(text, mix), VOICE_PACE),
    play: (made, text, mine) => perform(me, made, text, mine, mix, voice.id),
  };
}
/** One line both ways, or null if nobody could hear a difference. */
async function pair(me, voice, mine, what, other, line) {
  const theirs = { ...mine, [what]: other };
  let now, next;
  if (what !== 'marks') { // one reading, so nothing else differs
    const raw = await voice.say(line);
    now = voice.play(raw, line, mine); next = voice.play(raw, line, theirs);
    if (what === 'pause' && Math.abs(now.length - next.length) < 800) return null; // a tenth of a second
  } else {
    const text = other === 'light' ? line.replace(/,(?=\s)/g, '') : await fuller(me, line);
    if (text === line) return null;
    const [a, b] = await Promise.all([voice.say(line), voice.say(text)]);
    now = voice.play(a, line, mine); next = voice.play(b, text, theirs);
  }
  return now.length && next.length ? { what, line, now: wav(now), new: wav(next) } : null;
}

const number = (form, name) => (form.has(name) && form.get(name) !== '' ? Number(form.get(name)) : undefined);
/** The settings asked for, checked. What wasn't sent stays as it is. */
function wanted(form, mine) {
  const now = Object.fromEntries(['melody', 'pitch', 'pace', 'volume'].map((k) => [k, mine[k]]));
  for (const k of Object.keys(now)) {
    const v = number(form, k);
    if (v === undefined || v === now[k]) continue;
    if (!ALL[k].includes(v)) throw new Refused(400, 'Bad setting');
    now[k] = v;
  }
  return now;
}
const mixOf = (form) => String(form.get('mix') ?? '').slice(0, 80);
const audio = (ulaw) => new Response(wav(ulaw), { headers: { 'content-type': 'audio/wav' } });
const careful = async (me, work) => {
  try { return await work(); } catch (e) { if (e instanceof Refused) throw e; me.log('sample failed', e); throw new Refused(502, "Couldn't play that. Try again."); }
};

const routes = {
  'GET ': (me, { query }) => {
    const mix = query.get('mix') ?? '', { melody, pitch, pace, volume, tests, shown, take, ...rest } = me.rhythm(mix), voice = me.voice(mix);
    return { melody, pitch, pace, volume, tests, shown: shown.length, settled: settled({ melody, pitch, pace, ...rest }), stale: Boolean(tests && voice && voice.take !== take) };
  },
  /** A blind test: up to nine pairs, in random order, each with its two sides shuffled. */
  'POST /test': async (me, { form }) => {
    const mix = mixOf(form), voice = speaker(me, mix);
    let mine = me.rhythm(mix);
    // what lost in another voice may win in this one. And with all compared, go round again, since ears and voices change
    if (voice.take !== mine.take || settled(mine)) mine = { ...mine, lost: [] };
    const tested = Object.fromEntries(Object.keys(STEPS).map((w) => [w, rival(mine, w)]).filter(([, o]) => o !== undefined).slice(0, AT_ONCE));
    const asked = shuffle(String(form.get('moments') ?? '').split('\n').map((m) => m.trim().slice(0, 80)).filter(Boolean)).slice(0, 9);
    const made = await aFewAtATime(asked.map((m) => () => answer(me, mix, `(${m})`)));
    const lines = shuffle([...new Set(made.filter((m) => typeof m === 'string' && fit(m, mix)))]);
    if (lines.length < PAIRS) throw new Refused(502, "Couldn't get enough lines. Try again.");
    // a different line for each pair while they last, since hearing one six times wears thin
    const jobs = Object.entries(tested).flatMap(([w, o], i) => Array.from({ length: PAIRS }, (_, n) => [w, o, lines[(i * PAIRS + n) % lines.length]]));
    const found = await aFewAtATime(jobs.map((j) => () => pair(me, voice, mine, ...j)));
    if (found.filter((p) => p instanceof Error).length > jobs.length / 2) throw new Refused(502, "Couldn't make the clips. Try again.");
    // a way that can't be told apart from now isn't worth asking about again
    const silent = Object.keys(tested).filter((w) => found.filter((p, i) => p === null && jobs[i][0] === w).length >= CLEAR);
    const pairs = shuffle(found.filter((p) => p && !(p instanceof Error) && !silent.includes(p.what)));
    mine = { ...mine, lost: [...mine.lost, ...silent.map((w) => [w, tested[w]])] };
    for (const w of silent) delete tested[w];
    if (!pairs.length) {
      save(me, mix, { lost: mine.lost, take: voice.take });
      throw new Refused(409, "You couldn't hear a difference between these. Try again for others.");
    }
    const id = crypto.randomUUID(), first = pairs.map(() => (crypto.getRandomValues(new Uint8Array(1))[0] & 1 ? 'now' : 'new'));
    me.data.test = { id, mix, mine, take: voice.take, tested, pairs: pairs.map((p, i) => ({ what: p.what, first: first[i] })) };
    me.keep('test');
    return {
      id, teach: lines.slice(0, 3),
      pairs: pairs.map((p, i) => ({
        text: p.line.replace(/[,.!?।]+(?=\s|$)/g, ''), // without marks, which would give it away
        a: base64(p[first[i]]), b: base64(p[first[i] === 'now' ? 'new' : 'now']),
      })),
    };
  },
  /** votes is a, b or - for each pair, in order. */
  'POST /result': async (me, { form }) => {
    const s = me.data.test, votes = String(form.get('votes') ?? '');
    if (!s || s.id !== form.get('id')) throw new Refused(404, 'This test has ended. Start a new one.');
    if (votes.length > s.pairs.length || /[^ab-]/.test(votes)) throw new Refused(400, 'Bad votes');
    me.data.test = null; me.keep('test');
    const [now, changed] = decide(s.mine, s.tested, [...votes].map((v, i) => [s.pairs[i].what, v === '-' ? 0 : (v === 'a') === (s.pairs[i].first === 'new') ? 1 : -1]));
    save(me, s.mix, { ...now, take: s.take, tests: me.rhythm(s.mix).tests + 1 });
    for (const text of changed) await me.tell('voice', `${text} in ${s.mix || 'English'}. You picked it by ear.`);
    return { changed, settled: settled(me.rhythm(s.mix)) };
  },
  /** Sample lines in this mix's language with these settings, before it is kept. */
  'POST /hear': (me, { form }) => careful(me, async () => {
    const mix = mixOf(form), now = me.rhythm(mix), mine = { ...now, ...wanted(form, now) }, voice = speaker(me, mix);
    const lines = W.LINES[W.CODES[talk.language(mix)] ?? 'en-IN'], text = `${lines[0]} ${lines[3]}`, key = `${voice.id} ${mix}`;
    let made = me.samples.get(key); // moving a control plays the same reading at once
    if (!made) {
      made = await voice.say(text);
      me.samples.set(key, made);
      if (me.samples.size > 6) me.samples.delete(me.samples.keys().next().value);
    }
    return audio(voice.play(made, text, mine));
  }),
  /** The owner's own choice of tone, speed and volume for a mix, from the next line she speaks. */
  'POST /tone': async (me, { form }) => {
    const mix = mixOf(form), now = me.rhythm(mix), next = wanted(form, now), moved = Object.keys(next).filter((k) => next[k] !== now[k]);
    const changed = moved.map((k) => said(k, now[k], next[k]));
    save(me, mix, { ...next, lost: now.lost.filter(([w]) => !moved.includes(w)) });
    for (const text of changed) await me.tell('voice', `${text} in ${mix || 'English'}. You set it.`);
    return { changed };
  },
  /** A line with the owner's own pauses, to hear before keeping it. */
  'POST /say': (me, { form }) => careful(me, async () => {
    const mix = mixOf(form), mine = me.rhythm(mix), text = String(form.get('text') ?? '').trim().slice(0, 200), voice = speaker(me, mix);
    return audio(voice.play(await voice.say(text), text, mine));
  }),
  /** Keep a line with the pauses where the owner put them. */
  'POST /teach': (me, { form }) => {
    const mix = mixOf(form), text = talk.clean(form.get('text'), 200);
    if (!text) throw new Refused(400, 'Empty line');
    const shown = [...me.rhythm(mix).shown.filter((t) => !sameWords(t, text)), text].slice(-MOST_SHOWN);
    save(me, mix, { shown });
    return { shown: shown.length };
  },
  'DELETE ': (me, { query }) => { delete me.data.rhythm[query.get('mix') ?? '']; me.keep('rhythm'); return { ok: true }; },
};
export const rhythm = (me, method, path, about) => routes[`${method} ${path}`]?.(me, about);
