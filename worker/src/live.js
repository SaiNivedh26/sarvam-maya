/**
 * A live talk in the app, by voice, about the owner's promises, calendar and other apps. Their phone sends what the
 * microphone hears. Sarvam writes it down, the Cowork agent answers, and one of Sarvam's own voices says it: never the
 * owner's. Nothing said here is kept.
 */
import { Hearing } from './hearing.js';
import { conversation, readAloud } from './sarvam.js';
import { factsFor, readEvents, settle } from './cowork.js';
import { fromPcm, toUlaw } from './sound.js';
import { CODES } from './words.js';
import { scriptOf } from './talk.js';

const PAUSE = 800; // ms of silence that ends what they say. People stop to think about a date
const IDLE = 45_000, LONGEST = 10 * 60_000;
const HELD = 'That part you have to do in the app yourself. Anything else?';
const BROKE = 'Something went wrong there. Ask me again, and I’ll look at what is already done first.';
const OPENINGS = { '': 'Hi! What do you need?' };
const clip = (v, n) => (typeof v === 'string' ? v.replace(/\s+/g, ' ').trim().slice(0, n) : '');

/** The first thing the agent is asked. For promises it speaks first, so they only have to answer. */
export function opening({ about, what }) {
  if (about !== 'promises') return '';
  const one = clip(what, 200);
  return `Open the talk yourself. ${one ? `They tapped this promise: ${JSON.stringify(one)}.` : 'Take the first thing they promised that is still to do.'} Name it, then ask which day and time.`;
}

/** Left to itself the agent answers everyone in English. */
export function inTheirs(text) {
  const name = Object.keys(CODES).find((k) => CODES[k] === scriptOf(text));
  return name ? `${text}\n\n(Answer in everyday spoken ${name}, in ${name} script.)` : text;
}

export class Live {
  constructor(me, ws) {
    Object.assign(this, { me, ws, inbox: [], said: [], talk: null, mute: false, names: [], state: '', hearing: null, over: false, started: Date.now(), turns: 0 });
  }
  send(event) { try { this.ws.send(event instanceof Uint8Array ? event : JSON.stringify(event)); } catch { /* the phone has gone */ } }
  set(state) { this.state = state; this.since = Date.now(); this.send({ type: 'state', state }); }

  message(raw) {
    if (this.over) return;
    if (typeof raw !== 'string') return this.sound(new Uint8Array(raw));
    const msg = JSON.parse(raw);
    if (msg.type === 'start' && !this.state) {
      this.mute = msg.mic === false; // they type instead
      const first = clip(msg.ask, 500), ask = opening(msg) || first;
      if (first && ask === first) this.send({ type: 'you', text: first, final: true });
      if (ask) this.turn(ask, !opening(msg)); else this.say(OPENINGS['']);
    } else if (msg.type === 'played' && this.state === 'speaking') this.listen();
    else if (msg.type === 'wait' && this.state !== 'thinking') { this.hearing?.drop(); this.set('waiting'); } // they are signing in to an app
    else if (msg.type === 'resume' && this.state === 'waiting') this.listen();
    else if (msg.type === 'say' && clip(msg.text, 500) && this.state !== 'thinking') { this.hearing?.drop(); this.heard(clip(msg.text, 500)); }
    else if (msg.type === 'connected' && this.state !== 'thinking') { this.hearing?.drop(); this.turn(`(They have just connected ${clip(msg.name, 40)}. Go on with what they wanted.)`, false); }
  }

  // ----- hearing them -----
  listen() {
    if (this.over) return;
    this.set('listening');
    if (this.mute) return;
    // what is heard is taken up with the phone's next sound: every event may only make a few requests of its own
    const mine = this.hearing = new Hearing(this.me, this.me.data.profile.mix ?? '', (h) => this.inbox.push(() => {
      if (this.hearing !== mine || this.state !== 'listening') return;
      this.since = Date.now();
      if (h.final) { mine.drop(); this.heard(h.text); } else this.send({ type: 'you', text: h.text, final: false });
    }), () => this.inbox.push(() => { if (this.hearing === mine && this.state === 'listening') this.lost(); }), PAUSE);
  }
  lost() {
    if ((this.again = (this.again ?? 0) + 1) > 4) return this.finish('Maya can’t hear just now. Try again in a minute.');
    this.listen();
  }
  sound(bytes) {
    for (const work of this.inbox.splice(0)) work();
    if (this.over) return;
    if (Date.now() - this.started > LONGEST || (this.state === 'listening' && Date.now() - this.since > IDLE)) return this.finish();
    if (this.state === 'listening' && this.hearing && bytes.length && bytes.length < 16_000) this.hearing.hear(toUlaw(fromPcm(bytes.slice())));
  }
  heard(text) { this.again = 0; this.send({ type: 'you', text, final: true }); this.turn(text, true); }

  // ----- answering -----
  async turn(asked, theirs) {
    this.set('thinking');
    let text = theirs ? inTheirs(asked) : asked;
    try {
      if (!this.talk) {
        const { facts, names } = await factsFor(this.me);
        this.names = names;
        this.talk = await conversation(this.me, this.me.env.COWORK_AGENT);
        const before = this.said.length ? `\n\nSO FAR\n${this.said.slice(-12).join('\n')}` : '';
        text = `FACTS ${JSON.stringify(facts)}\n\nLIVE${before}\n\nASK ${text}`;
      }
      if (this.over) return this.talk.end();
      const made = settle(readEvents(await this.talk.say(text), this.names));
      if (theirs) this.said.push(`They: ${asked}`);
      if (this.over) return;
      if (made.signIn.length) this.send({ type: 'signin', apps: made.signIn });
      if (made.notes.length) this.send({ type: 'notes', notes: made.notes });
      if (made.held) { this.talk.end(); this.talk = null; } // it would wait for ever for someone to allow it
      await this.say(made.held ? HELD : made.answer || BROKE);
    } catch (e) {
      this.me.log('live talk', e);
      this.talk?.end(); this.talk = null;
      if ((this.broke = (this.broke ?? 0) + 1) > 2) return this.finish('Maya can’t do this just now. Try again in a minute.');
      await this.say(BROKE);
    }
  }
  async say(text) {
    if (this.over) return;
    if (this.state !== 'thinking') this.set('thinking');
    this.said.push(`You: ${text}`);
    this.send({ type: 'maya', text });
    let sound;
    try { sound = await readAloud(this.me, clip(text, 600)); } catch (e) { this.me.log('live voice', e); }
    if (this.over) return;
    if (!sound) return this.listen(); // the words are on the screen
    this.set('speaking');
    this.send(sound);
  }

  finish(why = '') {
    if (this.over) return;
    this.send({ type: 'over', why });
    this.close();
    try { this.ws.close(1000); } catch { /* gone */ }
  }
  close() {
    if (this.over) return;
    this.over = true;
    this.hearing?.drop();
    this.talk?.end();
  }
}
