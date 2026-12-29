/**
 * The judges' way in: one email and password, made by deploy.py. Every phone that uses them gets a space of its own with
 * made-up people and calls to look at, so no judge ever sees another's contacts, calls or voice.
 */
import { begin, hash, JUDGES, same } from './gate.js';
import { Refused } from './store.js';

const MOST = 60; // phones, so a password that gets around can't fill the place
const DAY = 86_400_000;

// numbers no phone company gives out, so a tap on Call can't reach a stranger
const PEOPLE = [
  { number: '+910000000001', name: 'Amma', relationship: 'Mother', calls: 'Amma' },
  { number: '+910000000002', name: 'Ravi', relationship: 'Friend', calls: 'Ravi' },
];
const CALLS = [
  {
    ago: 3, seconds: 184, who: 0, feeling: 'happy', summary: 'Example call. Her knee is better. She asked when you are coming home.',
    actions: [{ who: 'me', what: 'Check the weekend bus' }, { who: 'me', what: 'Tell Amma the date' }],
    lines: [
      ['Them', 'சாப்பிட்டியா? Work ரொம்ப busy ஆ?'], ['Maya', 'சாப்பிட்டாச்சு மா. உங்க knee எப்படி இருக்கு?', 5],
      ['Them', 'இப்போ பரவால்ல. நீ எப்போ வருவ?'], ['Maya', 'இன்னும் முடிவு செய்யவில்லை மா, பார்த்து சொல்கிறேன்.', 2, 'இன்னும் fix ஆகல மா, பாத்துட்டு சொல்றேன்.'],
    ],
  },
  {
    ago: 1, seconds: 126, who: 1, feeling: 'worried', summary: 'Example call. He has an interview tomorrow and wants your resume template.',
    actions: [{ who: 'me', what: 'Send Ravi the resume template' }],
    lines: [
      ['Them', 'டேய், நாளைக்கு interview டா. கொஞ்சம் tension ஆ இருக்கு.'], ['Maya', 'அய்யோ, நீ நல்லா பண்ணுவ டா. என்ன role?', 5],
      ['Them', 'Backend developer. உன் resume template அனுப்புறியா?'], ['Maya', 'சரி டா, night அனுப்பிடுறேன்.', 5],
    ],
  },
];

/** The space's first contents, only if [id] is there. */
function examples(env, id, now) {
  const people = Object.fromEntries(PEOPLE.map((p, i) => [p.number.slice(-10), { ...p, mix: 'Tanglish', cards: [], memories: [], muted: false, lastCall: now - CALLS.find((c) => c.who === i).ago * DAY, changed: now }]));
  const book = JSON.stringify({ people, gone: {}, prefs: { mix: { v: 'Tanglish', at: now } } });
  return [
    env.DB.prepare('INSERT INTO books (user, version, data, changed) VALUES (?, 1, ?, ?)').bind(id, book, now),
    ...CALLS.flatMap((c) => {
      const call = crypto.randomUUID(), { name, relationship } = PEOPLE[c.who];
      return [
        env.DB.prepare("INSERT INTO calls (id, user, started, seconds, name, relationship, mix, receipt, audio) VALUES (?,?,?,?,?,?,'Tanglish',?,0)")
          .bind(call, id, now - c.ago * DAY, c.seconds, name, relationship, JSON.stringify({ summary: c.summary, feeling: c.feeling, actions: c.actions, cards: [] })),
        ...c.lines.map(([who, text, score = null, better = ''], n) => env.DB.prepare('INSERT INTO lines (call_id, n, who, text, at, score, better) VALUES (?,?,?,?,?,?,?)').bind(call, n, who, text, n * 6000, score, better)),
      ];
    }),
  ];
}

export async function judgeIn(env, { email, password, phone_key: key, device }) {
  if (!env.JUDGE_PASSWORD) throw new Refused(403, 'Judge sign-in is closed.');
  const right = await Promise.all([same(String(email ?? '').trim().toLowerCase(), env.JUDGE_EMAIL), same(String(password ?? '').trim(), env.JUDGE_PASSWORD)]);
  if (!right.every(Boolean)) throw new Refused(401, 'Wrong email or password.');
  if (!/^[\w-]{43}$/.test(key ?? '')) throw new Refused(400, 'Update the app, then sign in again.');
  const mine = `judge-${(await hash(key)).slice(0, 16)}${JUDGES}`, now = Date.now(), id = crypto.randomUUID();
  const find = () => env.DB.prepare('SELECT id, status FROM users WHERE email = ?').bind(mine).first();
  let user = await find();
  if (!user) {
    const { meta } = await env.DB.prepare("INSERT INTO users (id, email, name, status, created, seen) SELECT ?, ?, 'Judge', 'allowed', ?, ? WHERE (SELECT count(*) FROM users WHERE email LIKE ?) < ? ON CONFLICT DO NOTHING")
      .bind(id, mine, now, now, `judge-%${JUDGES}`, MOST).run();
    if (meta.changes) await env.DB.batch(examples(env, id, now));
    user = await find();
    if (!user) throw new Refused(403, 'All the judge places are taken. Contact the admin.');
  }
  return begin(env, user, 'Judge', device);
}
