// The app's six dashboard designs, each made to answer one question while riding. Runs inside the dash editor's page (../build.mjs puts
// it there). Units: 800×416; the readings stay above y = 326, and above y = 284 to the right of x = 676, where the
// Zontes 125X puts its own strip. Other dashes show the first 334 only, which fills them.
'use strict';

globalThis.Dashes = (() => {
  const FONT = 'barlow-bold', CONTENT = 334;     // a condensed road-sign face: the tallest figures for their width
  const MONO = 'share-tech-mono', CH = 0.54;     // Terminal's: every character is this wide
  const THEMES = {
    night: { bg: '#07090c', ink: '#ffffff', big: '#d6dbe2', label: '#a3adba', line: '#29313b', dim: '#161b21',
      speed: '#4da3ff', sign: '#0f56b3', signInk: '#ffffff', near: '#ffc93c', nearInk: '#1a1300', quiet: '#5b6675',
      dial: { face: '#121416', ring: '#8b9198', ink: '#f3ead6', mark: '#a59f91', needle: '#ff4a38' },
      term: { bg: '#090d0b', ink: '#e6eee8', label: '#a9bdb0', faint: '#1d2a23', bar: '#142019', key: '#35c76a', keyInk: '#04140a', cyan: '#3fd2e6', green: '#3fdc74', yellow: '#ffcc33', orange: '#ff9416', red: '#ff4a3d' } },
    day: { bg: '#fbfbf9', ink: '#05070a', big: '#05070a', label: '#46505c', line: '#c3cad2', dim: '#e6eaee',
      speed: '#0b61c9', sign: '#0b4fa8', signInk: '#ffffff', near: '#b35c00', nearInk: '#ffffff', quiet: '#8a94a1',
      dial: { face: '#f6efdd', ring: '#6d7379', ink: '#17150f', mark: '#6b6455', needle: '#d4281a' },
      term: { bg: '#f6f8f4', ink: '#08100b', label: '#34433a', faint: '#dbe2da', bar: '#e2e9e1', key: '#0b6b30', keyInk: '#ffffff', cyan: '#007a95', green: '#0c8a3c', yellow: '#b36b00', orange: '#cf5c00', red: '#c4161c' } },
  };

  // ── drawing ─────────────────────────────────────────────────────────────────────────────────────
  async function png(x, y, w, h, fn, k = 2) {
    const c = document.createElement('canvas'); c.width = Math.round(w * k); c.height = Math.round(h * k);
    const g = c.getContext('2d'); g.scale(c.width / w, c.height / h); g.translate(-x, -y); fn(g);
    return canvasBytes(c, 'image/png');
  }
  const fill = (g, col, x, y, w, h) => { g.fillStyle = col; g.fillRect(x, y, w, h); };
  const text = (o) => ({ type: 'text', font: FONT, align: 'left', missing: '- -', ...o });
  const label = (t, x, y, color, more = {}) => text({ text: t, x, y, size: 25, spacing: 0.04, color, ...more });

  /** The turns Google Maps announces, in the order of NextTurn.Kind. */
  const TURNS = ['left', 'right', 'slight-left', 'slight-right', 'uturn-left', 'roundabout', 'arrive', 'uturn-right'];
  /** A road-sign arrow in the [s]×[s] square at ([x], [y]). */
  function sign(g, turn, x, y, s, col) {
    g.save(); g.translate(x, y); g.scale(s / 100, s / 100);
    if (turn.endsWith('right')) { g.translate(100, 0); g.scale(-1, 1); }
    g.strokeStyle = g.fillStyle = col; g.lineWidth = 13; g.lineCap = 'round'; g.lineJoin = 'round';
    const line = (...p) => { g.beginPath(); p.forEach(([a, b], i) => (i ? g.lineTo(a, b) : g.moveTo(a, b))); g.stroke(); };
    const round = (cx, cy, r, a = 0, b = 2 * Math.PI) => { g.beginPath(); g.arc(cx, cy, r, a, b); g.stroke(); };
    if (turn === 'left' || turn === 'right') { line([70, 90], [70, 38], [20, 38]); line([42, 14], [18, 38], [42, 62]); }
    else if (turn.startsWith('slight')) { line([64, 92], [64, 60], [28, 24]); line([26, 56], [26, 22], [60, 22]); }
    else if (turn.startsWith('uturn')) { g.beginPath(); g.moveTo(76, 92); g.lineTo(76, 38); g.arc(52, 38, 24, 0, Math.PI, true); g.lineTo(28, 74); g.stroke(); line([10, 56], [28, 76], [46, 56]); }
    else if (turn === 'roundabout') { round(50, 46, 24); line([50, 72], [50, 94]); g.lineWidth = 9; line([24, 46], [8, 46]); line([76, 46], [92, 46]); line([50, 20], [50, 5]); }
    else { g.beginPath(); g.arc(50, 38, 27, Math.PI * 0.82, Math.PI * 0.18); g.lineTo(50, 92); g.closePath(); g.stroke(); g.beginPath(); g.arc(50, 38, 8, 0, 7); g.fill(); }
    g.restore();
  }
  /** One opaque picture per value, each over the last: the lamp for value n is the nth. */
  async function pictures(files, s, bind, names, box, paint) {
    const items = [];
    for (const t of names) { const f = `${bind}-${t}_${s}.png`; files.set(f, await png(box.x, box.y, box.w, box.h, (g) => paint(g, t))); items.push({ ...box, on: f }); }
    return { type: 'lamps', bind, min: 0, max: names.length, items };
  }
  /** One opaque picture, there while [bind] has a value: every reading is far above this range. */
  async function whileKnown(files, s, bind, name, box, paint) {
    const f = `${name}_${s}.png`; files.set(f, await png(box.x, box.y, box.w, box.h, paint));
    return { type: 'lamps', bind, min: -1001, max: -1000, items: [{ ...box, on: f }] };
  }
  /** A label (over whatever is there) that comes and goes with a reading only some bikes give. */
  const bikeLabel = (p, files, s, bind, name, t, box, size) => whileKnown(files, s, bind, name, box, (g) => {
    fill(g, p.bg, box.x, box.y, box.w, box.h); PR.draw(g, [label(t, box.x, box.y + size, p.label, { size, spacing: 0.02 })], {}, () => null);
  });
  /** The gear, on a bike that has them: a figure on its own ground, the same on every design, so it needs no name. */
  const gear = async (files, s, box, ground, ink, more = {}, bind = 'gear') => [
    await whileKnown(files, s, bind, bind, box, (g) => { g.fillStyle = ground; g.beginPath(); g.roundRect(box.x, box.y, box.w, box.h, box.h * 0.16); g.fill(); }),
    text({ bind, x: box.x + box.w / 2, y: box.y + box.h * 0.86, size: box.h, align: 'center', color: ink, missing: '', ...more }),
  ];
  /** What needs doing something about, in the order of the "alert" reading. */
  const ALERTS = { phone: ['PHONE', 'BATTERY LOW'], bike: ['BIKE', 'BATTERY LOW'] };
  const alerts = (p, files, s, box) => pictures(files, s, 'alert', Object.keys(ALERTS), box, (g, a) => {
    fill(g, p.bg, box.x, box.y, box.w, box.h); fill(g, p.near, box.x, box.y, box.w, box.h);
    PR.draw(g, [text({ text: ALERTS[a][0], x: box.x + 12, y: box.y + box.h * 0.5, size: box.h * 0.5, color: p.nearInk }), text({ text: ALERTS[a][1], x: box.x + 12, y: box.y + box.h * 0.86, size: box.h * 0.36, color: p.nearInk, maxWidth: box.w - 24 })], {}, () => null);
  });
  const NO_GPS = ' NO GPS ';   // the spaces keep it a little smaller than a figure

  // ── Terminal: "Everything, for whoever likes it all in one place" ───────────────────────────────
  // A monospaced terminal, but with only what can still be read on the move: nothing is under 18 minutes of arc on a
  // 7" dash. A meter has the colour of its state, so colour always means something; revs and
  // speed turn orange and then red close to what the bike does, the engine's temperature when it gets too hot. From the top, in the order a rider
  // needs it: the next turn, if there is a route; revs, engine temperature, fuel, battery; then the tyres and the phone's
  // battery; economy, trip and odometer last.
  async function terminal(th, s, files, back) {
    const p = th.term, PITCH = 7, PIPE = 4.4;
    const word = (t, x, y, size, color, more = {}) => text({ text: t, x, y, size, font: MONO, color, stroke: { color, width: size * 0.03 }, ...more });
    const value = (o, x, y, size, color, more = {}) => text({ ...o, x, y, size, unitSize: Math.round(size * 0.66), font: MONO, align: 'right', color, stroke: { color, width: size * 0.035 }, ...more });
    const pipes = (g, x, y, h, n, col) => { for (let i = 0; i < n; i++) fill(g, col, x + i * PITCH + (PITCH - PIPE) / 2, y, PIPE, h); };
    const bracket = (g, x, y, h, d) => { fill(g, p.label, d > 0 ? x : x - 2.5, y, 2.5, h); for (const yy of [y, y + h - 2.5]) fill(g, p.label, d > 0 ? x : x - 7, yy, 7, 2.5); };
    const prompt = 'bike@road:~$ ', HEAD = 27;
    const M = { x: 350, open: 438, bar: 448, n: 29, val: 778, r: 792, h: 32, y: [42, 89, 136, 183] };                       // meters
    const SPD = { x: 22, y: 206, h: 18, n: 32, open: 10, r: 258 };
    const TPMS = { y: 236, h: 42, base: 268 };                                                                             // the tyres
    const CELL = [[8, 220], [228, 456], [464, 676]], CY = 288, CH1 = 36, BASE = CY + 28;                                  // key cells
    const keyW = (k) => k.length * 28 * CH + 14;
    const PHONE = 570, NAV = { x: 0, y: 0, w: 700, h: 37 }, TURN = { x: 0, y: 0, w: 198, h: 37 };                             // on the tyres' line; the top line with a route
    const cells = [['ECON', { bind: 'econ_kml', decimals: 1, unit: 'km/L' }], ['TRIP', { bind: 'trip_bike', decimals: 1, unit: 'km' }], ['ODO', { bind: 'odo', unit: 'km' }]];
    back((g) => {
      fill(g, p.bg, 0, 0, DP.W, DP.H); fill(g, p.bar, 0, 0, DP.W, 37);
      bracket(g, SPD.open, SPD.y - 4, SPD.h + 8, 1); bracket(g, SPD.r, SPD.y - 4, SPD.h + 8, -1); pipes(g, SPD.x, SPD.y, SPD.h, SPD.n, p.faint);
      for (const y of M.y) { bracket(g, M.open, y, M.h + 8, 1); bracket(g, M.r, y, M.h + 8, -1); pipes(g, M.bar, y + 5, M.h - 2, M.n, p.faint); }
      cells.forEach(([k], i) => { fill(g, p.bar, CELL[i][0], CY, CELL[i][1] - CELL[i][0], CH1); fill(g, p.key, CELL[i][0], CY, keyW(k), CH1); });
      fill(g, p.bar, 8, TPMS.y, 784, TPMS.h); fill(g, p.cyan, 8, TPMS.y, keyW('TPMS'), TPMS.h); fill(g, p.key, PHONE, TPMS.y, keyW('PHONE'), TPMS.h);
    });
    // A turn on the top line: all the readings stay. Yellow in its last kilometre, as on the other designs.
    const arrow = (bind, ground, ink) => pictures(files, s, bind, TURNS, TURN, (g, t) => { fill(g, ground, TURN.x, TURN.y, TURN.w, TURN.h); sign(g, t, 7, 1, 35, ink); });
    const nav = (o, color) => [word(null, 72, 29, 34, color, { text: undefined, unitSize: 24, missing: '', ...o })];
    const exit = (bind, color) => word(null, 45, 28, 30, color, { text: undefined, bind, missing: '' });
    const L = [word(prompt.trim(), 8, HEAD, 25, p.label), word('glances', 8 + prompt.length * 25 * CH, HEAD, 25, p.green),
      text({ bind: 'clock', x: 792, y: 28, size: 32, font: MONO, align: 'right', color: p.ink, stroke: { color: p.ink, width: 1.1 }, missing: '--:--' }),
      await whileKnown(files, s, 'turn', 'nav', NAV, (g) => fill(g, p.bar, NAV.x, NAV.y, NAV.w, NAV.h)),
      await arrow('turn', p.cyan, p.keyInk), exit('turn_exit', p.keyInk), ...nav({ bind: 'turn_km', decimals: 1, unit: 'km' }, p.keyInk),
      await arrow('turn_near', th.near, th.nearInk), exit('turn_near_exit', th.nearInk), ...nav({ bind: 'turn_near_m', unit: 'm' }, th.nearInk),
      word(null, 210, 27, 27, p.ink, { text: undefined, bind: 'road', missing: '', maxWidth: 482 }),
      // Under the speed, and covered while there is one: shrunk to fit, its heavy outline would close the letters.
      word('no gps', 166, 146, 66, p.label, { align: 'center' }),
      await whileKnown(files, s, 'speed', 'gps', { x: 8, y: 80, w: 320, h: 100 }, (g) => fill(g, p.bg, 8, 80, 320, 100)),
      text({ bind: 'speed', x: 166, y: 190, size: 196, spacing: -0.03, font: MONO, align: 'center', color: p.ink, stroke: { color: p.ink, width: 9 }, maxWidth: 326, missing: '' }),
      // Close to what the bike does: over the white, a little heavier.
      ...[['speed_high', p.orange], ['speed_top', p.red]].map(([bind, color]) => text({ bind, x: 166, y: 190, size: 196, spacing: -0.03, font: MONO, align: 'center', color, stroke: { color, width: 11 }, maxWidth: 326, missing: '' })),
      word('km/h', 266, 224, 25, p.label)];
    const pic = async (name, x, y, h, n, col) => { const f = `${name}_${s}.png`; if (!files.has(f)) files.set(f, await png(x, y, n * PITCH, h, (g) => pipes(g, x, y, h, n, col))); return f; };
    for (const [bind, name, col] of [['speed', 'spd', p.cyan], ['speed_high', 'spd_high', p.orange], ['speed_top', 'spd_top', p.red]]) L.push({ type: 'bar', bind, x: SPD.x, y: SPD.y, w: SPD.n * PITCH, h: SPD.h, src: await pic(name, SPD.x, SPD.y, SPD.h, SPD.n, col), min: 0, max: 240, scale: 'speed', steps: SPD.n });
    const meters = [
      { k: 'RPM', v: { bind: 'rpm' }, min: 0, max: 14000, scale: 'rpm', bars: [['rpm', p.cyan], ['rpm_high', p.orange], ['rpm_top', p.red]], over: [['rpm_high', p.orange], ['rpm_top', p.red]] },
      // The engine's coolant, up to where the 368G's own scale ends.
      { k: 'TEMP', v: { bind: 'coolant', unit: '°' }, min: 40, max: 120, bars: [['coolant', p.cyan], ['coolant_high', p.orange], ['coolant_top', p.red]], over: [['coolant_high', p.orange], ['coolant_top', p.red]] },
      { k: 'FUEL', v: { bind: 'fuel', unit: '/8' }, min: 0, max: 8, bars: [['fuel', p.green]] },
      { k: 'VOLT', v: { bind: 'volt', decimals: 1, unit: 'V' }, min: 11, max: 15.2, bars: [['volt_red', p.red], ['volt_yellow', p.yellow], ['volt_green', p.green]], over: [['volt_yellow', p.yellow], ['volt_red', p.red]] },
    ];
    for (const [i, m] of meters.entries()) {
      const y = M.y[i], b = { x: M.bar, y: y + 5, w: M.n * PITCH, h: M.h - 2 };
      L.push(word(m.k, M.x, y + 29, 28, p.label));
      for (const [bind, col] of m.bars) L.push({ type: 'bar', bind, ...b, src: await pic(bind, b.x, b.y, b.h, M.n, col), min: m.min, max: m.max, ...(m.scale ? { scale: m.scale } : {}), steps: M.n });
      L.push(value(m.v, M.val, y + 33, 40, p.ink, { maxWidth: 124, missing: '--' }));
      for (const [bind, color] of m.over || []) L.push(value({ ...m.v, bind }, M.val, y + 33, 40, color, { maxWidth: 124, missing: '', stroke: { color, width: 2.4 } }));
    }
    // A green block by RPM while the engine is running; gone when it is off.
    L.push(await whileKnown(files, s, 'engine_on', 'eng', { x: M.x + 58, y: M.y[0] + 12, w: 15, h: 15 }, (g) => fill(g, p.green, M.x + 58, M.y[0] + 12, 15, 15)));
    // On a bike with gears, the gear takes its place.
    const GEAR = { x: M.x + 52, y: M.y[0] + 2, w: 30, h: 36 };
    L.push(...await gear(files, s, GEAR, p.key, p.keyInk, { y: GEAR.y + 32, size: 40, font: MONO, stroke: { color: p.keyInk, width: 1.3 } }));
    cells.forEach(([k, o], i) => L.push(word(k, CELL[i][0] + 7, BASE, 28, p.keyInk), value(o, CELL[i][1] - 6, BASE + 1, 34, p.ink, { maxWidth: CELL[i][1] - CELL[i][0] - keyW(k) - 12, missing: '--' })));
    // The tyres: front and rear pressure and temperature. The cyan key box is drawn in back().
    // A soft tyre's pressure is written again in yellow over the white, a little heavier so no white shows round it.
    const batt = (bind, color, width, missing) => text({ bind, x: 786, y: TPMS.base + 1, size: 38, font: MONO, align: 'right', color, unit: '%', unitSize: 25, stroke: { color, width }, missing });
    const psi = (bind, x, color, width, missing) => text({ bind, x, y: TPMS.base + 1, size: 38, font: MONO, align: 'left', color, decimals: 1, unit: 'psi', unitSize: 25, stroke: { color, width }, missing });
    const tyre = (lab, b, x) => [word(lab, x, TPMS.base, 28, p.label), psi(b, x + 26, p.ink, 1.3, '--'), psi(b + '_low', x + 26, p.yellow, 2.3, ''),
      text({ bind: b + '_t', x: x + 157, y: TPMS.base + 1, size: 34, font: MONO, align: 'left', color: p.label, unit: '°', unitSize: 25, stroke: { color: p.label, width: 0.9 }, missing: '--' })];
    L.push(word('TPMS', 15, TPMS.base, 28, p.keyInk), ...tyre('F', 'tpms_front', 102), ...tyre('R', 'tpms_rear', 338));
    // The phone's battery: yellow, a little heavier over the white, when it is low.
    L.push(word('PHONE', PHONE + 7, TPMS.base, 28, p.keyInk), batt('phone_battery', p.ink, 1.3, '--'), batt('phone_low', p.yellow, 2.3, ''));
    return L;
  }

  // ── Speed: "How fast?" ──────────────────────────────────────────────────────────────────────────
  // For fast roads and hard sun. The figure takes all the height there is; the edge bar is read without looking at it.
  // Nothing else asks for attention until a turn is less than 1 km away, or a battery is about to give up. A bike that
  // gives them has its revs along the bottom, in a quiet colour, and its fuel.
  async function speed(p, s, files, back) {
    const X = 618, R = 786, near = { x: X, y: 84, w: 168, h: 200 };
    back((g) => { fill(g, p.dim, 0, 0, 18, CONTENT); fill(g, p.line, X, 82, 168, 2); });
    return [
      { type: 'bar', bind: 'speed', x: 0, y: 0, w: 18, h: CONTENT, dir: 'up', color: p.speed, min: 0, max: 240, scale: 'speed' },
      text({ bind: 'speed', x: 316, y: 306, size: 400, align: 'center', color: p.big, maxWidth: 570, missing: NO_GPS }),
      await whileKnown(files, s, 'rpm', 'revtrack', { x: 34, y: 316, w: 566, h: 10 }, (g) => fill(g, p.dim, 34, 316, 566, 10)),
      { type: 'bar', bind: 'rpm', x: 34, y: 316, w: 566, h: 10, color: p.quiet, min: 0, max: 14000, scale: 'rpm' },
      // Under the turn's place, so it stays in sight.
      ...await gear(files, s, { x: X, y: 287, w: 50, h: 39 }, p.dim, p.ink, { size: 44, y: 322 }),
      text({ bind: 'clock', x: R, y: 66, size: 74, align: 'right', color: p.ink, missing: '--:--' }),
      label('TODAY', X, 126, p.label, { size: 30 }),
      text({ bind: 'day_km', unit: 'km', unitSize: 32, x: X, y: 190, size: 74, color: p.ink, maxWidth: 168 }),
      await bikeLabel(p, files, s, 'fuel', 'fuel', 'FUEL', { x: X, y: 226, w: 64, h: 34 }, 30),
      text({ bind: 'fuel', unit: '/8', unitSize: 32, x: R, y: 270, size: 74, align: 'right', color: p.ink, missing: '' }),
      await alerts(p, files, s, { x: X, y: 206, w: 168, h: 78 }),
      await pictures(files, s, 'turn_near', TURNS, near, (g, t) => { fill(g, p.near, near.x, near.y, near.w, near.h); sign(g, t, near.x + 28, near.y + 10, 112, p.nearInk); }),
      text({ bind: 'turn_near_exit', x: near.x + 84, y: near.y + 74, size: 34, align: 'center', color: p.nearInk, missing: '' }),
      text({ bind: 'turn_near_m', unit: 'm', unitSize: 32, x: near.x + 84, y: 272, size: 60, align: 'center', color: p.nearInk, missing: '', maxWidth: 156 }),
    ];
  }

  // ── Route: "Where do I turn?" ───────────────────────────────────────────────────────────────────
  // For finding the way with the map put away. The arrow is a road sign. The yellow bar is only there for the last 500 m
  // and empties, so the moment to turn is seen, not worked out. Without a route it is a plain speedometer.
  async function route(p, s, files, back) {
    const X = 318, R = 786, W = R - X, box = { x: 0, y: 0, w: 290, h: CONTENT }, all = { x: 0, y: 0, w: DP.W, h: CONTENT };
    back((g) => { fill(g, p.line, 560, 24, 2, 240); });
    const far = { x: X, y: 140, size: 166, unitSize: 76, color: p.ink, missing: '', maxWidth: W };
    return [
      // no route
      text({ bind: 'speed', x: 276, y: 262, size: 330, align: 'center', color: p.big, maxWidth: 520, missing: NO_GPS }),
      text({ bind: 'clock', x: R, y: 84, size: 82, align: 'right', color: p.ink, missing: '--:--' }),
      label('TODAY', 590, 130, p.label, { size: 30 }), text({ bind: 'day_km', unit: 'km', unitSize: 34, x: 590, y: 196, size: 78, color: p.ink, maxWidth: 196 }),
      await bikeLabel(p, files, s, 'fuel', 'fuel', 'FUEL', { x: 590, y: 226, w: 64, h: 34 }, 30),
      text({ bind: 'fuel', unit: '/8', unitSize: 34, x: R, y: 272, size: 78, align: 'right', color: p.ink, missing: '' }),
      label('NO ROUTE', 24, 316, p.label, { size: 30 }), text({ text: 'Start one in Google Maps', x: 158, y: 316, size: 30, color: p.label }),
      ...await gear(files, s, { x: 488, y: 272, w: 56, h: 54 }, p.dim, p.ink),
      // with one: all of that is covered
      await whileKnown(files, s, 'turn', 'nav', all, (g) => { fill(g, p.bg, 0, 0, DP.W, CONTENT); fill(g, p.line, X, 208, W, 2); fill(g, p.dim, X, 304, W, 18); }),
      await pictures(files, s, 'turn', TURNS, box, (g, t) => { fill(g, p.sign, box.x, box.y, box.w, box.h); sign(g, t, 30, 46, 230, p.signInk); }),
      text({ bind: 'turn_exit', x: 145, y: 179, size: 72, align: 'center', color: p.signInk, missing: '' }),
      text({ ...far, bind: 'turn_m', unit: 'm' }), text({ ...far, bind: 'turn_km', decimals: 1, unit: 'km' }),
      text({ bind: 'road', x: X, y: 190, size: 38, color: p.label, missing: '', maxWidth: W }),
      { type: 'bar', bind: 'turn_soon', x: X, y: 304, w: W, h: 18, color: p.near, min: 0, max: 500 },
      text({ bind: 'speed_nav', unit: 'km/h', unitSize: 34, x: X, y: 284, size: 92, color: p.ink, missing: '', maxWidth: 270 }),
      text({ bind: 'clock_nav', x: R, y: 284, size: 74, align: 'right', color: p.ink, missing: '' }),
      ...await gear(files, s, { x: 540, y: 222, w: 60, h: 66 }, p.dim, p.ink, {}, 'gear_nav'),
      await alerts(p, files, s, { x: 610, y: 216, w: 176, h: 72 }),
    ];
  }

  // ── Tour: "How is the day going?" ───────────────────────────────────────────────────────────────
  // For a day out: when to stop, and whether the fuel and the phone will last. Yellow only once it is time to do
  // something: 90 minutes without a break, an hour of light left, a phone under 15 %, a tyre the bike warns about. Its
  // economy takes the place of the day's top speed on a bike that gives it. Not fuel or engine temperature: the bike's own
  // strip under the picture shows those. How long until sunset; in the dark, when it is.
  async function tour(p, s, files, back) {
    const C = [372, 588], Y = [0, 100, 199], V = 58;
    back((g) => { fill(g, p.line, 340, 14, 2, CONTENT - 28); for (const y of [Y[1], Y[2]]) fill(g, p.line, 372, y - 1, 412, 2); fill(g, p.dim, 16, 296, 300, 16); });
    const cell = (c, r, name, ...layers) => [label(name, C[c], Y[r] + 34, p.label, { size: 28, spacing: 0.02, maxWidth: 200 }), ...layers.map((o) => text({ x: C[c], y: Y[r] + 84, size: V, unitSize: 30, color: p.ink, maxWidth: 196, ...o }))];
    const due = { color: p.near, missing: '' }, brk = { bind: 'ride_min', x: 316, y: 282, size: 58, align: 'right', color: p.ink };
    const mine = { y: Y[1] + 84, size: V, unitSize: 30, color: p.ink, maxWidth: 196, missing: '' };
    // Yellow over the white, a little heavier, while the tyre is soft.
    const tyre = (bind, x, more = {}) => [{ bind, color: p.ink }, { bind: bind + '_low', color: p.near, stroke: { color: p.near, width: 1 } }].map((o) => text({ x, y: 227, size: 40, align: 'right', decimals: 1, missing: '', ...more, ...o }));
    const bar = { type: 'bar', x: 16, y: 296, w: 300, h: 16, min: 0, max: 120 };
    return [
      text({ bind: 'speed', unit: 'km/h', unitSize: 36, x: 14, y: 182, size: 230, color: p.big, maxWidth: 312, missing: NO_GPS }),
      ...await gear(files, s, { x: 274, y: 30, w: 52, h: 60 }, p.dim, p.ink),
      label('RIDE', 16, 279, p.label, { size: 28, spacing: 0.02 }), text(brk), text({ ...brk, ...due, bind: 'break_due' }),
      { ...bar, bind: 'ride_min', color: p.quiet }, { ...bar, bind: 'break_due', color: p.near },
      ...cell(0, 0, 'CLOCK', { bind: 'clock', missing: '--:--' }), ...cell(1, 0, 'TODAY', { bind: 'day_km', unit: 'km' }),
      ...cell(0, 1, 'AVERAGE', { bind: 'avg_kmh', unit: 'km/h' }), ...cell(1, 1, 'MAX', { bind: 'max_kmh', unit: 'km/h' }),
      // Beside it, the bike's battery warning over all else.
      ...cell(1, 2, 'SUNSET', { bind: 'sunset' }),
      ...cell(0, 2, 'PHONE', { bind: 'phone_battery', unit: '%' }, { bind: 'phone_low', unit: '%', ...due }),
      await bikeLabel(p, files, s, 'fuel', 'econ', 'ECONOMY', { x: C[1], y: Y[1] + 6, w: 200, h: 88 }, 28), text({ ...mine, bind: 'econ_kml', decimals: 1, unit: 'km/L', x: C[1] }),
      await bikeLabel(p, files, s, 'daylight', 'sun', 'SUNSET IN', { x: C[1], y: Y[2] + 6, w: 206, h: 90 }, 28), ...['daylight', 'daylight_low'].map((bind, i) => text({ ...mine, y: Y[2] + 84, bind, x: C[1], ...(i ? due : {}) })),
      await bikeLabel(p, files, s, 'tpms_front', 'tyres', 'TYRES', { x: 16, y: 199, w: 80, h: 34 }, 28),
      ...tyre('tpms_front', 178), ...tyre('tpms_rear', 316, { unit: 'psi', unitSize: 25 }),
      await pictures(files, s, 'bike_low', ['bike'], { x: 584, y: 206, w: 202, h: 78 }, (g) => { fill(g, p.near, 584, 206, 202, 78); PR.draw(g, [text({ text: 'BIKE', x: 596, y: 245, size: 39, color: p.nearInk }), text({ text: 'BATTERY LOW', x: 596, y: 273, size: 28, color: p.nearInk })], {}, () => null); }),
    ];
  }

  // ── Classic: "Just let me ride" ─────────────────────────────────────────────────────────────────
  // Two round instruments, as on an old roadster: a speedometer and a rev counter, both as far as the bike goes. A needle
  // shows at a glance about how fast; the figure under it says exactly. Between them the day's km and the ride, or the next
  // turn, and the time. A bike that doesn't give its revs has a clock with hands in place of the rev counter.
  async function classic(p, s, files, back) {
    const D = p.dial, SP = { x: 168, y: 167, r: 155 }, CK = { x: 652, y: 140, r: 129 }, M = 419, W = 166;
    const FROM = 140, OVER = 260, col = { x: M - W / 2, y: 0, w: W, h: 244 };
    const disc = (g, x, y, rad, c) => { g.fillStyle = c; g.beginPath(); g.arc(x, y, rad, 0, 7); g.fill(); };
    const dial = (g, d) => { disc(g, d.x, d.y, d.r, D.ring); disc(g, d.x, d.y, d.r - 5, D.face); };
    const hub = (g, d, rad) => { disc(g, d.x, d.y, rad, D.ink); disc(g, d.x, d.y, rad * 0.4, D.face); };
    back((g) => {
      dial(g, SP); dial(g, CK);
      for (let i = 0; i < 60; i++) {
        const a = i * Math.PI / 30, long = i % 5 === 0, r1 = CK.r - (long ? 24 : 16), r2 = CK.r - 11;
        g.strokeStyle = long ? D.ink : D.mark; g.lineWidth = long ? 5 : 2; g.beginPath();
        g.moveTo(CK.x + r1 * Math.cos(a), CK.y + r1 * Math.sin(a)); g.lineTo(CK.x + r2 * Math.cos(a), CK.y + r2 * Math.sin(a)); g.stroke();
      }
      const n = (t, x, y) => text({ text: t, x, y, size: 40, align: 'center', color: D.ink });
      PR.draw(g, [n('12', CK.x, CK.y - 68), n('3', CK.x + 86, CK.y + 14), n('6', CK.x, CK.y + 97), n('9', CK.x - 86, CK.y + 14)], {}, () => null);
    });
    const hand = (o) => ({ type: 'needle', cx: CK.x, cy: CK.y, bind: 'clock', min: 0, max: 1440, start: -90, color: D.ink, ...o });
    const box = (d, rad) => ({ x: d.x - rad, y: d.y - rad, w: rad * 2, h: rad * 2 });
    const mid = (o) => text({ x: M, align: 'center', color: p.ink, maxWidth: W, ...o }), due = { color: p.near, missing: '' };
    return [
      { type: 'ticks', scale: 'speed', cx: SP.x, cy: SP.y, r: 98, start: FROM, sweep: OVER, size: 34, font: FONT, color: D.ink,
        tick: { r1: 129, r2: 144, width: 5, color: D.ink }, minor: { r1: 134, r2: 144, width: 2, color: D.mark }, minorPer: 3 },
      text({ text: 'km/h', x: SP.x, y: 222, size: 25, align: 'center', color: D.mark }),
      text({ bind: 'speed', x: SP.x, y: 298, size: 80, align: 'center', color: D.ink, maxWidth: 122, missing: NO_GPS }),
      { type: 'needle', cx: SP.x, cy: SP.y, bind: 'speed', min: 0, max: 240, scale: 'speed', start: FROM, sweep: OVER, length: 124, tail: 26, width: 7, color: D.needle },
      await whileKnown(files, s, 'speed', 'hub', box(SP, 15), (g) => hub(g, SP, 15)),
      // The hands: twice round a day, and twenty-four times.
      hand({ sweep: 720, length: 62, tail: 14, width: 10 }), hand({ sweep: 8640, length: 98, tail: 18, width: 6 }),
      await whileKnown(files, s, 'clock', 'pin', box(CK, 11), (g) => hub(g, CK, 11)),
      // The rev counter covers the clock while there are revs.
      await whileKnown(files, s, 'rpm', 'revs', box(CK, CK.r), (g) => { dial(g, CK); PR.draw(g, [text({ text: 'rpm', x: CK.x, y: 187, size: 25, align: 'center', color: D.mark })], {}, () => null); }),
      { type: 'ticks', scale: 'rpm', bind: 'rpm', div: 1000, cx: CK.x, cy: CK.y, r: 78, start: FROM, sweep: OVER, size: 34, font: FONT, color: D.ink,
        tick: { r1: 104, r2: 118, width: 5, color: D.ink }, minor: { r1: 109, r2: 118, width: 2, color: D.mark }, minorPer: 3 },
      text({ bind: 'rpm', x: CK.x, y: 245, size: 46, align: 'center', color: D.ink, maxWidth: 100, missing: '' }),
      { type: 'needle', cx: CK.x, cy: CK.y, bind: 'rpm', min: 0, max: 14000, scale: 'rpm', start: FROM, sweep: OVER, length: 102, tail: 22, width: 6, color: D.needle },
      await whileKnown(files, s, 'rpm', 'revhub', box(CK, 13), (g) => hub(g, CK, 13)),
      mid({ text: 'TODAY', y: 50, size: 28, spacing: 0.04, color: p.label }), mid({ bind: 'day_km', unit: 'km', unitSize: 32, y: 108, size: 66 }),
      mid({ text: 'RIDE', y: 168, size: 28, spacing: 0.04, color: p.label }), mid({ bind: 'ride_min', y: 226, size: 66 }), mid({ bind: 'break_due', y: 226, size: 66, ...due }),
      await pictures(files, s, 'turn', TURNS, col, (g, t) => { fill(g, p.bg, col.x, col.y, col.w, col.h); sign(g, t, M - 64, 14, 128, p.ink); fill(g, p.dim, col.x, 222, W, 14); }),
      mid({ bind: 'turn_exit', y: 88, size: 40, missing: '' }),
      mid({ bind: 'turn_m', unit: 'm', unitSize: 34, y: 206, size: 72, missing: '' }), mid({ bind: 'turn_km', decimals: 1, unit: 'km', unitSize: 34, y: 206, size: 72, missing: '' }),
      { type: 'bar', bind: 'turn_soon', x: col.x, y: 222, w: W, h: 14, color: p.near, min: 0, max: 500 },
      await whileKnown(files, s, 'rpm', 'time', { x: col.x, y: 244, w: W, h: 28 }, (g) => { fill(g, p.bg, col.x, 244, W, 28); PR.draw(g, [mid({ text: 'CLOCK', y: 268, size: 25, spacing: 0.04, color: p.label })], {}, () => null); }),
      mid({ bind: 'clock_revs', y: 324, size: 62, missing: '' }),
      // Against the rev counter, where an old roadster has its neutral lamp.
      ...await gear(files, s, { x: 522, y: 270, w: 50, h: 56 }, p.dim, p.ink),
      await alerts(p, files, s, { x: col.x, y: 248, w: W, h: 78 }),
    ];
  }

  // ── Photo: "Is this my bike?" ───────────────────────────────────────────────────────────────────
  // The rider's own picture over the whole dash (DashPhoto.kt), and only what every ride needs, kept to the edges: the
  // speed, the time, and a row the bike fills in. A turn and a warning bring their own ground. Until there is a picture
  // it has this one, a road at dusk. The shade behind the figures is the one the app works out for a bright picture.
  async function photo(p, s, files, back) {
    const ROW = [578, 704], night = s === 'n', near = { x: 24, y: 20, w: 236, h: 92 };
    const white = '#ffffff';
    const over = (size, o) => [text({ size, color: white, glow: { color: '#C0000000', radius: 7 }, ...o })];
    back((g) => {
      const ground = (col, pts) => { g.fillStyle = col; g.beginPath(); g.moveTo(0, DP.H); for (const [x, y] of pts) g.lineTo(x, y); g.lineTo(DP.W, DP.H); g.closePath(); g.fill(); };
      const sky = g.createLinearGradient(0, 0, 0, 230);
      for (const [at, col] of night ? [[0, '#0a1230'], [0.55, '#3a2a5c'], [1, '#c8643c']] : [[0, '#3f7fc4'], [0.6, '#9cc3e6'], [1, '#ffd9a8']]) sky.addColorStop(at, col);
      g.fillStyle = sky; g.fillRect(0, 0, DP.W, DP.H);
      g.fillStyle = night ? '#ffb066' : '#fff4d6'; g.beginPath(); g.arc(470, 178, 30, 0, 7); g.fill();
      ground(night ? '#2b2348' : '#6f8fb4', [[0, 176], [90, 120], [170, 168], [270, 96], [380, 176], [470, 140], [560, 182], [660, 108], [740, 158], [800, 128]]);
      ground(night ? '#191a33' : '#48698c', [[0, 214], [120, 176], [240, 212], [360, 190], [500, 214], [620, 180], [800, 208]]);
      ground(night ? '#0d1020' : '#2d4a56', [[0, 236], [200, 218], [420, 226], [640, 216], [800, 230]]);
      g.fillStyle = night ? '#15161c' : '#3a3f45'; g.beginPath(); g.moveTo(452, 224); g.lineTo(476, 224); g.lineTo(700, DP.H); g.lineTo(160, DP.H); g.closePath(); g.fill();
      g.fillStyle = night ? '#d9a441' : '#f3e3b0'; for (const [y, h] of [[232, 8], [250, 14], [278, 22], [318, 34]]) { const w = (y - 218) * 0.07; g.fillRect(464 - w / 2 - (y - 224) * 0.18, y, w, h); }
      // As DashPhoto.shadeAt does it for the rider's own.
      const soft = (v) => { const d = Math.min(1, Math.max(0, v)); return 1 - d * d * (3 - 2 * d); };
      const [top, low] = night ? [0.2, 0.2] : [0.45, 0.45], m = document.createElement('canvas'); m.width = 200; m.height = 104;
      const mg = m.getContext('2d'), px = mg.createImageData(200, 104);
      for (let i = 0; i < 200 * 104; i++) {
        const x = (i % 200 + 0.5) * 4, y = (Math.floor(i / 200) + 0.5) * 4, round = (cx, cy, rx, ry) => soft((Math.hypot((x - cx) / rx, (y - cy) / ry) - 0.35) / 0.65);
        px.data[i * 4 + 3] = 255 * Math.max(top * round(720, 30, 200, 100), low * Math.max(round(110, 250, 350, 175), round(670, 268, 190, 86)));
      }
      mg.putImageData(px, 0, 0); g.drawImage(m, 0, 0, DP.W, DP.H);
    });
    const name = (bind, t, x) => whileKnown(files, s, bind, `p_${bind}`, { x: x - 12, y: 216, w: 104, h: 42 }, (g) => PR.draw(g, over(22, { text: t, x, y: 246, spacing: 0.03 }), {}, () => null));
    const row = (i, o) => over(42, { x: ROW[i], y: 284, unitSize: 25, missing: '', maxWidth: [114, 82][i], ...o });
    const plate = (g, b) => { g.fillStyle = p.near; g.beginPath(); g.roundRect(b.x, b.y, b.w, b.h, 14); g.fill(); };
    return [
      ...over(232, { bind: 'speed', unit: 'km/h', unitSize: 38, x: 24, y: 296, maxWidth: 372, missing: NO_GPS }),
      ...over(76, { bind: 'clock', x: 784, y: 74, align: 'right', missing: '--:--' }),
      // Nothing the bike's own strip shows under the picture: revs, fuel, engine temperature.
      await name('day_km', 'TODAY', ROW[0]), ...row(0, { bind: 'day_km', unit: 'km' }),
      ...await gear(files, s, { x: 424, y: 212, w: 64, h: 74 }, 'rgba(0,0,0,.55)', white),
      await name('ride_min', 'RIDING', ROW[1]), ...row(1, { bind: 'ride_min' }),
      await pictures(files, s, 'turn_near', TURNS, near, (g, t) => { plate(g, near); sign(g, t, near.x + 10, near.y + 9, 74, p.nearInk); }),
      text({ bind: 'turn_near_exit', x: near.x + 47, y: near.y + 52, size: 25, align: 'center', color: p.nearInk, missing: '' }),
      text({ bind: 'turn_near_m', unit: 'm', unitSize: 34, x: near.x + 98, y: near.y + 70, size: 68, color: p.nearInk, missing: '', maxWidth: 130 }),
      await pictures(files, s, 'alert', Object.keys(ALERTS), { x: 592, y: 94, w: 192, h: 78 }, (g, a) => {
        const b = { x: 592, y: 94, w: 192, h: 78 }; plate(g, b);
        PR.draw(g, [text({ text: ALERTS[a][0], x: b.x + 14, y: b.y + 38, size: 38, color: p.nearInk }), text({ text: ALERTS[a][1], x: b.x + 14, y: b.y + 66, size: 28, color: p.nearInk, maxWidth: b.w - 28 })], {}, () => null);
      }),
    ];
  }

  const DESIGNS = {
    terminal: { make: terminal, names: { en: 'Terminal', th: 'เทอร์มินัล' } },
    speed: { make: speed, names: { en: 'Speed', th: 'ความเร็ว' } },
    route: { make: route, names: { en: 'Route', th: 'เส้นทาง' } },
    tour: { make: tour, names: { en: 'Tour', th: 'ออกทริป' } },
    classic: { make: classic, names: { en: 'Classic', th: 'คลาสสิก' } },
    photo: { make: photo, names: { en: 'Photo', th: 'รูปของฉัน' } },
  };

  // ── build, open, draw ───────────────────────────────────────────────────────────────────────────
  async function variant(make, theme, files) {
    const p = THEMES[theme], s = theme === 'night' ? 'n' : 'd'; let paint;
    const layers = await make(p, s, files, (fn) => { paint = fn; });
    files.set(`bg_${s}.png`, await png(0, 0, DP.W, DP.H, (g) => { fill(g, p.bg, 0, 0, DP.W, DP.H); paint(g); }));
    return [{ type: 'image', src: `bg_${s}.png`, x: 0, y: 0, w: DP.W, h: DP.H }, ...layers];
  }
  async function build(id) {
    const files = new Map(), d = DESIGNS[id];
    const night = await variant(d.make, 'night', files), day = await variant(d.make, 'day', files);
    const m = { format: 3, id, name: d.names.en, names: d.names, version: 9, content: CONTENT, night: { layers: night }, day: { layers: day } };
    const r = checkPack(m, new Set(files.keys()));
    const zip = await writeZip([{ name: 'dash.json', data: new TextEncoder().encode(JSON.stringify(m)) }, ...[...r.used].map((n) => ({ name: n, data: files.get(n) }))]);
    return { zip: b64(zip), errors: r.errors, warnings: r.warnings, format: m.format, night: night.length, day: day.length };
  }

  const none = (...k) => Object.fromEntries(k.map((x) => [x, null]));
  /** The readings the app works out from the others (DashPackRenderer.value). */
  const derived = (d) => {
    const v = d.volt, m = d.next_turn_m, kind = m == null ? null : d.turn, near = m != null && m < 1000;
    return { ...d, turn: kind, turn_m: near ? m : null, turn_km: m != null && !near ? m / 1000 : null, turn_near: near ? kind : null, turn_near_m: near ? m : null, turn_near_exit: near ? d.turn_exit : null,
      turn_soon: m != null && m <= 500 ? m : null, speed_nav: kind == null ? null : d.speed, clock_nav: kind == null ? null : d.clock, clock_revs: d.rpm == null ? null : d.clock, gear_nav: kind == null ? null : d.gear ?? null,
      volt_red: v != null && (v < 11.8 || v > 14.9) ? v : null, volt_yellow: v >= 11.8 && v < 12.4 ? v : null, volt_green: v >= 12.4 && v <= 14.9 ? v : null,
      coolant_high: d.coolant >= 105 && d.coolant < 110 ? d.coolant : null, coolant_top: d.coolant >= 110 ? d.coolant : null,
      ...Object.fromEntries([['speed', 240], ['rpm', 14000]].flatMap(([k, max]) => { const x = d[k], top = x >= max * 11 / 12; return [[`${k}_high`, x >= max * 5 / 6 && !top ? x : null], [`${k}_top`, x != null && top ? x : null]]; })),
      econ_kml: ((e) => (e > 0 ? Math.min(100 / e, 99.9) : null))(d.speed > 4 ? d.econ_now : d.econ),
      tpms_front_low: d.tpms_front_warn ? d.tpms_front : null, tpms_rear_low: d.tpms_rear_warn ? d.tpms_rear : null,
      phone_low: d.phone_battery != null && d.phone_battery <= 15 ? d.phone_battery : null, bike_low: v != null && v < 11.8 ? 1 : null,
      alert: v != null && v < 11.8 ? 2 : d.phone_battery != null && d.phone_battery <= 15 ? 1 : null,
      break_due: d.ride_min >= 90 ? d.ride_min : null, daylight_low: d.daylight != null && d.daylight <= 60 ? d.daylight : null };
  };
  const RIDE = { speed: 87, clock: 754, day_km: 186, avg_kmh: 54, max_kmh: 131, altitude: 640, ride_min: 72, sunset: 1082, daylight: 328, phone_battery: 76, volt: 14.1, turn: 1, next_turn_m: null, turn_exit: null, road: null,
    rpm: 5200, coolant: 88, engine_on: 1, odo: 33299, trip_bike: 6.9, fuel: 6, econ: 6.2, econ_now: 5.1, tpms_front: 32.5, tpms_rear: 36, tpms_front_t: 26, tpms_rear_t: 26 };
  const CASES = Object.fromEntries(Object.entries({
    preview: { next_turn_m: 350, road: 'Sukhumvit Rd' }, no_route: {}, far: { turn: 2, next_turn_m: 12400, speed: 118, road: 'ถนนมิตรภาพ' },
    roundabout: { turn: 6, next_turn_m: 250, turn_exit: 3, speed: 42, road: 'Carretera de la Vall d\u2019Uix\u00f3' }, slight: { turn: 4, next_turn_m: 60 }, uturn: { turn: 8, next_turn_m: 950, speed: 9 }, arrive: { turn: 7, next_turn_m: 120 },
    low: { phone_battery: 9, volt: 12.9 }, bike_low: { volt: 11.4, next_turn_m: 800 }, weak: { volt: 12.1 }, no_revs: { rpm: null, engine_on: null }, stopped: { speed: 0, rpm: 1670, econ_now: null }, soft_tyre: { tpms_front: 28.7, tpms_front_warn: true }, soft_tyres: { tpms_front: 28.7, tpms_rear: 29.4, tpms_front_warn: true, tpms_rear_warn: true }, late: { ride_min: 104, daylight: 38, phone_battery: 12 },
    start: { ...none(...Object.keys(RIDE)), clock: 480, phone_battery: 88 }, nothing: none(...Object.keys(RIDE)),
    fast: { speed: 204, rpm: 12100 }, flat_out: { speed: 233, rpm: 13300 },
    hot: { coolant: 106 }, too_hot: { coolant: 113, volt: 12.1 },
    geared: { gear: 3 }, neutral: { gear: 0, speed: 0, rpm: 1300, econ_now: null }, geared_route: { gear: 4, next_turn_m: 350, road: 'Sukhumvit Rd' }, geared_low: { gear: 2, volt: 11.4, phone_battery: 9 }, geared_no_gps: { gear: 1, speed: null },
    evening: { daylight: null, clock: 1210, speed: 64 },
    max: { speed: 288, clock: 1439, day_km: 1288, avg_kmh: 188, max_kmh: 299, altitude: 4810, ride_min: 599, daylight: 1000, phone_battery: 100, volt: 16, rpm: 10950, coolant: 118, econ: 1.1, econ_now: 0.1, odo: 199999, trip_bike: 9999.9, gear: 6, turn: 5, next_turn_m: 188800, road: 'Autopista de la Mediterr\u00e0nia' },
  }).map(([k, v]) => [k, derived({ ...RIDE, ...v })]));
  function shot(v, name, k) {
    const c = document.createElement('canvas'); c.width = DP.W * k; c.height = CONTENT * k;
    const g = c.getContext('2d'); g.scale(k, k);
    PR.draw(g, v === 'day' ? S.day : S.night, CASES[name], (n) => S.images.get(n)?.bmp);
    return c.toDataURL('image/jpeg', 0.92).split(',')[1];
  }
  /** Texts that touch each other or leave the visible part, for every case. Skips what a turn's picture covers. */
  function overlaps() {
    const g = document.createElement('canvas').getContext('2d'), found = [];
    for (const [name, data] of Object.entries(CASES)) {
      const box = [], covers = S.night.map((l, i) => (l.type === 'lamps' && data[l.bind] != null ? { i, ...l.items[0] } : null)).filter(Boolean);
      S.night.forEach((l, i) => {
        if (l.type !== 'text') return;
        const v = l.bind ? data[l.bind] : null, main = l.bind ? PR.format(l.bind, v, l.decimals || 0, l.div || 1, l.missing) : l.text, unit = l.bind && v != null ? l.unit || '' : '';
        if (!main) return;
        const wide = (t, size) => { g.font = PR.fontCss(l.font, size); g.letterSpacing = `${(l.spacing || 0) * size}px`; return g.measureText(t).width; };
        const full = wide(main, l.size) + (unit ? wide(unit, l.unitSize || l.size) : 0), w = Math.min(full, l.maxWidth || full), k = w / full;
        const x = l.align === 'right' ? l.x - w : l.align === 'center' ? l.x - w / 2 : l.x; g.font = PR.fontCss(l.font, l.size);
        const b = { t: main + unit, x, y: l.y - g.measureText(main).actualBoundingBoxAscent * k, r: x + w, b: l.y };
        if (covers.some((c) => c.i > i && b.x >= c.x - 1 && b.x < c.x + c.w && b.b > c.y && b.b <= c.y + c.h)) return;
        if (b.x < 0 || b.r > DP.W || b.y < 0 || b.b > DP.SAFE_BOTTOM || (b.r > DP.SAFE_RIGHT_X && b.b > DP.SAFE_RIGHT_BOTTOM)) found.push(`${name}: "${b.t}" leaves the visible part`);
        // The unit is lower than its figure: something may stand above it.
        const parts = [b];
        if (unit) { const at = x + wide(main, l.size) * k; g.font = PR.fontCss(l.font, l.unitSize || l.size); parts[0] = { ...b, r: at }; parts.push({ ...b, x: at, y: l.y - g.measureText(unit).actualBoundingBoxAscent * k }); }
        for (const o of box) if (b.t !== o.t && parts.some((q) => q.x < o.r && o.x < q.r && q.y < o.b && o.y < q.b)) found.push(`${name}: "${b.t}" over "${o.t}"`);
        box.push(...parts);
      });
    }
    return found;
  }
  async function open(zip) { await openBytes(unb64(zip)); return { dialog: $('#dialog').hidden ? null : $('#dialog-body').textContent, id: S.meta.id, pictures: S.images.size, night: S.night.length, day: S.day?.length }; }
  return { ids: Object.keys(DESIGNS), build, open, shot, overlaps, CASES };
})();
true;
