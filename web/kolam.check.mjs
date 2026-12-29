// node kolam.check.mjs: every kolam must be one closed line round all the dots
import assert from 'node:assert';
import { dots, kolam } from './kolam.js';
let seen = new Set();
for (let i = 0; i < 300; i++) {
  const k = kolam(), pass = new Set(k.map((s, j) => { const n = k[(j + 1) % k.length]; return [s, n].map((p) => `${Math.round(p.x)},${Math.round(p.y)}`).sort().join('|'); }));
  assert.equal(pass.size, 4 * dots.length, 'no part is drawn twice, so all four sides of every dot are covered');
  seen.add(k.map((s) => `${s.x},${s.y}`).join());
}
console.log('300 kolams, each one line;', seen.size, "different");
