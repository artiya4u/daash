// Three designs, each made to answer one question while riding. Runs inside the dash editor's page (../build.mjs puts
// it there). Units: 800×416; the readings stay above y = 326, and above y = 284 to the right of x = 676, where the
// Zontes 125X puts its own strip. Other dashes show the first 334 only, which fills them.
'use strict';

globalThis.RideDashes = (() => {
  const FONT = 'barlow-bold', CONTENT = 334;     // a condensed road-sign face: the tallest figures for their width
  const THEMES = {
    night: { bg: '#07090c', ink: '#ffffff', label: '#a3adba', line: '#29313b', dim: '#161b21',
      speed: '#4da3ff', sign: '#0f56b3', signInk: '#ffffff', near: '#ffc93c', nearInk: '#1a1300', good: '#4fd67c', rain: '#6fb6ff' },
    day: { bg: '#fbfbf9', ink: '#05070a', label: '#46505c', line: '#c3cad2', dim: '#e6eaee',
      speed: '#0b61c9', sign: '#0b4fa8', signInk: '#ffffff', near: '#b35c00', nearInk: '#ffffff', good: '#0a7a37', rain: '#0b61c9' },
  };

  // ── drawing ─────────────────────────────────────────────────────────────────────────────────────
  async function png(x, y, w, h, fn, k = 2) {
    const c = document.createElement('canvas'); c.width = Math.round(w * k); c.height = Math.round(h * k);
    const g = c.getContext('2d'); g.scale(c.width / w, c.height / h); g.translate(-x, -y); fn(g);
    return canvasBytes(c, 'image/png');
  }
  const fill = (g, col, x, y, w, h) => { g.fillStyle = col; g.fillRect(x, y, w, h); };
  const text = (o) => ({ type: 'text', font: FONT, align: 'left', missing: '--', ...o });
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
  /** One opaque picture per turn, each over the last: the lamp for turn n is the nth. */
  async function turnLamps(files, s, bind, box, paint) {
    const items = [];
    for (const t of TURNS) { const f = `${bind}-${t}_${s}.png`; files.set(f, await png(box.x, box.y, box.w, box.h, (g) => paint(g, t))); items.push({ ...box, on: f }); }
    return { type: 'lamps', bind, min: 0, max: TURNS.length, items };
  }

  // ── Speed: "How fast?" ──────────────────────────────────────────────────────────────────────────
  // For fast roads and hard sun. The figure takes all the height there is; the edge bar is read without looking at it.
  // Nothing else asks for attention until a turn is less than 1 km away.
  async function speed(p, s, files, back) {
    const R = 786, near = { x: 618, y: 84, w: 182, h: 200 };
    back((g) => { fill(g, p.dim, 0, 0, 18, CONTENT); fill(g, p.line, 618, 82, 168, 2); });
    return [
      { type: 'bar', bind: 'speed', x: 0, y: 0, w: 18, h: CONTENT, dir: 'up', color: p.speed, min: 0, max: 240, scale: 'speed' },
      text({ bind: 'speed', x: 316, y: 306, size: 400, align: 'center', color: p.ink, maxWidth: 570 }),
      text({ bind: 'clock', x: R, y: 66, size: 74, align: 'right', color: p.ink, missing: '--:--' }),
      label('TRIP', 618, 120, p.label),
      text({ bind: 'trip_km', decimals: 1, unit: 'km', unitSize: 30, x: 618, y: 176, size: 62, color: p.ink, maxWidth: 168 }),
      label('OUTSIDE', 618, 222, p.label),
      text({ bind: 'outside', unit: '°C', unitSize: 30, x: 618, y: 278, size: 62, color: p.ink, maxWidth: 168 }),
      await turnLamps(files, s, 'turn_near', near, (g, t) => { fill(g, p.bg, near.x, near.y, near.w, near.h); fill(g, p.near, near.x, near.y + 4, near.w - 14, near.h - 4); sign(g, t, near.x + 28, near.y + 10, 112, p.nearInk); }),
      text({ bind: 'turn_near_m', unit: 'm', unitSize: 32, x: 702, y: 272, size: 60, align: 'center', color: p.nearInk, missing: '', maxWidth: 156 }),
    ];
  }

  // ── Route: "Where do I turn?" ───────────────────────────────────────────────────────────────────
  // For finding the way with the map put away. The arrow is a road sign; the bar empties over the last 500 m, so the
  // moment to turn is seen, not worked out from a figure.
  async function route(p, s, files, back) {
    const box = { x: 0, y: 0, w: 290, h: CONTENT }, X = 318;
    back((g) => { fill(g, p.dim, 0, 0, box.w, CONTENT); fill(g, p.dim, X, 168, 466, 18); fill(g, p.line, X, 210, 466, 2); });
    const far = { x: X, y: 144, size: 170, color: p.ink, missing: '', maxWidth: 466 };
    return [
      label('NO ROUTE', 145, 150, p.label, { align: 'center', size: 34 }), text({ text: 'Start one in Google Maps', x: 145, y: 186, size: 22, align: 'center', color: p.label }),
      await turnLamps(files, s, 'turn', box, (g, t) => { fill(g, p.sign, box.x, box.y, box.w, box.h); sign(g, t, 30, 46, 230, p.signInk); }),
      text({ bind: 'turn_exit', x: 145, y: 177, size: 76, align: 'center', color: p.signInk, missing: '' }),
      text({ ...far, bind: 'turn_m', unit: 'm', unitSize: 78 }), text({ ...far, bind: 'turn_km', decimals: 1, unit: 'km', unitSize: 78 }),
      { type: 'bar', bind: 'next_turn_m', x: X, y: 168, w: 466, h: 18, color: p.near, min: 0, max: 500 },
      text({ bind: 'speed', unit: 'km/h', unitSize: 34, x: X, y: 316, size: 126, color: p.ink, maxWidth: 270 }),
      text({ bind: 'clock', x: 786, y: 282, size: 74, align: 'right', color: p.ink, missing: '--:--' }),
    ];
  }

  // ── Tour: "How is the day going?" ───────────────────────────────────────────────────────────────
  // For a day out: when to stop, and whether light and weather will last. The break bar fills in two hours.
  async function tour(p, s, files, back) {
    const C = [372, 588], Y = [0, 100, 199], V = 58;
    back((g) => { fill(g, p.line, 340, 14, 2, CONTENT - 28); for (const y of [Y[1], Y[2]]) fill(g, p.line, 372, y - 1, 412, 2); fill(g, p.dim, 16, 296, 300, 16); });
    const cell = (c, r, name, o) => [label(name, C[c], Y[r] + 32, p.label, { size: 23 }), text({ x: C[c], y: Y[r] + 84, size: V, unitSize: 28, color: p.ink, maxWidth: 196, ...o })];
    return [
      text({ bind: 'speed', unit: 'km/h', unitSize: 36, x: 14, y: 182, size: 230, color: p.ink, maxWidth: 312 }),
      label('SINCE BREAK', 16, 278, p.label, { size: 25 }), text({ bind: 'ride_min', x: 316, y: 282, size: 58, align: 'right', color: p.ink }),
      { type: 'bar', bind: 'ride_min', x: 16, y: 296, w: 300, h: 16, color: p.near, min: 0, max: 120 },
      ...cell(0, 0, 'CLOCK', { bind: 'clock' }), ...cell(1, 0, 'TODAY', { bind: 'day_km', unit: 'km' }),
      ...cell(0, 1, 'DAYLIGHT LEFT', { bind: 'daylight', color: p.near }), ...cell(1, 1, 'SUNSET', { bind: 'sunset' }),
      ...cell(0, 2, 'RAIN IN', { bind: 'rain_min', unit: 'min', color: p.rain }), ...cell(1, 2, 'OUTSIDE', { bind: 'outside', unit: '°C' }),
    ];
  }

  const DESIGNS = {
    speed: { make: speed, names: { en: 'Speed', es: 'Velocidad', ca: 'Velocitat', it: 'Velocità' } },
    route: { make: route, names: { en: 'Route', es: 'Ruta', ca: 'Ruta', it: 'Percorso' } },
    tour: { make: tour, names: { en: 'Tour', es: 'Viaje', ca: 'Viatge', it: 'Viaggio' } },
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
    const m = { format: 3, id, name: d.names.en, names: d.names, version: 1, content: CONTENT, night: { layers: night }, day: { layers: day } };
    const r = checkPack(m, new Set(files.keys()));
    const zip = await writeZip([{ name: 'dash.json', data: new TextEncoder().encode(JSON.stringify(m)) }, ...[...r.used].map((n) => ({ name: n, data: files.get(n) }))]);
    return { zip: b64(zip), errors: r.errors, warnings: r.warnings, format: m.format, night: night.length, day: day.length };
  }

  const ROAD = { speed: 87, clock: 754, trip_km: 23.4, day_km: 186, ride_min: 72, outside: 28, rain_min: 45, sunset: 1082, daylight: 328 };
  const none = (...k) => Object.fromEntries(k.map((x) => [x, null]));
  const TURN_KEYS = ['turn', 'turn_near', 'turn_near_m', 'turn_m', 'turn_km', 'turn_exit', 'next_turn_m'];
  const turn = (kind, m, exit = null) => ({ turn: kind, next_turn_m: m, turn_exit: exit, turn_m: m < 1000 ? m : null, turn_km: m >= 1000 ? m / 1000 : null, turn_near: m <= 1000 ? kind : null, turn_near_m: m < 1000 ? m : null });
  const CASES = {
    preview: { ...ROAD, ...turn(1, 350) }, no_route: { ...ROAD, ...none(...TURN_KEYS) },
    far: { ...ROAD, ...turn(2, 12400), speed: 118 }, roundabout: { ...ROAD, ...turn(6, 250, 3), speed: 42 }, slight: { ...ROAD, ...turn(4, 60) },
    uturn: { ...ROAD, ...turn(8, 950), speed: 9 }, arrive: { ...ROAD, ...turn(7, 120) },
    nothing: none(...Object.keys(ROAD), ...TURN_KEYS),
    max: { ...turn(5, 188800), speed: 288, clock: 1439, trip_km: 1234.5, day_km: 1288, ride_min: 599, outside: -18, rain_min: 180, sunset: 1310, daylight: 1000 },
  };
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
        for (const o of box) if (b.x < o.r && o.x < b.r && b.y < o.b && o.y < b.b) found.push(`${name}: "${b.t}" over "${o.t}"`);
        box.push(b);
      });
    }
    return found;
  }
  async function open(zip) { await openBytes(unb64(zip)); return { dialog: $('#dialog').hidden ? null : $('#dialog-body').textContent, id: S.meta.id, pictures: S.images.size, night: S.night.length, day: S.day?.length }; }
  return { ids: Object.keys(DESIGNS), build, open, shot, overlaps, CASES };
})();
true;
