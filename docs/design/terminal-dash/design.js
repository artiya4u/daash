// The Terminal design. Runs inside the site's editor page (build.mjs puts it there), so it uses the editor's own
// DP, PR, S, checkPack, writeZip and openBytes. All positions are pack units: 800×416, of which the bike's dash
// covers everything under y = 326, and under y = 284 to the right of x = 676.
'use strict';

globalThis.TerminalDash = (() => {
  const MONO = 'share-tech-mono';
  const THEMES = {
    night: { bg: '#090d0b', ink: '#f0f7f1', label: '#a9bdb0', faint: '#1d2a23', bar: '#142019',
      head: '#35c76a', headInk: '#04140a', key: '#38c8dc', keyInk: '#03171b', ok: '#4be67f', off: '#a9bdb0', turn: '#ffd64a', prompt: '#5b7164',
      green: '#3fdc74', cyan: '#3fd2e6', yellow: '#ffcc33', red: '#ff5548', blue: '#6aa5ff', violet: '#d08bff' },
    day: { bg: '#f6f8f4', ink: '#08100b', label: '#34433a', faint: '#dbe2da', bar: '#e2e9e1',
      head: '#0b6b30', headInk: '#ffffff', key: '#00596e', keyInk: '#ffffff', ok: '#0b6b30', off: '#34433a', turn: '#8a3f00', prompt: '#74867a',
      green: '#0c8a3c', cyan: '#007a95', yellow: '#c47a00', red: '#cf1f1f', blue: '#1f5fd0', violet: '#8331c4' },
  };

  // ── grid ────────────────────────────────────────────────────────────────────────────────────────
  const PITCH = 7, PIPE = 4.4;                                  // one "|" of a meter
  const MX = { x: 352, r: 792, open: 402, bar: 412, n: 38, val: 780 };
  const ROWS = [{ y: 32, h: 40 }, ...[0, 1, 2, 3].map((i) => ({ y: 74 + i * 28.5, h: 28.5 }))];   // right-hand meters
  const COL = [{ x: 8, r: 262 }, { x: 274, r: 528 }, { x: 540, r: 792 }];                         // tables
  const HEAD = { y: 190, h: 19 }, ROW = { y: 210, h: 23 };
  const base = (i) => ROW.y + i * ROW.h + 18.5;                                                     // baseline of a table row
  const FOOT = { y: 304, h: 21, base: 322 };
  const KEYS = [['ALT', 8], ['HDG', 174], ['OUT', 354], ['BAT', 516]].map(([k, x], i) => ({ k, x, c: x + 38, w: [120, 134, 116, 116][i] }));
  const SPD = { x: 64, n: 31, y: 167, h: 15, open: 54, r: 336 };                                  // meter under the speed
  const OBD_BOX = { x: 350, y: 30, w: 450, h: 159 }, ENG_BOX = { x: 274, y: 210, w: 254, h: 92 }, LINK_BOX = { x: 250, y: 3, w: 110, h: 22 };
  const VOLT_BOX = { x: 350, y: ROWS[4].y, w: 450, h: ROWS[4].h };
  const ENGINE_LINK = ['rpm', 'coolant', 'throttle', 'load'];   // any of these: the engine's readings are there
  const GRP_BOX = { x: 540, y: 210, w: 252, h: 69 };

  const OBD_METERS = (p) => [
    { k: 'RPM', bind: 'rpm', scale: 'rpm', min: 0, max: 14000, div: 1000, decimals: 1, unit: 'k', zones: [[0.7, p.green], [0.85, p.yellow], [1, p.red]] },
    { k: 'THR', bind: 'throttle', min: 0, max: 100, unit: '%', zones: [[1, p.green]] },
    { k: 'LOAD', bind: 'load', min: 0, max: 100, unit: '%', zones: [[1, p.blue]] },
    { k: 'TEMP', bind: 'coolant', min: 40, max: 130, unit: '°C', zones: [[0.23, p.blue], [0.73, p.green], [0.84, p.yellow], [1, p.red]] },
    { k: 'VOLT', bind: 'volt', min: 10, max: 16, decimals: 1, unit: 'V', zones: [[1, p.violet]] },
  ];
  const PHONE_METERS = (p) => [
    { k: 'AVG', bind: 'avg_kmh', scale: 'speed', min: 0, max: 240, unit: 'km/h', zones: [[1, p.green]] },
    { k: 'MAX', bind: 'max_kmh', scale: 'speed', min: 0, max: 240, unit: 'km/h', zones: [[1, p.yellow]] },
    { k: 'ALT', bind: 'altitude', min: 0, max: 3000, unit: 'm', zones: [[1, p.blue]] },
    { k: 'HDG', bind: 'heading', min: 0, max: 360, unit: '°', zones: [[1, p.violet]] },
    { k: 'BAT', bind: 'phone_battery', min: 0, max: 100, unit: '%', zones: [[1, p.green]] },
  ];
  const TRIP = [['TRIP', { bind: 'trip_km', decimals: 1, unit: 'km' }], ['AVG', { bind: 'avg_kmh', unit: 'km/h' }], ['MAX', { bind: 'max_kmh', unit: 'km/h' }], ['TURN IN', { bind: 'next_turn_m', unit: 'm' }]];
  const ENGINE = [['INTAKE', { bind: 'intake', unit: '°C' }], ['BARO', { bind: 'baro', unit: 'kPa' }], ['ABS LOAD', { bind: 'absolute_load', unit: '%' }], ['REL THR', { bind: 'relative_throttle', unit: '%' }]];
  const GROUP = [['FIRST', { bind: 'group_first_km', decimals: 1, unit: 'km' }], ['LAST', { bind: 'group_last_km', decimals: 1, unit: 'km' }], ['STOP IN', { bind: 'group_stop_km', decimals: 1, unit: 'km' }]];
  const POINTS = ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'];

  // ── pictures ────────────────────────────────────────────────────────────────────────────────────
  /** A PNG of the [w]×[h] units at ([x], [y]), drawn with [fn] in pack units. */
  async function png(x, y, w, h, fn, k = 2) {
    const c = document.createElement('canvas'); c.width = Math.round(w * k); c.height = Math.round(h * k);
    const g = c.getContext('2d'); g.scale(c.width / w, c.height / h); g.translate(-x, -y); fn(g);
    return canvasBytes(c, 'image/png');
  }
  const fill = (g, col, x, y, w, h) => { g.fillStyle = PR.css(col); g.fillRect(x, y, w, h); };
  const layersIn = (g, layers) => PR.draw(g, layers, {}, () => null);
  function pipes(g, x, y, h, n, colour) { for (let i = 0; i < n; i++) fill(g, colour(i, n), x + i * PITCH + (PITCH - PIPE) / 2, y, PIPE, h); }
  const zoned = (zones) => (i, n) => zones.find(([to]) => (i + 0.5) / n <= to)[1];
  const meterBar = (r) => ({ y: r.y + 5, h: r.h - 10 });
  /** Label, brackets and unlit pipes of the right-hand meters. */
  function meterLabels(p, list) {
    return list.map((m, i) => { const r = ROWS[i], size = i ? 21 : 25; return word(m.k, MX.x, r.y + r.h / 2 + size * 0.35, size, p.label, { maxWidth: 46 }); });
  }
  function meterFrame(g, p) {
    for (const r of ROWS) {
      const b = meterBar(r); pipes(g, MX.bar, b.y, b.h, MX.n, () => p.faint);
      bracket(g, p.label, MX.open, r.y + 3, r.h - 6, 1); bracket(g, p.label, MX.r, r.y + 3, r.h - 6, -1);
    }
  }
  function bracket(g, col, x, y, h, dir) { fill(g, col, dir > 0 ? x : x - 2, y, 2, h); for (const yy of [y, y + h - 2]) fill(g, col, dir > 0 ? x : x - 6, yy, 6, 2); }

  /** Every other row of a table a shade apart, so the eye follows from the name to its value. */
  const shade = (p, i) => (i % 2 ? p.bar : p.bg);
  function stripes(g, p, c, n) { for (let i = 0; i < n; i++) fill(g, shade(p, i), COL[c].x, ROW.y + i * ROW.h, COL[c].r - COL[c].x, ROW.h); }

  // ── layers ──────────────────────────────────────────────────────────────────────────────────────
  /** Share Tech Mono has one weight: a thin outline of the same colour makes it as bold as a dash needs. */
  const bold = (color, size, k = 0.035) => ({ color, stroke: { color, width: Math.round(size * k * 100) / 100 } });
  const word = (text, x, y, size, color, more = {}) => ({ type: 'text', text, x, y, size, font: MONO, align: 'left', ...bold(color, size, 0.02), ...more });
  const value = (o, x, y, size, color, maxWidth, more = {}) => ({ type: 'text', ...o, x, y, size, unitSize: Math.round(size * 0.68), font: MONO, align: 'right',
    ...bold(color, size), maxWidth, missing: '--', ...more });
  /** Pictures drawn only while [bind] has a value: every reading is far above this range. */
  const when = (bind, ...items) => ({ type: 'lamps', bind, min: -1001, max: -1000, items });
  const at = (b, on) => ({ x: b.x, y: b.y, w: b.w, h: b.h, on });

  async function variant(name, files) {
    const p = THEMES[name], s = name === 'night' ? 'n' : 'd', L = [];
    const obd = OBD_METERS(p), phone = PHONE_METERS(p);
    const add = async (file, ...a) => { files.set(file, await png(...a)); return file; };
    const row = (list, c, col = p.label) => list.map(([k], i) => word(k, COL[c].x + 6, base(i), 19, col));
    const dashes = (g, list, spot) => layersIn(g, list.map((_, i) => { const q = spot(i); return word('--', q.x, q.y, q.size, p.label, { align: 'right' }); }));
    const meterSpot = (i) => ({ x: MX.val, y: ROWS[i].y + ROWS[i].h / 2 + (i ? 24 : 35) * 0.35, size: i ? 24 : 35 });
    const cellSpot = (c) => (i) => ({ x: COL[c].r - 6, y: base(i), size: 23 });

    // Everything that never changes: frames, header and footer cells, unlit pipes.
    await add(`bg_${s}.png`, 0, 0, DP.W, DP.H, (g) => {
      fill(g, p.bg, 0, 0, DP.W, DP.H); fill(g, p.bar, 0, 0, DP.W, 27);
      bracket(g, p.label, SPD.open, SPD.y - 3, SPD.h + 6, 1); bracket(g, p.label, SPD.r, SPD.y - 3, SPD.h + 6, -1);
      pipes(g, SPD.x, SPD.y, SPD.h, SPD.n, () => p.faint);
      meterFrame(g, p);
      for (const c of COL) fill(g, p.head, c.x, HEAD.y, c.r - c.x, HEAD.h);
      for (const f of KEYS) fill(g, p.key, f.c, FOOT.y, f.w, FOOT.h);
      stripes(g, p, 0, 4); stripes(g, p, 1, 4); stripes(g, p, 2, 3);
      // Under the visible part (the bike's dash covers it): only decoration.
      layersIn(g, [word('moto@road:~$ ridetop --no-map', 8, 352, 19, p.prompt), word('_', 326, 352, 19, p.prompt)]);
    });
    L.push({ type: 'image', src: `bg_${s}.png`, x: 0, y: 0, w: DP.W, h: DP.H });

    // Header line.
    L.push(word('ridetop', 8, 20, 21, p.ok, { stroke: { color: p.ok, width: 0.9 } }), word('moto@road:~$', 98, 20, 19, p.label), word('OBD off', LINK_BOX.x + 4, 20, 19, p.off));
    // Speed.
    L.push(word('SPD', 8, 181, 21, p.label), word('km/h', 328, 181, 19, p.label, { align: 'right' }));
    await add(`spd_${s}.png`, SPD.x, SPD.y, SPD.n * PITCH, SPD.h, (g) => pipes(g, SPD.x, SPD.y, SPD.h, SPD.n, () => p.cyan));
    L.push({ type: 'bar', bind: 'speed', x: SPD.x, y: SPD.y, w: SPD.n * PITCH, h: SPD.h, src: `spd_${s}.png`, min: 0, max: 240, scale: 'speed', steps: SPD.n });
    L.push({ type: 'text', bind: 'speed', x: 172, y: 156, size: 164, spacing: -0.03, font: MONO, align: 'center', color: p.ink, stroke: { color: p.ink, width: 8 }, maxWidth: 320, missing: '--' });

    // Tables and what they say without a bike link or a group.
    for (const [i, k] of ['RIDE', 'ENGINE', 'GROUP'].entries()) L.push(word(k, COL[i].x + 6, HEAD.y + 16, 18, p.headInk));
    L.push(...row(TRIP, 0));
    TRIP.forEach(([, o], i) => L.push(value(o, COL[0].r - 6, base(i), 23, o.bind === 'next_turn_m' ? p.turn : p.ink, 130)));
    L.push(word('no OBD link', COL[1].x + 6, base(0), 19, p.off), word('no group ride', COL[2].x + 6, base(0), 19, p.off));

    // Right-hand meters. First the phone's readings; with a bike link, the engine's go on top of them.
    const meters = async (list, tag, missing) => {
      for (const [i, m] of list.entries()) {
        const b = meterBar(ROWS[i]), w = MX.n * PITCH, src = await add(`${tag}${i}_${s}.png`, MX.bar, b.y, w, b.h, (g) => pipes(g, MX.bar, b.y, b.h, MX.n, zoned(m.zones)));
        L.push({ type: 'bar', bind: m.bind, x: MX.bar, y: b.y, w, h: b.h, src, min: m.min, max: m.max, steps: MX.n, ...(m.scale && { scale: m.scale }) });
      }
      list.forEach((m, i) => { const q = meterSpot(i), { bind, unit, div, decimals } = m; L.push(value({ bind, unit, ...(div && { div }), ...(decimals && { decimals }) }, q.x, q.y, q.size, p.ink, 92, { missing })); });
    };
    L.push(...meterLabels(p, phone));
    await meters(phone, 'tel', '--');

    // Hides the "--" under a value: [i] is its table row, whose shade it takes.
    for (const i of [0, 1]) await add(`dot${i}_${s}.png`, 0, 0, 4, 4, (g) => fill(g, shade(p, i), 0, 0, 4, 4));
    const patch = (q, i = 0) => ({ x: q.x - q.size * 1.2, y: q.y - q.size * 0.6, w: q.size * 1.24, h: q.size * 0.5, on: `dot${i % 2}_${s}.png` });
    await add(`obd_${s}.png`, OBD_BOX.x, OBD_BOX.y, OBD_BOX.w, OBD_BOX.h, (g) => { fill(g, p.bg, OBD_BOX.x, OBD_BOX.y, OBD_BOX.w, OBD_BOX.h); meterFrame(g, p); layersIn(g, meterLabels(p, obd)); dashes(g, obd, meterSpot); });
    await add(`eng_${s}.png`, ENG_BOX.x, ENG_BOX.y, ENG_BOX.w, ENG_BOX.h, (g) => { stripes(g, p, 1, 4); layersIn(g, row(ENGINE, 1)); dashes(g, ENGINE, cellSpot(1)); });
    await add(`link_${s}.png`, LINK_BOX.x, LINK_BOX.y, LINK_BOX.w, LINK_BOX.h, (g) => { fill(g, p.bar, LINK_BOX.x, LINK_BOX.y, LINK_BOX.w, LINK_BOX.h); layersIn(g, [word('OBD ok', LINK_BOX.x + 4, 20, 19, p.ok)]); });
    // The bike's voltage alone (from a keyless box, say) takes the last meter, where the phone's battery is: that is in the footer too.
    await add(`vlt_${s}.png`, VOLT_BOX.x, VOLT_BOX.y, VOLT_BOX.w, VOLT_BOX.h, (g) => { fill(g, p.bg, VOLT_BOX.x, VOLT_BOX.y, VOLT_BOX.w, VOLT_BOX.h); meterFrame(g, p); layersIn(g, meterLabels(p, obd)); });
    L.push(when('volt', at(VOLT_BOX, `vlt_${s}.png`)));
    for (const b of ENGINE_LINK) for (const [box, k] of [[OBD_BOX, 'obd'], [ENG_BOX, 'eng'], [LINK_BOX, 'link']]) L.push(when(b, at(box, `${k}_${s}.png`)));
    obd.forEach((m, i) => L.push(when(m.bind, patch(meterSpot(i)))));
    await meters(obd, 'obd', '');
    ENGINE.forEach(([, o], i) => L.push(when(o.bind, patch(cellSpot(1)(i), i)), value(o, COL[1].r - 6, base(i), 23, p.ink, 120, { missing: '' })));

    // Group ride.
    await add(`grp_${s}.png`, GRP_BOX.x, GRP_BOX.y, GRP_BOX.w, GRP_BOX.h, (g) => { stripes(g, p, 2, 3); layersIn(g, row(GROUP, 2)); dashes(g, GROUP, cellSpot(2)); });
    L.push(when('group_count', at(GRP_BOX, `grp_${s}.png`)));
    L.push(value({ bind: 'group_count', unit: ' riders' }, COL[2].r - 6, HEAD.y + 16, 19, p.headInk, 130, { missing: '', unitSize: 17 }));
    GROUP.forEach(([, o], i) => L.push(when(o.bind, patch(cellSpot(2)(i), i)), value(o, COL[2].r - 6, base(i), 23, p.ink, 130, { missing: '' })));

    // Function-key bar: black key name, value in its cell.
    const foot = [{ bind: 'altitude', unit: 'm' }, { bind: 'heading', unit: '°' }, { bind: 'outside', unit: '°C' }, { bind: 'phone_battery', unit: '%' }];
    KEYS.forEach((f, i) => L.push(word(f.k, f.x, FOOT.base, 19, p.label), value(foot[i], f.c + (i === 1 ? 82 : f.w - 8), FOOT.base, 21, p.keyInk, i === 1 ? 74 : 100)));
    const h = KEYS[1];
    for (const [i, k] of POINTS.entries()) await add(`${k.toLowerCase()}_${s}.png`, h.c + 88, FOOT.y, 40, FOOT.h, (g) => { fill(g, p.key, h.c + 88, FOOT.y, 40, FOOT.h); layersIn(g, [word(k, h.c + 124, FOOT.base, 21, p.keyInk, { align: 'right' })]); });
    // One opaque picture per 22.5°, each over the last. From -360 because iPhone apps up to 1.5 give west as -90.
    L.push({ type: 'lamps', bind: 'heading', min: -360, max: 360, items: Array.from({ length: 32 }, (_, j) => ({ x: h.c + 88, y: FOOT.y, w: 40, h: FOOT.h, on: `${POINTS[Math.floor((j + 2) / 2) % 8].toLowerCase()}_${s}.png` })) });

    L.push({ type: 'text', bind: 'clock', x: 792, y: 22, size: 26, font: MONO, align: 'right', ...bold(p.ink, 26), missing: '--:--' });
    return L;
  }

  // ── build, open, draw ───────────────────────────────────────────────────────────────────────────
  async function build() {
    const files = new Map();
    const night = await variant('night', files), day = await variant('day', files);
    const m = { format: formatFor(night, day), id: 'terminal', name: 'Terminal', version: 2, night: { layers: night }, day: { layers: day } };
    const r = checkPack(m, new Set(files.keys()));
    const zip = await writeZip([{ name: 'dash.json', data: new TextEncoder().encode(JSON.stringify(m)) }, ...[...r.used].map((n) => ({ name: n, data: files.get(n) }))]);
    return { zip: b64(zip), errors: r.errors, warnings: r.warnings, format: m.format, night: night.length, day: day.length };
  }
  async function open(zip) {
    await openBytes(unb64(zip));
    return { dialog: $('#dialog').hidden ? null : $('#dialog-body').textContent, id: S.meta.id, pictures: S.images.size, night: S.night.length, day: S.day?.length };
  }

  const ENGINE_BINDS = ['rpm', 'coolant', 'throttle', 'volt', 'load', 'intake', 'baro', 'absolute_load', 'relative_throttle'];
  const RIDE = { speed: 87, rpm: 6420, coolant: 88, volt: 14.3, throttle: 34, load: 52, intake: 24, baro: 101, absolute_load: 48, relative_throttle: 31, clock: 754,
    trip_km: 23.4, avg_kmh: 54, max_kmh: 131, phone_battery: 76, altitude: 640, heading: 274, outside: 18, next_turn_m: 350,
    group_count: 7, group_first_km: 1.24, group_last_km: 5.3, group_stop_km: 12.4 };
  const none = (...k) => Object.fromEntries(k.map((x) => [x, null])), solo = none('group_count', 'group_first_km', 'group_last_km', 'group_stop_km');
  const CASES = {
    preview: RIDE,
    solo: { ...RIDE, ...solo, next_turn_m: null },
    volt_only: { ...RIDE, ...none(...ENGINE_BINDS), ...solo, volt: 14.1, next_turn_m: null },
    no_obd: { ...RIDE, ...none(...ENGINE_BINDS), ...solo, next_turn_m: null },
    nothing: Object.fromEntries(Object.keys(RIDE).map((k) => [k, null])),
    zero: { ...Object.fromEntries(Object.keys(RIDE).map((k) => [k, 0])), volt: 12.1 },
    max: { speed: 288, rpm: 14000, coolant: 130, volt: 16, throttle: 100, load: 100, intake: 118, baro: 110, absolute_load: 100, relative_throttle: 100, clock: 1439,
      trip_km: 12345.6, avg_kmh: 188, max_kmh: 299, phone_battery: 100, altitude: 4810, heading: 359, outside: 45, next_turn_m: 125000, group_count: 40, group_first_km: 128.8, group_last_km: 128.8, group_stop_km: 1288.8 },
    no_obd_max: { ...none(...ENGINE_BINDS), speed: 199, clock: 1439, trip_km: 999.9, avg_kmh: 188, max_kmh: 299, phone_battery: 100, altitude: 4810, heading: 359, outside: -20, next_turn_m: 12500, ...solo },
    cold: { ...RIDE, speed: 4, coolant: -12, intake: -15, outside: -18, altitude: -400, heading: -90, group_first_km: null, load: null, baro: null, relative_throttle: null, volt: 9.8, phone_battery: 5 },
  };
  function shot(v, name, k) {
    const c = document.createElement('canvas'); c.width = DP.W * k; c.height = DP.H * k;
    const g = c.getContext('2d'); g.scale(k, k); g.fillStyle = '#000'; g.fillRect(0, 0, DP.W, DP.H);
    PR.draw(g, v === 'day' ? S.day : S.night, CASES[name], (n) => S.images.get(n)?.bmp);
    return c.toDataURL('image/jpeg', 0.9).split(',')[1];
  }
  /** Texts that touch each other or leave the visible part, measured with the real fonts, for every case. */
  function overlaps() {
    const g = document.createElement('canvas').getContext('2d'), found = [];
    for (const [name, data] of Object.entries(CASES)) {
      const engine = ENGINE_LINK.some((b) => data[b] != null), box = [];
      for (const l of S.night) {
        if (l.type !== 'text' || l.y > DP.SAFE_BOTTOM) continue;
        // Left out: what is under an engine or group picture at that moment.
        const under = (b) => l.x >= b.x && l.x <= b.x + b.w && l.y > b.y && l.y < b.y + b.h;
        const isEngine = ENGINE_BINDS.includes(l.bind), isGroup = (l.bind || '').startsWith('group_');
        if (engine && !isEngine && [OBD_BOX, ENG_BOX, LINK_BOX].some(under)) continue;
        if (data.volt != null && l.bind !== 'volt' && under(VOLT_BOX)) continue;
        if (data.group_count != null && !isGroup && under(GRP_BOX)) continue;
        const v = l.bind ? data[l.bind] : null, main = l.bind ? PR.format(l.bind, v, l.decimals || 0, l.div || 1, l.missing) : l.text, unit = l.bind && v != null ? l.unit || '' : '';
        if (!main) continue;
        g.font = PR.fontCss(l.font, l.size); let w = g.measureText(main).width;
        if (unit) { g.font = PR.fontCss(l.font, l.unitSize || l.size); w += g.measureText(unit).width; }
        const wide = w; if (l.maxWidth) w = Math.min(w, l.maxWidth);
        const x = l.align === 'right' ? l.x - w : l.align === 'center' ? l.x - w / 2 : l.x, k = w / wide, half = (l.stroke?.width || 0) / 2;
        g.font = PR.fontCss(l.font, l.size); const ink = g.measureText(main), high = ink.actualBoundingBoxAscent * k + half, low = Math.max(0, ink.actualBoundingBoxDescent) * k + half;
        const b = { t: main + unit, x, y: l.y - high, r: x + w, b: l.y + low, px: +(l.size * w / wide).toFixed(1) };
        if (b.x < 0 || b.r > DP.W || b.b > DP.SAFE_BOTTOM || (b.r > DP.SAFE_RIGHT_X && b.b > DP.SAFE_RIGHT_BOTTOM)) found.push(`${name}: "${b.t}" leaves the visible part`);
        if (b.px < 14) found.push(`${name}: "${b.t}" shrinks to ${b.px}`);
        for (const o of box) if (b.x < o.r && o.x < b.r && b.y < o.b && o.y < b.b) found.push(`${name}: "${b.t}" over "${o.t}"`);
        box.push(b);
      }
    }
    return found;
  }
  return { build, open, shot, overlaps, CASES };
})();
true;
