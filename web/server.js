/**
 * 简·音乐 — 本地服务
 *
 * 职责：
 *  1) 代理哔哩哔哩 Web 接口（含 WBI 签名、Cookie 保活），前端不直接触碰风控
 *  2) 解析视频的 DASH 音频流，转换成浏览器可播的音频地址
 *  3) 以 /stream 代理转发音频字节（补 Referer / User-Agent），支持 Range 拖动
 *
 * 零第三方依赖，Node 18+ 可直接 `node server.js` 启动。
 */
import http from 'node:http';
import fs from 'node:fs';
import fsp from 'node:fs/promises';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { Readable } from 'node:stream';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PUBLIC_DIR = path.join(__dirname, 'public');

const CONFIG = readConfig();
const PORT = Number(process.env.PORT || CONFIG.port || 9123);
const HOST = process.env.HOST || CONFIG.host || '127.0.0.1';

const UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const REFERER = 'https://www.bilibili.com/';

/* ------------------------------ 配置 ------------------------------ */

function readConfig() {
  try {
    const raw = fs.readFileSync(path.join(__dirname, 'config.json'), 'utf8');
    return JSON.parse(raw);
  } catch {
    return {};
  }
}

/* --------------------------- Cookie / WBI --------------------------- */

const cookieJar = new Map();

if (CONFIG.cookie) {
  for (const part of String(CONFIG.cookie).split(';')) {
    const idx = part.indexOf('=');
    if (idx > 0) cookieJar.set(part.slice(0, idx).trim(), part.slice(idx + 1).trim());
  }
}

function cookieHeader() {
  return [...cookieJar].map(([k, v]) => `${k}=${v}`).join('; ');
}

function absorbCookies(res) {
  const list = typeof res.headers.getSetCookie === 'function' ? res.headers.getSetCookie() : [];
  for (const item of list) {
    const [pair] = item.split(';');
    const idx = pair.indexOf('=');
    if (idx > 0) cookieJar.set(pair.slice(0, idx).trim(), pair.slice(idx + 1).trim());
  }
}

let buvidReady = null;
async function ensureBuvid() {
  if (cookieJar.has('buvid3')) return;
  if (!buvidReady) {
    buvidReady = (async () => {
      try {
        const res = await fetch('https://api.bilibili.com/x/frontend/finger/spi', {
          headers: { 'User-Agent': UA, Referer: REFERER },
        });
        const json = await res.json();
        if (json?.data?.b_3) cookieJar.set('buvid3', json.data.b_3);
        if (json?.data?.b_4) cookieJar.set('buvid4', json.data.b_4);
      } catch {
        /* 拿不到也能跑，只是更容易触发风控 */
      }
    })();
  }
  await buvidReady;
}

const MIXIN_TABLE = [
  46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41,
  13, 37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4, 22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34,
  44, 52,
];

let wbiCache = { imgKey: '', subKey: '', at: 0 };

async function getWbiKeys() {
  if (wbiCache.imgKey && Date.now() - wbiCache.at < 3600_000) return wbiCache;
  const json = await biliJson('https://api.bilibili.com/x/web-interface/nav');
  const img = json?.data?.wbi_img?.img_url || '';
  const sub = json?.data?.wbi_img?.sub_url || '';
  wbiCache = {
    imgKey: img.split('/').pop()?.split('.')[0] || '',
    subKey: sub.split('/').pop()?.split('.')[0] || '',
    at: Date.now(),
  };
  return wbiCache;
}

function wbiSign(params, imgKey, subKey) {
  const mixin = MIXIN_TABLE.map((i) => (imgKey + subKey)[i] || '').join('').slice(0, 32);
  const wts = Math.round(Date.now() / 1000);
  const all = { ...params, wts };
  const query = Object.keys(all)
    .sort()
    .map((k) => {
      const v = String(all[k]).replace(/[!'()*]/g, '');
      return `${encodeURIComponent(k)}=${encodeURIComponent(v)}`;
    })
    .join('&');
  const rid = crypto.createHash('md5').update(query + mixin).digest('hex');
  return `${query}&w_rid=${rid}`;
}

/* ----------------------------- 接口请求 ----------------------------- */

async function biliFetch(url, extraHeaders = {}) {
  await ensureBuvid();
  const res = await fetch(url, {
    headers: {
      'User-Agent': UA,
      Referer: REFERER,
      Origin: 'https://www.bilibili.com',
      'Accept-Language': 'zh-CN,zh;q=0.9',
      ...(cookieHeader() ? { Cookie: cookieHeader() } : {}),
      ...extraHeaders,
    },
  });
  absorbCookies(res);
  return res;
}

async function biliJson(url, extraHeaders) {
  const res = await biliFetch(url, extraHeaders);
  const text = await res.text();
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(`哔哩哔哩返回了非 JSON 内容（HTTP ${res.status}）`);
  }
}

async function biliWbiJson(pathname, params) {
  const { imgKey, subKey } = await getWbiKeys();
  const query = wbiSign(params, imgKey, subKey);
  return biliJson(`https://api.bilibili.com${pathname}?${query}`);
}

/* ------------------------------ 缓存 ------------------------------ */

const cache = new Map();

function cacheGet(key) {
  const hit = cache.get(key);
  if (!hit) return null;
  if (Date.now() > hit.expire) {
    cache.delete(key);
    return null;
  }
  return hit.value;
}

function cacheSet(key, value, ttl) {
  if (cache.size > 500) {
    const oldest = [...cache.entries()].sort((a, b) => a[1].expire - b[1].expire).slice(0, 100);
    for (const [k] of oldest) cache.delete(k);
  }
  cache.set(key, { value, expire: Date.now() + ttl });
}

/* ----------------------------- 数据整形 ----------------------------- */

const BV_RE = /^BV[0-9A-Za-z]{10}$/;

function normalizeCover(pic) {
  if (!pic) return '';
  const url = pic.startsWith('//') ? `https:${pic}` : pic;
  return `/img?u=${encodeURIComponent(url)}`;
}

function parseDurationText(dur) {
  if (!dur) return 0;
  if (typeof dur === 'number') return dur;
  const parts = String(dur).split(':').map((n) => Number(n) || 0);
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  if (parts.length === 2) return parts[0] * 60 + parts[1];
  return parts[0] || 0;
}

function stripTags(text = '') {
  return String(text)
    .replace(/<[^>]+>/g, '')
    .replace(/&quot;/g, '"')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>');
}

function shapeSearchItem(v) {
  return {
    bvid: v.bvid,
    title: stripTags(v.title),
    author: v.author,
    cover: normalizeCover(v.pic),
    duration: parseDurationText(v.duration),
    play: v.play ?? v.video_review ?? 0,
    pubdate: v.pubdate || 0,
    parts: 0, // 搜索接口不给分 P 数，前端按需补查
  };
}

function shapeArchiveItem(v) {
  return {
    bvid: v.bvid,
    title: stripTags(v.title),
    author: v.owner?.name || v.author || '',
    cover: normalizeCover(v.pic),
    duration: v.duration || 0,
    play: v.stat?.view || 0,
    pubdate: v.pubdate || 0,
    parts: v.videos || 1,
  };
}

/* ----------------------------- 音频解析 ----------------------------- */

const QUALITY_LABEL = {
  30216: '64K',
  30232: '132K',
  30280: '192K',
  30250: '杜比全景声',
  30251: 'Hi-Res 无损',
  30380: '192K',
};

function collectAudio(dash) {
  if (!dash) return [];
  const out = [];
  for (const a of dash.audio || []) out.push({ ...a, kind: 'normal' });
  for (const a of dash.dolby?.audio || []) if (a?.baseUrl) out.push({ ...a, kind: 'dolby' });
  const flac = dash.flac?.audio;
  if (flac?.baseUrl) out.push({ ...flac, kind: 'flac' });
  return out
    .filter((a) => a.baseUrl)
    .map((a) => ({
      id: a.id,
      label: QUALITY_LABEL[a.id] || `${Math.round((a.bandwidth || 0) / 1000)}K`,
      bandwidth: a.bandwidth || 0,
      mime: a.mimeType || 'audio/mp4',
      codecs: a.codecs || '',
      baseUrl: a.baseUrl,
      backupUrl: a.backupUrl || [],
      kind: a.kind,
    }))
    .sort((a, b) => a.bandwidth - b.bandwidth);
}

async function resolveAudio(bvid, cid) {
  const key = `audio:${bvid}:${cid}`;
  const cached = cacheGet(key);
  if (cached) return cached;

  const json = await biliWbiJson('/x/player/wbi/playurl', {
    bvid,
    cid,
    fnval: 4048,
    fnver: 0,
    fourk: 1,
  });

  if (json.code !== 0) throw new Error(json.message || `解析失败（${json.code}）`);

  const streams = collectAudio(json.data?.dash);
  if (!streams.length) throw new Error('该视频没有可用的纯音频流');

  const value = { streams, acceptQuality: json.data?.accept_quality || [], at: Date.now() };
  cacheSet(key, value, 5 * 60_000);
  return value;
}

// 部分视频的多个音质会返回相同 bandwidth，带宽相同时按音质档位兜底
const QUALITY_RANK = { 30251: 5, 30250: 4, 30280: 3, 30380: 3, 30232: 2, 30216: 1 };

function pickStream(streams, want) {
  if (want) {
    const exact = streams.find((s) => String(s.id) === String(want));
    if (exact) return exact;
  }
  return [...streams].sort(
    (a, b) =>
      b.bandwidth - a.bandwidth ||
      (QUALITY_RANK[b.id] || 0) - (QUALITY_RANK[a.id] || 0),
  )[0];
}

/* --------------------------- 静态资源服务 --------------------------- */

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.ico': 'image/x-icon',
  '.woff2': 'font/woff2',
};

async function serveStatic(res, pathname) {
  const rel = pathname === '/' ? 'index.html' : decodeURIComponent(pathname).replace(/^\/+/, '');
  const file = path.join(PUBLIC_DIR, rel);
  if (!file.startsWith(PUBLIC_DIR)) {
    res.writeHead(403).end('Forbidden');
    return;
  }
  try {
    const data = await fsp.readFile(file);
    res.writeHead(200, {
      'Content-Type': MIME[path.extname(file).toLowerCase()] || 'application/octet-stream',
      'Cache-Control': 'no-cache',
    });
    res.end(data);
  } catch {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Not Found');
  }
}

/* ------------------------------ 路由 ------------------------------ */

function sendJson(res, data, status = 200) {
  const body = JSON.stringify(data);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
  });
  res.end(body);
}

async function handleSearch(url, res) {
  const kw = (url.searchParams.get('kw') || '').trim();
  const page = Math.max(1, Number(url.searchParams.get('page') || 1));
  if (!kw) return sendJson(res, { items: [] });

  const key = `search:${kw}:${page}`;
  const cached = cacheGet(key);
  if (cached) return sendJson(res, cached);

  const json = await biliWbiJson('/x/web-interface/wbi/search/type', {
    search_type: 'video',
    keyword: kw,
    page,
    page_size: 30,
  });

  if (json.code !== 0) throw new Error(json.message || '搜索失败');
  const raw = json.data?.result || [];
  const items = raw.filter((v) => v.bvid).map(shapeSearchItem);
  const payload = { items, numPages: json.data?.numPages || 1, page };
  cacheSet(key, payload, 60_000);
  sendJson(res, payload);
}

async function handleRanking(url, res) {
  const rid = url.searchParams.get('rid') || '3';
  const key = `rank:${rid}`;
  const cached = cacheGet(key);
  if (cached) return sendJson(res, cached);

  const json = await biliJson(`https://api.bilibili.com/x/web-interface/ranking/v2?rid=${rid}&type=all`);
  if (json.code !== 0) throw new Error(json.message || '排行榜获取失败');
  // 音乐区榜单混有几十秒的短片，过滤掉不成曲的条目
  const items = (json.data?.list || []).map(shapeArchiveItem).filter((v) => v.duration >= 60);
  const payload = { items };
  cacheSet(key, payload, 5 * 60_000);
  sendJson(res, payload);
}

async function handleRelated(url, res) {
  const bvid = url.searchParams.get('bvid') || '';
  if (!BV_RE.test(bvid)) throw new Error('视频号不合法');
  const json = await biliJson(`https://api.bilibili.com/x/web-interface/archive/related?bvid=${bvid}`);
  if (json.code !== 0) throw new Error(json.message || '获取相关推荐失败');
  sendJson(res, { items: (json.data || []).map(shapeArchiveItem) });
}

async function getDetail(bvid) {
  const key = `detail:${bvid}`;
  const cached = cacheGet(key);
  if (cached) return cached;

  const json = await biliJson(`https://api.bilibili.com/x/web-interface/view?bvid=${bvid}`);
  if (json.code !== 0) throw new Error(json.message || '视频不存在或已失效');
  const d = json.data;

  const payload = {
    bvid,
    title: d.title,
    author: d.owner?.name || '',
    authorFace: normalizeCover(d.owner?.face),
    cover: normalizeCover(d.pic),
    desc: (d.desc || '').slice(0, 400),
    duration: d.duration || 0,
    pubdate: d.pubdate || 0,
    play: d.stat?.view || 0,
    pages: (d.pages || []).map((p) => ({
      cid: p.cid,
      page: p.page,
      part: p.part,
      duration: p.duration || 0,
    })),
  };
  cacheSet(key, payload, 10 * 60_000);
  return payload;
}

async function handleDetail(url, res) {
  const bvid = url.searchParams.get('bvid') || '';
  if (!BV_RE.test(bvid)) throw new Error('视频号不合法');
  sendJson(res, await getDetail(bvid));
}

/** 分 P 列表（比分 P 详情轻很多，列表补查分 P 数就用它） */
async function getPages(bvid) {
  const key = `pages:${bvid}`;
  const cached = cacheGet(key);
  if (cached) return cached;

  const json = await biliJson(`https://api.bilibili.com/x/player/pagelist?bvid=${bvid}&jsonp=jsonp`);
  if (json.code !== 0) throw new Error(json.message || '分 P 获取失败');
  const pages = (json.data || []).map((p) => ({
    cid: p.cid,
    page: p.page,
    part: p.part,
    duration: p.duration || 0,
  }));
  cacheSet(key, pages, 10 * 60_000);
  return pages;
}

async function handlePages(url, res) {
  const bvid = url.searchParams.get('bvid') || '';
  if (!BV_RE.test(bvid)) throw new Error('视频号不合法');
  const pages = await getPages(bvid);
  sendJson(res, { count: pages.length, pages });
}

/** 未指定分 P 时取第一 P 的 cid */
async function resolveCid(bvid, cid) {
  if (cid) return cid;
  const pages = await getPages(bvid);
  const first = pages[0]?.cid;
  if (!first) throw new Error('未找到可播放的分 P');
  return first;
}

async function handleAudio(url, res) {
  const bvid = url.searchParams.get('bvid') || '';
  const want = url.searchParams.get('q') || '';
  if (!BV_RE.test(bvid)) throw new Error('参数不合法');

  const cid = await resolveCid(bvid, Number(url.searchParams.get('cid') || 0));
  const { streams } = await resolveAudio(bvid, cid);
  const best = pickStream(streams, want);

  sendJson(res, {
    stream: `/stream?bvid=${bvid}&cid=${cid}&q=${best.id}`,
    quality: best.label,
    qualities: streams.map((s) => ({ id: s.id, label: s.label })),
    mime: best.mime,
    codecs: best.codecs,
  });
}

async function handleStream(req, res) {
  const url = new URL(req.url, 'http://localhost');
  const bvid = url.searchParams.get('bvid') || '';
  const want = url.searchParams.get('q') || '';
  if (!BV_RE.test(bvid)) {
    res.writeHead(400).end();
    return;
  }

  const cid = await resolveCid(bvid, Number(url.searchParams.get('cid') || 0));
  const { streams } = await resolveAudio(bvid, cid);
  const stream = pickStream(streams, want);
  const candidates = [stream.baseUrl, ...(stream.backupUrl || [])].filter(Boolean);

  const headers = { 'User-Agent': UA, Referer: REFERER, Origin: 'https://www.bilibili.com' };
  if (req.headers.range) headers.Range = req.headers.range;

  let lastError = null;
  for (const target of candidates) {
    try {
      const upstream = await fetch(target, { headers, redirect: 'follow' });
      if (!upstream.ok || !upstream.body) {
        lastError = new Error(`上游返回 ${upstream.status}`);
        continue;
      }
      const upstreamType = upstream.headers.get('content-type') || '';
      const generic = !upstreamType || /octet-stream|^text\//i.test(upstreamType);
      const outHeaders = {
        'Content-Type': generic ? stream.mime || 'audio/mp4' : upstreamType,
        'Accept-Ranges': 'bytes',
        'Cache-Control': 'private, max-age=3600',
      };
      for (const h of ['content-length', 'content-range']) {
        const v = upstream.headers.get(h);
        if (v) outHeaders[h] = v;
      }
      res.writeHead(upstream.status, outHeaders);
      Readable.fromWeb(upstream.body).pipe(res);
      return;
    } catch (err) {
      lastError = err;
    }
  }

  res.writeHead(502, { 'Content-Type': 'text/plain; charset=utf-8' });
  res.end(`音频流获取失败：${lastError?.message || '未知错误'}`);
}

async function handleImage(url, res) {
  const raw = url.searchParams.get('u') || '';
  let target;
  try {
    target = new URL(raw);
  } catch {
    res.writeHead(400).end();
    return;
  }
  const allowed = /(^|\.)(hdslb\.com|biliimg\.com|bilivideo\.com)$/i.test(target.hostname);
  if (!allowed) {
    res.writeHead(403).end();
    return;
  }

  const key = `img:${target.href}`;
  const cached = cacheGet(key);
  if (cached) {
    res.writeHead(200, { 'Content-Type': cached.type, 'Cache-Control': 'public, max-age=86400' });
    res.end(cached.buffer);
    return;
  }

  const upstream = await fetch(target.href, { headers: { 'User-Agent': UA, Referer: REFERER } });
  if (!upstream.ok) {
    res.writeHead(502).end();
    return;
  }
  const buffer = Buffer.from(await upstream.arrayBuffer());
  const type = upstream.headers.get('content-type') || 'image/jpeg';
  cacheSet(key, { buffer, type }, 6 * 3600_000);
  res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'public, max-age=86400' });
  res.end(buffer);
}

/* ------------------------------ 启动 ------------------------------ */

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, 'http://localhost');
  const { pathname } = url;

  try {
    if (pathname === '/api/search') return await handleSearch(url, res);
    if (pathname === '/api/ranking') return await handleRanking(url, res);
    if (pathname === '/api/related') return await handleRelated(url, res);
    if (pathname === '/api/detail') return await handleDetail(url, res);
    if (pathname === '/api/pages') return await handlePages(url, res);
    if (pathname === '/api/audio') return await handleAudio(url, res);
    if (pathname === '/api/health') {
      return sendJson(res, { ok: true, loggedIn: cookieJar.has('SESSDATA') });
    }
    if (pathname === '/stream') return await handleStream(req, res);
    if (pathname === '/img') return await handleImage(url, res);
    return await serveStatic(res, pathname);
  } catch (err) {
    if (pathname.startsWith('/api/')) return sendJson(res, { error: err.message || String(err) }, 500);
    res.writeHead(500).end('Server Error');
  }
});

server.listen(PORT, HOST, () => {
  console.log(`简·音乐 已启动  →  http://${HOST}:${PORT}`);
  console.log(`音源：哔哩哔哩  |  登录状态：${cookieJar.has('SESSDATA') ? '已配置 Cookie' : '未登录（最高 192K）'}`);
});