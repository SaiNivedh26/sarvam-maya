/**
 * Writes replies for one call and speaks them in the owner's voice. A line is spoken when the owner taps it, or by itself
 * while the owner has Maya replying. Only text written here can be spoken.
 */
import * as W from './words.js';
import * as style from './style.js';
import * as talk from './talk.js';
import { Ear, sameWords } from './hearing.js';
import { chat, chatStream, promptly, spoken } from './sarvam.js';
import { MOODS, MOOD_MOVES, VOICE_PACE, moodOf, perform } from './delivery.js';

const LULL = 600; // ms of extra quiet after their last line before suggesting
const AUTO_LULL = 300; // Maya writes and voices her reply as soon as they stop, but holds it this long in case they go on
const UNFINISHED_LULL = 1000; // when their last word shows there is more to come
const ENOUGH_QUIET = 0.6; // seconds without a sound from them before Maya starts
const TALKED_OVER = 0.7; // seconds of their voice over hers before she stops and listens. An "ஆ" is not a wish to talk
const PICK_UP = 2500; // after a bare "mm", how long to leave the floor to them
const MOST_PICK_UPS = 2; // in a row, so she never talks on alone
const MOST_STRAIN = 2; // steps louder and slower she goes for someone who can't hear her
const GUESS_AFTER = 0.15; // seconds of quiet before a reply is drafted from the quick listener's words
const MOST_GUESSES = 3; // in one turn, for someone who stops and starts
const OPENING_WAIT = 1200; // after joining, before Maya picks the talk up herself

export const sleep = (ms) => new Promise((r) => setTimeout(r, Math.max(0, ms)));
const now = () => Date.now();

class Stopped extends Error {}
/** Work that can be called off: whatever it is waiting for, it stops there. */
class Task {
  constructor(work, log) {
    this.stop = new AbortController();
    this.signal = this.stop.signal;
    this.halt = new Promise((_, no) => { this.signal.addEventListener('abort', () => no(new Stopped())); });
    this.halt.catch(() => {});
    this.done = false;
    this.finished = Promise.resolve().then(() => { this.check(); return work(this); })
      .catch((e) => { if (!(e instanceof Stopped) && !this.signal.aborted) log(e); }).finally(() => { this.done = true; });
  }
  check() { if (this.signal.aborted) throw new Stopped(); }
  async on(promise) { const v = await Promise.race([promise, this.halt]); this.check(); return v; }
  wait(ms) { return this.on(sleep(ms)); }
  cancel() { this.stop.abort(); }
}
/** Something being filled while it is read. */
class Queue {
  items = []; waiting = [];
  put(x) { const w = this.waiting.shift(); if (w) w(x); else this.items.push(x); }
  get() { return this.items.length ? Promise.resolve(this.items.shift()) : new Promise((r) => this.waiting.push(r)); }
}

export class Assistant {
  /** [send] is the line to the phone. [person] is who is on this call. */
  constructor(me, person, send) {
    Object.assign(this, { me, person, send });
    this.publish = me.publish;
    this.lines = []; this.suggestions = []; this.setId = 0;
    this.speaking = false; this.auto = false; this.feeling = '';
    this.saying = ''; // the line being spoken
    this.turns = 0; this.answered = 0; // their turns, and how many have had a reply
    this.speakTask = null; this.nextTask = null; this.cutTask = null;
    this.joined = W.JOINED; // Maya always comes in after the owner has picked up and talked
    this.opening = ''; // a line ready to say if nobody speaks once she is in
    this.ended = 0; this.began = 0; // when they last stopped, and when the line being heard started
    this.ear = new Ear();
    this.picks = 0; // times she picked the talk up by herself since they last said something
    this.playingFrom = 0; this.sent = 0; // when this line started playing, and how much of it was sent
    this.onSaid = () => {}; this.onCut = () => {}; // told what was really said
    this.unfinished = ''; // a line they made a sound over, still to be said
    this.again = false; // whether the line playing is one being finished
    this.live = ''; this.guess = null; this.guesses = 0; // what the quick listener heard of this turn, and a reply already being made to it
    this.warm = null; this.warming = new AbortController(); // the opening, already voiced
    this.strain = 0; this.rates = [];
    this.stats = { replies: 0, waits: [], steps: [] }; // steps: where the time of each reply went, in ms. Never words
  }
  get mix() { return this.person.mix || this.me.data.profile.mix || ''; }
  task(work, what) {
    const t = new Task(work, (e) => this.me.log(what, e));
    t.finished.then(() => { if (this.speakTask === t) { this.speakTask = null; this.speaking = false; } }); // it broke before the line was out
    return t;
  }
  options(signal, extra) { return { model: W.MODEL, max: 250, top_p: 0.95, signal, ...extra }; }
  prompt(shape, extra) { return talk.prompt(this.me, { person: this.person, lines: this.lines, mix: this.mix, shape, joined: this.joined + this.listener(), ...extra }); }
  listener() { return style.listener(this.lines.filter((l) => l.startsWith('Them: ')).map((l) => l.slice(6))); }

  /** Before the calls are merged: have a first line ready. Nobody is listened to yet. */
  async prepare() {
    this.joined = talk.fill(W.JOINED, { ago: '' });
    try {
      const [system] = this.prompt(W.ONE, { lines: [] });
      const reply = await chat(this.me, [system, { role: 'user', content: W.OPENING }], { model: W.MODEL, max: 60, limit: 8000 });
      const line = talk.cleanLine(talk.splitFeeling(reply)[1]);
      if (line && !W.HOW_ARE_YOU.test(line) && !talk.spelledOut(line, this.mix) && talk.words(line).length <= 9) this.opening = talk.loosen(this.me, line, this.mix);
    } catch (e) { this.me.log('no opening line', e); }
    this.warmUp();
  }
  /** A voice is slowest the first time it is used, so use each of hers once now. The opening is kept for when it is needed. */
  warmUp() {
    const { signal } = this.warming, used = new Set([this.me.voice(this.mix)?.id]);
    if (this.opening) this.voice(this.opening, this.mix, '', (this.warm = { text: this.opening, sound: new Queue() }).sound, signal);
    const line = this.opening || 'Hello.';
    for (const [feeling] of Object.values(MOODS)) {
      const voice = feeling && this.me.voice(this.mix, feeling);
      if (!voice || used.has(voice.id)) continue;
      used.add(voice.id);
      spoken(this.me, talk.speakable(line), voice.id, talk.voiceLanguage(line, this.mix), VOICE_PACE, signal).catch(() => {}); // it will only be slower
    }
  }
  start(talked) {
    if (talked > 0) this.joined = talk.fill(W.JOINED, { ago: ` for about ${talked} seconds` });
    // they were left on hold, so if they wait for us, pick the talk up. If they speak first, answer that
    this.nextTask = this.task(async (t) => {
      await t.wait(OPENING_WAIT);
      if (this.auto && this.opening && !this.lines.length) {
        this.suggestions = [this.opening];
        this.speak(++this.setId, 0);
      } else if (!this.auto) await this.suggest(t, 0);
    }, 'opening failed');
  }

  /** What was said. New speech cancels a pending reply. */
  heard({ text, final }) {
    if (final) this.live = '';
    if (this.speaking && talk.isEcho(text, this.saying)) return;
    const filler = talk.onlyFiller(text), size = talk.words(text).length;
    if (this.speaking && this.auto && size >= 2 && !filler) this.cut(); // they are talking over her: let them
    if (!(filler && this.auto)) this.nextTask?.cancel(); // an "mm" after a question doesn't take the question back
    this.began ||= now();
    if (!final) return;
    this.guesses = 0;
    if (this.guess && !sameWords(this.guess.text, text)) this.dropGuess();
    const took = (now() - this.began) / 1000 - 0.2; // captions start about 0.2 s later than they end
    if (took > 0.6 && size >= 3) this.rates.push(talk.syllables(text) / took);
    this.began = 0;
    const missed = talk.missedIt(text);
    if (this.auto && missed && this.lines.some((l) => l.startsWith('You: '))) this.strain = Math.min(MOST_STRAIN, this.strain + 1);
    // with the owner's mic muted, every line is the other person's
    this.lines.push(`${this.auto ? 'Them' : 'Heard'}: ${text}`);
    if (this.guess) this.guess.line = this.lines.at(-1);
    this.ended = now(); this.lagged = this.lag ?? 0; this.late = Math.min(9999, Math.round(this.ear.quiet * 1000)); // how long after their last sound this came
    const reply = () => { this.turns++; this.picks = 0; this.next((t) => this.reply(t)); };
    if (!this.auto) { this.turns++; this.next((t) => this.suggest(t, LULL)); }
    else if (this.unfinished && !filler && !missed) { this.unfinished = ''; reply(); } // real words: answer those instead
    else if (this.unfinished) this.finishLine();
    else if (filler && this.nextTask && !this.nextTask.done) { /* the answer to what they said before it is on its way */ }
    else if (!(filler && this.answered === this.turns) || talk.asked(this.lines)) reply();
    else if (!this.speaking) this.pickUp(); // an "mm" leaves the floor open: they may go on, so give them time
  }
  next(work) { this.nextTask?.cancel(); this.nextTask = this.task(work, 'reply failed'); }

  /** The live sound of the call, 20 ms at a time. Maya stops as soon as they really talk over her. */
  hearing(sound) {
    this.ear.feed(sound, this.speaking);
    if (this.speaking && this.auto && this.ear.burst >= TALKED_OVER) { this.ear.burst = 0; this.cut(); }
    if (this.live && !this.guess && this.auto && !this.speaking && this.ear.quiet >= GUESS_AFTER) this.guessNow();
  }
  /** Words from the quick listener, a moment before the careful one has them. */
  ahead(text) {
    if (this.speaking && talk.isEcho(text, this.saying)) return;
    this.live = `${this.live} ${text}`.trim();
    this.dropGuess(); // there was more to come
  }
  /** They have gone quiet: start on the reply to what they said so far. Nothing is heard of it unless that was all. */
  guessNow() {
    const text = this.live;
    if (this.guesses >= MOST_GUESSES || this.unfinished || talk.onlyFiller(text) || talk.missedIt(text) || W.UNFINISHED.test(text)) return;
    this.guesses++;
    const guess = this.guess = { text, draft: null };
    guess.task = this.task(async (t) => {
      guess.draft = this.draft(t, [...this.lines, `Them: ${text}`]);
      await t.halt; // it lives until the reply is out, or it is dropped
    }, 'draft failed');
  }
  dropGuess() { this.guess?.task.cancel(); this.guess = null; }
  /** Unused marker */
  _() {  }
  cut() {
    if (this.cutTask && !this.cutTask.done) return;
    const said = this.heardOfLine();
    this.unfinished = this.again || !said.endsWith('–') ? '' : this.saying;
    const old = this.speakTask;
    this.cutTask = this.task(() => old?.finished, 'cut failed');
    this.stop();
    const mine = this.lines.findLastIndex((l) => l.startsWith('You: '));
    if (mine >= 0 && this.lines[mine] === `You: ${this.saying}`) { this.lines[mine] = `You: ${said}`; this.onCut(said); }
    else if (said) this.lines.push(`You: ${said}`);
    if (!this.nextTask || this.nextTask.done) {
      if (this.unfinished) this.finishLine();
      else this.pickUp(); // it may have been a cough. Real words cancel this
    }
  }
  /** They only made a sound over her, or didn't catch it, so what she was saying still stands: say it once more. */
  finishLine() {
    const line = this.unfinished;
    this.next(async (t) => {
      if (this.cutTask) await t.on(this.cutTask.finished);
      await this.quiet(t);
      if (!this.auto || this.speaking) return;
      this.floor(t, line);
      this.again = true; this.answered = this.turns; this.unfinished = '';
      await this.say(t, line);
    });
  }
  /** Take the floor: from here new speech no longer cancels this; only talking over her or Stop AI does. */
  floor(task, line = '') {
    this.speakTask = task;
    if (this.nextTask === task) this.nextTask = null;
    this.speaking = true; this.saying = line; this.ear.burst = 0; this.playingFrom = now(); this.sent = 0;
  }
  /** Never start while they are making a sound. Their words cancel this; steady noise can't stop her for good. */
  async quiet(t) { for (let i = 0; i < 200 && this.ear.quiet < ENOUGH_QUIET; i++) await t.wait(20); }
  /** The part of the line that had been played, judged by time. */
  heardOfLine() {
    const all = talk.words(this.saying), part = ((now() - this.playingFrom) * 8) / Math.max(this.sent, 1);
    return all.slice(0, Math.max(1, Math.round(all.length * part))).join(' ') + (part >= 1 ? '' : ' –');
  }
  pickUp() {
    if (this.picks >= MOST_PICK_UPS) return;
    this.picks++; this.turns++;
    this.next((t) => this.reply(t, PICK_UP));
  }

  /** Write a reply to these lines, and voice each sentence as soon as it is written. */
  draft(t, lines) {
    const { mix } = this, d = { parts: [], step: {}, feeling: '', written: false, failed: null, more: () => {} }; // parts: each sentence and its sound
    const { parts, step } = d, again = talk.asked(lines); // two questions running sounds like an interview
    const mark = (name) => { step[name] ??= now(); };
    d.changed = () => new Promise((r) => { d.more = r; });
    mark('begun');
    const tidy = async (text) => {
      let line = talk.cleanLine(text);
      if (line && talk.spelledOut(line, mix)) line = await inScript(this.me, line, mix, t.signal);
      if (line) line = talk.loosen(this.me, line, mix);
      line = talk.dropHowAreYou(line) || (parts.length ? '' : line);
      const mine = [...lines, ...parts.map((p) => 'You: ' + p.text)];
      return line ? talk.easeNames(talk.easePetWords(line, mine), mine, this.person) : '';
    };
    const add = (text) => { const sound = new Queue(); parts.push({ text, sound }); mark('line'); this.voice(text, mix, d.feeling, sound, t.signal, mark); d.more(); };
    const write = async () => {
      let reply = '', taken = 0, said;
      for await (const piece of chatStream(this.me, this.prompt(W.ONE, { lines, again }), this.options(t.signal))) {
        reply += piece; mark('word');
        [d.feeling, said] = talk.splitFeeling(reply);
        // the first sentence goes to the voice while the rest is still being written
        const lead = said.length - said.trimStart().length, first = !taken && reply.includes('\n') && /^(.+?[.!?।]+)\s+(?=\S)/s.exec(said.trimStart());
        if (first && first[1].length > 5) {
          const text = await tidy(first[1]);
          if (text) { taken = lead + first[0].length; add(text); }
        }
      }
      [d.feeling, said] = talk.splitFeeling(reply);
      let rest = said.slice(taken).trim();
      // with something said already, a lone question at the end can go
      if (again) rest = parts.length && rest.endsWith('?') && !/[.!]\s/.test(rest) ? '' : talk.dropQuestion(rest);
      const text = rest && await tidy(rest);
      if (text) add(text);
    };
    write().catch((e) => { d.failed = e; }).finally(() => { d.written = true; d.more(); });
    return d;
  }
  /**
   * Answer the turn that just ended. Writing and voicing start at once and overlap, and the sound is held until it is
   * clear they have finished. New speech before that cancels all of it, so they never notice.
   */
  async reply(t, hold = 0) {
    for (let i = 0; i < 200 && this.speaking; i++) await t.wait(100); // never cut off the reply that is still playing
    if (!this.lines.length || (this.turns === this.answered && this.answered > 0)) return; // answer each turn once
    const { turns, mix } = this, started = now(), heardAt = this.ended || started, stopped = heardAt - (this.late ?? 0);
    // the reply begun while their words were being checked, or a new one
    const early = !hold && this.guess?.draft && this.lines.at(-1) === this.guess.line ? this.guess : null;
    if (early) this.guess = null; else this.dropGuess();
    const d = early?.draft ?? this.draft(t, [...this.lines]), { parts, step } = d;
    const lastLine = this.lines.at(-1);
    try {
      while (!parts.length && !d.written) await t.on(d.changed());
      if (!parts.length) { if (d.failed) throw d.failed; return; }
      let head = await t.on(parts[0].sound.get()); // the first sound is ready
      await sleep(1); step.ready = now(); // the clock here stands still while working
      const lull = hold || (W.UNFINISHED.test(lastLine) ? UNFINISHED_LULL : AUTO_LULL);
      await t.wait((hold ? started : heardAt) + lull - now());
      await this.quiet(t);
      if (!this.auto) return;
      this.floor(t);
      this.answered = turns; this.unfinished = ''; this.again = false;
      this.feel(d.feeling);
      this.suggestions = [];
      this.publish({ type: 'suggestions', id: ++this.setId, items: [] });
      this.stats.replies++; this.stats.waits.push(now() - heardAt);
      if (!hold) this.stats.steps.push({ early: Boolean(early), lag: this.lagged ?? 0, heard: this.late ?? 0, ...Object.fromEntries(Object.entries({ ...step, out: now() }).map(([k, at]) => [k, at - stopped])) }); // ms since their last sound
      const said = [];
      let sent = false;
      for (let at = 0; ; at++) {
        while (at === parts.length && !d.written) await t.on(d.changed());
        if (at === parts.length) break;
        const { text, sound } = parts[at];
        this.saying = [...said, text].join(' ');
        let audio = head ?? await t.on(sound.get());
        head = null;
        if (!audio) continue;
        if (sent) this.play(new Uint8Array(Math.round(8 * 0.7 * this.me.rhythm(mix).pause)).fill(0xff)); // voiced apart, so without a pause of their own
        this.play(audio);
        sent = true;
        said.push(text);
      }
      this.said(said.join(' '), sent);
    } finally {
      t.cancel(); early?.task.cancel(); // whatever is still being written or voiced
    }
  }
  feel(feeling) {
    if (feeling === this.feeling) return;
    this.feeling = feeling;
    this.publish({ type: 'feeling', value: feeling });
  }

  /** Three lines for the owner to pick from. */
  async suggest(t, wait) {
    await t.wait(wait);
    if (this.auto) return this.reply(t); // switched on while waiting
    const set = this.setId + 1;
    let reply = '', items = [];
    for await (const piece of chatStream(this.me, this.prompt(W.THREE), this.options(t.signal))) {
      t.check();
      const ready = talk.suggestionsIn(reply += piece).map((l) => talk.loosen(this.me, l, this.mix));
      if (ready.length > items.length) { // show each line as soon as it is complete
        this.suggestions = items = ready; this.setId = set;
        this.publish({ type: 'suggestions', id: set, items });
      }
    }
    t.check();
    if (this.lines.length) this.feel(talk.splitFeeling(reply)[0]); // nothing to go by before they speak
  }

  // ----- speaking -----
  speak(set, index) {
    if (set !== this.setId || !(index in this.suggestions)) return;
    const line = this.suggestions[index];
    this.stop();
    const t = this.task((task) => this.say(task, line), 'speaking failed');
    this.floor(t, line);
  }
  /** One whole line: something the owner tapped, the opening, or one being finished. */
  async say(t, text) {
    const warm = this.warm?.text === text ? this.warm.sound : null;
    this.warm = null;
    let audio = warm && await t.on(warm.get());
    if (!audio) {
      const sound = new Queue();
      this.voice(text, this.mix, this.feeling, sound, t.signal);
      audio = await t.on(sound.get());
    }
    if (audio) this.play(audio);
    this.said(text, Boolean(audio));
  }
  /** Puts the sound of a line into [out], or null when it could not be made. */
  async voice(text, mix, feeling, out, signal, mark = () => {}) {
    try {
      const voice = this.me.voice(mix, feeling);
      if (!voice) this.publish({ type: 'status', text: 'No cloned voice saved' });
      const mine = this.me.rhythm(mix);
      // the pace given in her settings, for how they seem, how fast they talk, and whether they hear her
      const pace = Math.round(mine.pace * (W.FEELINGS[feeling] ?? 1) * style.paceFor(this.rates) * 0.94 ** this.strain * 100) / 100;
      const volume = Math.max(mine.volume, Math.min(-11, mine.volume + 2 * this.strain));
      const late = 500 + 40 * talk.syllables(text); // ms. A line usually takes half of this
      for (let tries = 0; voice && tries < 2 && !signal.aborted; tries++) {
        try {
          const made = await promptly((s) => spoken(this.me, talk.speakable(text), voice.id, talk.voiceLanguage(text, mix), VOICE_PACE, s), late, AbortSignal.any([signal, AbortSignal.timeout(15_000)]));
          if (signal.aborted) return;
          mark('voice');
          return out.put(perform(this.me, made, text, { ...mine, pace, volume }, mix, voice.id, MOOD_MOVES[moodOf(feeling)] ?? 0));
        } catch (e) { if (!signal.aborted) this.me.log('voice failed', e); }
      }
    } catch (e) { this.me.log('voice failed', e); }
    out.put(null);
  }
  play(audio) {
    this.sent += audio.length;
    for (let at = 0; at < audio.length; at += 8000) {
      this.send({ event: 'media', media: { payload: btoa(String.fromCharCode(...audio.subarray(at, at + 8000))) } }, audio.subarray(at, at + 8000));
    }
  }
  said(text, sent) {
    if (!sent) { this.speaking = false; this.publish({ type: 'status', text: 'Could not speak that line' }); return; }
    this.lines.push(`You: ${text}`);
    this.onSaid(text);
    this.publish({ type: 'transcript', speaker: 'You (AI)', text, final: true });
    this.send({ event: 'mark', mark: { name: 'spoken' } }); // echoed once the sound has really been played
    this.speakTask = null;
  }
  played() { if (!this.speakTask || this.speakTask.done) this.speaking = false; }
  /** Stop speaking, and empty what the phone line still has to play. */
  stop() {
    this.speakTask?.cancel(); this.speakTask = null;
    if (this.speaking) { this.speaking = false; this.send({ event: 'clear' }); }
  }
  /** The owner's Stop AI: no more replies by herself, nothing pending, silence now. */
  stopAi() { this.auto = false; this.dropGuess(); this.nextTask?.cancel(); this.stop(); }
  close() { this.warming.abort(); this.dropGuess(); for (const t of [this.nextTask, this.speakTask, this.cutTask]) t?.cancel(); }
}

/** The same line with its Indian words back in their own script. Rare, so it may take half a second. */
export async function inScript(me, line, mix, signal) {
  const name = talk.language(mix);
  try {
    const made = await chat(me, [{
      role: 'user', content: `Rewrite this line with every ${name} word in ${name} script and every English word left in English letters. `
        + `Change nothing else. Reply with only the line.\n${line}`,
    }], { model: W.MODEL, max: 200, temperature: 0, limit: 4000, signal });
    return talk.cleanLine(made) || line;
  } catch (e) { me.log('script fix failed', e); return line; }
}
/** What Maya would say to one line outside any call, for testing her (loop.js). */
export async function answer(me, mix, them, trying = []) {
  const lines = [`Them: ${them}`];
  const reply = await chat(me, talk.prompt(me, { profile: { mix, relationship: 'Friend' }, lines, mix, shape: W.ONE, trying }), { model: W.MODEL, max: 250, top_p: 0.95, limit: 40_000 });
  let line = talk.cleanLine(talk.splitFeeling(reply)[1]);
  if (talk.spelledOut(line, mix)) line = await inScript(me, line, mix);
  return talk.easePetWords(talk.loosen(me, line, mix), lines);
}
