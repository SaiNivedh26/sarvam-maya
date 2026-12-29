/**
 * Maya's front door. People get in with Google and only when the admin allows them, Twilio with its signature, the admin
 * with a password. Everyone else sees the download page and nothing more.
 */
import * as store from './store.js';
import { isSigned } from './twilio.js';
import { profile, same, signIn, whoIs } from './gate.js';
import { judgeIn } from './judge.js';
import { admin } from './admin.js';
import { connect, dropLink, getLink, makeLink } from './connect.js';
import { translate } from './sarvam.js';
import { week, weekAloud } from './week.js';
import { apps, cowork, dropApp, keepNote, signIn as signInTo } from './cowork.js';
import { practise, signIn as signInToSarvam, signOut, signedIn } from './practice.js';
import { download } from './pages.js';
export { User } from './user.js';

const HEADERS = {
  'cache-control': 'no-store', 'x-robots-tag': 'noindex, nofollow', 'x-content-type-options': 'nosniff', 'referrer-policy': 'no-referrer',
  'strict-transport-security': 'max-age=31536000',
};
const ID = '([0-9a-f-]{36})';
const MOST_APK = 90_000_000;
const nothing = () => new Response(null, { status: 404 });
const ok = async (work) => { await work; return { ok: true }; };
async function body(request) {
  const raw = await request.text();
  if (raw.length > 1_000_000) throw new store.Refused(413, 'Too large');
  try { const data = JSON.parse(raw); if (data && typeof data === 'object') return data; } catch { /* below */ }
  throw new store.Refused(400, 'Bad request');
}
const latest = (env) => env.DB.prepare('SELECT * FROM releases ORDER BY code DESC LIMIT 1').first();
async function apk(env, code, name) {
  const file = await env.FILES.get(`app/${Number(code)}.apk`);
  return file ? new Response(file.body, { headers: { 'content-type': 'application/vnd.android.package-archive', 'content-length': file.size, 'content-disposition': `attachment; filename="maya-${name}.apk"` } }) : nothing();
}

/** Something Sarvam does for this person outside a call. */
async function made(env, user, work) {
  try { return await work({ env, id: user, log: (what, e) => console.log(what, e?.name ?? '') }); } catch (e) {
    if (e instanceof store.Refused) throw e;
    console.log('sarvam', e.name, String(e.message).slice(0, 120));
    throw new store.Refused(502, 'Maya couldn’t do that just now. Try again.');
  }
}

/** What a signed-in phone may ask, always about its own person. */
const routes = [
  ['GET', '/me', ({ env, user }) => profile(env, user)],
  ['POST', '/signout', ({ env, session }) => ok(env.DB.prepare('DELETE FROM sessions WHERE hash = ?').bind(session).run())],
  ['GET', '/book', ({ env, user }) => store.getBook(env, user)],
  ['PUT', '/book', async ({ env, user, request }) => store.putBook(env, user, await body(request))],
  ['GET', '/calls', async ({ env, user, url }) => ({ calls: await store.listCalls(env, user, url.searchParams.get('before')) })],
  ['GET', `/calls/${ID}`, async ({ env, user, parts }) => await store.getCall(env, user, parts[0]) ?? nothing()],
  ['DELETE', `/calls/${ID}`, ({ env, user, parts }) => ok(store.deleteCall(env, user, parts[0]))],
  ['GET', `/calls/${ID}/audio`, async ({ env, user, parts }) => {
    const file = await env.FILES.get(store.audioOf(user, parts[0]));
    return file ? new Response(file.body, { headers: { 'content-type': 'audio/wav', 'content-length': file.size } }) : nothing();
  }],
  ['POST', `/calls/${ID}/lines/(\\d{1,3})`, async ({ env, user, parts, request }) => ok(store.correct(env, user, parts[0], parts[1], await body(request)))],
  ['GET', `/calls/${ID}/lines/(\\d{1,3})/english`, async ({ env, user, parts }) => {
    const line = await store.getLine(env, user, parts[0], parts[1]);
    return line ? { english: await made(env, user, (me) => translate(me, line.text)) } : nothing();
  }],
  ['GET', '/week', ({ env, user }) => made(env, user, week)],
  ['GET', '/week/audio', ({ env, user }) => made(env, user, weekAloud)],
  ['POST', '/cowork', async ({ env, user, request, wait }) => { const { text } = await body(request); return wait(made(env, user, (me) => cowork(me, text))); }],
  ['POST', '/cowork/signin', async ({ env, user, request, wait }) => { const { app } = await body(request); return wait(made(env, user, (me) => signInTo(me, app))); }],
  ['GET', '/cowork/apps', ({ env, user, wait }) => wait(made(env, user, apps))],
  ['DELETE', '/cowork/apps/([a-z]{1,20})', ({ env, user, parts }) => ok(dropApp(env, user, parts[0]))],
  ['POST', '/practice', async ({ env, user, request }) => practise(env, user, await body(request))],
  ['POST', '/sarvam/signin', async ({ env, user, request }) => signInToSarvam(env, user, await body(request))],
  ['POST', '/sarvam/back', async ({ env, user, request }) => signedIn(env, user, await body(request))],
  ['DELETE', '/sarvam', ({ env, user }) => ok(signOut(env, user))],
  ['POST', '/cowork/note', async ({ env, user, request }) => keepNote(env, user, await body(request))],
  ['GET', '/link', ({ env, user }) => getLink(env, user)],
  ['POST', '/link', ({ env, user }) => makeLink(env, user)],
  ['DELETE', '/link', ({ env, user }) => ok(dropLink(env, user))],
  ['GET', '/lessons', async ({ env, user }) => ({ lessons: await store.listLessons(env, user) })],
  ['POST', `/lessons/${ID}`, async ({ env, user, parts, request }) => {
    const { status } = await body(request);
    if (!['live', 'off'].includes(status)) throw new store.Refused(400, 'Bad status');
    await store.judgeLesson(env, user, parts[0], status);
    await env.USERS.getByName(user).refresh(); // so it counts from the next line she says
    return { ok: true };
  }],
  ['GET', '/changes', async ({ env, user }) => ({ changes: await store.listChanges(env, user) })],
  ['GET', '/ratings', async ({ env, user }) => ({ ratings: await store.listRatings(env, user) })],
  ['POST', '/ratings', async ({ env, user, request }) => ok(store.rate(env, user, await body(request)))],
  ['GET', '/answers', async ({ env, user }) => ({ answers: await store.listAnswers(env, user) })],
  ['PUT', '/answers', async ({ env, user, request }) => ok(store.saveAnswers(env, user, await body(request)))],
  ['GET', '/stats', ({ env, user }) => store.stats(env, user)],
].map(([method, path, run]) => ({ method, path: new RegExp(`^${path}$`), run }));
const LIVE = /^\/(app$|talk$|clone(\/|$)|rhythm(\/|$)|notes$)/; // answered by the person's own space

async function publish(env, request, url, code) {
  const sha256 = url.searchParams.get('sha256') ?? '';
  if (!/^[0-9a-f]{64}$/.test(sha256)) throw new store.Refused(400, 'Bad checksum');
  if (Number(request.headers.get('content-length')) > MOST_APK) throw new store.Refused(413, 'Too large');
  const file = await env.FILES.put(`app/${Number(code)}.apk`, request.body, { sha256 }); // a broken upload is never offered
  await env.DB.prepare('INSERT INTO releases VALUES (?,?,?,?,?,?)').bind(Number(code), (url.searchParams.get('name') ?? '').slice(0, 20), (url.searchParams.get('notes') ?? '').slice(0, 600), file.size, sha256, Date.now()).run();
  return { ok: true };
}

async function answer(request, env, ctx) {
  const url = new URL(request.url), path = url.pathname, { method } = request, ip = request.headers.get('cf-connecting-ip') ?? 'unknown';
  const strangers = async () => { if (!(await env.STRANGERS.limit({ key: ip })).success) throw new store.Refused(429, 'Too many tries. Wait a minute.'); };

  if (method === 'GET' && path === '/') return download(await latest(env));
  if (method === 'GET' && path === '/maya.apk') { const l = await latest(env); return l ? apk(env, l.code, l.name) : nothing(); }
  // the app itself is public. It is no use without an account the admin allows
  if (method === 'GET' && path === '/app/latest') return await latest(env) ?? nothing();
  const build = method === 'GET' && /^\/app\/(\d{1,9})$/.exec(path);
  if (build) return apk(env, build[1], build[1]);
  if (path === '/admin' || path.startsWith('/admin/')) return admin(env, request, path.slice(6), ip);
  if (method === 'POST' && path === '/signin') { await strangers(); return signIn(env, await body(request)); }
  if (method === 'POST' && path === '/signin/judge') {
    await strangers(); // not the admin's stricter limit: judges in one room share an address, and the password is too long to guess
    return judgeIn(env, await body(request));
  }

  const merge = method === 'POST' && new RegExp(`^/voice/merge/${ID}$`).exec(path);
  if (merge) {
    if (!await isSigned(env, request, env.ADDRESS + path)) return new Response(null, { status: 403 });
    return env.USERS.getByName(merge[1]).fetch('https://' + url.host + '/voice/merge');
  }
  const media = new RegExp(`^/media/${ID}/([0-9a-f]{48})$`).exec(path);
  if (media && request.headers.get('upgrade') === 'websocket') {
    await strangers();
    // only for people who are on the list, so a stranger can't make spaces out of thin air
    if (!await env.DB.prepare("SELECT 1 FROM users WHERE id = ? AND status = 'allowed'").bind(media[1]).first()) return nothing();
    return env.USERS.getByName(media[1]).fetch(new Request(`https://${url.host}/media/${media[2]}`, request));
  }
  const release = method === 'PUT' && /^\/app\/(\d{1,9})$/.exec(path);
  if (release) {
    await strangers();
    return await same(request.headers.get('authorization'), env.PUBLISH_KEY && `Bearer ${env.PUBLISH_KEY}`) ? publish(env, request, url, release[1]) : nothing();
  }

  if (path === '/mcp') {
    const reply = await connect(env, request);
    if (reply) return reply;
    await strangers();
    return Response.json({ error: 'A key from the Maya app is needed.' }, { status: 401, headers: { 'www-authenticate': 'Bearer' } });
  }

  const who = await whoIs(env, request);
  if (!who) { await strangers(); return request.headers.has('authorization') ? Response.json({ detail: 'Sign in again.' }, { status: 401 }) : nothing(); }
  if (LIVE.test(path)) {
    const inside = new Request(request);
    inside.headers.set('x-session', who.session);
    inside.headers.delete('authorization');
    return env.USERS.getByName(who.id).fetch(inside);
  }
  const wait = (work) => { ctx.waitUntil(work.catch(() => {})); return work; }; // tidies up even if the phone hangs up
  for (const route of routes) {
    const found = route.method === method && route.path.exec(path);
    if (found) return route.run({ env, request, url, user: who.id, session: who.session, parts: found.slice(1), wait });
  }
  return nothing();
}

export default {
  async fetch(request, env, ctx) {
    let made;
    try {
      made = await answer(request, env, ctx) ?? nothing();
      if (!(made instanceof Response)) made = Response.json(made);
    } catch (e) {
      if (!(e instanceof store.Refused)) console.log(request.method, new URL(request.url).pathname.split('/')[1], e.name, String(e.message).slice(0, 120));
      made = e instanceof store.Refused ? Response.json({ detail: e.message }, { status: e.status }) : Response.json({ detail: 'Something went wrong. Try again.' }, { status: 500 });
    }
    if (made.status === 101) return made;
    made = new Response(made.body, made);
    for (const [k, v] of Object.entries(HEADERS)) made.headers.set(k, v);
    return made;
  },
};
