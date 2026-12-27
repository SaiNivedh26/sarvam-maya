/**
 * How the owner says things, not only which words: Maya's voice is built from their real talk. The clone copies the
 * performance of its recording but plays it back flatter, so every take is tuned: its melody is widened just enough that
 * what comes out moves as much as the owner does. Each mood gets its own version.
 */
import * as sound from './sound.js';
import * as sarvam from './sarvam.js';
import { LINES } from './words.js';
import { syllables } from './talk.js';

export const RATE = 24000;
export const ENOUGH = 7, MOST = 14; // seconds of one mood that make a take. Sarvam wants 10 to 15 and refuses under 5
const WIDER = [1, 1.4, 1.8, 2.2]; // how much bigger the melody of the recording is made
// semitones between the low and high end of a line. A flat read of 6 is what people call robotic
const RANGE = { everyday: [8.5, 10.5], lively: [10.5, 13], soft: [6.5, 8.5] };
export const MOODS = { everyday: [], lively: ['happy', 'excited'], soft: ['sad', 'lonely', 'worried', 'tired', 'upset', 'loving'] };
export const MOOD_MOVES = { lively: 2, soft: -1.5 }; // semitones more or less movement than everyday talk
export const moodOf = (feeling) => Object.keys(MOODS).find((m) => MOODS[m].includes(feeling)) ?? 'everyday';

// ----- a line on a call -----
/**
 * The speed every line is asked for. Asked for another, the voice performs the line anew: at 1.4 it comes back over a
 * semitone lower. So all of her speed is made here, from one reading, and her tone stays where it is.
 */
export const VOICE_PACE = 1.15;
const DRIFT = 0.3; // how much of a line's own height above or below her usual voice is kept
const READINGS = 12, LEAST_READINGS = 4; // lines that settle how fast a voice usually talks
const EVEN = 0.07; // a line this much faster or slower than asked is just life
/**
 * How much to stretch a line so she keeps the speed that was asked for: the voice rushes some lines and drags others.
 * [who] is a voice in one mix. Its own first lines say what its usual speed is, so no language needs a number here.
 */
export function even(me, x, text, pace, who) {
  const beats = syllables(text), long = sound.talking(x, sound.SPEECH).length * 0.02;
  if (beats < 5 || long < 0.4) return 1;
  const known = (me.data.speeds[who] ??= []);
  if (known.length < READINGS) { known.push(Math.round((beats / long / pace) * 100) / 100); me.keep('speeds'); }
  if (known.length < LEAST_READINGS) return 1;
  const off = beats / long / (sound.median(known) * pace);
  return Math.abs(off - 1) > EVEN ? Math.min(1.35, Math.max(0.8, off)) : 1;
}
/**
 * Where this line should sit, in Hz. The voice reads one line high and the next one low, which sounds like someone else.
 * Its own first lines say where it usually is, for any voice and language.
 */
export function steady(me, middle, who) {
  const known = (me.data.tones[who] ??= []);
  if (known.length < READINGS) { known.push(Math.round(middle * 10) / 10); me.keep('tones'); }
  const usual = sound.median(known), off = 12 * Math.log2(middle / usual);
  return usual * 2 ** ((Math.abs(off) > 9 ? off : off * DRIFT) / 12); // most of an octave out is a mistake in measuring
}
/** A spoken line, read at VOICE_PACE, the way a call plays it: her tone, speed, pauses and volume. [mine] is from me.rhythm(). */
export function perform(me, made, text, mine, mix, voice, mood = 0) {
  let x = sound.fromPcm(made);
  // her moods are other recordings of the same person, so they share the place her everyday voice has
  const slow = Math.max(0.6, even(me, x, text, VOICE_PACE, `${mix} ${voice}`) * (VOICE_PACE / mine.pace)), home = (middle) => steady(me, middle, `${mix} ${me.voice(mix)?.take}`);
  try { x = sound.reshape(x, sound.SPEECH, mine.melody + mood, mine.pitch, slow, home); } catch (e) { me.log('shaping failed', e); } // a flat line is better than none
  return sound.louder(tighten(sound.toUlaw(sound.resample(x, sound.SPEECH, 8000)), text, mine.pause), mine.volume);
}
/**
 * Takes the dead air out of a line. The voice pauses by itself where there is a comma or a full stop, and those pauses
 * stay: without them she recites. A line gets as many as it has marks, so a gap in the middle of a thought is still cut.
 */
export function tighten(ulaw, text, pause = 440) {
  const STEP = 160, KEEP = 7; // 20 ms, and 140 ms: longer between words sounds stuck
  const longest = Math.max(KEEP, Math.floor(pause / 20)), out = [];
  let quiet = 0, started = false, pauses = (text.match(/[,.!?।]+(?=\s+\S)/g) ?? []).length;
  for (let at = 0; at + STEP <= ulaw.length; at += STEP) {
    const frame = ulaw.subarray(at, at + STEP);
    // mu-law stores loudness upside down: the 7 low bits are 127 for silence and 0 for full scale
    if (frame.reduce((n, b) => n + 127 - (b & 127), 0) / STEP > 12) {
      if (quiet > KEEP && started) pauses--;
      started = true; quiet = 0;
    } else {
      quiet++;
      if (!started || quiet > (pauses > 0 ? longest : KEEP)) continue;
    }
    out.push(frame);
  }
  if (started && !quiet) out.push(ulaw.subarray(ulaw.length - (ulaw.length % STEP)));
  return sound.joinBytes(...out);
}

// ----- a recording, ready to be cloned -----
/**
 * Short pauses, ending at one. The voice copies the recording's long pauses, and a clip cut mid-sentence makes it repeat
 * or add words at the end of a line. Between words there is silence, so a TV or people nearby aren't copied there.
 */
export function tidyClip(bytes, keep = 0.2, longest = 14.5) {
  const wav = sound.readWav(bytes);
  if (!wav) return null;
  const { rate } = wav, step = Math.floor(rate / 50);
  const x = join(shorten(wav.x, rate, step, keep, longest));
  return { x: hush(x, step), rate };
}
const join = (list) => { const out = new Float64Array(list.reduce((n, p) => n + p.length, 0)); let at = 0; for (const p of list) { out.set(p, at); at += p.length; } return out; };
function shorten(x, rate, step, keep, longest) {
  const loud = sound.levels(x, step), top = Float64Array.from(loud).sort()[Math.floor(loud.length * 0.95)] ?? 0;
  const floor = Math.max(150 / 32768, top * 0.08), first = loud.findIndex((l) => l > floor), last = loud.findLastIndex((l) => l > floor);
  if (first < 0) return [x];
  let quiet = 0;
  const kept = [];
  for (let i = Math.max(0, first - 3); i < Math.min(loud.length, last + 6); i++) {
    quiet = loud[i] > floor ? 0 : quiet + 1;
    if (quiet <= keep * 50) kept.push(x.subarray(i * step, (i + 1) * step));
  }
  let out = join(kept);
  // Sarvam wants 10 to 15 seconds. Cut mid-speech, by the recording or by us: go back to the last pause
  const cut = out.length > longest * rate;
  out = out.subarray(0, Math.floor(longest * rate));
  if (cut || loud.at(-1) > floor) {
    for (let end = out.length - step; end > out.length / 2; end -= step) {
      if (sound.levels(out.subarray(end, end + step), step)[0] <= floor) { out = out.subarray(0, end); break; }
    }
  }
  return [out, new Float64Array(Math.floor(rate * 0.3))];
}
function hush(x, step) {
  const loud = sound.levels(x, step), floor = (Float64Array.from(loud).sort()[Math.floor(loud.length * 0.95)] ?? 0) * 0.12, out = x.slice();
  for (let i = 0; i < loud.length; i++) { // keep word edges
    if (!loud.subarray(Math.max(0, i - 4), i + 5).some((l) => l > floor)) out.fill(0, i * step, (i + 1) * step);
  }
  return out;
}

// ----- a take, tuned -----
const all = async (jobs, few = 5) => { // a few at a time; what fails is left out
  const out = [];
  let at = 0;
  await Promise.all(Array.from({ length: few }, async () => { while (at < jobs.length) { const i = at++; try { out[i] = await jobs[i](); } catch (e) { out[i] = e; } } }));
  return out;
};
export { all as aFewAtATime };

/** A version of this recording for each mood: {mood: {voice_id, range}}. The ones not chosen are deleted. */
async function tune(me, clip, language, pace) {
  const { x, rate } = clip, original = rate === RATE ? x : sound.resample(x, rate, RATE);
  const made = await all(WIDER.map((by) => () => sarvam.createVoice(me, sound.pcmWav(sound.widen(original, RATE, by), RATE), 'maya-tuned', language, false)));
  const ids = made.filter((v) => typeof v === 'string'), lines = LINES[language] ?? LINES['en-IN'], chosen = {};
  try {
    const heard = await all(ids.flatMap((v) => lines.map((l) => async () => sound.moves(sound.fromPcm(await sarvam.spoken(me, l, v, language, pace)), sound.SPEECH))));
    const range = {};
    ids.forEach((v, i) => { const r = heard.slice(i * lines.length, (i + 1) * lines.length); if (r.every((n) => typeof n === 'number') && sound.mean(r) > 0) range[v] = sound.mean(r); });
    const own = sound.moves(original, RATE);
    if (Object.keys(range).length) {
      for (const [mood, [low, high]] of Object.entries(RANGE)) {
        const aim = Math.min(Math.max(own, low), high);
        const best = Object.keys(range).reduce((a, b) => (Math.abs(range[b] - aim) < Math.abs(range[a] - aim) ? b : a));
        chosen[mood] = { voice_id: best, range: Math.round(range[best] * 10) / 10 };
      }
    }
  } finally {
    const used = new Set(Object.values(chosen).map((m) => m.voice_id));
    await all(ids.filter((v) => !used.has(v)).map((v) => () => sarvam.deleteVoice(me, v)));
  }
  return chosen;
}
/** Tune one of the owner's takes and use the result wherever that take is used. */
export async function tuneTake(me, voice, language, clip = null) {
  if (!clip) {
    const about = await sarvam.getVoice(me, voice);
    clip = sound.readWav(new Uint8Array(await (await fetch(about.reference_audio_url)).arrayBuffer()));
    if (!clip) throw new Error('the recording is not a plain WAV');
  }
  const made = await tune(me, clip, language, 1.15);
  if (!Object.keys(made).length) return;
  const old = me.data.voices.tuned[voice] ?? {};
  me.data.voices.tuned[voice] = made;
  me.keep('voices');
  await all([...new Set(Object.values(old).map((m) => m.voice_id))].map((v) => () => sarvam.deleteVoice(me, v)));
}

// ----- what the owner says aloud -----
const place = (me, id) => `users/${me.id}/spoken/${id}.wav`;
/** Save one spoken answer. A new answer to the same moment replaces the old one. */
export async function keepClip(me, bytes, mix, mood, about) {
  const clip = tidyClip(bytes);
  if (!clip || clip.x.length / clip.rate < 0.8) return false;
  const x = sound.resample(clip.x, clip.rate, RATE), id = crypto.randomUUID();
  await me.env.FILES.put(place(me, id), sound.pcmWav(x, RATE));
  const old = me.data.clips.filter((c) => about && c.mix === mix && c.about === about.slice(0, 160));
  me.data.clips = [...me.data.clips.filter((c) => !old.includes(c)), {
    id, mix, mood, about: about.slice(0, 160), at: Math.floor(Date.now() / 1000), seconds: Math.round((x.length / RATE) * 10) / 10, range: Math.round(sound.moves(x, RATE) * 10) / 10,
  }];
  me.keep('clips');
  if (old.length) await me.env.FILES.delete(old.map((c) => place(me, c.id)));
  return true;
}
export async function forgetClips(me, mix) {
  const gone = me.data.clips.filter((c) => !mix || c.mix === mix);
  if (gone.length) await me.env.FILES.delete(gone.map((c) => place(me, c.id)));
  me.data.clips = me.data.clips.filter((c) => !gone.includes(c));
  me.keep('clips');
}
export const seconds = (me, mix, mood) => me.data.clips.filter((c) => c.mix === mix && c.mood === mood).reduce((n, c) => n + c.seconds, 0);

/** Make her voice from what the owner has said aloud, and start using it. */
export async function rebuild(me, mix, mood, language) {
  // for a soft take the gentlest are right; otherwise the ones with the most life in them
  const clips = me.data.clips.filter((c) => c.mix === mix && c.mood === mood).sort((a, b) => (mood === 'soft' ? a.range - b.range : b.range - a.range));
  const pieces = [];
  let total = 0;
  for (const c of clips) {
    if (total + c.seconds > MOST) continue;
    const file = await me.env.FILES.get(place(me, c.id)), wav = file && sound.readWav(new Uint8Array(await file.arrayBuffer()));
    if (!wav) continue;
    const level = Math.sqrt(sound.mean([...wav.x].map((v) => v * v))) || 1;
    // the same loudness, however close the phone was
    pieces.push(wav.x.map((v) => Math.max(-0.7, Math.min(0.7, (v * 0.08) / level))), new Float64Array(RATE * 0.15));
    total += c.seconds;
  }
  if (total < ENOUGH) return;
  const x = join(pieces), made = await sarvam.createVoice(me, sound.pcmWav(x, RATE), 'maya-owner', language, true);
  const b = me.data.voices, old = Object.keys(b.takes).find((v) => b.takes[v].spoken && b.takes[v].mix === mix && b.takes[v].mood === mood);
  b.takes[made] = { mix, mood, consented_at: Math.floor(Date.now() / 1000), spoken: true };
  (b.use[mix] ??= {})[mood] = made;
  const stale = old ? [...new Set([...Object.values(b.tuned[old] ?? {}).map((m) => m.voice_id), old])] : [];
  if (old) { delete b.takes[old]; delete b.tuned[old]; }
  me.keep('voices');
  await all(stale.map((v) => () => sarvam.deleteVoice(me, v)));
  await tuneTake(me, made, language, { x, rate: RATE });
  await me.tell('voice', `Her ${mood} voice in ${mix} is now made from ${clips.length} things you said aloud, so she copies how you say them.`);
}
