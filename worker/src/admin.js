/** The admin's dashboard: who may use Maya, and on which phone. It never shows what anyone said or wrote. */
import * as twilio from './twilio.js';
import { hash, same, secret } from './gate.js';
import { Refused } from './store.js';
import { dashboard } from './pages.js';

const HOURS = 12;
const COOKIE = '__Host-maya-admin';

async function isAdmin(env, request) {
  const token = new RegExp(`(?:^|; )${COOKIE}=([\\w-]{43})(?:;|$)`).exec(request.headers.get('cookie') ?? '')?.[1];
  return Boolean(token && await env.DB.prepare('SELECT 1 FROM admin_sessions WHERE hash = ? AND ends > ?').bind(await hash(token), Date.now()).first());
}
const cookie = (value, seconds) => ({ 'set-cookie': `${COOKIE}=${value}; Path=/; Max-Age=${seconds}; HttpOnly; Secure; SameSite=Strict` });

/** A phone number the way Twilio wants it. Ten digits alone are Indian. */
export function phoneOf(given) {
  const raw = String(given ?? '').trim();
  if (!raw) return '';
  const digits = raw.replace(/\D/g, ''), found = raw.startsWith('+') ? `+${digits}` : digits.length === 10 ? `+91${digits}` : /^0\d{10}$/.test(digits) ? `+91${digits.slice(1)}` : `+${digits}`;
  if (!/^\+[1-9]\d{9,14}$/.test(found)) throw new Refused(400, 'That phone number doesn’t look right. Use +91 and ten digits.');
  return found;
}
function emailOf(given) {
  const email = String(given ?? '').trim().toLowerCase();
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 120) throw new Refused(400, 'That email doesn’t look right.');
  return email;
}
const theUser = async (env, id) => (await env.DB.prepare('SELECT * FROM users WHERE id = ?').bind(id).first()) ?? (() => { throw new Refused(404, 'That person is gone. Reload the page.'); })();
const onePerPhone = async (env, phone, id) => {
  if (phone && await env.DB.prepare('SELECT 1 FROM users WHERE phone = ? AND id <> ?').bind(phone, id).first()) throw new Refused(409, 'Someone else already has that phone number.');
};

const routes = {
  'GET /api/users': async ({ env }) => {
    const [{ results: users }, line] = await Promise.all([
      env.DB.prepare(`SELECT u.*, (SELECT count(*) FROM sessions s WHERE s.user = u.id) AS phones, count(c.id) AS calls, coalesce(sum(c.seconds), 0) AS seconds
        FROM users u LEFT JOIN calls c ON c.user = u.id GROUP BY u.id ORDER BY u.status = 'asked' DESC, u.created`).all(),
      twilio.account(env).catch(() => null),
    ]);
    return { users: users.map((u) => ({ ...u, rings: !u.phone ? null : line && (!line.trial || line.verified.includes(u.phone)) })), line: line && { trial: line.trial, balance: line.balance, currency: line.currency } };
  },
  'POST /api/users': async ({ env, data }) => {
    const email = emailOf(data.email), phone = phoneOf(data.phone), known = await env.DB.prepare('SELECT id FROM users WHERE email = ?').bind(email).first();
    await onePerPhone(env, phone, known?.id ?? '');
    await env.DB.prepare(`INSERT INTO users (id, email, name, phone, status, created) VALUES (?,?,?,?,'allowed',?)
      ON CONFLICT (email) DO UPDATE SET status = 'allowed', name = CASE WHEN excluded.name <> '' THEN excluded.name ELSE name END, phone = CASE WHEN excluded.phone <> '' THEN excluded.phone ELSE phone END`)
      .bind(crypto.randomUUID(), email, String(data.name ?? '').trim().slice(0, 60), phone, Date.now()).run();
    return { ok: true };
  },
  'PATCH /api/users/:id': async ({ env, data, id }) => {
    const user = await theUser(env, id), phone = 'phone' in data ? phoneOf(data.phone) : user.phone, status = data.status ?? user.status;
    if (!['allowed', 'blocked'].includes(status) && status !== user.status) throw new Refused(400, 'Bad status');
    await onePerPhone(env, phone, id);
    await env.DB.prepare('UPDATE users SET name = ?, phone = ?, status = ? WHERE id = ?').bind('name' in data ? String(data.name).trim().slice(0, 60) : user.name, phone, status, id).run();
    // their sign-ins stay, so the app can say why, and work again if they are let back in
    if (status !== 'allowed' && user.status === 'allowed') await env.USERS.getByName(id).kick();
    return { ok: true };
  },
  /** Everything about them goes, for good. The page makes the admin type their email first. */
  'DELETE /api/users/:id': async ({ env, data, id }) => {
    const user = await theUser(env, id);
    if (String(data.email ?? '').trim().toLowerCase() !== user.email) throw new Refused(400, 'Type their email to delete them.');
    await env.DB.batch([env.DB.prepare('DELETE FROM sessions WHERE user = ?').bind(id), env.DB.prepare("UPDATE users SET status = 'blocked' WHERE id = ?").bind(id)]);
    await env.USERS.getByName(id).erase();
    await env.DB.batch([
      env.DB.prepare('DELETE FROM lines WHERE call_id IN (SELECT id FROM calls WHERE user = ?)').bind(id),
      ...['calls', 'lessons', 'answers', 'changes', 'ratings', 'books', 'moving', 'links', 'apps_off', 'sarvam'].map((t) => env.DB.prepare(`DELETE FROM ${t} WHERE user = ?`).bind(id)),
      env.DB.prepare('DELETE FROM users WHERE id = ?').bind(id),
    ]);
    return { ok: true };
  },
  'POST /api/users/:id/verify': async ({ env, id }) => {
    const user = await theUser(env, id);
    if (!user.phone) throw new Refused(400, 'Add their phone number first.');
    try { return { code: await twilio.verify(env, user.phone, user.name || user.email) }; } catch (e) { throw new Refused(502, `Twilio said: ${e.message}`); }
  },
  'POST /logout': async ({ env, request }) => {
    const token = new RegExp(`${COOKIE}=([\\w-]{43})`).exec(request.headers.get('cookie'))?.[1];
    await env.DB.prepare('DELETE FROM admin_sessions WHERE hash = ? OR ends < ?').bind(await hash(token), Date.now()).run();
    return Response.json({ ok: true }, { headers: cookie('', 0) });
  },
};

export async function admin(env, request, path, ip) {
  if (request.method === 'GET' && !path) return dashboard(await isAdmin(env, request));
  // a page elsewhere can't press these buttons for the admin
  if (request.method !== 'GET' && request.headers.get('origin') !== new URL(request.url).origin) throw new Refused(403, 'Wrong page');
  const data = request.method === 'GET' ? {} : await request.json().catch(() => ({}));
  if (request.method === 'POST' && path === '/login') {
    if (!(await env.LOGINS.limit({ key: ip })).success) throw new Refused(429, 'Too many tries. Wait a minute.');
    const [name, word] = await Promise.all([same(data.username, env.ADMIN_USER), same(data.password, env.ADMIN_PASSWORD)]);
    if (!name || !word) throw new Refused(401, 'Wrong username or password.');
    const token = secret();
    await env.DB.prepare('INSERT INTO admin_sessions (hash, ends) VALUES (?, ?)').bind(await hash(token), Date.now() + HOURS * 3_600_000).run();
    return Response.json({ ok: true }, { headers: cookie(token, HOURS * 3600) });
  }
  if (!await isAdmin(env, request)) throw new Refused(401, 'Sign in again.');
  const one = /^(\/api\/users)\/([0-9a-f-]{36})(\/verify)?$/.exec(path);
  const run = routes[`${request.method} ${one ? `${one[1]}/:id${one[3] ?? ''}` : path}`];
  if (!run) return null;
  const made = await run({ env, request, data, id: one?.[2] });
  return made instanceof Response ? made : Response.json(made);
}
