// Builds terminal.rsdash and its previews with the dash editor's own code (pack.js, render.js, editor.js).
// Run: node build.mjs [--tests <folder>]     Needs Node 22+ and Google Chrome (or CHROME=/path/to/chrome).
// It serves tools/dash-editor/ on a free local port, opens the real editor page in a headless Chrome with a throwaway
// profile, runs design.js inside it, and closes both when done. Nothing outside this folder is written.
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SITE = path.resolve(HERE, '../../../tools/dash-editor');
const CHROME = process.env.CHROME || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
const t = process.argv.indexOf('--tests');
const TESTS = t > 0 ? path.resolve(process.argv[t + 1]) : null;
const ID = 'terminal';

const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.ttf': 'font/ttf' };
const server = http.createServer((req, res) => {
  const f = path.join(SITE, path.normalize(decodeURIComponent(new URL(req.url, 'http://x').pathname)));
  if (!f.startsWith(SITE) || !fs.existsSync(f) || !fs.statSync(f).isFile()) { res.writeHead(404); res.end(); return; }
  res.writeHead(200, { 'content-type': MIME[path.extname(f)] || 'application/octet-stream' });
  fs.createReadStream(f).pipe(res);
});
await new Promise((ok) => server.listen(0, '127.0.0.1', ok));

const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'rsdash-chrome-'));
const chrome = spawn(CHROME, ['--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`,
  '--no-first-run', '--no-default-browser-check', '--window-size=1500,1000', 'about:blank'], { stdio: 'ignore' });

let ws;
try {
  const portFile = path.join(profile, 'DevToolsActivePort');
  for (let i = 0; !fs.existsSync(portFile) || !fs.readFileSync(portFile, 'utf8').includes('\n'); i++) {
    if (i > 100) throw new Error('Chrome did not start');
    await new Promise((ok) => setTimeout(ok, 100));
  }
  const port = fs.readFileSync(portFile, 'utf8').split('\n')[0];
  const page = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find((p) => p.type === 'page');
  ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((ok, ko) => { ws.onopen = ok; ws.onerror = ko; });
  let seq = 0; const waiting = new Map(), problems = [];
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (m.id) { waiting.get(m.id)(m); waiting.delete(m.id); }
    else if (m.method === 'Runtime.exceptionThrown') problems.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
  };
  const send = (method, params = {}) => new Promise((ok) => { waiting.set(++seq, ok); ws.send(JSON.stringify({ id: seq, method, params })); });
  const run = async (expression) => {
    const { result } = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
    if (result.exceptionDetails) throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
    return result.result.value;
  };
  await send('Runtime.enable'); await send('Page.enable');
  await send('Page.navigate', { url: `http://127.0.0.1:${server.address().port}/index.html?lang=en` });
  for (let i = 0; !(await run('typeof S !== "undefined" && !!S.meta && document.fonts.status === "loaded"').catch(() => false)); i++) {
    if (i > 100) throw new Error('the editor did not start');
    await new Promise((ok) => setTimeout(ok, 100));
  }
  await run(fs.readFileSync(path.join(HERE, 'design.js'), 'utf8'));

  const out = await run('TerminalDash.build()');
  console.log(`checkPack: ${out.errors.length} errors, ${out.warnings.length} warnings`, out.errors, out.warnings);
  if (out.errors.length) throw new Error('the pack is not valid');
  fs.writeFileSync(path.join(HERE, `${ID}.rsdash`), Buffer.from(out.zip, 'base64'));
  console.log(`${ID}.rsdash ${Buffer.from(out.zip, 'base64').length} bytes, format ${out.format}, ${out.night} night + ${out.day} day layers`);

  // From here on everything is drawn from the finished file, opened by the editor's own "open" code.
  console.log('opened in the editor:', JSON.stringify(await run(`TerminalDash.open(${JSON.stringify(out.zip)})`)));
  const save = (dir, name, b64) => { fs.mkdirSync(dir, { recursive: true }); fs.writeFileSync(path.join(dir, name), Buffer.from(b64, 'base64')); };
  for (const [v, word] of [['day', 'dia'], ['night', 'noche']]) for (const k of [1, 2]) {
    save(HERE, `${ID}-${word}${k === 2 ? '-2x' : ''}.jpg`, await run(`TerminalDash.shot('${v}', 'preview', ${k})`));
  }
  if (TESTS) {
    for (const v of ['night', 'day']) for (const c of await run('Object.keys(TerminalDash.CASES)')) save(TESTS, `${c}-${v}.jpg`, await run(`TerminalDash.shot('${v}', '${c}', 2)`));
    console.log('overlaps:', JSON.stringify(await run('TerminalDash.overlaps()'), null, 1));
    for (const v of ['night', 'day']) {
      await run(`document.querySelector('#variant [data-v=${v}]').click()`);
      await new Promise((ok) => setTimeout(ok, 400));
      save(TESTS, `editor-${v}.png`, (await send('Page.captureScreenshot', { format: 'png' })).result.data);
    }
  }
  if (problems.length) console.log('page errors:', problems);
} finally {
  try { ws?.close(); } catch (e) { /* already closed */ }
  await new Promise((ok) => { chrome.once('exit', ok); chrome.kill(); setTimeout(ok, 3000); });
  server.close(); server.closeAllConnections();
  fs.rmSync(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
}
