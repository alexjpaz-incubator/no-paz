import { connect, IN_APP } from './phone.js';

const $ = (id) => document.getElementById(id);
const COLORS = ['#22c58b', '#e8705f', '#ff2f2f', '#6b7cff', '#e8a33d', '#35b8d4', '#c77dff', '#ff7eb6', '#e9ebf0'];
const WIDGET = 3; // the widget shows the first three

const [defaults, icons] = await Promise.all(['defaults.json', 'icons.json'].map((file) => fetch(file).then((r) => r.json())));
const phone = connect(defaults, say);
let { config } = phone.load();
let editing = false;
let draft = null; // the timer in the editor, and its place in the list (-1: new)

function icon(name, size) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('width', size);
  svg.setAttribute('height', size);
  svg.setAttribute('aria-hidden', 'true');
  svg.classList.add('icon');
  const path = document.createElementNS(svg.namespaceURI, 'path');
  path.setAttribute('d', icons[name] ?? icons.clock);
  svg.append(path);
  return svg;
}

function make(tag, props = {}, ...children) {
  const node = Object.assign(document.createElement(tag), props);
  node.append(...children);
  return node;
}

let hide;
function say(text) {
  $('toast').textContent = text;
  $('toast').classList.add('show');
  clearTimeout(hide);
  hide = setTimeout(() => $('toast').classList.remove('show'), 4000);
}

function clock(ms) {
  const seconds = Math.max(0, Math.ceil(ms / 1000));
  const two = (n) => String(n).padStart(2, '0');
  const hours = Math.floor(seconds / 3600);
  return `${hours ? `${hours}:${two(Math.floor(seconds / 60) % 60)}` : Math.floor(seconds / 60)}:${two(seconds % 60)}`;
}

const length = (seconds) => (seconds < 60 ? `${seconds} sec` : `${+(seconds / 60).toFixed(1)} min`);

function save() {
  phone.save(config);
  drawPresets();
  paint();
}

/* -- keep moving -- */

function paint() {
  const { run, today, waiting, timers = [] } = phone.load();
  const { minutes, hours } = config;
  $('every').textContent = `${minutes} min`;
  $('minutes').value = minutes;
  $('hours').value = hours;
  $('ring').value = config.ring ?? defaults.ring; // not there in settings saved before it came
  $('setup').hidden = Boolean(run);
  $('moved').hidden = !run && !waiting;
  $('toggle').textContent = run ? 'Stop' : 'Start nudging me';
  $('toggle').className = run ? '' : 'go';
  const left = run ? run.next - Date.now() : 0;
  $('dial').hidden = !run;
  $('big').textContent = clock(left);
  $('arc').style.strokeDashoffset = run ? 100 - Math.max(0, Math.min(100, left / (run.minutes * 600))) : 100;
  const times = (n) => (n === 1 ? 'once' : `${n} times`);
  $('today').textContent = today.nudges || today.moved
    ? `Today: nudged ${times(today.nudges)}, moved ${times(today.moved)}.` : 'No moves yet today.';
  // Rebuilt only when the list changes: replacing a button mid-tap would lose the tap.
  if ($('running').children.length !== timers.length) {
    $('running').replaceChildren(...timers.map((_, index) => make('li', {}, make('span'),
      make('button', { type: 'button', className: 'link', textContent: 'Cancel', onclick() { phone.cancel(index); paint(); } }))));
  }
  timers.forEach((timer, index) => {
    $('running').children[index].firstChild.textContent = `${timer.label}  ${clock(timer.ends - Date.now())}`;
  });
}

$('minutes').oninput = (event) => {
  config.minutes = Number(event.target.value);
  phone.save(config);
  paint();
};
$('hours').onchange = (event) => {
  config.hours = Number(event.target.value);
  phone.save(config);
};
$('ring').onchange = (event) => {
  config.ring = Number(event.target.value);
  phone.save(config);
};
$('toggle').onclick = () => {
  if (phone.load().run) phone.stop(); else phone.start();
  paint();
};
$('moved').onclick = () => {
  phone.moved();
  say(phone.load().run ? 'Nice. The clock starts again.' : 'Nice.');
  paint();
};

/* -- timers -- */

function drawPresets() {
  $('presets').classList.toggle('editing', editing);
  $('presets').replaceChildren(...config.presets.map((preset, index) => {
    const picture = icon(preset.icon, 28);
    picture.style.color = preset.color;
    return make('button', {
      type: 'button',
      onclick() {
        if (editing) { openEditor(index); return; }
        phone.timer(preset);
        if (!IN_APP) say(`${preset.label}: ${length(preset.seconds)}, starting now.`);
        paint();
      },
    }, picture, make('span', { textContent: preset.label }), make('small', { textContent: length(preset.seconds) }));
  }), ...(editing || !config.presets.length ? [make('button', { type: 'button', onclick: () => openEditor(-1) }, make('span', { textContent: 'New timer' }))] : []));
  $('edit').textContent = editing ? 'Done' : 'Edit';
  $('edit').setAttribute('aria-pressed', editing);
  const where = IN_APP ? "Tap one to start it in your phone's clock app." : 'Tap one to start it.';
  $('hint').textContent = editing ? 'Tap a timer to change or move it. The first three are on the widget.' : where;
}

$('edit').onclick = () => { editing = !editing; drawPresets(); };

function openEditor(index) {
  draft = { index, ...(config.presets[index] ?? { label: '', seconds: 600, icon: 'clock', color: COLORS[3] }) };
  $('editor-title').textContent = index < 0 ? 'New timer' : 'Change timer';
  $('label').value = draft.label;
  $('length').value = draft.seconds / 60;
  $('delete').hidden = $('places').hidden = index < 0;
  $('earlier').disabled = index === 0;
  $('later').disabled = index === config.presets.length - 1;
  drawChoices();
  $('editor').showModal();
  window.NoPaz?.dialog(true);
}

function drawChoices() {
  const choice = (key, value, name, child) => make('button', {
    type: 'button', ariaLabel: name, ariaPressed: String(draft[key] === value),
    onclick() { draft[key] = value; drawChoices(); },
  }, child);
  $('icons').replaceChildren(...Object.keys(icons).map((name) => choice('icon', name, name, icon(name, 24))));
  $('colors').replaceChildren(...COLORS.map((color, i) => {
    const dot = make('i');
    dot.style.background = color;
    return choice('color', color, `Color ${i + 1}`, dot);
  }));
}

/** What the editor holds, as a timer. */
function edited() {
  const { label, icon: name, color } = { ...draft, label: $('label').value.trim() || 'Timer' };
  return { label, seconds: Math.round(Number($('length').value) * 60), icon: name, color };
}

$('editor').querySelector('form').onsubmit = () => {
  if (draft.index < 0) config.presets.push(edited()); else config.presets[draft.index] = edited();
  save();
};
$('delete').onclick = () => {
  config.presets.splice(draft.index, 1);
  save();
  $('editor').close();
};
function move(by) {
  if (!$('editor').querySelector('form').reportValidity()) return;
  config.presets.splice(draft.index, 1);
  config.presets.splice(draft.index + by, 0, edited());
  const place = draft.index + by + 1;
  save();
  $('editor').close();
  say(place <= WIDGET ? `Now number ${place}, on the widget.` : `Now number ${place}.`);
}
$('earlier').onclick = () => move(-1);
$('later').onclick = () => move(1);
$('cancel').onclick = () => $('editor').close();
$('editor').onclose = () => window.NoPaz?.dialog(false);

/* -- the rest -- */

$('logo').append(icon('clock', 24));
$('pin').hidden = !(IN_APP && window.NoPaz.canPin());
$('pin').onclick = () => window.NoPaz.pin();
$('test').hidden = !IN_APP;
$('test').onclick = () => {
  window.NoPaz.test();
  const wait = config.ring ?? defaults.ring;
  say(wait ? `A test nudge is out. Ignore it, and it rings in ${wait} seconds.` : 'A test nudge is out. It won\'t ring: ringing is set to Never.');
};
$('sound').hidden = !IN_APP;
$('sound').onclick = () => window.NoPaz.sound();
$('get').hidden = IN_APP || !/Android/.test(navigator.userAgent);
$('open').hidden = IN_APP;
$('version').hidden = !IN_APP;
if (IN_APP) $('version').textContent = `Version ${window.NoPaz.version()}`;

drawPresets();
paint();
setInterval(() => { phone.tick(); if (!document.hidden) paint(); }, 500);
document.addEventListener('visibilitychange', () => { phone.tick(); paint(); });
