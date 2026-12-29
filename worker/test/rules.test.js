import { judgeIn } from '../src/judge.js';
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { Ear, sameWords, settle } from '../src/hearing.js';
import { START, decide, fit, rival } from '../src/rhythm.js';
import { clearWin, readGrade } from '../src/loop.js';
import { paperText, readReply } from '../src/notes.js';
import { readWeek, spokenWeek } from '../src/week.js';
import { connect, find } from '../src/connect.js';
import { readEvents, readStatus, settle as orOff } from '../src/cowork.js';
import { inTheirs, opening } from '../src/live.js';
import { canPractise, part, practise, signIn, signedIn, unseal } from '../src/practice.js';
import { decide as sure, dictate, translate } from '../src/sarvam.js';
import { fromUlaw, median, reshape, tune, pcmWav, readWav, resample, toUlaw } from '../src/sound.js';
import { promptly } from '../src/sarvam.js';
import { steady, tighten } from '../src/delivery.js';

// Cloudflare has this one and Node doesn't
crypto.subtle.timingSafeEqual ??= (a, b) => Buffer.from(a).equals(Buffer.from(b));

test('an English word nobody said is not believed', () => {
  assert.equal(settle('என்ன சாப்பிட்டா', 'என்ன software?'), 'என்ன சாப்பிட்டா?');
  assert.equal(settle('மீட்டிங் இருக்கு', 'meeting இருக்கு.'), 'meeting இருக்கு.');
});
test('a reply begun early is kept only if they said just that', () => {
  assert.ok(sameWords('മീറ്റിംഗ് ഉണ്ടോ', 'Meeting ഉണ്ടോ?'));
  assert.ok(!sameWords('നാളെ വരും', 'നാളെ വരുമോ?')); // a statement and a question
  assert.ok(!sameWords('നാളെ', 'നാളെ വരുമോ?')); assert.ok(!sameWords('', ''));
});
test('only a clear win counts', () => { assert.ok(clearWin(7, 1)); assert.ok(!clearWin(5, 3)); assert.ok(!clearWin(0, 0)); });
test('the ear picks the winner, and a loser is not asked again', () => {
  const mine = { ...START, lost: [], shown: [], tests: 0, take: '' }, other = rival(mine, 'melody');
  const [won, changed] = decide(mine, { melody: other }, [['melody', 1], ['melody', 1], ['melody', 0]]);
  assert.equal(won.melody, other); assert.equal(changed.length, 1);
  const [lost] = decide(mine, { melody: other }, [['melody', -1], ['melody', 1], ['melody', 0]]);
  assert.equal(lost.melody, START.melody); assert.notEqual(rival({ ...lost }, 'melody'), other);
});
test('lines in another script are not compared', () => { assert.ok(fit('சரி, நாளைக்கு call பண்றேன்', 'Tanglish')); assert.ok(!fit('ഞാൻ, നാളെ call ചെയ്യാം', 'Tanglish')); });
test('a grade that makes no sense is dropped', () => {
  assert.equal(readGrade('nonsense', 'x'), null); assert.equal(readGrade('{"score": 9}', 'x'), null);
  assert.equal(readGrade('{"score": 5, "better": "y"}', 'x').better, '');
});
test('open cards come back word for word', () => {
  const open = [{ id: 'a', kind: 'ask', line: 'Knee?', about: '', created: '2026-12-01' }];
  const made = readReply('{"memory":{"summary":"ok","feeling":"happy"},"cards":[{"keep":"a","line":"changed"}]}', open, '2026-12-27');
  assert.deepEqual(made.cards, open);
});
test('sound survives the trip through a phone line and a file', () => {
  const x = Float64Array.from({ length: 16000 }, (_, i) => 0.3 * Math.sin((2 * Math.PI * 300 * i) / 16000));
  const back = readWav(pcmWav(fromUlaw(toUlaw(resample(x, 16000, 8000))), 8000));
  assert.equal(back.rate, 8000); assert.equal(back.x.length, 8000);
  assert.ok(Math.abs(Math.max(...back.x) - 0.3) < 0.02);
});
test('she keeps as many long pauses as there are marks', () => {
  const talk = new Uint8Array(1600).fill(0x20), gap = new Uint8Array(8000).fill(0xff);
  const both = Uint8Array.from([...talk, ...gap, ...talk]);
  assert.ok(tighten(both, 'one, two').length > tighten(both, 'one two').length);
});
test('a hung or failed request is asked again, and the first answer counts', async () => {
  const wait = (ms, v, s) => new Promise((yes, no) => { const t = setTimeout(() => yes(v), ms); s.addEventListener('abort', () => { clearTimeout(t); stopped++; no(new Error('stopped')); }); });
  let n = 0, stopped = 0;
  assert.equal(await promptly((s) => (++n === 1 ? wait(5000, 'slow', s) : wait(10, 'quick', s)), 40), 'quick');
  assert.equal(n, 2); assert.equal(stopped, 1);
  n = 0; assert.equal(await promptly((s) => (++n === 1 ? Promise.reject(new Error('no')) : wait(5, 'ok', s)), 1000), 'ok');
  n = 0; await assert.rejects(promptly(() => { n++; return Promise.reject(new Error('no')); }, 1000), /no/); assert.equal(n, 3);
  n = 0; assert.equal(await promptly((s) => { n++; return wait(5, 'first', s); }, 100), 'first'); assert.equal(n, 1);
  const stop = new AbortController(), p = promptly((s) => wait(5000, '', s), 1000, stop.signal);
  stop.abort(); await assert.rejects(p);
});
test('the ear knows talking from a click', () => {
  const ear = new Ear();
  ear.feed(new Uint8Array(160).fill(0x20)); assert.equal(ear.burst, 0);
  ear.feed(new Uint8Array(8000).fill(0x20)); assert.ok(ear.burst > 0.7); assert.equal(ear.quiet, 0);
});
test('faster keeps the tone, and a line read high comes back to her usual voice', () => {
  const rate = 16000, x = Float64Array.from({ length: rate * 1.5 }, (_, i) => { const p = 2 * Math.PI * (160 * (i / rate) + 3 * Math.sin((5 * i) / rate)); return 0.2 * (Math.sin(p) + 0.5 * Math.sin(2 * p) + 0.3 * Math.sin(3 * p)); });
  const at = (y) => median(tune(y, rate, 400).f.filter((v) => v > 0)), quick = reshape(x, rate, 6, 0, 0.8);
  assert.ok(Math.abs(quick.length / x.length - 0.8) < 0.01);
  assert.ok(Math.abs(12 * Math.log2(at(quick) / at(x))) < 0.4);
  const me = { data: { tones: { a: [150, 150, 152, 148, 150] } }, keep() {} };
  assert.ok(steady(me, 190, 'a') < 165 && steady(me, 190, 'a') > 150); assert.equal(steady(me, 190, 'new'), 190);
});

// ----- what Sarvam's other products send back -----
const sarvam = { env: { SARVAM_KEY: 'x' }, log() {} };
/** Runs [work] with Sarvam answering [body]. */
async function answering(body, status, work) {
  const real = globalThis.fetch;
  globalThis.fetch = async () => new Response(typeof body === 'string' ? body : JSON.stringify(body), { status });
  try { return await work(); } finally { globalThis.fetch = real; }
}
test('a decision is a number, or it is an error', async () => {
  assert.equal(await answering({ answers: { it: { noul: 0.93 } } }, 200, () => sure(sarvam, 'a', 'b?')), 0.93);
  for (const [body, status] of [[{}, 200], [{ answers: { it: { noul: 'yes' } } }, 200], ['<html>', 200], [{ error: { message: 'no' } }, 500]]) {
    await assert.rejects(answering(body, status, () => sure(sarvam, 'a', 'b?')));
  }
});
test('a note that could not be tidied is not passed off as one', async () => {
  const clip = new Uint8Array(4);
  assert.equal(await answering({ text: ' Amma is fine. ', degraded: null }, 200, () => dictate(sarvam, clip, ['Amma'])), 'Amma is fine.');
  assert.equal(await answering({ text: 'umm amma', degraded: 'cleanup_failed' }, 200, () => dictate(sarvam, clip, [])), '');
  assert.equal(await answering({}, 200, () => dictate(sarvam, clip, [])), '');
  await assert.rejects(answering({ error: {} }, 400, () => dictate(sarvam, clip, [])));
});
test('a translation that is missing is empty', async () => {
  assert.equal(await answering({ translated_text: 'Did you eat? ' }, 200, () => translate(sarvam, 'x')), 'Did you eat?');
  assert.equal(await answering({}, 200, () => translate(sarvam, 'x')), '');
  await assert.rejects(answering('', 502, () => translate(sarvam, 'x')));
});
test('a paper becomes lines to check, and rubbish becomes nothing', () => {
  assert.equal(paperText({ kind: 'Wedding invitation', date: '2027-02-14', place: 'Madurai', people: ['Karthik', 5, ''], todo: [] }), 'Wedding invitation. date: 2027-02-14. place: Madurai. people: Karthik');
  for (const bad of [null, 'text', [], {}, { kind: 'Notice' }, { people: 'Karthik', facts: [null] }]) assert.equal(paperText(bad), '');
});
test('the week keeps to people who are there', () => {
  const made = { headline: 'A warm week.', calls: [{ name: 'amma', why: 'Her knee.', ask: 'How is it?' }, { name: 'Nobody', why: 'x', ask: 'y' }, 'junk'], promises: [{ name: 'Ravi', what: 'Send the resume' }, { name: 'Ravi' }] };
  const w = readWeek(made, ['Amma', 'Ravi']);
  assert.deepEqual(w.calls.map((c) => c.name), ['Amma']); assert.equal(w.promises.length, 1);
  assert.match(spokenWeek(w), /Call Amma.*\n.*Send the resume, for Ravi/s);
  assert.deepEqual(readWeek({ headline: 'Quiet.' }, []), { headline: 'Quiet.', calls: [], promises: [] });
  for (const bad of [null, undefined, 'x', {}, { headline: 5 }]) assert.throws(() => readWeek(bad, []));
});
test('an assistant finds one person or is told why not', () => {
  const all = [{ name: 'Lakshmi', calls: 'amma', relationship: 'Mother' }, { name: 'Ravi', relationship: 'Friend' }, { name: 'Arun', relationship: 'Friend' }];
  assert.equal(find(all, ' AMMA ').name, 'Lakshmi'); assert.equal(find(all, 'mother').name, 'Lakshmi');
  assert.throws(() => find(all, 'friend'), /More than one/); assert.throws(() => find(all, 'Sunil'), /Nobody/); assert.throws(() => find(all, ''), /Nobody/);
});

/** A small stand-in for the store: one owner with the key "a…a" and one saved person. */
function house(status = 'allowed') {
  const book = { version: 1, data: { people: { 9: { name: 'Amma', relationship: 'Mother', number: '+910000000009', cards: [], changed: 5 } } } };
  const DB = { prepare: (sql) => ({ bind: (...given) => ({
    first: async () => (sql.includes('FROM links') ? (status === 'allowed' ? { id: 'me' } : null) : { version: book.version, data: JSON.stringify(book.data) }),
    run: async () => { if (sql.startsWith('UPDATE books')) { book.data = JSON.parse(given[0]); book.version++; } return { meta: { changes: 1 } }; },
    all: async () => ({ results: [] }),
  }) }) };
  const ask = async (body, headers = { authorization: `Bearer ${'a'.repeat(43)}` }) => connect({ DB, ADDRESS: 'https://maya.example' }, new Request('https://maya.example/mcp', { method: 'POST', headers, body: JSON.stringify(body) }));
  const use = async (name, args) => (await (await ask({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name, arguments: args } })).json()).result;
  return { book, ask, use };
}
test('only the right key gets an answer, and never from a web page', async () => {
  const { ask } = house(), hello = { jsonrpc: '2.0', id: 1, method: 'initialize', params: { protocolVersion: '2025-06-18' } };
  assert.equal(await ask(hello, {}), null); assert.equal(await ask(hello, { authorization: 'Bearer short' }), null);
  assert.equal(await house('blocked').ask(hello), null);
  assert.equal((await ask(hello, { authorization: `Bearer ${'a'.repeat(43)}`, origin: 'https://elsewhere.example' })).status, 403);
  assert.equal((await (await ask(hello)).json()).result.protocolVersion, '2025-06-18');
  assert.equal((await ask({ jsonrpc: '2.0', method: 'notifications/initialized' })).status, 202);
  assert.equal((await (await ask({ jsonrpc: '2.0', id: 2, method: 'nope' })).json()).error.code, -32601);
});
test('a note reaches the right person once, and no number gets out', async () => {
  const { book, use } = house(), note = { name: 'amma', kind: 'tell', line: 'I booked  the bus.' };
  await use('save_note', note); await use('save_note', note);
  const [p] = Object.values(book.data.people);
  assert.equal(p.cards.length, 1); assert.equal(p.cards[0].line, 'I booked the bus.'); assert.ok(p.changed > 5);
  assert.ok(!JSON.stringify(await use('people', {})).includes('0000000009'));
  for (const bad of [{}, { ...note, name: 'Nobody' }, { ...note, kind: 'shout' }, { ...note, line: '' }, { ...note, line: 'x'.repeat(200) }]) assert.ok((await use('save_note', bad)).isError);
  for (let i = 0; i < 4; i++) await use('save_note', { ...note, line: `Note ${i}` });
  assert.ok((await use('save_note', { ...note, line: 'One too many' })).isError);
  assert.ok((await use('recent_calls', { days: 400 })).isError);
});
test('only real sign-in pages, known people and good notes come back from Cowork', () => {
  const link = (integration, authUrl) => ({ type: 'data-auth-request', data: { integration, authUrl } });
  const made = readEvents([
    link('gmail', 'https://connect.example/a'), link('gmail', 'https://connect.example/b'), link('github', 'https://connect.example/c'),
    link('googledrive', 'javascript:alert(1)'), link('googletasks', 'https://google.com@bad.example/'), null, { type: 'data-output', data: null },
    { type: 'data-output', data: { output: { answer: ' Done. ', notes: [{ name: 'amma', kind: 'ask', line: 'How is\nyour knee?' }, { name: 'Stranger', kind: 'ask', line: 'x' }, { name: 'Amma', kind: 'send', line: 'x' }, 7] } } },
  ], ['Amma']);
  assert.deepEqual(made, { answer: 'Done.', notes: [{ name: 'Amma', kind: 'ask', line: 'How is your knee?' }], signIn: [{ app: 'gmail', name: 'Gmail', url: 'https://connect.example/a' }], held: false, off: '' });
  assert.equal(readEvents([{ type: 'data-approval-request', data: {} }], []).held, true);
  assert.deepEqual(readEvents([], []), { answer: '', notes: [], signIn: [], held: false, off: '' });
});

test('an app they took out of Maya is never answered for, and says so', () => {
  const made = orOff(readEvents([{ type: 'data-output', data: { output: { answer: 'You have 3 mails', notes: [] } } }, { type: 'off', data: { app: 'gmail' } }], []));
  assert.match(made.answer, /^Gmail isn’t connected to Maya now/);
  assert.ok(!('off' in made));
  assert.equal(orOff(readEvents([{ type: 'data-output', data: { output: { answer: 'Done' } } }], [])).answer, 'Done');
});
test('a connection is shown only when all four apps were answered for', () => {
  assert.deepEqual(readStatus('gmail=yes\ngooglecalendar = no\nGoogleDrive=no\ngoogletasks=yes'), { gmail: true, googlecalendar: false, googledrive: false, googletasks: true });
  assert.throws(() => readStatus('gmail=yes\ngooglecalendar=yes'));
  assert.throws(() => readStatus('Everything is connected.'));
});
test('a promise is brought up by the agent, anything else waits for them', () => {
  assert.equal(opening({}), '');
  assert.match(opening({ about: 'promises' }), /first thing they promised/);
  assert.match(opening({ about: 'promises', what: 'send "photos"\n to Amma' }), /They tapped this promise: "send \\"photos\\" to Amma"/);
});
test('the agent is told to answer in the language they spoke', () => {
  assert.match(inTheirs('நாளைக்கு calendar-ல போடு'), /spoken Tamil/);
  assert.equal(inTheirs('Tomorrow at six'), 'Tomorrow at six');
});
test('the practice caller knows its part, in a language it can speak', () => {
  const p = part({ name: 'Amma', relationship: 'mother', mix: 'Manglish', memories: [{ summary: 'old' }, { summary: 'The  wedding' }], cards: [{ kind: 'ask', line: 'How is the knee?' }, { kind: 'do', line: 'Pay rent' }] }, 'Sai', 'Tanglish');
  assert.equal(p.language, 'Malayalam');
  assert.equal(p.variables.talk_about, 'The wedding; How is the knee?');
  assert.equal(part({ name: 'Ravi' }, '', 'Tanglish').language, 'Tamil');
  assert.equal(part({ name: 'Ravi', mix: 'French' }, '', '').language, 'English');
  assert.equal(part({ name: 'Ravi' }, '', '').variables.talk_about, 'nothing in particular');
});
const sarvamEnv = (phone, people) => {
  const saved = { row: null };
  const run = (sql, args) => {
    if (sql.startsWith('INSERT INTO sarvam')) saved.row = { tokens: '', ...saved.row, asked: args[1], at: args[2] };
    else if (sql.includes('SET tokens')) Object.assign(saved.row, { tokens: args[0], asked: '' });
    else if (sql.includes("SET asked = ''")) saved.row.asked = '';
    else if (sql.startsWith('DELETE FROM sarvam')) saved.row = null;
  };
  return { saved, SEAL_KEY: 'lock', PRACTICE_LINE: JSON.stringify({ app: 'a', version: 3 }), LOGINS: { limit: async () => ({ success: true }) },
    DB: { prepare: (sql) => ({ bind: (...args) => ({ run: async () => run(sql, args), first: async () => (sql.includes('FROM sarvam') ? saved.row && { ...saved.row } : sql.includes('phone') ? { name: 'Sai', phone } : { version: 1, data: JSON.stringify({ people }), changed: 0 }) }) }) } };
};
test('a practice call needs the owner’s own Sarvam sign-in, and rings only the number the admin saved', async () => {
  const people = { 9876543210: { name: 'Amma', number: '9876543210' } }, env = sarvamEnv('+910000000002', people), real = globalThis.fetch, calls = [], granted = [];
  let life = 3600, answer = { responses: [{ success: true }] };
  globalThis.fetch = async (url, init) => {
    if (url.endsWith('/register')) return Response.json({ client_id: 'c' });
    if (url.endsWith('/token')) { granted.push(Object.fromEntries(init.body)); return Response.json({ access_token: `t${granted.length}`, refresh_token: `r${granted.length}`, expires_in: life }); }
    const msg = JSON.parse(init.body);
    if (msg.method === 'tools/call') { calls.push({ ...msg.params.arguments, token: init.headers.authorization }); return new Response(`event: message\ndata: ${JSON.stringify({ id: msg.id, result: { content: [{ text: JSON.stringify(answer) }] } })}\n\n`); }
    return Response.json({ id: msg.id, result: {} });
  };
  try {
    await assert.rejects(practise(env, 'u', { who: '9876543210' }), /Sign in with Sarvam/);
    assert.equal(await canPractise(env, 'u'), false);
    await assert.rejects(signIn(env, 'u', { port: 80 }), /Bad request/);
    life = 1; // so the next call has to renew it
    const { url, state } = await signIn(env, 'u', { port: 41873 });
    assert.equal(new URL(url).searchParams.get('redirect_uri'), 'http://127.0.0.1:41873/back');
    await assert.rejects(signedIn(env, 'u', { code: 'x', state: 'someone else’s' }), /has ended/);
    await signedIn(env, 'u', { code: 'x', state });
    await assert.rejects(signedIn(env, 'u', { code: 'x', state }), /has ended/); // only once
    assert.ok(!JSON.stringify(env.saved.row).includes('t1'), 'locked in the database');
    await assert.rejects(unseal(env, 'someone else', env.saved.row.tokens));
    life = 3600;
    await practise(env, 'u', { who: '9876543210', phone: '+919999999999' });
    assert.deepEqual(calls[0].phone_numbers, ['+910000000002']);
    assert.equal(calls[0].token, 'Bearer t2'); assert.equal(granted[1].refresh_token, 'r1');
    assert.ok(!JSON.stringify(calls[0]).includes('9876543210'), 'their real number is not sent');
    await assert.rejects(practise(env, 'u', { who: '__proto__' }), /Save this person/);
    answer = { responses: [{ success: false, error: 'number not verified' }] };
    await assert.rejects(practise(env, 'u', { who: '9876543210' }), /verified your number/);
    await assert.rejects(practise(sarvamEnv('', people), 'u', { who: '9876543210' }), /phone number/);
  } finally { globalThis.fetch = real; }
});

test('a judge gets in only with the right email and password, and into a space of their own', async () => {
  const users = [], ran = [];
  const env = { JUDGE_EMAIL: 'jury@maya.test', JUDGE_PASSWORD: 'abcd-efgh', TWILIO_NUMBER: '', DB: {
    prepare: (sql) => ({ bind: (...v) => ({ sql, v,
      first: async () => (sql.startsWith('SELECT id, status') ? users.find((u) => u.email === v[0]) ?? null : sql.includes('FROM users WHERE id') ? users.find((u) => u.id === v[0]) : null),
      run: async () => { users.push({ id: v[0], email: v[1], name: 'Judge', phone: '', status: 'allowed' }); return { meta: { changes: 1 } }; } }) }),
    batch: async (all) => { ran.push(...all); },
  } };
  const right = { email: ' Jury@maya.test', password: 'abcd-efgh ' }, one = 'a'.repeat(43), two = 'b'.repeat(43);
  await assert.rejects(judgeIn(env, { ...right, password: 'abcd-efgi', phone_key: one }), /Wrong email or password/);
  await assert.rejects(judgeIn(env, { ...right, email: 'x@maya.test', phone_key: one }), /Wrong email or password/);
  await assert.rejects(judgeIn(env, { ...right }), /Update the app/);
  assert.equal(users.length, 0);
  const [a, b] = [await judgeIn(env, { ...right, phone_key: one }), await judgeIn(env, { ...right, phone_key: two })];
  assert.notEqual(a.email, b.email); assert.notEqual(a.token, b.token);
  const books = ran.filter((r) => r.sql.includes('INTO books'));
  assert.equal(books.length, 2);
  for (const n of Object.keys(JSON.parse(books[0].v[1]).people)) assert.match(n, /^0/, 'no real phone has this number');
  assert.equal((await judgeIn(env, { ...right, phone_key: one })).email, a.email);
  assert.equal(users.length, 2, 'the same phone comes back to its own space');
  users[0].status = 'blocked';
  await assert.rejects(judgeIn(env, { ...right, phone_key: one }), /Contact the admin/);
  await assert.rejects(judgeIn({ ...env, JUDGE_PASSWORD: '' }, { ...right, password: '', phone_key: one }), /closed/);
});
