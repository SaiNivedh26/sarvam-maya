// A sikku kolam: one closed line that goes round every dot. The line runs diagonally between the dots and
// bounces off walls; walls are placed at random, the same in all four quarters, until a single line covers everything.
const R = 3; // dots from the centre to a corner: 1, 3, 5, 7, 5, 3, 1

export const dots = [];
for (let x = -R; x <= R; x++) for (let y = -R; y <= R; y++) if (Math.abs(x) + Math.abs(y) <= R) dots.push([x, y]);

// Places are doubled, so a dot is (even, even) and the gap between two dots is (odd, even) or (even, odd).
const inside = (x, y) => Math.abs(x) + Math.abs(y) <= 2 * R;
const edge = (x, y) => (x % 2 ? !inside(x - 1, y) || !inside(x + 1, y) : !inside(x, y - 1) || !inside(x, y + 1));

function walls(random) {
  const set = new Set();
  for (const [x, y] of dots) for (let [a, b] of [[2 * x + 1, 2 * y], [2 * x, 2 * y + 1]]) {
    if (edge(a, b) || random() > .35) continue;
    for (let i = 0; i < 4; i++) { set.add(`${a},${b}`); [a, b] = [-b, a]; }
  }
  return set;
}

function trace(set) {
  let x = -2 * R - 1, y = 0, dx = 1, dy = 1;
  const steps = [];
  do {
    const upright = x % 2 !== 0, wall = edge(x, y) || set.has(`${x},${y}`);
    steps.push(wall
      // turn just short of an inner wall, so the two lines beside it do not touch
      ? { x: x + (edge(x, y) || !upright ? 0 : dx * .3), y: y + (edge(x, y) || upright ? 0 : dy * .3), tx: upright ? 0 : dx * 1.7, ty: upright ? dy * 1.7 : 0, z: 0 }
      : { x, y, tx: dx, ty: dy, z: (dx === dy) === upright ? 1 : -1 }); // over one line, under the next
    x += dx; y += dy;
    if (edge(x, y) || set.has(`${x},${y}`)) { if (x % 2) dx = -dx; else dy = -dy; }
  } while (x !== -2 * R - 1 || y !== 0);
  return steps;
}

/** The line as [x, y, z] steps with their directions; every kolam has four steps for each dot. */
export function kolam(random = Math.random) {
  for (;;) {
    const steps = trace(walls(random));
    if (steps.length === 4 * dots.length) return steps;
  }
}

/** Fills xyz with n points along the smoothed line, one unit from dot to dot. */
export function smooth(steps, n, xyz = new Float32Array(3 * n)) {
  for (let i = 0; i < n; i++) {
    const at = i / (n - 1) * steps.length, k = Math.floor(at) % steps.length, u = at - Math.floor(at);
    const a = steps[k], b = steps[(k + 1) % steps.length], u2 = u * u, u3 = u2 * u;
    const h = 2 * u3 - 3 * u2 + 1, s = u3 - 2 * u2 + u, e = u3 - u2;
    xyz[3 * i] = (h * a.x + s * a.tx + (1 - h) * b.x + e * b.tx) / 2;
    xyz[3 * i + 1] = (h * a.y + s * a.ty + (1 - h) * b.y + e * b.ty) / 2;
    xyz[3 * i + 2] = h * a.z + (1 - h) * b.z;
  }
  return xyz;
}
