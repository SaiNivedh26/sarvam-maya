// The opening scroll: one line that is a phone cord, then a flat call, then a voice, then a kolam.
// Each is a formula for the same points, and scrolling moves the points from one to the next.
import { dots, kolam, smooth } from './kolam.js';

const thread = document.querySelector('.thread'), pin = thread.querySelector('.pin'), canvas = thread.querySelector('canvas');
const handset = thread.querySelector('.handset'), sun = thread.querySelector('.sun'), land = thread.querySelector('.land'), beats = [...thread.querySelectorAll('.beat')];
const gl = !matchMedia('(prefers-reduced-motion: reduce)').matches && canvas.getContext('webgl', { antialias: true, alpha: true });

// the radio's wallpaper is a kolam too
const paper = smooth(kolam(), 700), at = (i) => `${(paper[3 * i] + 4).toFixed(2)} ${(paper[3 * i + 1] + 4).toFixed(2)}`;
document.querySelector('.mix').style.setProperty('--paper', `url("data:image/svg+xml,${encodeURIComponent(`<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 8 8'><path d='M${Array.from({ length: 700 }, (_, i) => at(i)).join('L')}' fill='none' stroke='#fff' stroke-width='.1' opacity='.6'/></svg>`)}")`);

if (gl) start(); // without it the page stays as plain, stacked text

function start() {
  thread.classList.add('live');
  const N = innerWidth < 860 ? 1500 : 2200, SIDES = 9, EYE = 3.4; // the view is 2 units high and EYE units away
  const clamp = (v, a = 0, b = 1) => Math.min(b, Math.max(a, v)), mix = (a, b, k) => a + (b - a) * k;
  const ease = (v) => { v = clamp(v); return v * v * (3 - 2 * v); }, span = (p, a, b) => clamp((p - a) / (b - a));
  const hex = (h) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16) / 255);

  // ----- drawing: a tube for the line, round points for the dots -----
  const program = (vertex, fragment) => {
    const p = gl.createProgram();
    for (const [type, code] of [[gl.VERTEX_SHADER, vertex], [gl.FRAGMENT_SHADER, 'precision mediump float;' + fragment]]) {
      const s = gl.createShader(type); gl.shaderSource(s, code); gl.compileShader(s); gl.attachShader(p, s);
    }
    gl.linkProgram(p);
    return { p, at: (n) => gl.getAttribLocation(p, n), u: (n) => gl.getUniformLocation(p, n) };
  };
  const place = `uniform float aspect; vec4 place(vec3 q) { float w = ${EYE.toFixed(1)} - q.z; return vec4(q.x * ${EYE.toFixed(1)} / aspect, q.y * ${EYE.toFixed(1)}, -q.z * .3 * w, w); }`;
  const tube = program(`attribute vec3 q, n; varying vec3 m; ${place} void main() { m = n; gl_Position = place(q); }`,
    `varying vec3 m; uniform vec3 dark, base, light; void main() { float l = dot(normalize(m), vec3(-.46, .68, .57));
     gl_FragColor = vec4(mix(mix(dark, base, smoothstep(-.4, .1, l)), light, smoothstep(.7, .9, l)), 1.); }`);
  const bead = program(`attribute vec3 q; uniform float size; ${place} void main() { gl_Position = place(q); gl_PointSize = size * ${EYE.toFixed(1)} / gl_Position.w; }`,
    `uniform vec3 base; void main() { float d = length(gl_PointCoord - .5); if (d > .5) discard; gl_FragColor = vec4(base, 1.); }`);
  const skin = new Float32Array(N * SIDES * 6), faces = new Uint16Array((N - 1) * SIDES * 6);
  for (let i = 0, k = 0; i < N - 1; i++) for (let s = 0; s < SIDES; s++) {
    const a = i * SIDES + s, b = i * SIDES + (s + 1) % SIDES;
    faces.set([a, b, a + SIDES, b, b + SIDES, a + SIDES], k); k += 6;
  }
  const skinBuffer = gl.createBuffer(), beadBuffer = gl.createBuffer(), faceBuffer = gl.createBuffer();
  gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER, faceBuffer); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER, faces, gl.STATIC_DRAW);
  gl.enable(gl.DEPTH_TEST);

  // ----- the four shapes; each writes the place of point t (0 to 1) into out -----
  let W, H, aspect, wide, gap, hang;
  const out = [0, 0, 0], shapes = [
    function cord(t, now) { // a coil hanging from above, swinging
      const y = mix(1.35, hang.y, t), turn = t * hang.turns * Math.PI * 2, r = hang.r * Math.min(1, (1 - t) * 14), a = swing(now) * (1.35 - y);
      out[0] = hang.x + a + Math.cos(turn) * r; out[1] = y + Math.sin(turn) * r * .22; out[2] = Math.sin(turn) * r;
    },
    function flat(t) { out[0] = (t - .5) * gap * 30; out[1] = level; out[2] = 0; },
    function voice(t, now) { // over one dot and under the next, as loud as the voice is
      const x = (t - .5) * 30, loud = .55 + .3 * Math.sin(x * .55 - now * 2.1) + .15 * Math.sin(x * 1.3 + now * 3.3);
      out[0] = x * gap; out[1] = level + Math.sin((x + .5) * Math.PI) * loud * (wide ? .36 : .3); out[2] = Math.cos((x + .5) * Math.PI) * .12;
    },
    function drawn(t, now, i) {
      const j = 3 * i, x = mix(old[j], line[j], renew(t)), y = mix(old[j + 1], line[j + 1], renew(t));
      floor(x, y, mix(old[j + 2], line[j + 2], renew(t)) * .09);
    }];
  let level = -.2, tilt = 0, turnBy = 0, size, middle, fresh = 1;
  const swing = (now) => Math.sin(now * 1.15) * .05 + sway;
  const renew = (t) => ease(fresh * 1.6 - t * .6);
  function floor(x, y, z) { // turns the kolam a little, and lays it down on the ground at the end
    const c = Math.cos(turnBy), s = Math.sin(turnBy), a = (x * c - y * s) * size, b = (x * s + y * c) * size;
    out[0] = middle.x + a; out[1] = mix(middle.y, wide ? -.12 : .28, tilt) + b * Math.cos(tilt * 1.15) - z * size * Math.sin(tilt); out[2] = z * size - b * Math.sin(tilt * 1.15);
  }
  let line = smooth(kolam(), N), old = line;
  thread.querySelector('.another').onclick = () => { if (fresh < 1) return; old = line; line = smooth(kolam(), N); fresh = 0; };

  // ----- the scroll: when each change happens, and the colours on the way -----
  const changes = [[.09, .27], [.37, .5], [.58, .77]];
  const shown = [[-1, .1], [.2, .36], [.42, .57], [.7, 2]];
  const colours = [[0, '#cfe0ec'], [.1, '#cfe0ec'], [.24, '#e7e4ef'], [.36, '#e7e4ef'], [.46, '#fbdcc6'], [.58, '#fbdcc6'], [.7, '#fff3da'], [1, '#fff3da']].map(([p, c]) => [p, hex(c)]);
  const red = ['#762319', '#c8452f', '#ee9a84'], paints = [red, ['#1c2750', '#34437f', '#7f8bbd'], red, red].map((set) => set.map(hex));
  const blend = (list, p) => { const i = Math.max(1, list.findIndex(([at]) => at >= p)); const [a, from] = list[i - 1], [b, to] = list[i]; return from.map((v, k) => mix(v, to[k], span(p, a, b))); };

  function resize() {
    W = pin.clientWidth; H = pin.clientHeight; aspect = W / H; wide = W > 860;
    const sharp = Math.min(devicePixelRatio, wide ? 2 : 1.75);
    canvas.width = W * sharp; canvas.height = H * sharp;
    gl.viewport(0, 0, canvas.width, canvas.height);
    gap = Math.max(.17, aspect * .086);
    hang = wide ? { x: aspect * .59, y: .12, r: .13, turns: 17 } : { x: aspect * .12, y: .6, r: .05, turns: 12 };
    size = wide ? Math.min(.245, aspect * .135) : Math.min(H < 760 ? .094 : .115, aspect * .25);
    middle = wide ? { x: aspect * .46, y: 0 } : { x: 0, y: .36 };
    handset.style.height = `${H * (wide ? .43 : .25)}px`;
  }

  let air, last = 0, seen = 0, sway = 0, pushed = 0, scrolled = scrollY;
  const P = new Float32Array(3 * N), spots = new Float32Array(3 * dots.length);
  const row = dots.map((_, i) => i - (dots.length - 1) / 2);

  function draw(ms) {
    requestAnimationFrame(draw);
    const box = thread.getBoundingClientRect();
    if (box.bottom < 0 || document.hidden) return;
    const now = ms / 1000, step = Math.min(.05, now - last); last = now;
    const p = clamp(-box.top / (box.height - H));
    seen += (p - seen) * (1 - Math.exp(-step * 9)); // follow the wheel smoothly
    if (Math.abs(p - seen) < .0002) seen = p;
    pushed += ((scrollY - scrolled) * -.0006 - pushed * 6) * step * 6; scrolled = scrollY; // a scroll gives the cord a push
    sway += (clamp(pushed, -.25, .25) - sway) * Math.min(1, step * 5);
    fresh = Math.min(1, fresh + step / 1.8);
    tilt = ease(span(seen, .86, 1)); turnBy = (1 - ease(span(seen, .58, .82))) * -1.2 + Math.sin(now * .3) * .03;
    level = wide ? -.38 : -.2;

    const from = changes.findLastIndex(([a]) => seen >= a), k = from < 0 ? 0 : span(seen, ...changes[from]);
    const one = shapes[Math.max(0, from)], two = shapes[from + 1] ?? one, thick = wide ? [.03, .014, .024, .021] : [.02, .011, .018, .0125];
    const r = mix(thick[Math.max(0, from)], thick[from + 1] ?? 0, k);
    for (let i = 0; i < N; i++) {
      const t = i / (N - 1), m = ease(k * 1.7 - t * .7); // the change runs along the line rather than happening everywhere at once
      one(t, now, i); let [x, y, z] = out;
      if (m > 0) { two(t, now, i); x = mix(x, out[0], m); y = mix(y, out[1], m); z = mix(z, out[2], m); }
      P[3 * i] = x; P[3 * i + 1] = y; P[3 * i + 2] = z;
    }
    let ux = 0, uy = 0, uz = 1;
    for (let i = 0, o = 0; i < N; i++) {
      const a = 3 * Math.max(0, i - 1), b = 3 * Math.min(N - 1, i + 1);
      let tx = P[b] - P[a], ty = P[b + 1] - P[a + 1], tz = P[b + 2] - P[a + 2], l = Math.hypot(tx, ty, tz) || 1;
      tx /= l; ty /= l; tz /= l;
      const d = ux * tx + uy * ty + uz * tz; ux -= d * tx; uy -= d * ty; uz -= d * tz; // carry the side along, so the tube never twists
      l = Math.hypot(ux, uy, uz);
      if (l < .001) { ux = ty; uy = -tx; uz = 0; l = Math.hypot(ux, uy) || 1; }
      ux /= l; uy /= l; uz /= l;
      const vx = ty * uz - tz * uy, vy = tz * ux - tx * uz, vz = tx * uy - ty * ux;
      for (let s = 0; s < SIDES; s++) {
        const c = Math.cos(s / SIDES * 6.2832), e = Math.sin(s / SIDES * 6.2832), nx = c * ux + e * vx, ny = c * uy + e * vy, nz = c * uz + e * vz;
        skin[o++] = P[3 * i] + nx * r; skin[o++] = P[3 * i + 1] + ny * r; skin[o++] = P[3 * i + 2] + nz * r;
        skin[o++] = nx; skin[o++] = ny; skin[o++] = nz;
      }
    }
    const woven = ease(span(seen, .56, .74));
    dots.forEach(([x, y], i) => {
      floor(x, y, 0);
      spots[3 * i] = mix(row[i] * gap, out[0], woven); spots[3 * i + 1] = mix(level, out[1], woven); spots[3 * i + 2] = mix(.03, out[2], woven);
    });

    const paint = paints[Math.max(0, from)].map((c, i) => c.map((v, j) => mix(v, (paints[from + 1] ?? paints[3])[i][j], ease(k))));
    gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
    gl.useProgram(tube.p);
    gl.bindBuffer(gl.ARRAY_BUFFER, skinBuffer); gl.bufferData(gl.ARRAY_BUFFER, skin, gl.DYNAMIC_DRAW);
    for (const [name, at] of [['q', 0], ['n', 12]]) { gl.enableVertexAttribArray(tube.at(name)); gl.vertexAttribPointer(tube.at(name), 3, gl.FLOAT, false, 24, at); }
    gl.uniform1f(tube.u('aspect'), aspect);
    ['dark', 'base', 'light'].forEach((n, i) => gl.uniform3fv(tube.u(n), paint[i]));
    gl.drawElements(gl.TRIANGLES, faces.length, gl.UNSIGNED_SHORT, 0);
    const big = ease(span(seen, .19, .29)) * mix(wide ? .062 : .05, wide ? .034 : .021, woven);
    if (big > .001) {
      gl.useProgram(bead.p);
      gl.bindBuffer(gl.ARRAY_BUFFER, beadBuffer); gl.bufferData(gl.ARRAY_BUFFER, spots, gl.DYNAMIC_DRAW);
      gl.enableVertexAttribArray(bead.at('q')); gl.vertexAttribPointer(bead.at('q'), 3, gl.FLOAT, false, 0, 0);
      gl.uniform1f(bead.u('aspect'), aspect); gl.uniform1f(bead.u('size'), big * canvas.height / 2);
      gl.uniform3fv(bead.u('base'), hex('#34437f'));
      gl.drawArrays(gl.POINTS, 0, dots.length);
    }

    // ----- what is not in the canvas: the handset on the cord's end, the sun, the words -----
    const drop = ease(span(seen, .03, .17)), a = swing(now) * (1.35 - hang.y);
    handset.style.transform = `translate(${((hang.x + a) / aspect + 1) * W / 2}px, ${(1 - hang.y) * H / 2 + drop * H * 1.1}px) translateX(-50%) rotate(${-swing(now) * 1.1 + drop * .5}rad)`;
    handset.style.visibility = drop < 1 ? '' : 'hidden';
    sun.style.transform = `translate(-50%, ${ease(span(seen, .02, .24)) * H * 1.15}px)`;
    const sky = blend(colours, seen).map((v) => Math.round(v * 255));
    if (air !== (air = `rgb(${sky})`)) pin.style.setProperty('--air', air); // recolouring the hills is slow, so only when needed
    land.style.opacity = 1 - span(seen, .54, .68); land.style.transform = `translateY(${span(seen, 0, .6) * 22}%)`;
    beats.forEach((beat, i) => {
      const o = Math.min(i ? span(seen, shown[i][0], shown[i][0] + .035) : 1, 1 - span(seen, shown[i][1], shown[i][1] + .035));
      beat.style.opacity = o; beat.style.visibility = o ? 'visible' : 'hidden';
      beat.style.setProperty('--off', `${(seen < shown[i][0] + .04 ? 1 - o : o - 1) * 3}rem`);
    });
  }
  resize(); addEventListener('resize', resize);
  requestAnimationFrame((ms) => { last = ms / 1000; seen = clamp(-thread.getBoundingClientRect().top / (thread.offsetHeight - H)); draw(ms); });
}
