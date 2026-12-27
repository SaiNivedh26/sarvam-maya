import assert from 'node:assert/strict';
import { test } from 'node:test';
import { Ear, sameWords, settle } from '../src/hearing.js';
import { START, decide, fit, rival } from '../src/rhythm.js';
import { clearWin, readGrade } from '../src/loop.js';
import { readReply } from '../src/notes.js';
import { fromUlaw, median, reshape, tune, pcmWav, readWav, resample, toUlaw } from '../src/sound.js';
import { promptly } from '../src/sarvam.js';
import { steady, tighten } from '../src/delivery.js';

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
