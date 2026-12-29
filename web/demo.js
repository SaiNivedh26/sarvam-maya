// The acted call. Nothing here leaves the page: the lines are in calls.json and the voices are recordings in voice/.
const $ = (id) => document.getElementById(id);
const stage = $('stage'), clip = new Audio();
const calls = fetch('calls.json').then((r) => r.json());
let run = 0; // goes up whenever a call starts or ends, so an older call stops by itself
let sound = true, choose, last;

const make = (tag, props = {}, ...inside) => { const e = Object.assign(document.createElement(tag), props); e.append(...inside); return e; };
const wait = (ms) => new Promise((done) => setTimeout(done, ms));
/** Moves something, and goes on in time even where the browser is not drawing, such as a hidden tab. */
const move = (what, steps, duration, easing = 'linear') => {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  what.animate(steps, { duration, easing });
  return wait(duration);
};
const line = (tag, { text, english }, props) => make(tag, props, text, make('small', { textContent: english }));

function show(at) {
  stage.dataset.at = at;
  for (const view of ['home', 'call', 'receipt']) $(view).hidden = view !== at;
}

/** Plays a line, or waits about as long as it would take if there is no sound. */
async function speak(name, text, who) {
  stage.dataset.talking = who; // her voice comes along the wire, yours goes back
  clip.src = `voice/${name}.mp3`;
  clip.muted = !sound;
  await new Promise((done) => {
    clip.onended = clip.onpause = done;
    clip.onerror = () => setTimeout(done, 900 + text.length * 55);
    clip.play().catch(clip.onerror);
    // a clip that never arrives must not hold up the call
    setTimeout(() => { if (!clip.currentTime) done(); }, 4000);
  });
  delete stage.dataset.talking;
}

function add(said, by) { // by: 'you', 'maya' or, for the person you called, nothing
  $('lines').append(line('li', said, { className: by ?? '' }));
  $('lines').scrollTop = $('lines').scrollHeight;
}

/** You both go quiet, and Maya joins: from here the scene and her lines are red, where yours were blue. */
async function join(over) {
  const pause = make('li', { className: 'quiet' }, make('i'), make('i'), make('i'));
  $('lines').append(pause); $('lines').scrollTop = $('lines').scrollHeight;
  $('asks').textContent = 'You’ve run out of things to say';
  await wait(1900);
  if (over()) return;
  pause.remove();
  stage.dataset.maya = '';
  $('mix').textContent = 'Maya is on the line';
}

/** Resolves to the reply that was tapped, or to Maya's own pick when she answers by herself. */
function pickReply(turn) {
  $('asks').textContent = 'What should Maya say?';
  $('waiting').hidden = $('thinking').hidden = true;
  return new Promise((done) => {
    choose = (i) => { choose = null; $('replies').replaceChildren(); $('waiting').hidden = false; done(i); };
    $('replies').replaceChildren(...turn.replies.map((r, i) => line('button', r, { className: 'reply', onclick: () => choose?.(i) })));
    if ($('auto').checked) setTimeout(() => $('auto').checked && choose?.(turn.pick), 1400);
    $('auto').onchange = () => $('auto').checked && choose?.(turn.pick);
  });
}

async function call(who) {
  const mine = ++run, all = await calls, them = all[who], heard = [];
  const over = () => mine !== run;
  if (over()) return;
  last = { who, all, them, heard, said: [] };
  $('who').textContent = them.name;
  $('mix').textContent = `Ringing, in ${them.mix}`;
  $('asks').textContent = 'Calling';
  $('waiting').textContent = 'Just the two of you for now.';
  $('waiting').hidden = false; $('thinking').hidden = true;
  delete stage.dataset.maya;
  $('lines').replaceChildren(); $('replies').replaceChildren();
  stage.dataset.who = who;
  show('call');
  $('call').focus({ preventScroll: true });
  stage.scrollIntoView();
  ring();
  await wait(2300);
  if (over()) return;
  $('mix').textContent = `On the call, in ${them.mix}`;
  for (const [i, turn] of them.turns.entries()) {
    $('asks').textContent = `${them.name} is talking`;
    add(turn); heard.push(turn);
    await speak(`${who}-${i}`, turn.text, 'them');
    if (over()) return;
    if (!turn.replies) break;
    const yours = turn.replies.length === 1; // the first answer is your own
    if (!yours) {
      if (!('maya' in stage.dataset)) await join(over);
      if (over()) return;
      $('asks').textContent = 'Maya is thinking';
      $('waiting').hidden = true; $('thinking').hidden = false;
      await wait(1500);
      if (over()) return;
    }
    const j = yours ? 0 : await pickReply(turn);
    if (over()) return;
    $('asks').textContent = yours ? 'You’re talking' : 'Maya is talking';
    $('waiting').textContent = yours ? 'Just the two of you for now.' : `${them.name} hears your own voice.`;
    add(turn.replies[j], yours ? 'you' : 'maya'); last.said.push(turn.replies[j]);
    await speak(`${who}-${i}-${j}`, turn.replies[j].text, 'you');
    await wait(350);
    if (over()) return;
  }
  await wait(500);
  if (!over()) hangUp();
}

function hangUp() {
  run++; choose = null; clip.pause(); delete stage.dataset.talking;
  const { them, heard, said, who } = last;
  if (!heard.length) return show('home');
  const todo = said.map((r) => r.todo).filter(Boolean), paper = $('paper');
  paper.replaceChildren(
    make('h2', { textContent: them.name }),
    make('div', {}, make('p', { textContent: heard.map((t) => t.noted).filter(Boolean).join(' ') }),
      ...(heard.length > 1 ? [make('p', { className: 'mood', textContent: them.mood })] : [])));
  if (todo.length) paper.append(make('div', {}, make('h3', { textContent: 'To do' }),
    ...todo.map((t) => make('label', {}, make('input', { type: 'checkbox' }), t))));
  if (heard.length === them.turns.length) paper.append(make('div', {}, make('h3', { textContent: 'Ask next time' }), make('p', { textContent: them.next })));
  const all = Object.entries(last.all), [next, { name }] = all[(all.findIndex(([w]) => w === who) + 1) % all.length];
  $('again').dataset.call = next;
  $('again').textContent = `Call ${name}`;
  show('receipt');
  $('receipt').focus({ preventScroll: true });
  stage.scrollIntoView();
}

document.addEventListener('click', (e) => { const who = e.target.closest('[data-call]')?.dataset.call; if (who) call(who); });
$('end').onclick = hangUp;
$('sound').onclick = () => { sound = !sound; clip.muted = !sound; $('sound').textContent = sound ? 'Sound on' : 'Sound off'; $('sound').setAttribute('aria-pressed', sound); };

// Lift the receiver: push it up, or just click it.
const receiver = $('receiver');
let from = null;
receiver.onpointerdown = (e) => { if (stage.dataset.at === 'call') return; from = e.clientY; receiver.setPointerCapture(e.pointerId); receiver.classList.add('held'); };
receiver.onpointermove = (e) => { if (from !== null) receiver.style.setProperty('--lift', `${Math.max(-120, Math.min(0, e.clientY - from))}px`); };
receiver.onpointerup = receiver.onpointercancel = (e) => {
  if (from === null) return;
  const up = from - e.clientY; from = null;
  receiver.classList.remove('held'); receiver.style.removeProperty('--lift');
  if (e.type === 'pointerup' && (up > 40 || Math.abs(up) < 5)) call('amma');
};

// ----- the phone's own sounds, made here rather than loaded -----
let audio;
function tone(hz, at, long, loud) {
  if (!sound) return;
  audio ??= new AudioContext();
  const o = audio.createOscillator(), g = audio.createGain(), start = audio.currentTime + at;
  o.frequency.value = hz;
  g.gain.setValueAtTime(loud, start); g.gain.setTargetAtTime(0, start + long, .02);
  o.connect(g).connect(audio.destination); o.start(start); o.stop(start + long + .2);
}
const ring = () => { for (const at of [.1, .7]) { tone(400, at, .4, .06); tone(425, at, .4, .06); } }; // two short rings, as phones in India do

// ----- the dial: a hole turns to the finger stop and back. 1 is Amma, 2 is Nani, 3 is Karthik -----
let turning = false;
$('dial').onclick = async (e) => {
  const digit = e.target.closest('.hole')?.dataset.digit;
  if (!digit || turning || stage.dataset.at === 'call') return;
  turning = true;
  const pulses = +digit || 10, turn = 30 + pulses * 30, there = 180 + turn * 1.6, back = pulses * 95 + 120;
  for (let i = 0; i < pulses; i++) tone(1300, (there + 90 + i * 95) / 1000, .004, .12);
  await move($('dial'), [{ transform: 'none', easing: 'ease-in-out' }, { transform: `rotate(${turn}deg)`, offset: there / (there + back) }, { transform: 'none' }], there + back);
  turning = false;
  const who = ['amma', 'nani', 'karthik'][digit - 1];
  if (who) call(who);
};

// ----- the radio: tuning gives static, and letting go settles on the nearest mix and plays it -----
const tapes = fetch('tapes.json').then((r) => r.json()), player = new Audio(), radio = document.querySelector('.radio');
const tune = $('tune'), stations = [...radio.querySelectorAll('li')], speaker = radio.querySelector('.speaker'), pen = speaker.getContext('2d');
const hues = ['#c8452f', '#dd8a1f', '#2f8a63', '#a63a78', '#3d53a3', '#1c7f88'];
let hiss, ear;

/** Rings of holes, each opened wider by the voice as it passes outwards. */
const loud = Array(12).fill(0);
function drawSpeaker() {
  const size = speaker.width = speaker.height = 544;
  let i, n;
  for (let ring = 0; ring < 9; ring++) for (pen.fillStyle = ['#fff1c9', '#ffc24b', '#ff9e7a'][ring % 3], i = 0, n = ring * 6 || 1; i < n; i++) {
    const a = i / n * Math.PI * 2 + ring * .26, far = ring * 27.5;
    pen.beginPath(); pen.arc(size / 2 + Math.cos(a) * far, size / 2 + Math.sin(a) * far, 5.5 + Math.min(7, loud[ring] * 34), 0, 7); pen.fill();
  }
}
function listen() {
  if (ear) {
    const wave = new Uint8Array(ear.fftSize); ear.getByteTimeDomainData(wave);
    loud.unshift(Math.sqrt(wave.reduce((sum, v) => sum + (v - 128) ** 2, 0) / wave.length) / 128); loud.pop();
    radio.style.setProperty('--loud', Math.min(.35, loud[0]).toFixed(3)); // the radio bounces with it
    drawSpeaker();
  }
  if (radio.classList.contains('playing') || loud.some((v) => v > .004)) requestAnimationFrame(listen);
}

function turnTo(at) {
  at = Math.max(-.5, Math.min(5.5, at));
  const near = Math.max(0, Math.min(4, Math.floor(at))), part = Math.max(0, Math.min(1, at - near));
  tune.value = at; radio.style.setProperty('--at', at);
  radio.closest('.mix').style.setProperty('--hue', `color-mix(in oklab, ${hues[near]}, ${hues[near + 1]} ${(part * 100).toFixed()}%)`);
  stations.forEach((s, i) => s.classList.toggle('on', Math.abs(i - at) < .2));
}
function tuning(at) {
  player.pause(); turnTo(at);
  audio ??= new AudioContext(); audio.resume();
  if (!hiss && sound) {
    const noise = audio.createBuffer(1, audio.sampleRate, audio.sampleRate), g = audio.createGain();
    noise.getChannelData(0).forEach((_, i, all) => { all[i] = Math.random() * 2 - 1; });
    hiss = audio.createBufferSource(); hiss.buffer = noise; hiss.loop = true; g.gain.value = .025;
    hiss.connect(g).connect(audio.destination); hiss.start();
  }
}
async function settle() {
  const at = Math.max(0, Math.min(5, Math.round(tune.value))), name = stations[at].textContent;
  hiss?.stop(); hiss = null; turnTo(at);
  tune.setAttribute('aria-valuetext', name);
  if (!ear) { // the speaker listens to the same voice you hear
    audio ??= new AudioContext(); ear = audio.createAnalyser(); ear.fftSize = 512;
    audio.createMediaElementSource(player).connect(ear).connect(audio.destination);
  }
  audio.resume();
  radio.classList.add('used');
  player.src = `voice/tape-${name.toLowerCase()}.mp3`;
  player.play().then(() => { radio.classList.add('playing'); $('play').ariaLabel = 'Stop'; listen(); }, () => {});
  $('said').textContent = (await tapes)[name.toLowerCase()].text;
}
player.onended = player.onpause = player.onerror = () => { radio.classList.remove('playing'); $('play').ariaLabel = 'Play'; };
tune.oninput = () => tuning(+tune.value);
tune.onchange = settle;
tune.onclick = () => { if (player.paused) settle(); }; // tapping the mix it is already on plays it again
$('play').onclick = speaker.onclick = () => player.paused ? settle() : player.pause();
tune.onkeydown = (e) => { // one press, one station
  const by = { ArrowRight: 1, ArrowUp: 1, ArrowLeft: -1, ArrowDown: -1 }[e.key];
  if (by) { e.preventDefault(); turnTo(Math.max(0, Math.min(5, Math.round(+tune.value) + by))); settle(); }
};
const knob = radio.querySelector('.knob');
knob.onpointerdown = (e) => {
  knob.setPointerCapture(e.pointerId);
  const box = knob.getBoundingClientRect(), angle = (p) => Math.atan2(p.clientY - box.y - box.height / 2, p.clientX - box.x - box.width / 2) * 180 / Math.PI;
  let last = angle(e), at = +tune.value, moved = false;
  knob.onpointermove = (p) => { const now = angle(p); at = Math.max(-.5, Math.min(5.5, at + (((now - last + 540) % 360) - 180) / 50)); last = now; moved = true; tuning(at); };
  knob.onpointerup = knob.onpointercancel = () => { knob.onpointermove = knob.onpointerup = knob.onpointercancel = null; if (!moved) turnTo((Math.round(at) + 1) % 6); settle(); }; // a plain tap goes to the next mix
};
drawSpeaker(); turnTo(0);

// ----- the goodbye: each line is a stretch of scroll. She lifts the receiver again, you nearly put it down -----
const bye = $('bye'), byes = [...bye.querySelectorAll('li')];
if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
  bye.classList.add('live');
  const part = () => {
    const box = bye.getBoundingClientRect(), p = -box.top / (box.height - innerHeight), said = Math.max(0, Math.min(byes.length, Math.ceil((p + .06) / .11)));
    byes.forEach((li, i) => li.classList.toggle('on', i < said && (innerWidth > 860 || i >= said - 4))); // a phone has room for the last four
    bye.style.setProperty('--lift', said % 2 || !said ? 110 : 22);
    bye.classList.toggle('down', p > .8);
  };
  addEventListener('scroll', part, { passive: true }); addEventListener('resize', part); part();
}

if (window.early) call(window.early); // they tapped while this was still loading
