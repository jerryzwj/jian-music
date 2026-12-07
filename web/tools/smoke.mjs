/**
 * 冒烟测试：用无头 Edge 走一遍真实交互
 *  1) 搜索「陈奕迅」→ 点开一条 132P 的合集 → 分 P 是否展开 → 点某一 P 能否播放
 *  2) 粘贴 BV 号能否直接播放
 * 运行：node tools/smoke.mjs （需先启动 server.js）
 */
import { spawn } from 'node:child_process';

const EDGE = 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
const PORT = 9334;
const BASE = 'http://127.0.0.1:9123/';

const child = spawn(EDGE, [
  '--headless=new',
  `--remote-debugging-port=${PORT}`,
  `--user-data-dir=${process.env.TEMP}\\edge-smoke-${Date.now()}`,
  '--no-first-run',
  '--disable-gpu',
  '--autoplay-policy=no-user-gesture-required',
  'about:blank',
], { stdio: 'ignore' });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let wsUrl = '';
for (let i = 0; i < 60 && !wsUrl; i++) {
  try {
    const r = await fetch(`http://127.0.0.1:${PORT}/json/version`);
    if (r.ok) wsUrl = (await r.json()).webSocketDebuggerUrl;
  } catch {}
  if (!wsUrl) await sleep(300);
}
if (!wsUrl) throw new Error('devtools 未就绪');

const ws = new WebSocket(wsUrl);
await new Promise((r) => (ws.onopen = r));

let seq = 0;
const pending = new Map();
const problems = [];

ws.onmessage = (ev) => {
  const msg = JSON.parse(ev.data);
  if (msg.id && pending.has(msg.id)) {
    const { resolve, reject } = pending.get(msg.id);
    pending.delete(msg.id);
    msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result);
    return;
  }
  if (msg.method === 'Runtime.exceptionThrown') {
    problems.push(msg.params.exceptionDetails.exception?.description || msg.params.exceptionDetails.text);
  }
};

const send = (method, params = {}, sessionId) =>
  new Promise((resolve, reject) => {
    const id = ++seq;
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params, ...(sessionId ? { sessionId } : {}) }));
  });

const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
const s = (m, p) => send(m, p, sessionId);

await s('Page.enable');
await s('Runtime.enable');
await s('Page.navigate', { url: BASE });
await sleep(3000);

const evaluate = async (expression) => {
  const out = await s('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
  return out.result?.value;
};

const state = () =>
  evaluate(`JSON.stringify({
    title: document.querySelector('#npTitle').textContent,
    paused: document.querySelector('#audio').paused,
    duration: Math.round(document.querySelector('#audio').duration || 0),
    quality: document.querySelector('#qualityBadge').textContent,
    rows: document.querySelectorAll('.song').length,
    badges: [...document.querySelectorAll('.song .pbadge')].slice(0, 3).map(e => e.textContent),
    firstSub: document.querySelector('.song .sub')?.textContent || '',
    parts: document.querySelectorAll('.part').length,
    queue: document.querySelectorAll('.queue-item').length
  })`);

// 1) 搜索 + 多 P 展开 + 播放分 P
await evaluate(`(() => {
  const input = document.querySelector('#kw');
  input.value = '陈奕迅';
  document.querySelector('#searchForm').dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
  return true;
})()`);
await sleep(4000);
console.log('搜索后:', await state());
await sleep(5000); // 等分 P 补查
console.log('补查分P后:', await state());

await evaluate(`document.querySelectorAll('.song')[0].click()`);
await sleep(3000);
console.log('点开合集:', await state());

await evaluate(`document.querySelectorAll('.part')[0].click()`);
await sleep(4000);
console.log('播放 P1:', await state());

// 2) BV 号直链
await evaluate(`(() => {
  const input = document.querySelector('#kw');
  input.value = 'BV1Yu41187Xg';
  document.querySelector('#searchForm').dispatchEvent(new Event('submit', { cancelable: true, bubbles: true }));
  return true;
})()`);
await sleep(4000);
console.log('BV 直播:', await state());

console.log('前端异常:', problems.length ? problems : '无');

ws.close();
child.kill();
process.exit(problems.length ? 1 : 0);