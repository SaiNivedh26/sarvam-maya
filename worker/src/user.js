/**
 * One person's own Maya: their settings, voice and live call. Nothing in here can see another person's.
 * On the free plan every event may make 50 outside requests. So what Sarvam hears is taken up by the phone line's next
 * message, 50 of which come every second, and work after a call is split into jobs with an alarm each.
 */
import { DurableObject } from 'cloudflare:workers';
import * as store from './store.js';
import * as style from './style.js';
import * as twilio from './twilio.js';
import { Assistant } from './reply.js';
import { Hearing, QUICK } from './hearing.js';
import { Recording, finish } from './record.js';
import { deleteVoice } from './sarvam.js';
import { aFewAtATime, moodOf, rebuild, tuneTake } from './delivery.js';
import { START, rhythm } from './rhythm.js';
import { clone } from './voice.js';
import { jobs as learning } from './loop.js';
import { notes } from './notes.js';
import { readPerson } from './talk.js';
import { Live } from './live.js';

const EMPTY = {
  profile: {}, voices: { use: {}, takes: {}, tuned: {}, main: null }, rhythm: {}, styles: {}, speeds: {}, tones: {}, lessons: [], clips: [],
  person: {}, pending: null, ticket: null, caller: '', jobs: [], test: null,
};
const JOBS = {
  ...learning,
  tune: (me, j) => tuneTake(me, j.voice, j.language),
  rebuild: (me, j) => rebuild(me, j.mix, j.mood, j.language),
};
const TICKET_LASTS = 120_000;

export class User extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.id = ctx.id.name ?? ctx.storage.kv.get('id');
    this.data = {}; this.history = []; this.samples = new Map(); this.call = null; this.inbox = []; this.live = null;
    this.publish = this.publish.bind(this);
    ctx.blockConcurrencyWhile(async () => {
      for (const k of Object.keys(EMPTY)) this.data[k] = ctx.storage.kv.get(k) ?? structuredClone(EMPTY[k]);
      if (!ctx.storage.kv.get('id') && this.id) await this.moveIn();
    });
  }
  /** The first time: take in what was brought over from an older Maya, if anything. */
  async moveIn() {
    const { results } = await this.env.DB.prepare('SELECT name, value FROM moving WHERE user = ?').bind(this.id).all();
    for (const { name, value } of results) if (name in EMPTY) { this.data[name] = JSON.parse(value); this.keep(name); }
    this.ctx.storage.kv.put('id', this.id);
    if (results.length) await this.env.DB.prepare('DELETE FROM moving WHERE user = ?').bind(this.id).run();
    this.data.lessons = await store.listLessons(this.env, this.id); this.keep('lessons');
  }

  // ----- what the other files use as "me" -----
  keep(name) { this.ctx.storage.kv.put(name, this.data[name]); }
  /** What went wrong, never what was said. */
  log(what, e) { console.log(what, e ? `${e.name}: ${String(e.message).slice(0, 120)}` : ''); }
  rhythm(mix) { return { ...START, lost: [], shown: [], tests: 0, take: '', ...this.data.rhythm[mix] }; }
  /** The voice to speak with: this mix's take for the mood, its everyday take, or the owner's main voice. */
  voice(mix = '', feeling = '') {
    const b = this.data.voices, mood = moodOf(feeling), use = b.use[mix] ?? {}, take = use[mood] ?? use.everyday ?? b.main?.voice_id;
    // the version of that take tuned for the mood. Until it is ready, the take as it was recorded
    return take ? { id: b.tuned[take]?.[mood]?.voice_id ?? take, take, language: b.main?.language ?? 'en-IN' } : null;
  }
  tell(kind, text, call) { return store.addChange(this.env, this.id, kind, text, call); }
  async refresh() { this.data.lessons = await store.listLessons(this.env, this.id); this.keep('lessons'); return this.data.lessons; }
  async job(j) {
    if (j.do === 'learn' && this.data.jobs.some((x) => x.do === 'learn')) return;
    this.data.jobs.push(j); this.keep('jobs');
    if (!await this.ctx.storage.getAlarm()) await this.ctx.storage.setAlarm(Date.now() + 300);
  }
  async alarm() {
    if (this.call) return this.ctx.storage.setAlarm(Date.now() + 60_000); // a call comes first
    const j = this.data.jobs.shift(); this.keep('jobs'); // taken off first, so one that breaks can't come back for ever
    if (j) try { await JOBS[j.do]?.(this, j); } catch (e) { this.log(`${j.do} failed`, e); }
    if (this.data.jobs.length) await this.ctx.storage.setAlarm(Date.now() + 300);
  }

  /** To the phone that is on the call. Another phone signed in as the same person is left alone. */
  publish(event) {
    if (event.type !== 'maya' && (event.type !== 'transcript' || event.final)) this.history = [...this.history, event].slice(-200);
    this.toCaller(event);
  }
  toCaller(event) {
    for (const ws of this.ctx.getWebSockets('app')) {
      if (this.data.caller && ws.deserializeAttachment()?.session !== this.data.caller) continue;
      try { ws.send(JSON.stringify(event)); } catch { /* it has gone */ }
    }
  }

  // ----- requests, all let in by index.js -----
  async fetch(request) {
    const url = new URL(request.url), path = url.pathname, method = request.method;
    try {
      if (path === '/app') return this.appJoins(request);
      if (path === '/talk') return request.headers.get('upgrade') === 'websocket' ? this.socket('talk', { kind: 'talk' })[1] : new Response(null, { status: 426 });
      if (path.startsWith('/media/')) return this.phoneJoins(path.slice(7));
      if (path === '/voice/merge') return this.answered(url.host);
      const part = /^\/(clone|rhythm|notes)(\/.*)?$/.exec(path);
      if (part) {
        const about = { query: url.searchParams, form: method === 'POST' ? await request.formData() : null }, rest = part[2] ?? '';
        const made = await (part[1] === 'clone' ? clone(this, method, rest, about) : part[1] === 'rhythm' ? rhythm(this, method, rest, about) : method === 'POST' && !rest ? notes(this, about.form) : undefined);
        if (made) return made instanceof Response ? made : Response.json(made);
      }
      return new Response(null, { status: 404 });
    } catch (e) {
      if (e instanceof store.Refused) return Response.json({ detail: e.message }, { status: e.status });
      this.log(`${method} ${path} failed`, e);
      return Response.json({ detail: 'Something went wrong. Try again.' }, { status: 500 });
    }
  }
  socket(tag, attachment) {
    const [theirs, ours] = Object.values(new WebSocketPair());
    this.ctx.acceptWebSocket(ours, [tag]);
    ours.serializeAttachment(attachment);
    return [ours, new Response(null, { status: 101, webSocket: theirs })];
  }
  appJoins(request) {
    if (request.headers.get('upgrade') !== 'websocket') return new Response(null, { status: 426 });
    const session = request.headers.get('x-session'), [ws, response] = this.socket('app', { kind: 'app', session });
    if (this.call && session === this.data.caller) {
      for (const event of this.history) ws.send(JSON.stringify(event));
      const { helper } = this.call;
      if (helper.suggestions.length) ws.send(JSON.stringify({ type: 'suggestions', id: helper.setId, items: helper.suggestions }));
    }
    return response;
  }
  /** The person's phone picked up Maya's call: connect its sound to here, with a ticket that works once. */
  answered(host) {
    const ticket = [...crypto.getRandomValues(new Uint8Array(24))].map((b) => b.toString(16).padStart(2, '0')).join('');
    this.data.ticket = { ticket, at: Date.now() }; this.keep('ticket');
    this.history = [];
    return new Response(`<?xml version="1.0" encoding="UTF-8"?><Response><Connect><Stream url="wss://${host}/media/${this.id}/${ticket}"/></Connect></Response>`, { headers: { 'content-type': 'application/xml' } });
  }
  phoneJoins(ticket) {
    const mine = this.data.ticket;
    if (!mine || mine.ticket !== ticket || Date.now() - mine.at > TICKET_LASTS) return new Response(null, { status: 404 });
    this.data.ticket = null; this.keep('ticket');
    return this.socket('phone', { kind: 'phone' })[1];
  }

  // ----- messages -----
  async webSocketMessage(ws, raw) {
    if (ws.deserializeAttachment().kind === 'talk') return this.talks(ws, raw);
    if (typeof raw !== 'string') return;
    try {
      const msg = JSON.parse(raw);
      if (this.call?.ws === ws) this.fromPhone(msg);
      else if (ws.deserializeAttachment().kind === 'phone') { if (msg.event === 'start') this.callStarts(ws, msg.start.streamSid); } else await this.fromApp(ws, msg);
    } catch (e) { this.log('message failed', e); }
  }
  /** One live talk at a time: a new one ends the last. */
  talks(ws, raw) {
    try {
      if (this.live?.ws !== ws) {
        // the first message begins it. Anything else is from a talk this space has forgotten
        if (typeof raw !== 'string' || JSON.parse(raw).type !== 'start') return ws.close(1000);
        this.live?.finish();
        this.live = new Live(this, ws);
      }
      this.live.message(raw);
    } catch (e) { this.log('live talk failed', e); }
  }
  talkEnds(ws) { if (this.live?.ws === ws) { this.live.close(); this.live = null; } }
  async webSocketClose(ws) { this.talkEnds(ws); if (this.call?.ws === ws) await this.callEnds(); }
  async webSocketError(ws) { this.talkEnds(ws); if (this.call?.ws === ws) await this.callEnds(); }

  async fromApp(ws, msg) {
    const { session } = ws.deserializeAttachment(), helper = this.call?.helper;
    if (msg.type === 'profile') {
      const text = (v, n) => String(v ?? '').slice(0, n), mix = text(msg.mix, 80), examples = text(msg.examples, 2500);
      this.data.profile = { relationship: text(msg.relationship, 80), interests: text(msg.interests, 200), style: text(msg.style, 600), mix, examples };
      this.keep('profile');
      if (mix) await style.learn(this, mix, examples);
    } else if (msg.type === 'person') {
      this.data.person = readPerson(msg); this.keep('person');
      if (helper) helper.person = this.data.person;
    } else if (msg.type === 'learn') await this.job({ do: 'learn' });
    else if (msg.type === 'join') await this.join(session);
    else if (session !== this.data.caller) { /* the rest is about a call another phone is on */ }
    else if (msg.type === 'cancel') { if (!this.call) await this.takeBack(); }
    else if (msg.type === 'merged') this.merged(Math.max(0, Math.round(Number(msg.talked) || 0)));
    else if (!helper) { /* no call to steer */ }
    else if (msg.type === 'auto') helper.auto = msg.on === true;
    else if (msg.type === 'speak') helper.speak(msg.id, msg.index);
    else if (msg.type === 'stop') helper.stopAi();
  }
  async join(session) {
    if (this.call) return;
    this.data.caller = session; this.keep('caller');
    try {
      // the phone picked up while it was asking again
      if (this.data.pending && await twilio.isAnswered(this.env, this.data.pending)) return;
      await this.takeBack(); // never two calls ringing the owner
      const row = await this.env.DB.prepare("SELECT phone FROM users WHERE id = ? AND status = 'allowed'").bind(this.id).first();
      if (!row?.phone) return this.toCaller({ type: 'maya', state: 'failed', why: 'Maya doesn’t have your phone number yet. Ask the admin to add it.' });
      this.data.pending = await twilio.ring(this.env, row.phone, `${this.env.ADDRESS}/voice/merge/${this.id}`); this.keep('pending');
    } catch (e) {
      this.log('join failed', e);
      const why = { 21219: 'Your number isn’t verified for Maya’s phone line yet. Ask the admin.', 21210: 'Maya’s phone line isn’t set up. Ask the admin.' }[e.code];
      this.toCaller({ type: 'maya', state: 'failed', ...(why && { why }) });
    }
  }
  async takeBack() {
    const sid = this.data.pending;
    this.data.pending = null; this.keep('pending');
    if (sid) try { await twilio.hangUp(this.env, sid); } catch (e) { this.log('cancel failed', e); }
  }

  // ----- a call -----
  /** Maya's call is up. Get everything open while the phone merges, so she can talk the moment she is in. */
  callStarts(ws, streamSid) {
    if (this.call) return ws.close(1008);
    const call = this.call = { ws, rec: null, helper: null, hearing: null, quick: null };
    const send = (message, bytes) => {
      call.rec?.sent(message, bytes);
      try { ws.send(JSON.stringify({ ...message, streamSid })); } catch { /* the line has gone */ }
    };
    call.helper = new Assistant(this, this.data.person, send);
    call.mix = call.helper.mix;
    this.listen(); this.listenAhead();
    call.helper.prepare();
    this.toCaller({ type: 'maya', state: 'ready' });
  }
  /** No sound from the call goes anywhere until the phone says it is merged. */
  listen() {
    const { call } = this;
    call.hearing = new Hearing(this, call.mix, (said) => this.inbox.push(() => {
      if (!call.rec) return;
      call.rec.line(said.text, said.final, call.helper.auto);
      this.publish({ type: 'transcript', speaker: 'Call', ...said });
      call.helper.heard(said);
    }), () => this.inbox.push(() => {
      // before the merge nothing is lost: a new line is opened then. During the call, open one now, but not for ever
      if (!call.rec || this.call !== call) return;
      if ((call.reopened = (call.reopened ?? 0) + 1) > 5) return this.publish({ type: 'status', text: 'Transcription failed' });
      this.listen();
    }));
  }
  /** A second, hastier listener. Its words only let Maya start on her reply sooner; what counts is what listen() hears. */
  listenAhead() {
    const { call } = this;
    call.quick = new Hearing(this, call.mix, (said) => this.inbox.push(() => { if (call.rec && said.final) call.helper.ahead(said.text); }), () => this.inbox.push(() => {
      if (call.rec && this.call === call && (call.quickAgain = (call.quickAgain ?? 0) + 1) <= 2) this.listenAhead();
    }), QUICK);
  }
  merged(talked) {
    const { call } = this;
    if (!call || call.rec) return;
    call.rec = new Recording(this.data.person, call.mix);
    if (call.quick.over) this.listenAhead();
    if (call.hearing.over) this.listen(); // the merge took so long that the line to Sarvam closed
    call.helper.onSaid = (text) => call.rec.said(text, call.helper.feeling);
    call.helper.onCut = (said) => call.rec.cut(said);
    this.toCaller({ type: 'maya', state: 'on' });
    call.helper.start(talked);
    this.publish({ type: 'status', text: 'Transcribing' });
  }
  fromPhone(msg) {
    const { call } = this;
    for (const work of this.inbox.splice(0)) work();
    if (msg.event === 'mark') call.helper.played();
    if (msg.event !== 'media' || !call.rec) return;
    const text = atob(msg.media.payload), bytes = new Uint8Array(text.length);
    for (let i = 0; i < text.length; i++) bytes[i] = text.charCodeAt(i);
    call.rec.heard(bytes);
    // how far the sound is behind the clock, against the best it has been: a queue here would be silence for them
    const behind = Date.now() - call.rec.now;
    call.best = Math.min(call.best ?? behind, behind); call.helper.lag = behind - call.best;
    call.helper.hearing(bytes);
    // While Maya talks for the owner, keep listening so nothing they say is lost: her own voice isn't in this stream.
    // With the owner unmuted, do not transcribe our own line.
    const theirs = call.helper.speaking && !call.helper.auto ? new Uint8Array(bytes.length).fill(0xff) : bytes;
    call.hearing.hear(theirs); call.quick.hear(theirs);
  }
  async callEnds() {
    const { call } = this, { rec, helper, hearing, quick } = call;
    this.data.pending = null; this.keep('pending');
    helper.close(); quick.drop();
    this.publish({ type: 'suggestions', id: 0, items: [] });
    this.toCaller({ type: 'maya', state: 'off' });
    if (rec) await hearing.end(); else hearing.drop();
    for (const work of this.inbox.splice(0)) work(); // the last words
    helper.close(); // and no answer to them
    this.call = null;
    this.data.person = {}; this.keep('person');
    if (rec) try { await finish(this, rec, helper.stats.steps); } catch (e) { this.log('keeping the call failed', e); }
    this.log(`call over: ${helper.stats.replies} replies, waits ${helper.stats.waits.join(' ')} ms`);
  }

  // ----- the admin's side -----
  /** No longer allowed: every phone of theirs is cut off now, and a call with Maya ends. */
  async kick() {
    await this.takeBack();
    for (const ws of this.ctx.getWebSockets()) try { ws.close(4403, 'No access'); } catch { /* gone */ }
  }
  /** Everything about this person that isn't in the database: voices, recordings and settings. */
  async erase() {
    await this.kick();
    const b = this.data.voices;
    const made = new Set([...Object.keys(b.takes), ...Object.values(b.tuned).flatMap((t) => Object.values(t).map((m) => m.voice_id))]);
    await aFewAtATime([...made].slice(0, 45).map((v) => () => deleteVoice(this, v)));
    for (let more = true; more;) {
      const found = await this.env.FILES.list({ prefix: `users/${this.id}/` });
      if (found.objects.length) await this.env.FILES.delete(found.objects.map((o) => o.key));
      more = found.truncated;
    }
    await this.ctx.storage.deleteAlarm();
    await this.ctx.storage.deleteAll();
    this.data = structuredClone(EMPTY);
  }
}
