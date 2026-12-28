/** Keeps one call: its sound, its lines, and the receipt written from them once it ends. */
import * as W from './words.js';
import * as sound from './sound.js';
import * as store from './store.js';
import { ask } from './sarvam.js';
import { agrees } from './loop.js';
import { PRACTICE } from './practice.js';
import { calendar, lineLanguage, readReply } from './notes.js';
import { isObject, objectIn, today } from './talk.js';

const TOO_FLAT = 7; // semitones. Below this a line sounds read out

/** Sound that grows as it comes in. */
class Tape {
  all = new Uint8Array(1 << 20).fill(0xff); // silence in mu-law
  length = 0;
  #room(size) { if (size > this.all.length) { const more = new Uint8Array(Math.max(size, this.all.length * 2)).fill(0xff); more.set(this.all); this.all = more; } }
  add(bytes) { this.#room(this.length + bytes.length); this.all.set(bytes, this.length); this.length += bytes.length; }
  reach(size) { this.#room(size); this.length = Math.max(this.length, size); }
  cut(size) { if (size < this.length) { this.all.fill(0xff, size, this.length); this.length = size; } }
  get bytes() { return this.all.subarray(0, this.length); }
}

/** Both sides on one clock: how much of the other side has arrived. */
export class Recording {
  theirs = new Tape(); mine = new Tape(); lines = []; began = null; saidAt = 0; started = Date.now();
  constructor(person, mix) { this.id = person.call || crypto.randomUUID(); this.person = person; this.mix = mix; }
  get now() { return Math.floor(this.theirs.length / 8); } // ms
  heard(bytes) { this.theirs.add(bytes); }
  /** What goes to the phone line: her voice, or the order to stop it. */
  sent(message, bytes) {
    if (message.event === 'clear') this.mine.cut(this.theirs.length);
    else if (message.event === 'media') {
      if (this.mine.length < this.theirs.length) { this.mine.reach(this.theirs.length); this.saidAt = this.now; }
      this.mine.add(bytes);
    }
  }
  line(text, final, auto) {
    this.began ??= this.now;
    if (!final) return;
    this.lines.push({ n: this.lines.length, who: auto ? 'Them' : 'Heard', text, at: this.began, feeling: '' });
    this.began = null;
  }
  said(text, feeling) { this.lines.push({ n: this.lines.length, who: 'Maya', text, at: this.saidAt, feeling }); }
  /** They talked over Maya: keep only what was heard of her last line. */
  cut(said) { const mine = this.lines.findLast((l) => l.who === 'Maya'); if (mine) mine.text = said; }
}

/** The usual silence before Maya answers, in seconds, and how far her melody moves, in semitones. */
export function measure(rec) {
  const level = sound.levels(sound.fromUlaw(rec.theirs.bytes), 160), floor = Math.max(0.006, sound.percentile(level, 95) * 0.12);
  const waits = [], ranges = [], hers = rec.lines.filter((l) => l.who === 'Maya');
  rec.lines.slice(1).forEach((l, i) => {
    if (l.who !== 'Maya' || rec.lines[i].who === 'Maya') return;
    const start = Math.floor(l.at / 20), last = level.subarray(Math.max(0, start - 400), start).findLastIndex((v) => v > floor); // the last 8 seconds
    if (last >= 0) waits.push((Math.min(400, start) - last) * 0.02);
  });
  hers.forEach((l, i) => {
    const at = l.at * 8, piece = rec.mine.bytes.subarray(at, Math.min((hers[i + 1]?.at ?? Infinity) * 8, at + 64_000, rec.mine.length));
    const range = piece.length > 8000 ? sound.moves(sound.fromUlaw(piece), 8000) : 0;
    if (range) ranges.push(range);
  });
  const round = (v) => Math.round(v * 10) / 10;
  return { wait: waits.length ? round(sound.median(waits)) : null, range: ranges.length ? round(sound.mean(ranges)) : null };
}

export function readActions(reply) {
  const { actions } = objectIn(reply);
  return (Array.isArray(actions) ? actions : []).filter((a) => isObject(a) && ['me', 'them'].includes(a.who) && typeof a.what === 'string' && a.what.trim())
    .map((a) => ({ who: a.who, what: a.what.trim().slice(0, 120) })).slice(0, 5);
}
/** What the call was about. Empty when nobody said anything worth a receipt. */
async function writeReceipt(me, rec) {
  if (!rec.lines.some((l) => l.who !== 'Maya')) return {};
  const { person } = rec, said = rec.lines.slice(-150).map((l) => `${l.who === 'Maya' ? 'Me' : l.who}: ${l.text}`).join('\n');
  const reply = await ask(me, W.RECEIPT, `${calendar()}\nThem: ${person.name || 'not said'}, ${person.relationship || 'not said'}\n`
    + `Write each card's line in: ${lineLanguage(rec.mix)}, using English letters\nOpen cards: ${JSON.stringify(person.open ?? [])}\n\nThe call:\n${said}`, 900, W.READER);
  const { memory, cards } = readReply(reply, person.open ?? [], today().iso);
  return { summary: memory?.summary ?? '', feeling: memory?.feeling ?? '', actions: readActions(reply), cards };
}

/** After hanging up: print the receipt first, since the owner is waiting for it, then store and learn. */
export async function finish(me, rec, steps = []) {
  let receipt = {}, found = { wait: null, range: null };
  try { receipt = await writeReceipt(me, rec); } catch (e) { me.log('receipt failed', e); } // never the words
  me.publish({ type: 'receipt', call: rec.id, said: rec.lines.filter((l) => l.who === 'Maya').length, ...receipt });
  if (!rec.lines.length) return;
  try { found = measure(rec); } catch (e) { me.log('measuring failed', e); }
  await store.saveCall(me.env, me.id, {
    id: rec.id, started: rec.started, seconds: Math.floor(rec.now / 1000), mix: rec.mix, name: rec.person.practice ? `${rec.person.name.slice(0, 48)}${PRACTICE}` : rec.person.name, relationship: rec.person.relationship,
    receipt: { ...receipt, ...found, steps: steps.slice(0, 40) }, lines: rec.lines,
  }, sound.ulawWav(sound.mix(rec.theirs.bytes, rec.mine.bytes)));
  await me.job({ do: 'grade', call: rec.id, examples: rec.person.examples });
  await improve(me, rec, found);
}
/** Act on what the call showed, and tell the owner what changed. */
async function improve(me, rec, found) {
  const said = rec.lines.slice(-120).map((l) => `${l.who === 'Maya' ? 'Me' : 'Them'}: ${l.text}`).join('\n');
  if (!(found.range !== null && found.range < TOO_FLAT) && !(await agrees(me, W.UNEASY, said))) return;
  const now = me.data.voices.tuned[me.voice(rec.mix)?.take] ?? {};
  // one step livelier for everyday talk, never past the liveliest version of the owner's own recording
  const higher = Object.values(now).filter((m) => m.range > (now.everyday?.range ?? 99) + 0.3).sort((a, b) => a.range - b.range)[0];
  if (!higher) return;
  const old = now.everyday.range;
  now.everyday = { ...higher };
  me.keep('voices');
  await me.tell('voice', `She sounded flat on this call, so her everyday voice moves more now: ${higher.range.toFixed(0)} notes up and down, not ${old.toFixed(0)}.`, rec.id);
}
