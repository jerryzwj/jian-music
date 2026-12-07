const $ = (sel) => document.querySelector(sel);

const audio = $('#audio');
const listEl = $('#list');
const emptyEl = $('#empty');
const loadingEl = $('#loading');
const sectionTitle = $('#sectionTitle');
const sectionHint = $('#sectionHint');

const LS = {
  queue: 'jm.queue',
  index: 'jm.index',
  mode: 'jm.mode',
  fav: 'jm.fav',
  volume: 'jm.volume',
};

const state = {
  view: 'rank',
  items: [],
  queue: readJSON(LS.queue, []),
  index: readJSON(LS.index, -1),
  mode: localStorage.getItem(LS.mode) || 'list',
  favorites: readJSON(LS.fav, []),
  loadingTrack: false,
  current: null,
};

/* ------------------------------ 工具 ------------------------------ */

function readJSON(key, fallback) {
  try {
    const raw = localStorage.getItem(key);
    return raw ? JSON.parse(raw) : fallback;
  } catch {
    return fallback;
  }
}

function writeJSON(key, value) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    /* 隐私模式下可能失败，忽略 */
  }
}

function fmtTime(sec) {
  if (!Number.isFinite(sec) || sec < 0) return '0:00';
  const s = Math.floor(sec % 60);
  const m = Math.floor(sec / 60) % 60;
  const h = Math.floor(sec / 3600);
  const pad = (n) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
}

let toastTimer = null;
function toast(text) {
  const el = $('#toast');
  el.textContent = text;
  el.classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove('show'), 2600);
}

async function api(path, params = {}) {
  const url = new URL(path, location.origin);
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && v !== '') url.searchParams.set(k, v);
  }
  const res = await fetch(url);
  const json = await res.json().catch(() => ({ error: '服务无响应' }));
  if (json.error) throw new Error(json.error);
  return json;
}

function trackKey(t) {
  return t ? `${t.bvid}:${t.cid || 0}` : '';
}

function sameTrack(a, b) {
  if (!a || !b || a.bvid !== b.bvid) return false;
  if (!a.cid || !b.cid) return a.bvid === b.bvid;
  return a.cid === b.cid;
}

function isFav(t) {
  return !!t && state.favorites.some((f) => sameTrack(f, t));
}

/* ------------------------------ 列表渲染 ------------------------------ */

function setEmpty(text) {
  $('#emptyText').textContent = text;
  emptyEl.hidden = !text;
}

function renderList() {
  listEl.textContent = '';
  setEmpty(state.items.length ? '' : state.view === 'fav' ? '还没有收藏的歌曲，点歌单里的爱心试试' : '没有找到相关内容');

  state.items.forEach((item, i) => {
    const li = document.createElement('li');
    li.className = 'song';
    li.dataset.key = item.bvid;
    if (state.current && state.current.bvid === item.bvid) li.classList.add('playing');

    const idx = document.createElement('span');
    idx.className = 'idx';
    idx.textContent = String(i + 1).padStart(2, '0');

    const thumb = document.createElement('img');
    thumb.className = 'thumb';
    thumb.loading = 'lazy';
    thumb.referrerPolicy = 'no-referrer';
    thumb.src = item.cover || '';
    thumb.alt = '';

    const meta = document.createElement('div');
    meta.className = 'meta';
    const title = document.createElement('div');
    title.className = 'title';
    const titleText = document.createElement('span');
    titleText.className = 't-text';
    titleText.textContent = item.title;
    title.append(titleText);
    if (item.parts > 1) title.append(makePartBadge(item.parts));
    const sub = document.createElement('div');
    sub.className = 'sub';
    sub.textContent = subtitleOf(item);
    meta.append(title, sub);

    const dur = document.createElement('span');
    dur.className = 'dur';
    dur.textContent = fmtTime(item.duration);

    const acts = document.createElement('div');
    acts.className = 'acts';

    const favBtn = document.createElement('button');
    favBtn.className = 'icon-btn' + (isFav(item) ? ' on' : '');
    favBtn.title = '收藏';
    favBtn.innerHTML = `<svg class="ic"><use href="#${isFav(item) ? 'i-heart-fill' : 'i-heart'}"/></svg>`;
    favBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      toggleFavorite(item);
      renderList();
    });

    const addBtn = document.createElement('button');
    addBtn.className = 'icon-btn';
    addBtn.title = '加入队列';
    addBtn.innerHTML = '<svg class="ic"><use href="#i-plus"/></svg>';
    addBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      addToQueue([toTrack(item)], false);
      toast('已加入播放队列');
    });

    acts.append(favBtn, addBtn);
    li.append(idx, thumb, meta, dur, acts);

    li.addEventListener('click', () => pickItem(item, li));

    listEl.append(li);
  });

  if (state.view === 'fav') {
    sectionTitle.textContent = '我的收藏';
    sectionHint.textContent = `共 ${state.items.length} 首 · 收藏保存在本机`;
  }

  enrichParts();
}

/* ---------------------------- 分 P 标记 ---------------------------- */

function makePartBadge(count) {
  const badge = document.createElement('span');
  badge.className = 'pbadge';
  badge.textContent = `${count}P`;
  badge.title = `共 ${count} 个分 P，点击这一行可展开`;
  return badge;
}

function subtitleOf(item) {
  return [item.author, item.parts > 1 ? `${item.parts} 个分 P` : '', item.play ? `${formatCount(item.play)} 播放` : '']
    .filter(Boolean)
    .join(' · ');
}

let partsGen = 0;

/** 搜索接口不带分 P 数，这里低并发补查（列表切换即作废） */
async function enrichParts() {
  const gen = ++partsGen;
  const todo = state.items.filter((it) => !it.parts);
  if (!todo.length) return;
  const queue = todo.slice();

  const worker = async () => {
    let fails = 0;
    while (queue.length && gen === partsGen) {
      const item = queue.shift();
      try {
        const res = await api('/api/pages', { bvid: item.bvid });
        item.parts = res.count || 1;
        fails = 0;
      } catch {
        item.parts = -1; // 查不到就标记，避免反复请求
        if (++fails >= 3) return; // 连续失败多半是触发了风控，先停手
      }
      if (gen === partsGen) applyParts(item);
      await new Promise((r) => setTimeout(r, 200));
    }
  };

  await Promise.all([worker(), worker()]);
}

function applyParts(item) {
  const li = listEl.querySelector(`.song[data-key="${item.bvid}"]`);
  if (!li || item.parts <= 1) return;
  const title = li.querySelector('.title');
  if (title && !title.querySelector('.pbadge')) title.append(makePartBadge(item.parts));
  const sub = li.querySelector('.sub');
  if (sub) sub.textContent = subtitleOf(item);
}

function formatCount(n) {
  if (n >= 100000000) return `${(n / 100000000).toFixed(1)}亿`;
  if (n >= 10000) return `${(n / 10000).toFixed(1)}万`;
  return String(n);
}

/* ------------------------------ 点歌逻辑 ------------------------------ */

async function pickItem(item, rowEl) {
  const opened = rowEl.querySelector('.parts');
  if (opened) {
    opened.remove();
    return;
  }

  try {
    const { pages } = await api('/api/pages', { bvid: item.bvid });
    item.parts = pages.length || 1;
    applyParts(item);
    if (pages.length > 1) {
      const wrap = document.createElement('div');
      wrap.className = 'parts';
      pages.forEach((p) => {
        const btn = document.createElement('button');
        btn.className = 'part';
        btn.textContent = `P${p.page} ${p.part}`;
        btn.title = `${p.part} · ${fmtTime(p.duration)}`;
        btn.addEventListener('click', (e) => {
          e.stopPropagation();
          const track = {
            bvid: item.bvid,
            cid: p.cid,
            title: p.part || item.title,
            author: item.author,
            cover: item.cover,
            duration: p.duration,
          };
          // 选分 P 时，整个合集按 P 顺序入队，下一首自然是下一 P
          const partTracks = pages.map((pg) => ({
            bvid: item.bvid,
            cid: pg.cid,
            title: pg.part || item.title,
            author: item.author,
            cover: item.cover,
            duration: pg.duration,
          }));
          startPlay(track, partTracks, true);
        });
        wrap.append(btn);
      });
      rowEl.append(wrap);
      return;
    }

    const track = toTrack(item, { pages });
    startPlay(track, state.items.map((it) => toTrack(it)), true);
  } catch (err) {
    toast(err.message);
  }
}

function toTrack(item, detail) {
  const page = detail?.pages?.[0];
  return {
    bvid: item.bvid,
    cid: item.cid || page?.cid || 0,
    title: item.title,
    author: item.author,
    cover: item.cover,
    duration: item.duration || page?.duration || 0,
  };
}

/** 播放某首歌；rebuild=true 时用当前列表重建队列（列表整体循环） */
function startPlay(track, listTracks, rebuild = false) {
  if (rebuild && Array.isArray(listTracks) && listTracks.length) {
    const pos = listTracks.findIndex((t) => t.bvid === track.bvid && t.cid === track.cid);
    state.queue = listTracks.slice();
    state.index = pos >= 0 ? pos : 0;
    state.queue[state.index] = track;
  } else {
    const pos = state.queue.findIndex((t) => t.bvid === track.bvid && t.cid === track.cid);
    if (pos >= 0) state.index = pos;
    else {
      state.queue.push(track);
      state.index = state.queue.length - 1;
    }
  }
  persistQueue();
  loadCurrent(true);
}

function addToQueue(tracks, playNow = false) {
  if (!tracks.length) return;
  if (playNow) {
    state.queue.push(...tracks);
    state.index = state.queue.length - tracks.length;
    persistQueue();
    loadCurrent(true);
    return;
  }
  state.queue.push(...tracks);
  persistQueue();
  renderQueue();
}

function persistQueue() {
  writeJSON(LS.queue, state.queue);
  writeJSON(LS.index, state.index);
  $('#queueCount').textContent = state.queue.length;
  $('#drawerCount').textContent = state.queue.length;
  renderQueue();
}

async function loadCurrent(autoplay = false) {
  const track = state.queue[state.index];
  if (!track) return;
  if (state.loadingTrack) return;
  state.loadingTrack = true;

  state.current = track;
  $('#npTitle').textContent = track.title;
  $('#npAuthor').textContent = track.author || '哔哩哔哩';
  if (track.cover) $('#npCover').src = track.cover;
  $('#btnFav').classList.toggle('on', isFav(track));
  $('#btnFav').innerHTML = `<svg class="ic"><use href="#${isFav(track) ? 'i-heart-fill' : 'i-heart'}"/></svg>`;
  renderList();
  renderQueue();
  updateMediaSession(track);

  try {
    const info = await api('/api/audio', { bvid: track.bvid, cid: track.cid || 0 });
    if (!track.cid) {
      const detail = await api('/api/detail', { bvid: track.bvid });
      track.cid = detail.pages?.[0]?.cid || 0;
      persistQueue();
    }
    audio.src = info.stream;
    $('#qualityBadge').textContent = info.quality || '';
    $('#qualityBadge').hidden = !info.quality;
    if (autoplay) {
      await audio.play();
    }
  } catch (err) {
    toast(`播放失败：${err.message}`);
    setTimeout(() => next(), 600);
  } finally {
    state.loadingTrack = false;
  }
}

function updateMediaSession(track) {
  if (!('mediaSession' in navigator)) return;
  try {
    navigator.mediaSession.metadata = new MediaMetadata({
      title: track.title,
      artist: track.author || '哔哩哔哩',
      album: '简·音乐',
      artwork: track.cover ? [{ src: track.cover, sizes: '512x512', type: 'image/jpeg' }] : [],
    });
  } catch {
    /* 忽略 */
  }
}

/* ------------------------------ 播放控制 ------------------------------ */

function togglePlay() {
  if (!audio.src) {
    if (state.queue.length) loadCurrent(true);
    return;
  }
  if (audio.paused) audio.play().catch((e) => toast(e.message));
  else audio.pause();
}

function next(auto = false) {
  const { queue, index, mode } = state;
  if (!queue.length) return;

  if (mode === 'one' && auto) {
    audio.currentTime = 0;
    audio.play().catch(() => {});
    return;
  }
  if (mode === 'shuffle') {
    let i = index;
    while (queue.length > 1 && i === index) i = Math.floor(Math.random() * queue.length);
    state.index = i;
  } else {
    state.index = (index + 1) % queue.length;
  }
  persistQueue();
  loadCurrent(true);
}

function prev() {
  const { queue, index, mode } = state;
  if (!queue.length) return;
  if (audio.currentTime > 3) {
    audio.currentTime = 0;
    return;
  }
  if (mode === 'shuffle') {
    state.index = Math.floor(Math.random() * queue.length);
  } else {
    state.index = (index - 1 + queue.length) % queue.length;
  }
  persistQueue();
  loadCurrent(true);
}

const MODES = [
  { key: 'list', icon: 'i-repeat', label: '列表循环' },
  { key: 'one', icon: 'i-repeat-one', label: '单曲循环' },
  { key: 'shuffle', icon: 'i-shuffle', label: '随机播放' },
];

function applyMode() {
  const mode = MODES.find((m) => m.key === state.mode) || MODES[0];
  localStorage.setItem(LS.mode, mode.key);
  $('#btnMode').innerHTML = `<svg class="ic"><use href="#${mode.icon}"/></svg>`;
  $('#btnMode').classList.toggle('on', mode.key !== 'list');
  $('#btnMode').title = mode.label;
}

function cycleMode() {
  const i = MODES.findIndex((m) => m.key === state.mode);
  state.mode = MODES[(i + 1) % MODES.length].key;
  applyMode();
  toast(MODES.find((m) => m.key === state.mode).label);
}

/* ------------------------------ 收藏 ------------------------------ */

function toggleFavorite(item) {
  const idx = state.favorites.findIndex((f) => sameTrack(f, item));
  if (idx >= 0) {
    state.favorites.splice(idx, 1);
    toast('已取消收藏');
  } else {
    state.favorites.unshift({
      bvid: item.bvid,
      cid: item.cid || 0,
      title: item.title,
      author: item.author,
      cover: item.cover,
      duration: item.duration,
      play: item.play || 0,
    });
    toast('已收藏');
  }
  writeJSON(LS.fav, state.favorites);
  if (state.view === 'fav') loadFavorites();
  if (state.current) {
    $('#btnFav').classList.toggle('on', isFav(state.current));
    $('#btnFav').innerHTML = `<svg class="ic"><use href="#${isFav(state.current) ? 'i-heart-fill' : 'i-heart'}"/></svg>`;
  }
}

/* ------------------------------ 视图切换 ------------------------------ */

function setView(view) {
  state.view = view;
  document.querySelectorAll('.tab').forEach((t) => t.classList.toggle('active', t.dataset.view === view));
  if (view === 'rank') loadRanking();
  if (view === 'fav') loadFavorites();
}

async function loadRanking() {
  showLoading(true);
  try {
    const data = await api('/api/ranking');
    state.items = data.items;
    sectionTitle.textContent = '音乐排行榜';
    sectionHint.textContent = '哔哩哔哩音乐区 · 点击任意一条即可收听';
    renderList();
  } catch (err) {
    toast(err.message);
    setEmpty('排行榜加载失败，稍后再试');
  } finally {
    showLoading(false);
  }
}

function loadFavorites() {
  state.items = state.favorites.slice();
  renderList();
}

async function doSearch(kw) {
  if (!kw) return;

  // 直接粘贴 BV 号 / 视频链接时，跳过搜索直接解析
  const bvMatch = kw.match(/BV[0-9A-Za-z]{10}/);
  if (bvMatch) {
    try {
      const detail = await api('/api/detail', { bvid: bvMatch[0] });
      const track = {
        bvid: detail.bvid,
        cid: detail.pages?.[0]?.cid || 0,
        title: detail.title,
        author: detail.author,
        cover: detail.cover,
        duration: detail.duration,
      };
      startPlay(track, [track], true);
      toast('已开始播放');
      return;
    } catch (err) {
      toast(err.message);
      return;
    }
  }

  showLoading(true);
  state.items = [];
  listEl.textContent = '';
  sectionTitle.textContent = `搜索「${kw}」`;
  sectionHint.textContent = '结果来自哔哩哔哩视频，按播放量排序';
  try {
    const data = await api('/api/search', { kw });
    state.items = data.items;
    renderList();
    if (!data.items.length) setEmpty('没有搜到相关视频');
  } catch (err) {
    toast(err.message);
    setEmpty('搜索失败，稍后再试');
  } finally {
    showLoading(false);
  }
}

function showLoading(on) {
  loadingEl.hidden = !on;
  if (on) emptyEl.hidden = true;
}

/* ------------------------------ 队列面板 ------------------------------ */

function renderQueue() {
  const el = $('#queueList');
  el.textContent = '';
  state.queue.forEach((track, i) => {
    const li = document.createElement('li');
    li.className = 'queue-item' + (i === state.index ? ' playing' : '');

    const img = document.createElement('img');
    img.loading = 'lazy';
    img.referrerPolicy = 'no-referrer';
    img.src = track.cover || '';
    img.alt = '';

    const meta = document.createElement('div');
    meta.className = 'q-meta';
    const title = document.createElement('div');
    title.className = 'q-title';
    title.textContent = track.title;
    const author = document.createElement('div');
    author.className = 'q-author';
    author.textContent = track.author || '';
    meta.append(title, author);

    const del = document.createElement('button');
    del.className = 'q-del';
    del.title = '移除';
    del.innerHTML = '<svg class="ic"><use href="#i-close"/></svg>';
    del.addEventListener('click', (e) => {
      e.stopPropagation();
      if (i === state.index) {
        state.queue.splice(i, 1);
        if (state.index >= state.queue.length) state.index = state.queue.length - 1;
        persistQueue();
        if (state.queue.length) loadCurrent(false);
        else {
          state.current = null;
          audio.removeAttribute('src');
          audio.load();
          $('#npTitle').textContent = '还没有开始播放';
          $('#npAuthor').textContent = '从热门或搜索结果里挑一首';
        }
      } else {
        state.queue.splice(i, 1);
        if (i < state.index) state.index -= 1;
        persistQueue();
      }
    });

    li.append(img, meta, del);
    li.addEventListener('click', () => {
      state.index = i;
      persistQueue();
      loadCurrent(true);
    });
    el.append(li);
  });

  $('#queueCount').textContent = state.queue.length;
  $('#drawerCount').textContent = state.queue.length;
}

/* ------------------------------ 事件绑定 ------------------------------ */

$('#searchForm').addEventListener('submit', (e) => {
  e.preventDefault();
  const kw = $('#kw').value.trim();
  state.view = 'search';
  document.querySelectorAll('.tab').forEach((t) => t.classList.remove('active'));
  doSearch(kw);
});

document.querySelectorAll('.tab').forEach((tab) => {
  tab.addEventListener('click', () => setView(tab.dataset.view));
});

$('#btnPlay').addEventListener('click', togglePlay);
$('#btnNext').addEventListener('click', () => next());
$('#btnPrev').addEventListener('click', prev);
$('#btnMode').addEventListener('click', cycleMode);

$('#btnFav').addEventListener('click', () => {
  if (state.current) toggleFavorite(state.current);
});

$('#btnQueue').addEventListener('click', () => {
  $('#drawer').classList.add('open');
  $('#mask').hidden = false;
});

const closeDrawer = () => {
  $('#drawer').classList.remove('open');
  $('#mask').hidden = true;
};

$('#btnCloseDrawer').addEventListener('click', closeDrawer);
$('#mask').addEventListener('click', closeDrawer);

$('#btnClear').addEventListener('click', () => {
  if (!state.queue.length) return;
  state.queue = [];
  state.index = -1;
  state.current = null;
  persistQueue();
  audio.pause();
  audio.removeAttribute('src');
  audio.load();
  $('#npTitle').textContent = '还没有开始播放';
  $('#npAuthor').textContent = '从热门或搜索结果里挑一首';
  renderList();
  toast('队列已清空');
});

// 播放器状态
audio.addEventListener('play', () => {
  state.playing = true;
  $('#btnPlay').innerHTML = '<svg class="ic"><use href="#i-pause"/></svg>';
  $('#disc').classList.add('playing');
  if ('mediaSession' in navigator) navigator.mediaSession.playbackState = 'playing';
});

audio.addEventListener('pause', () => {
  state.playing = false;
  $('#btnPlay').innerHTML = '<svg class="ic"><use href="#i-play"/></svg>';
  $('#disc').classList.remove('playing');
  if ('mediaSession' in navigator) navigator.mediaSession.playbackState = 'paused';
});

audio.addEventListener('ended', () => next(true));

audio.addEventListener('timeupdate', () => {
  const pct = audio.duration ? (audio.currentTime / audio.duration) * 100 : 0;
  $('#progress').value = String(Math.round(pct * 10));
  $('#progress').style.backgroundSize = `${pct}% 100%`;
  $('#curTime').textContent = fmtTime(audio.currentTime);
});

audio.addEventListener('loadedmetadata', () => {
  $('#durTime').textContent = fmtTime(audio.duration);
});

audio.addEventListener('error', () => {
  if (audio.src) toast('音频加载出错，正在跳过');
});

$('#progress').addEventListener('input', (e) => {
  if (!audio.duration) return;
  const pct = Number(e.target.value) / 1000;
  audio.currentTime = pct * audio.duration;
  e.target.style.backgroundSize = `${pct * 100}% 100%`;
});

// 音量
const volumeEl = $('#volume');
const savedVolume = Number(localStorage.getItem(LS.volume));

function applyVolume(v) {
  audio.volume = Math.min(1, Math.max(0, v));
  volumeEl.value = String(audio.volume);
  volumeEl.style.backgroundSize = `${audio.volume * 100}% 100%`;
  localStorage.setItem(LS.volume, String(audio.volume));
  $('#btnMute').innerHTML = `<svg class="ic"><use href="#${audio.volume === 0 ? 'i-volume-mute' : 'i-volume'}"/></svg>`;
}

volumeEl.addEventListener('input', () => applyVolume(Number(volumeEl.value)));
$('#btnMute').addEventListener('click', () => applyVolume(audio.volume > 0 ? 0 : 1));

// 键盘快捷键
document.addEventListener('keydown', (e) => {
  const tag = document.activeElement?.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA') return;
  if (e.code === 'Space') {
    e.preventDefault();
    togglePlay();
  } else if (e.code === 'ArrowRight') {
    audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 5);
  } else if (e.code === 'ArrowLeft') {
    audio.currentTime = Math.max(0, audio.currentTime - 5);
  } else if (e.code === 'ArrowUp') {
    e.preventDefault();
    applyVolume(audio.volume + 0.05);
  } else if (e.code === 'ArrowDown') {
    e.preventDefault();
    applyVolume(audio.volume - 0.05);
  } else if (e.code === 'KeyN') {
    next();
  } else if (e.code === 'KeyP') {
    prev();
  }
});

// 系统媒体键
if ('mediaSession' in navigator) {
  const ms = navigator.mediaSession;
  const safe = (action, fn) => {
    try {
      ms.setActionHandler(action, fn);
    } catch {
      /* 浏览器不支持该动作 */
    }
  };
  safe('play', () => audio.play());
  safe('pause', () => audio.pause());
  safe('nexttrack', () => next());
  safe('previoustrack', () => prev());
  safe('seekto', (d) => {
    if (d.seekTime != null) audio.currentTime = d.seekTime;
  });
}

// 当前曲目标题可跳转原视频
$('#npTitle').addEventListener('click', () => {
  if (state.current) window.open(`https://www.bilibili.com/video/${state.current.bvid}`, '_blank', 'noopener');
});

/* ------------------------------ 启动 ------------------------------ */

applyMode();
applyVolume(Number.isFinite(savedVolume) && savedVolume >= 0 ? savedVolume : 1);
persistQueue();

if (state.queue.length && state.index >= 0) {
  const t = state.queue[state.index];
  if (t) {
    state.current = t;
    $('#npTitle').textContent = t.title;
    $('#npAuthor').textContent = t.author || '哔哩哔哩';
    if (t.cover) $('#npCover').src = t.cover;
    $('#btnFav').classList.toggle('on', isFav(t));
    $('#btnFav').innerHTML = `<svg class="ic"><use href="#${isFav(t) ? 'i-heart-fill' : 'i-heart'}"/></svg>`;
    updateMediaSession(t);
  }
}

loadRanking();