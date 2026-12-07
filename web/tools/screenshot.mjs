import fs from 'node:fs';
import path from 'node:path';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
const PORT = 9333;
const BASE = 'http://127.0.0.1:9123/';
const OUT = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'shots');

const profile = `${process.env.TEMP}\\edge-cdp-${Date.now()}`;
const child = spawn(EDGE, [
  '--headless=new',
  `--remote-debugging-port=${PORT}`,
  `--user-data-dir=${profile}`,
  '--no-first-run',
  '--disable-gpu',
  '--hide-scrollbars',
  '--autoplay-policy=no-user-gesture-required',
  'about:blank',
], { stdio: 'ignore' });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitDevtools() {
  for (let i = 0; i < 60; i++) {
    try {
      const res = await fetch(`http://127.0.0.1:${PORT}/json/version`);
      if (res.ok) return (await res.json()).webSocketDebuggerUrl;
    } catch {}
    await sleep(300);
  }
  throw new Error('devtools 未就绪');
}

let ws;
let id = 0;
const pending = new Map();
const events = [];

function send(method, params = {}, sessionId) {
  const msgId = ++id;
  return new Promise((resolve, reject) => {
    pending.set(msgId, { resolve, reject });
    ws.send(JSON.stringify({ id: msgId, method, params, ...(sessionId ? { sessionId } : {}) }));
  });
}

const wsUrl = await waitDevtools();
ws = new WebSocket(wsUrl);
await new Promise((r) => (ws.onopen = r));

ws.onmessage = (ev) => {
  const msg = JSON.parse(ev.data);
  if (msg.id && pending.has(msg.id)) {
    const { resolve, reject } = pending.get(msg.id);
    pending.delete(msg.id);
    msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result);
    return;
  }
  if (msg.method === 'Runtime.consoleAPICalled') {
    events.push(`[console.${msg.params.type}] ` + msg.params.args.map((a) => a.value ?? a.description ?? '').join(' '));
  }
  if (msg.method === 'Runtime.exceptionThrown') {
    events.push('[exception] ' + (msg.params.exceptionDetails.exception?.description || msg.params.exceptionDetails.text));
  }
  if (msg.method === 'Log.entryAdded') {
    events.push(`[log.${msg.params.entry.level}] ${msg.params.entry.text}`);
  }
};

const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });

const s = (m, p) => send(m, p, sessionId);

await s('Page.enable');
await s('Runtime.enable');
await s('Log.enable');

async function shot(name, width, height, mobile, script) {
  await s('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 2, mobile });
  await s('Page.navigate', { url: BASE });
  await sleep(3500);
  if (script) {
    const out = await s('Runtime.evaluate', { expression: script, awaitPromise: true, returnByValue: true });
    console.log(name, 'script →', JSON.stringify(out.result?.value));
    await sleep(4000);
  }
  const info = await s('Runtime.evaluate', {
    expression: `JSON.stringify({
      audio: (() => { const a = document.querySelector('#audio'); return { src: a.src.slice(0, 60), paused: a.paused, t: Math.round(a.currentTime), dur: Math.round(a.duration || 0), err: a.error?.code || 0 }; })(),
      now: document.querySelector('#npTitle').textContent,
      quality: document.querySelector('#qualityBadge').textContent,
      rows: document.querySelectorAll('.song').length,
      queue: document.querySelector('#queueCount').textContent
    })`,
    returnByValue: true,
  });
  console.log(name, 'state →', info.result.value);

  const { data } = await s('Page.captureScreenshot', { format: 'png' });
  fs.mkdirSync(OUT, { recursive: true });
  fs.writeFileSync(path.join(OUT, `${name}.png`), Buffer.from(data, 'base64'));
  console.log('saved', name);
}

await shot(
  'playing',
  1440,
  900,
  false,
  `(() => {
    const rows = document.querySelectorAll('.song');
    rows[2].click();
    return rows.length;
  })()`,
);

await shot(
  'queue',
  1440,
  900,
  false,
  `(() => {
    const rows = document.querySelectorAll('.song');
    rows[2].click();
    document.querySelector('#btnQueue').click();
    return document.querySelectorAll('.queue-item').length;
  })()`,
);

await shot(
  'search',
  1440,
  900,
  false,
  `(async () => {
    const input = document.querySelector('#kw');
    input.value = '陈奕迅';
    document.querySelector('#searchForm').dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
    await new Promise((r) => setTimeout(r, 6500));
    return document.querySelectorAll('.pbadge').length;
  })()`,
);

await shot('mobile', 390, 844, true, null);

console.log('--- 浏览器事件 ---');
console.log(events.slice(0, 20).join('\n') || '(无)');

ws.close();
child.kill();
process.exit(0);
