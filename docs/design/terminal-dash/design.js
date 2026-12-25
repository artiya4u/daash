// The Terminal design. Runs inside the site's editor page (../build.mjs puts it there), so it uses the editor's own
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
  const KEYS = [{ k: 'HDG', x: 8, c: 46, w: 134 }, { k: 'RAIN IN', x: 202, c: 281, w: 116 }, { k: 'SUNSET', x: 418, c: 487, w: 111 }];
  const SPD = { x: 64, n: 31, y: 167, h: 15, open: 54, r: 336 };                                  // meter under the speed
  const BIKE_BOX = { x: 274, y: 210, w: 254, h: 69 };

  const METERS = (p) => [
    { k: 'VOLT', bind: 'volt', min: 11, max: 15.2, decimals: 1, unit: 'V', zones: [[0.19, p.red], [0.33, p.yellow], [0.93, p.green], [1, p.red]] },   // 11.8, 12.4, 14.9 V
    { k: 'AVG', bind: 'avg_kmh', scale: 'speed', min: 0, max: 240, unit: 'km/h', zones: [[1, p.green]] },
    { k: 'MAX', bind: 'max_kmh', scale: 'speed', min: 0, max: 240, unit: 'km/h', zones: [[1, p.yellow]] },
    { k: 'ALT', bind: 'altitude', min: 0, max: 3000, unit: 'm', zones: [[1, p.blue]] },
    { k: 'OUT', bind: 'outside', min: -10, max: 45, unit: '°C', zones: [[0.37, p.blue], [0.73, p.green], [0.87, p.yellow], [1, p.red]] },   // 10, 30, 38 °C
  ];
  const RIDE = [['TRIP', { bind: 'trip_km', decimals: 1, unit: 'km' }], ['MOVING', { bind: 'ride_min' }], ['STOPPED', { bind: 'stopped_min' }], ['TURN IN', { bind: 'next_turn_m', unit: 'm' }]];
  const PHONE = [['BATTERY', { bind: 'phone_battery', unit: '%' }], ['TEMP', { bind: 'phone_temp', unit: '°C' }], ['GPS', { bind: 'gps_m', unit: 'm' }]];
  // The bike's battery. Above 13.2 V something is charging it: the engine is running.
  const BIKE = [['BATTERY', null], ['LOWEST', { bind: 'volt_low', decimals: 1, unit: 'V' }], ['HIGHEST', { bind: 'volt_high', decimals: 1, unit: 'V' }]];
  const STATES = [['low', 'LOW', 'red'], ['okay', 'OK', 'ok'], ['charge', 'CHARGING', 'ok']];
  const stateAt = (v) => (v >= 13.2 ? 'charge' : v >= 12 ? 'okay' : 'low');
  const CONTENT = 334;   // the last reading ends at 325; under this there is only the prompt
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
    const list = METERS(p);
    const add = async (file, ...a) => { files.set(file, await png(...a)); return file; };
    const row = (list, c, col = p.label) => list.map(([k], i) => word(k, COL[c].x + 6, base(i), 19, col));
    const meterSpot = (i) => ({ x: MX.val, y: ROWS[i].y + ROWS[i].h / 2 + (i ? 24 : 35) * 0.35, size: i ? 24 : 35 });

    // Everything that never changes: frames, header and footer cells, unlit pipes.
    await add(`bg_${s}.png`, 0, 0, DP.W, DP.H, (g) => {
      fill(g, p.bg, 0, 0, DP.W, DP.H); fill(g, p.bar, 0, 0, DP.W, 27);
      bracket(g, p.label, SPD.open, SPD.y - 3, SPD.h + 6, 1); bracket(g, p.label, SPD.r, SPD.y - 3, SPD.h + 6, -1);
      pipes(g, SPD.x, SPD.y, SPD.h, SPD.n, () => p.faint);
      meterFrame(g, p);
      for (const c of COL) fill(g, p.head, c.x, HEAD.y, c.r - c.x, HEAD.h);
      for (const f of KEYS) fill(g, p.key, f.c, FOOT.y, f.w, FOOT.h);
      stripes(g, p, 0, 4); stripes(g, p, 1, 3); stripes(g, p, 2, 3);
      // Under the visible part (the bike's dash covers it): only decoration.
      layersIn(g, [word('moto@road:~$ ridetop --no-map', 8, 352, 19, p.prompt), word('_', 326, 352, 19, p.prompt)]);
    });
    L.push({ type: 'image', src: `bg_${s}.png`, x: 0, y: 0, w: DP.W, h: DP.H });

    // Header line.
    L.push(word('ridetop', 8, 20, 21, p.ok, { stroke: { color: p.ok, width: 0.9 } }), word('moto@road:~$', 98, 20, 19, p.label));
    // Speed.
    L.push(word('SPD', 8, 181, 21, p.label), word('km/h', 328, 181, 19, p.label, { align: 'right' }));
    await add(`spd_${s}.png`, SPD.x, SPD.y, SPD.n * PITCH, SPD.h, (g) => pipes(g, SPD.x, SPD.y, SPD.h, SPD.n, () => p.cyan));
    L.push({ type: 'bar', bind: 'speed', x: SPD.x, y: SPD.y, w: SPD.n * PITCH, h: SPD.h, src: `spd_${s}.png`, min: 0, max: 240, scale: 'speed', steps: SPD.n });
    L.push({ type: 'text', bind: 'speed', x: 172, y: 156, size: 164, spacing: -0.03, font: MONO, align: 'center', color: p.ink, stroke: { color: p.ink, width: 8 }, maxWidth: 320, missing: '--' });

    // Tables. BIKE says so when the keyless box gives no reading.
    for (const [i, k] of ['RIDE', 'BIKE', 'PHONE'].entries()) L.push(word(k, COL[i].x + 6, HEAD.y + 16, 18, p.headInk));
    const cell = (c) => (i) => [COL[c].r - 6, base(i), 23];
    L.push(...row(RIDE, 0), ...row(PHONE, 2), word('no keyless reading', COL[1].x + 6, base(0), 19, p.off));
    RIDE.forEach(([, o], i) => L.push(value(o, ...cell(0)(i), o.bind === 'next_turn_m' ? p.turn : p.ink, 130)));
    PHONE.forEach(([, o], i) => L.push(value(o, ...cell(2)(i), p.ink, 130)));
    await add(`bike_${s}.png`, BIKE_BOX.x, BIKE_BOX.y, BIKE_BOX.w, BIKE_BOX.h, (g) => { stripes(g, p, 1, 3); layersIn(g, row(BIKE, 1)); });
    L.push(when('volt', at(BIKE_BOX, `bike_${s}.png`)));
    // The state is one opaque picture per 0.2 V, each over the last.
    const st = { x: COL[1].r - 126, y: ROW.y, w: 126, h: ROW.h };
    for (const [id, text, col] of STATES) await add(`${id}_${s}.png`, st.x, st.y, st.w, st.h, (g) => { fill(g, shade(p, 0), st.x, st.y, st.w, st.h); layersIn(g, [word(text, COL[1].r - 6, base(0), 23, p[col], { align: 'right', ...bold(p[col], 23) })]); });
    L.push({ type: 'lamps', bind: 'volt', min: 9, max: 16, items: Array.from({ length: 35 }, (_, j) => at(st, `${stateAt(9 + (j + 1) / 5)}_${s}.png`)) });
    BIKE.forEach(([, o], i) => o && L.push(value(o, ...cell(1)(i), p.ink, 120, { missing: '' })));

    // Right-hand meters.
    L.push(...meterLabels(p, list));
    for (const [i, m] of list.entries()) {
      const b = meterBar(ROWS[i]), w = MX.n * PITCH, src = await add(`met${i}_${s}.png`, MX.bar, b.y, w, b.h, (g) => pipes(g, MX.bar, b.y, b.h, MX.n, zoned(m.zones)));
      L.push({ type: 'bar', bind: m.bind, x: MX.bar, y: b.y, w, h: b.h, src, min: m.min, max: m.max, steps: MX.n, ...(m.scale && { scale: m.scale }) });
      const q = meterSpot(i);
      L.push(value({ bind: m.bind, unit: m.unit, ...(m.decimals && { decimals: m.decimals }) }, q.x, q.y, q.size, p.ink, 92));
    }

    // Function-key bar: black key name, value in its cell.
    const foot = [{ bind: 'heading', unit: '°' }, { bind: 'rain_min', unit: 'min' }, { bind: 'sunset' }];
    KEYS.forEach((f, i) => L.push(word(f.k, f.x, FOOT.base, 19, p.label), value(foot[i], f.c + (i ? f.w - 8 : 82), FOOT.base, 21, p.keyInk, i ? 100 : 74)));
    const h = KEYS[0];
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
    const m = { format: formatFor(night, day), id: 'terminal', name: 'Terminal', version: 4, content: CONTENT, night: { layers: night }, day: { layers: day } };
    const r = checkPack(m, new Set(files.keys()));
    const zip = await writeZip([{ name: 'dash.json', data: new TextEncoder().encode(JSON.stringify(m)) }, ...[...r.used].map((n) => ({ name: n, data: files.get(n) }))]);
    return { zip: b64(zip), errors: r.errors, warnings: r.warnings, format: m.format, night: night.length, day: day.length };
  }
  async function open(zip) {
    await openBytes(unb64(zip));
    return { dialog: $('#dialog').hidden ? null : $('#dialog-body').textContent, id: S.meta.id, pictures: S.images.size, night: S.night.length, day: S.day?.length };
  }

  const FULL = { speed: 87, clock: 754, volt: 14.1, volt_low: 12.6, volt_high: 14.3, trip_km: 23.4, avg_kmh: 54, max_kmh: 131, ride_min: 83, stopped_min: 12, next_turn_m: 350,
    altitude: 640, heading: 274, outside: 18, phone_battery: 76, phone_temp: 36, gps_m: 4, rain_min: 45, sunset: 1082 };
  const none = (...k) => Object.fromEntries(k.map((x) => [x, null]));
  const CASES = {
    preview: FULL,
    usual: { ...FULL, ...none('next_turn_m', 'rain_min'), volt: 12.9, volt_low: 12.9, volt_high: 13.0 },
    no_keyless: { ...FULL, ...none('volt', 'volt_low', 'volt_high', 'next_turn_m') },
    low: { ...FULL, volt: 11.4, volt_low: 11.4, volt_high: 12.1, phone_battery: 9 },
    start: { ...none(...Object.keys(FULL)), speed: 0, clock: 480, phone_battery: 88, phone_temp: 31 },
    nothing: none(...Object.keys(FULL)),
    zero: Object.fromEntries(Object.keys(FULL).map((k) => [k, 0])),
    max: { speed: 288, clock: 1439, volt: 16, volt_low: 15.9, volt_high: 16.4, trip_km: 12345.6, avg_kmh: 188, max_kmh: 299, ride_min: 1439, stopped_min: 1439, next_turn_m: 125000,
      altitude: 4810, heading: 359, outside: 45, phone_battery: 100, phone_temp: 58, gps_m: 1500, rain_min: 180, sunset: 1439 },
    cold: { ...FULL, speed: 4, outside: -18, altitude: -400, heading: -90, volt: 9.1, volt_low: 9.1, volt_high: 9.8, phone_temp: 3 },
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
      const box = [];
      for (const l of S.night) {
        if (l.type !== 'text' || l.y > DP.SAFE_BOTTOM) continue;
        // Left out: what is under the bike's picture at that moment.
        const b0 = BIKE_BOX, under = l.x >= b0.x && l.x <= b0.x + b0.w && l.y > b0.y && l.y < b0.y + b0.h;
        if (data.volt != null && !l.bind && under) continue;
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
  return { ids: ['terminal'], build, open, shot, overlaps, CASES };
})();
true;
