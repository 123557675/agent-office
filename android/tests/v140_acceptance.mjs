// Headless Chrome acceptance for Android v1.4.0:
// topic drafts, photo-draft isolation, scroll-follow guard, aspect placeholders,
// code-block scrolling, read-only status strip, seat statuses, eligibility and mid-round lineup changes.
// No Android emulator, real API key or external network required: native bridge is mocked in Node.
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const PROJ = process.env.OFFICE_PROJ || path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const BASE = process.env.OFFICE_TOOLCHAIN || path.resolve(PROJ, '../../toolchain');
const OUT = process.argv[2] || path.join(PROJ, 'build', 'v140-screenshots');
const CHROME = process.env.CHROME_PATH || path.join(BASE, 'chrome-linux64/chrome');
const VIEW_W = 393, VIEW_H = 874, DPR = 3;
const sleep = ms => new Promise(r => setTimeout(r, ms));
fs.mkdirSync(OUT, { recursive: true });

const results = [];
function check(name, ok, detail) {
  results.push({ name, ok: !!ok, detail: detail === undefined ? '' : String(detail) });
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok || detail === undefined ? '' : ' — ' + detail));
}

let staticServer, mockServer, chromeProc, ws;
let bridgePort = 0, profileDir = '';
let nextId = 1;
const pending = new Map();
const handlers = new Map();
const pageErrors = [];
const waiters = new Map();

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.on('error', reject);
    s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
  });
}
function readJson(req) {
  return new Promise((resolve, reject) => {
    let raw = '';
    req.on('data', c => { raw += c; });
    req.on('end', () => { try { resolve(raw ? JSON.parse(raw) : {}); } catch (e) { reject(e); } });
    req.on('error', reject);
  });
}
function sendJson(res, status, obj) {
  const b = Buffer.from(JSON.stringify(obj), 'utf8');
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Content-Length': b.length, 'Cache-Control': 'no-store' });
  res.end(b);
}

// ---------- mock native bridge ----------
const SEAT_IDS = ['chatgpt', 'gemini', 'grok', 'doubao', 'deepseek', 'claude'];
const configuredSeat = id => ({
  model: id === 'claude' ? 'claude-opus-4-8' : (id === 'deepseek' ? 'deepseek-chat' : id + '-test'),
  key: '•••• 000' + (SEAT_IDS.indexOf(id) + 1),
  url: ''
});
function resetMock() {
  mockSeats = {};
  for (const id of SEAT_IDS) mockSeats[id] = configuredSeat(id);
  sendPlan = {};
  sendDelay = 40;
  balancePlan = {};
  pickPlan = { id: '11111111-1111-4111-8111-111111111111', label: '[图片：截图，1200×800，约 100 KB]', w: 1200, h: 800 };
  thumbDelay = 0;
  removePhotoCalls.length = 0;
  sendCalls.length = 0;
  balanceCalls.length = 0;
  savedWrites.length = 0;
  thumbRequests.length = 0;
}
let mockSeats = {};
let sendPlan = {};
let sendDelay = 40;
let balancePlan = {};
let pickPlan = null;
let thumbDelay = 0;
const removePhotoCalls = [];
const sendCalls = [];
const balanceCalls = [];
const savedWrites = [];
const thumbRequests = [];

function defaultBalance(seat) {
  if (seat === 'deepseek') return { balance: 'CNY 110.00' };
  if (seat === 'doubao') return { balance: '未知', reason: '官方无 API Key 余额接口' };
  return { balance: '未知' };
}

async function startMockBridge() {
  mockServer = http.createServer(async (req, res) => {
    try {
      const u = new URL(req.url, 'http://127.0.0.1');
      if (u.pathname !== '/bridge' || req.method !== 'POST') { res.writeHead(404); res.end('not found'); return; }
      const q = await readJson(req);
      const seq = q.seq || 0, action = q.action || '', seatId = q.seatId || '';
      let result = {};
      if (action === 'load') {
        result = mockSeats[seatId] ? { ...mockSeats[seatId] } : { model: '', key: '', url: '' };
        savedWrites.push({ action, seatId });
      } else if (action === 'save') {
        const old = mockSeats[seatId] || { model: '', key: '', url: '' };
        const model = String(q.model || '').trim();
        const url = String(q.url || '').trim().replace(/\/+$/, '');
        const key = String(q.key || '').trim() || old.key;
        mockSeats[seatId] = { model, key, url };
        result = { ...mockSeats[seatId] };
      } else if (action === 'clear') {
        mockSeats[seatId] = { model: '', key: '', url: '' };
        result = { ...mockSeats[seatId] };
      } else if (action === 'balance') {
        balanceCalls.push({ seatId, at: Date.now() });
        const plan = balancePlan[seatId];
        if (plan && plan.delayMs) await sleep(plan.delayMs);
        result = plan ? plan.result : defaultBalance(seatId);
      } else if (action === 'pickPhoto') {
        result = pickPlan ? { ...pickPlan } : { error: '未配置图片' };
      } else if (action === 'removePhoto') {
        removePhotoCalls.push({ photoId: q.photoId || '' });
        result = {};
      } else if (action === 'send') {
        sendCalls.push({ seatId, stage: q.stage || '', serious: !!q.serious });
        const plan = sendPlan[seatId] || {};
        const delay = plan.delayMs !== undefined ? plan.delayMs : sendDelay;
        if (delay) await sleep(delay);
        if (plan.error) result = { error: plan.error };
        else {
          const stage = q.stage || 'discuss';
          const role = stage === 'host' ? 'host' : stage === 'summary' ? 'summary' : 'discuss';
          result = { role, text: plan.text || ('模拟回复 ' + seatId + ' ' + stage + ' 内容完整。'), ts: Date.now() };
        }
      } else if (action === 'getVersion') {
        result = { version: '1.4.0', versionCode: 8 };
      } else if (action === 'checkUpdate') {
        result = { status: 'error', current: '1.4.0', error: 'mock' };
      } else {
        result = {};
      }
      sendJson(res, 200, { seq, result });
    } catch (e) {
      sendJson(res, 500, { error: String(e && e.message || e) });
    }
  });
  await new Promise((resolve, reject) => { mockServer.once('error', reject); mockServer.listen(0, '127.0.0.1', resolve); });
  bridgePort = mockServer.address().port;
}

// ---------- static page + thumbnails ----------
async function startStatic(port) {
  staticServer = http.createServer(async (req, res) => {
    try {
      const u = new URL(req.url, 'http://127.0.0.1');
      let rel = decodeURIComponent(u.pathname);
      if (rel === '/') rel = '/office.html';
      if (rel === '/favicon.ico') { res.writeHead(204); res.end(); return; }
      if (rel === '/blank.html') {
        const data = Buffer.from('<!doctype html><meta charset="utf-8"><title>seed</title>', 'utf8');
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': data.length, 'Cache-Control': 'no-store' });
        res.end(data);
        return;
      }
      if (rel.startsWith('/thumb/')) {
        thumbRequests.push(rel.slice('/thumb/'.length));
        if (thumbDelay) await sleep(thumbDelay);
        const data = fs.readFileSync(path.join(PROJ, 'assets/avatars/deepseek.png'));
        res.writeHead(200, { 'Content-Type': 'image/png', 'Content-Length': data.length, 'Cache-Control': 'no-store' });
        res.end(data);
        return;
      }
      const ok = rel === '/office.html' || /^\/avatars\/[a-z]+\.png$/.test(rel);
      if (!ok) { res.writeHead(404); res.end('not found'); return; }
      const data = fs.readFileSync(path.join(PROJ, 'assets', rel));
      res.writeHead(200, { 'Content-Type': rel.endsWith('.html') ? 'text/html; charset=utf-8' : 'image/png', 'Content-Length': data.length, 'Cache-Control': 'no-store' });
      res.end(data);
    } catch (e) { res.writeHead(500); res.end('error'); }
  });
  await new Promise((resolve, reject) => { staticServer.once('error', reject); staticServer.listen(port, '127.0.0.1', resolve); });
}

// ---------- Chrome / CDP ----------
async function startChrome() {
  const cdpPort = await freePort();
  profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'office-v140-chrome-'));
  let stderr = '';
  chromeProc = spawn(CHROME, [
    '--headless=new', '--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage', '--hide-scrollbars',
    '--no-first-run', '--no-default-browser-check', '--disable-background-networking',
    '--disable-component-update', '--disable-sync', '--disable-extensions', '--mute-audio',
    '--disable-features=Translate,MediaRouter', '--log-level=3',
    `--remote-debugging-port=${cdpPort}`, `--user-data-dir=${profileDir}`, 'about:blank'
  ], { stdio: ['ignore', 'ignore', 'pipe'] });
  chromeProc.stderr.on('data', d => { stderr += d.toString(); });
  let page = null;
  for (let i = 0; i < 150; i++) {
    try {
      const arr = await (await fetch(`http://127.0.0.1:${cdpPort}/json/list`)).json();
      page = arr.find(t => t.type === 'page');
      if (page && page.webSocketDebuggerUrl) break;
    } catch (e) {}
    await sleep(100);
  }
  if (!page) throw new Error('no CDP page: ' + stderr.slice(-1000));
  ws = new WebSocket(page.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener('open', resolve, { once: true });
    ws.addEventListener('error', reject, { once: true });
  });
  ws.addEventListener('message', ev => {
    const msg = JSON.parse(ev.data);
    if (msg.id) {
      const p = pending.get(msg.id);
      if (!p) return;
      pending.delete(msg.id);
      if (msg.error) p.reject(new Error(JSON.stringify(msg.error))); else p.resolve(msg.result);
    } else {
      const list = handlers.get(msg.method);
      if (list) for (const fn of list.slice()) fn(msg.params);
    }
  });
}
function send(method, params = {}) {
  return new Promise((resolve, reject) => {
    const id = nextId++;
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
}
function on(method, fn) {
  if (!handlers.has(method)) handlers.set(method, []);
  handlers.get(method).push(fn);
}
function once(method) {
  return new Promise(resolve => {
    const fn = p => { const list = handlers.get(method) || []; const i = list.indexOf(fn); if (i >= 0) list.splice(i, 1); resolve(p); };
    on(method, fn);
  });
}
async function evaluate(expression) {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true });
  if (r.exceptionDetails) throw new Error('evaluate failed: ' + JSON.stringify(r.exceptionDetails.exception && r.exceptionDetails.exception.description || r.exceptionDetails));
  return r.result ? r.result.value : undefined;
}
async function waitFor(expression, timeout = 10000, label = 'condition') {
  const start = Date.now();
  let last;
  while (Date.now() - start < timeout) {
    try { last = await evaluate(expression); if (last) return last; } catch (e) { last = e.message; }
    await sleep(70);
  }
  throw new Error(`waitFor timeout (${label}): last=${last}`);
}
async function shot(name) {
  await sleep(160);
  const r = await send('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
  fs.writeFileSync(path.join(OUT, name), Buffer.from(r.data, 'base64'));
  console.log('SHOT ' + name);
}

// ---------- state helpers ----------
function makeState(opt = {}) {
  const guest = Object.assign({ chatgpt: true, claude: false }, opt.guest || {});
  return {
    version: 1,
    hostId: opt.hostId || 'gemini',
    photoKB: 768,
    serious: !!opt.serious,
    activeTopicId: opt.activeTopicId || 't1',
    memory: '',
    notebook: opt.notebook || [{ id: 'n1', fact: '已有笔记', quote: '已有笔记', manual: true, slot: 'manual', proposer: '我', reason: '', when: 1 }],
    seats: ['chatgpt', 'gemini', 'grok', 'doubao', 'deepseek', 'nono', 'claude'].map(id => ({ id, guest: !!guest[id] })),
    topics: opt.topics || [{ id: 't1', name: '话题一', stamp: '', round: '', draft: '', messages: [] }]
  };
}
async function seedAndReload(stateObj) {
  await navigateTo(pageBase + '/blank.html');
  await evaluate(`localStorage.setItem('office-app-v1-state', ${JSON.stringify(JSON.stringify(stateObj))}); true;`);
  await navigateTo(pageBase + '/office.html');
  await waitFor(`Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).length === 6 && Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).every(function (x) { return x.textContent.trim() !== ''; })`, 10000, 'initial config loads');
  await waitFor(`document.getElementById('hostName').textContent.trim() !== '' && document.getElementById('stripSummary').textContent.trim() !== ''`, 4000, 'header + strip rendered');
  await sleep(180);
}
let pageBase = '';
async function navigateTo(url) {
  const loaded = once('Page.loadEventFired');
  await send('Page.navigate', { url });
  await loaded;
}
async function stored() {
  return await evaluate(`JSON.parse(localStorage.getItem('office-app-v1-state') || 'null')`);
}
async function typeDraft(text) {
  return await evaluate(`(function(){var i=document.getElementById('messageInput'); i.value=${JSON.stringify(text)}; i.dispatchEvent(new Event('input',{bubbles:true})); return true;})()`);
}
async function openStatus() {
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden && document.getElementById('viewChat').hidden`, 3000, 'status view open');
}
async function closeStatus() {
  await evaluate(`document.getElementById('closeStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewChat').hidden && document.getElementById('viewStatus').hidden`, 3000, 'chat view restored');
  await sleep(80);
}
async function switchTopicUI(id) {
  const inChat = await evaluate(`!document.getElementById('viewChat').hidden`);
  if (inChat) await openStatus();
  await evaluate(`(function(){var b=document.querySelector('#topicList [data-action="switch-topic"][data-id="${id}"]'); if(!b) throw new Error('topic button missing'); b.click(); return true;})()`);
  await sleep(80);
  await closeStatus();
}
async function pickPhotoUI() {
  await evaluate(`document.getElementById('pickPhoto').click(); true;`);
  await waitFor(`!!document.querySelector('#photoDraft img.shot')`, 3000, 'photo draft displayed');
}
async function waitRoundEnd(timeout = 15000) {
  await waitFor(`document.getElementById('sendBtn').dataset.state !== 'busy' && document.getElementById('waiting').hidden`, timeout, 'round finished');
  await sleep(160);
}
async function listInfo() {
  return await evaluate(`(function(){var l=document.getElementById('messageList');return {top:l.scrollTop,height:l.clientHeight,scroll:l.scrollHeight,max:l.scrollHeight-l.clientHeight,barHidden:document.getElementById('newMsgBar').hidden,barText:document.getElementById('newMsgBarText').textContent};})()`);
}
async function wheel(deltaY) {
  const pos = await evaluate(`(function(){var r=document.getElementById('messageList').getBoundingClientRect();return {x:Math.round(r.left+r.width/2),y:Math.round(r.top+r.height/2)};})()`);
  await send('Input.dispatchMouseEvent', { type: 'mouseWheel', x: pos.x, y: pos.y, deltaX: 0, deltaY });
  await sleep(520);
}

async function main() {
  resetMock();
  const webPort = await freePort();
  pageBase = `http://127.0.0.1:${webPort}`;
  await startStatic(webPort);
  await startMockBridge();
  await startChrome();

  on('Runtime.exceptionThrown', p => { const d = p.exceptionDetails; pageErrors.push('exception: ' + (d.exception && d.exception.description || d.text)); });
  on('Runtime.consoleAPICalled', p => { if (p.type === 'error') pageErrors.push('console.error: ' + p.args.map(a => a.value || a.description || '').join(' ')); });
  on('Log.entryAdded', p => { if (p.entry && p.entry.level === 'error') pageErrors.push('log: ' + p.entry.text); });
  on('Runtime.bindingCalled', async p => {
    if (p.name !== '__officeBridgeSend') return;
    try {
      const r = await fetch(`http://127.0.0.1:${bridgePort}/bridge`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: p.payload });
      if (r.status === 200) {
        const text = await r.text();
        const expr = `window.__officeNativeReceive(${JSON.stringify(text)}); true;`;
        await send('Runtime.evaluate', { expression: expr, contextId: p.executionContextId });
      }
    } catch (e) { pageErrors.push('bridge forward error: ' + e.message); }
  });

  await send('Runtime.enable');
  await send('Page.enable');
  await send('Log.enable');
  await send('Runtime.addBinding', { name: '__officeBridgeSend' });
  await send('Page.addScriptToEvaluateOnNewDocument', {
    source: `window.OfficeBridge = { postMessage: function(raw) { window.__officeBridgeSend(String(raw)); } };
      window.__copiedTexts = [];
      try {
        Object.defineProperty(navigator, 'clipboard', {
          configurable: true,
          value: { writeText: function(text) { window.__copiedTexts.push(String(text)); return Promise.resolve(); } }
        });
      } catch (e) {}`
  });
  await send('Emulation.setDeviceMetricsOverride', { width: VIEW_W, height: VIEW_H, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: VIEW_H });
  await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: 'dark' }] });
  const loaded = once('Page.loadEventFired');
  await send('Page.navigate', { url: `http://127.0.0.1:${webPort}/office.html` });
  await loaded;

  // =====================================================================
  // Phase 1: topic drafts, photo-draft isolation, notebook isolation, send
  // =====================================================================
  resetMock();
  const photoId = '11111111-1111-4111-8111-111111111111';
  const photoId2 = '22222222-2222-4222-8222-222222222222';
  await seedAndReload(makeState({
    activeTopicId: 't1',
    topics: [
      { id: 't1', name: '话题一', stamp: '', round: '', draft: '', messages: [{ text: '历史消息', ts: 1 }] },
      { id: 't2', name: '话题二', stamp: '', round: '', draft: '旧草稿2', messages: [] }
    ]
  }));
  check('draft: initial active topic textarea empty, other topic keeps saved draft', await evaluate(`document.getElementById('messageInput').value === ''`) && (await stored()).topics.find(t => t.id === 't2').draft === '旧草稿2');
  check('draft: storage uses existing topic library field', (await stored()).topics.find(t => t.id === 't1').draft === '');

  await typeDraft('甲');
  await sleep(90);
  await typeDraft('甲乙');
  await sleep(110);
  check('draft: debounce has not saved yet before 300ms', (await stored()).topics.find(t => t.id === 't1').draft === '');
  await sleep(360);
  check('draft: debounce saves latest text after 300ms', (await stored()).topics.find(t => t.id === 't1').draft === '甲乙');

  // force save on opening status / switching topic (click in the same JS turn)
  const flushed = await evaluate(`(function(){
    var i=document.getElementById('messageInput');
    i.value='切换前内容'; i.dispatchEvent(new Event('input',{bubbles:true}));
    document.getElementById('openStatusBtn').click();
    var s=JSON.parse(localStorage.getItem('office-app-v1-state'));
    return {draft:s.topics.find(function(t){return t.id==='t1';}).draft, statusOpen:!document.getElementById('viewStatus').hidden,
      t1Tag:!!document.querySelector('#topicList [data-topic-id="t1"] .topic-draft'), t2Tag:!!document.querySelector('#topicList [data-topic-id="t2"] .topic-draft')};
  })()`);
  check('draft: opening status force-saves pending draft immediately', flushed.draft === '切换前内容' && flushed.statusOpen);
  check('topic list shows draft markers', flushed.t1Tag && flushed.t2Tag);

  await switchTopicUI('t2');
  check('topic switch loads the target topic draft', await evaluate(`document.getElementById('messageInput').value === '旧草稿2'`));
  await switchTopicUI('t1');
  check('topic switch back restores the edited draft', await evaluate(`document.getElementById('messageInput').value === '切换前内容'`));

  // unsent photo stays in memory only and is removed + prompted on topic switch
  await pickPhotoUI();
  const afterPick = await stored();
  const t1AfterPick = afterPick.topics.find(t => t.id === 't1');
  check('photo draft is shown in composer preview', await evaluate(`(function(){var img=document.querySelector('#photoDraft img.shot'); if(!img) return false; var r=img.getBoundingClientRect(); return img.dataset.photo==='${photoId}' && r.width>0 && r.height>0 && r.width<=61 && r.height<=61;})()`));
  check('photo draft is not persisted into topic draft/state (no id/temp path)', !JSON.stringify(afterPick).includes(photoId) && t1AfterPick.draft === '切换前内容' && !/content:\/\/|\/tmp\/|\/thumb\//.test(JSON.stringify(afterPick)));

  removePhotoCalls.length = 0;
  const inChatNow = await evaluate(`!document.getElementById('viewChat').hidden`);
  if (inChatNow) await openStatus();
  await evaluate(`document.querySelector('#topicList [data-action="switch-topic"][data-id="t2"]').click(); true;`);
  await sleep(100);
  await closeStatus();
  const noticeText = await evaluate(`document.getElementById('photoDraft').textContent`);
  check('switching topic removes unsent native photo', removePhotoCalls.some(c => c.photoId === photoId), JSON.stringify(removePhotoCalls));
  check('switching topic prompts to choose photo again', noticeText.includes('重新选择') && await evaluate(`!document.querySelector('#photoDraft img.shot')`), noticeText);
  await switchTopicUI('t1');
  const t1DraftNotice = await evaluate(`document.getElementById('photoDraft').textContent`);
  check('returning to original topic has no stale photo or notice', t1DraftNotice.trim() === '' && await evaluate(`!document.querySelector('#photoDraft img.shot')`), t1DraftNotice);

  // background / destroy / blur force-save hooks
  const pagehideSaved = await evaluate(`(function(){var i=document.getElementById('messageInput'); i.value='pagehide草稿'; i.dispatchEvent(new Event('input',{bubbles:true})); window.dispatchEvent(new Event('pagehide')); return JSON.parse(localStorage.getItem('office-app-v1-state')).topics.find(function(t){return t.id==='t1';}).draft;})()`);
  check('draft: pagehide force-saves immediately', pagehideSaved === 'pagehide草稿');
  const blurSaved = await evaluate(`(function(){var i=document.getElementById('messageInput'); i.value='blur草稿'; i.dispatchEvent(new Event('input',{bubbles:true})); window.dispatchEvent(new Event('blur')); return JSON.parse(localStorage.getItem('office-app-v1-state')).topics.find(function(t){return t.id==='t1';}).draft;})()`);
  check('draft: window blur force-saves immediately', blurSaved === 'blur草稿');
  const pauseSaved = await evaluate(`(function(){var i=document.getElementById('messageInput'); i.value='pause草稿'; i.dispatchEvent(new Event('input',{bubbles:true})); var ok=window.__officeFlushDraft&&window.__officeFlushDraft(); return {ret:ok, draft:JSON.parse(localStorage.getItem('office-app-v1-state')).topics.find(function(t){return t.id==='t1';}).draft};})()`);
  check('draft: native onPause hook __officeFlushDraft force-saves', pauseSaved.ret === true && pauseSaved.draft === 'pause草稿', JSON.stringify(pauseSaved));

  // draft must not write to shared notebook
  await typeDraft('草稿XYZ不进笔记本');
  await sleep(420);
  const noteState = await stored();
  check('draft: never written into shared notebook', noteState.notebook.length === 1 && noteState.notebook[0].fact === '已有笔记' && !JSON.stringify(noteState.notebook).includes('草稿XYZ'));

  // send success clears draft in the same transaction
  await switchTopicUI('t2');
  await typeDraft('要发送的消息');
  await sleep(380);
  check('draft: t2 draft saved before send', (await stored()).topics.find(t => t.id === 't2').draft === '要发送的消息');
  sendCalls.length = 0;
  const afterSendClick = await evaluate(`(function(){
    document.getElementById('sendBtn').click();
    var s=JSON.parse(localStorage.getItem('office-app-v1-state'));
    var t=s.topics.find(function(x){return x.id==='t2';});
    return {draft:t.draft, count:t.messages.length, first:t.messages[0]&&t.messages[0].text, plan:t.run&&t.run.plan, invited:t.run&&t.run.invited, textarea:document.getElementById('messageInput').value};
  })()`);
  check('send: user message saved and draft cleared in same localStorage write', afterSendClick.draft === '' && afterSendClick.count === 1 && afterSendClick.first === '要发送的消息' && afterSendClick.textarea === '' && Array.isArray(afterSendClick.plan), JSON.stringify(afterSendClick));
  check('send: initial round plan only includes eligible seats (Claude guest off excluded)', Array.isArray(afterSendClick.plan) && !afterSendClick.plan.includes('claude') && !afterSendClick.plan.includes('nono') && afterSendClick.plan[0] === 'gemini' && afterSendClick.plan[afterSendClick.plan.length - 1] === 'gemini', JSON.stringify(afterSendClick.plan));
  await waitRoundEnd();
  const t2Done = (await stored()).topics.find(t => t.id === 't2');
  check('send: round completed and topic draft stays cleared', t2Done.draft === '' && t2Done.messages.length === 1 + afterSendClick.plan.length && !t2Done.run, JSON.stringify({ draft: t2Done.draft, count: t2Done.messages.length }));
  check('send: reply messages have no error rows', await evaluate(`document.querySelectorAll('#messageList .msg-row[data-kind="error"]').length === 0`));

  // photo message aspect placeholder, delayed image load does not shift layout
  await switchTopicUI('t1');
  pickPlan = { id: photoId2, label: '[图片：截图，1200×800，约 100 KB]', w: 1200, h: 800 };
  thumbDelay = 420;
  await pickPhotoUI();
  await typeDraft('配图说明');
  sendDelay = 120;
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`!!document.querySelector('#messageList .msg-row.me img.shot')`, 3000, 'photo message rendered');
  const beforeLoad = await evaluate(`(function(){var img=document.querySelector('#messageList .msg-row.me img.shot'); var r=img.getBoundingClientRect(); return {complete:img.complete, w:r.width, h:r.height, style:img.getAttribute('style')||''};})()`);
  await waitFor(`(function(){var img=document.querySelector('#messageList .msg-row.me img.shot'); return img && img.complete && img.naturalWidth > 0;})()`, 5000, 'photo loaded');
  const afterLoad = await evaluate(`(function(){var img=document.querySelector('#messageList .msg-row.me img.shot'); var r=img.getBoundingClientRect(); return {w:r.width, h:r.height, style:img.getAttribute('style')||''};})()`);
  const photoState = (await stored()).topics.find(t => t.id === 't1');
  const sentPhoto = photoState.messages.find(m => m.attachment === photoId2);
  check('photo: message keeps dimensions and sent text, draft cleared', !!sentPhoto && sentPhoto.photoW === 1200 && sentPhoto.photoH === 800 && sentPhoto.text === '[发送了图片]\n配图说明' && photoState.draft === '', JSON.stringify(sentPhoto));
  check('photo: aspect-ratio placeholder 3:2 before load', beforeLoad.complete === false && Math.abs(beforeLoad.w / beforeLoad.h - 1.5) < 0.02 && /aspect-ratio/.test(beforeLoad.style), JSON.stringify(beforeLoad));
  check('photo: image load does not change layout size', Math.abs(afterLoad.w - beforeLoad.w) < 0.6 && Math.abs(afterLoad.h - beforeLoad.h) < 0.6, JSON.stringify({ beforeLoad, afterLoad }));
  await waitRoundEnd();
  thumbDelay = 0;

  // =====================================================================
  // Phase 2: scroll-follow guard
  // =====================================================================
  resetMock();
  thumbDelay = 600;
  const longMsgs = [{ text: '请开始长对话', ts: 1 }];
  for (let i = 1; i <= 30; i++) {
    longMsgs.push({ seatId: i % 2 ? 'gemini' : 'grok', role: i === 1 ? 'host' : 'discuss', text: '这是第' + i + '条足够长的聊天内容，用来让消息列表超过一屏并测试滚动跟随保护。补充说明。', ts: 1000 + i });
  }
  await seedAndReload(makeState({
    activeTopicId: 't1',
    topics: [{ id: 't1', name: '滚动话题', stamp: '', round: '', draft: '', messages: longMsgs }]
  }));
  let info0 = await listInfo();
  check('scroll: starts following latest at bottom', info0.max > 300 && info0.top >= info0.max - 1 && info0.barHidden === true, JSON.stringify(info0));

  await wheel(-420);
  let away = await listInfo();
  check('scroll: wheel up gesture leaves follow mode and shows bottom bar', away.top < away.max - 100 && away.barHidden === false && away.barText === '回到底部', JSON.stringify(away));
  const S = away.top;

  // streaming-like height growth on an existing bubble while away
  await evaluate(`(function(){var rows=document.querySelectorAll('#messageList .msg-row'); var b=rows[rows.length-1].querySelector('.bubble'); b.textContent = b.textContent + ' ' + '不断增长的内容'.repeat(20); return true;})()`);
  await sleep(220);
  let afterGrow = await listInfo();
  check('scroll: streaming bubble growth does not pull viewport; bar marks new message', Math.abs(afterGrow.top - S) <= 1.2 && afterGrow.barHidden === false && afterGrow.barText === '有新消息', JSON.stringify({ S, afterGrow }));

  // normal new messages while away
  await typeDraft('离开跟随后发送一条新消息');
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await sleep(180);
  let midRound = await listInfo();
  check('scroll: appended user message while away keeps scrollTop', Math.abs(midRound.top - S) <= 1.2 && midRound.barHidden === false && midRound.barText === '有新消息', JSON.stringify({ S, midRound }));
  await waitRoundEnd(20000);
  let afterRound = await listInfo();
  check('scroll: sequential AI replies while away keep scrollTop and unseen bar', Math.abs(afterRound.top - S) <= 1.2 && afterRound.barHidden === false && afterRound.barText === '有新消息', JSON.stringify({ S, afterRound }));

  // image message with delayed load while away
  pickPlan = { id: photoId2, label: '[图片：截图，1200×800，约 100 KB]', w: 1200, h: 800 };
  await pickPhotoUI();
  await typeDraft('离开后发图');
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await sleep(180);
  const beforeImg = await listInfo();
  await waitFor(`(function(){var img=document.querySelector('#messageList .msg-row.me img.shot'); return img && img.complete && img.naturalWidth > 0;})()`, 5000, 'away photo loaded');
  await sleep(200);
  const afterImg = await listInfo();
  check('scroll: image load while away does not pull viewport', Math.abs(beforeImg.top - S) <= 1.2 && Math.abs(afterImg.top - S) <= 1.2 && afterImg.barHidden === false, JSON.stringify({ S, beforeImg, afterImg }));
  thumbDelay = 0;
  await waitRoundEnd(20000);

  // keyboard-like viewport height change while away
  await send('Emulation.setDeviceMetricsOverride', { width: VIEW_W, height: 480, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: 480 });
  await sleep(420);
  const afterKeyboard = await listInfo();
  check('scroll: viewport height change (keyboard) while away keeps scrollTop', Math.abs(afterKeyboard.top - S) <= 1.5 && afterKeyboard.barHidden === false, JSON.stringify({ S, afterKeyboard }));
  await send('Emulation.setDeviceMetricsOverride', { width: VIEW_W, height: VIEW_H, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: VIEW_H });
  await sleep(420);
  const afterKeyboardBack = await listInfo();
  check('scroll: viewport height restore while away keeps scrollTop', Math.abs(afterKeyboardBack.top - S) <= 1.5 && afterKeyboardBack.barHidden === false, JSON.stringify({ S, afterKeyboardBack }));

  // error reply height change while away
  sendPlan = { gemini: { error: '模拟请求超时失败：' + '详细错误信息。'.repeat(12) }, grok: {}, chatgpt: {}, doubao: {}, deepseek: {}, claude: {} };
  await typeDraft('触发一次失败回复');
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitRoundEnd(10000);
  const afterError = await listInfo();
  const stripErrText = await evaluate(`document.getElementById('stripSummary').textContent`);
  check('scroll: error bubble height change while away keeps scrollTop', Math.abs(afterError.top - S) <= 1.2 && afterError.barHidden === false && afterError.barText === '有新消息', JSON.stringify({ S, afterError }));
  check('failure: failed seat appears in strip summary/failure row', stripErrText.includes('失败席 Gemini') && await evaluate(`(function(){var b=document.querySelector('#stripBody [data-strip-row="failures"] [data-seat-status="timeout_failed"]'); return !!b && b.textContent.includes('超时失败') && b.textContent.includes('Gemini');})()`), stripErrText);
  sendPlan = {};

  // click bottom new-message bar restores follow, and viewport growth follows bottom
  await evaluate(`document.getElementById('newMsgBar').click(); true;`);
  await sleep(180);
  let afterBarClick = await listInfo();
  check('scroll: clicking bottom bar restores follow and hides bar', afterBarClick.top >= afterBarClick.max - 1 && afterBarClick.barHidden === true, JSON.stringify(afterBarClick));
  await send('Emulation.setDeviceMetricsOverride', { width: VIEW_W, height: 600, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: 600 });
  await sleep(420);
  let followResize = await listInfo();
  check('scroll: while following, viewport height change keeps latest visible', followResize.top >= followResize.max - 1 && followResize.barHidden === true, JSON.stringify(followResize));
  await send('Emulation.setDeviceMetricsOverride', { width: VIEW_W, height: VIEW_H, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: VIEW_H });
  await sleep(420);

  // user gesture back to bottom restores follow; gesture up leaves again
  await wheel(-360);
  const away2 = await listInfo();
  check('scroll: wheel up leaves follow again', away2.top < away2.max - 80 && away2.barHidden === false && away2.barText === '回到底部', JSON.stringify(away2));
  await wheel(5000);
  const backBottom = await listInfo();
  check('scroll: wheel gesture returning to latest restores follow', backBottom.top >= backBottom.max - 1 && backBottom.barHidden === true, JSON.stringify(backBottom));
  await shot('v140-聊天滚动与状态条.png');

  // =====================================================================
  // Phase 3: read-only status strip, status enum, eligibility, mid-round
  // =====================================================================
  resetMock();
  await seedAndReload(makeState({ serious: true, hostId: 'gemini', guest: { chatgpt: true, claude: false } }));
  const stripDefault = await evaluate(`(function(){
    var strip=document.getElementById('runStrip'), body=document.getElementById('stripBody'), btn=document.getElementById('stripToggle');
    var s=document.getElementById('stripSummary').textContent;
    return {exists:!!strip, bodyHidden:body.hidden, expanded:btn.getAttribute('aria-expanded'), summary:s,
      editableInside:strip.querySelectorAll('input,select,textarea').length,
      hostName:document.getElementById('hostName').textContent};
  })()`);
  check('strip: present at top of chat, collapsed read-only by default', stripDefault.exists && stripDefault.bodyHidden === true && stripDefault.expanded === 'false' && stripDefault.editableInside === 0);
  check('strip: collapsed summary lists participants/host/lead/progress/failures', stripDefault.summary.includes('参会 5') && stripDefault.summary.includes('主持 Gemini') && stripDefault.summary.includes('主笔 ChatGPT') && stripDefault.summary.includes('轮次 未开始') && stripDefault.summary.includes('失败席 无'), stripDefault.summary);

  await evaluate(`document.getElementById('stripToggle').click(); true;`);
  const openStrip = await evaluate(`(function(){
    var rows={}; Array.from(document.querySelectorAll('#stripBody [data-strip-row]')).forEach(function(r){rows[r.getAttribute('data-strip-row')]=r.textContent;});
    return {hidden:document.getElementById('stripBody').hidden, expanded:document.getElementById('stripToggle').getAttribute('aria-expanded'),
      rows:Object.keys(rows), participantChips:document.querySelectorAll('#stripBody [data-strip-row="participants"] .strip-chip').length,
      hostChip:document.querySelector('#stripBody [data-strip-row="host"] .strip-chip')?.textContent||'',
      leadChip:document.querySelector('#stripBody [data-strip-row="lead"] .strip-chip')?.textContent||'',
      progress:document.getElementById('stripProgress')?.textContent||'',
      claudeChip:document.querySelector('#stripBody [data-strip-seat="claude"]')?.textContent||'',
      claudeStatus:document.querySelector('#stripBody [data-strip-seat="claude"]')?.getAttribute('data-seat-status')||'',
      nonoChip:document.querySelector('#stripBody [data-strip-seat="nono"]')?.textContent||'',
      nonoStatus:document.querySelector('#stripBody [data-strip-seat="nono"]')?.getAttribute('data-seat-status')||''};
  })()`);
  check('strip: expands into five read-only rows', openStrip.hidden === false && openStrip.expanded === 'true' &&
    ['participants', 'host', 'lead', 'progress', 'failures', 'statuses'].every(r => openStrip.rows.includes(r)), JSON.stringify(openStrip.rows));
  check('strip: participants/host/lead/progress details', openStrip.participantChips === 5 && openStrip.hostChip.includes('Gemini') && openStrip.leadChip.includes('ChatGPT') && openStrip.progress.includes('未开始') && openStrip.progress.includes('6 步'), JSON.stringify(openStrip));
  check('status enum: 特邀不参会 for configured guest off, 已配未参会 + 非本人 label for Nono', openStrip.claudeStatus === 'guest_off' && openStrip.claudeChip.includes('特邀不参会') && openStrip.nonoStatus === 'configured_idle' && openStrip.nonoChip.includes('已配未参会') && openStrip.nonoChip.includes('诺诺（非本人）'), JSON.stringify(openStrip));

  // click status chip jumps to status page and highlights target card
  await evaluate(`document.querySelector('#stripBody [data-strip-seat="claude"][data-seat-status="guest_off"]').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'status opened from strip');
  check('strip: status chip jumps to settings card and highlights it', await evaluate(`(function(){var c=document.querySelector('[data-seat-card="claude"]'); return !!c && c.classList.contains('strip-jump');})()`));
  check('status page: Claude host pill disabled until invited, Nono pill labeled 非本人', await evaluate(`(function(){var c=document.querySelector('#hostPills [data-host-id="claude"]'), n=document.querySelector('#hostPills [data-host-id="nono"]'); return c.disabled===true && n.disabled===false && n.textContent.indexOf('诺诺（非本人）')>=0 && n.textContent.indexOf('诺诺（非本人）')>=0;})()`));

  // inviting a guest does not make it the default host
  await evaluate(`document.querySelector('[data-seat-card="claude"] [data-guest]').click(); true;`);
  const afterInvite = await evaluate(`(function(){return {claudePillDisabled:document.querySelector('#hostPills [data-host-id="claude"]').disabled, active:document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id'), hostName:document.getElementById('hostName').textContent, order:document.getElementById('order').textContent, strip:document.getElementById('stripSummary').textContent};})()`);
  check('eligibility: toggling guest on enables host pill without changing default host', afterInvite.claudePillDisabled === false && afterInvite.active === 'gemini' && afterInvite.hostName === 'Gemini' && afterInvite.strip.includes('参会 6') && afterInvite.order.includes('Claude'), JSON.stringify(afterInvite));

  // unconfigured seat excluded from plan/pills and marked 未配Key
  mockSeats.grok = { model: '', key: '', url: '' };
  await seedAndReload(makeState({ serious: true, hostId: 'gemini', guest: { chatgpt: true, claude: true } }));
  const unconf = await evaluate(`(function(){
    return {hostPillDisabled:document.querySelector('#hostPills [data-host-id="grok"]').disabled,
      summary:document.getElementById('stripSummary').textContent,
      grokChip:document.querySelector('#stripBody [data-strip-seat="grok"]')?.textContent||'',
      grokStatus:document.querySelector('#stripBody [data-strip-seat="grok"]')?.getAttribute('data-seat-status')||'',
      grokInPlan:document.querySelector('#stripBody [data-strip-row="participants"]').textContent.includes('Grok')};
  })()`);
  check('eligibility: unconfigured seat is 未配Key, disabled as host, excluded from participants', unconf.hostPillDisabled === true && unconf.grokStatus === 'unconfigured' && unconf.grokChip.includes('未配Key') && unconf.grokInPlan === false && unconf.summary.includes('参会 5'), JSON.stringify(unconf));
  resetMock();

  // Nono as host is labeled 非本人 everywhere and lead comes from eligible plan
  await seedAndReload(makeState({ serious: true, hostId: 'nono', guest: { chatgpt: true, claude: false } }));
  const nonoHost = await evaluate(`(function(){return {hostName:document.getElementById('hostName').textContent, summary:document.getElementById('stripSummary').textContent, order:document.getElementById('order').textContent, pill:document.querySelector('#hostPills [data-host-id="nono"]').textContent, active:document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id')};})()`);
  check('Nono host: marked 非本人 in topbar/strip/pill; lead is first eligible discussant', nonoHost.hostName === '诺诺（非本人）' && nonoHost.summary.includes('主持 诺诺（非本人）') && nonoHost.summary.includes('主笔 ChatGPT') && nonoHost.pill.includes('诺诺（非本人）') && nonoHost.active === 'nono' && nonoHost.order.replace(/\s+/g, ' ').startsWith('诺诺 开场 → ChatGPT'), JSON.stringify(nonoHost));

  // balance unavailable: zero balance excludes seat (and Nono) from plan/host, jump to balance
  resetMock();
  balancePlan.deepseek = { result: { balance: 'CNY 0.00', available: false } };
  await seedAndReload(makeState({ serious: false, hostId: 'deepseek', guest: { chatgpt: true, claude: false } }));
  await openStatus();
  const beforeBal = await evaluate(`document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id')`);
  await evaluate(`document.querySelector('[data-quota-refresh="deepseek"]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent === '余额 CNY 0.00'`, 4000, 'deepseek zero balance shown');
  await sleep(160);
  const balState = await evaluate(`(function(){
    return {active:document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id'),
      hostName:document.getElementById('hostName').textContent,
      deepseekPillDisabled:document.querySelector('#hostPills [data-host-id="deepseek"]').disabled,
      nonoPillDisabled:document.querySelector('#hostPills [data-host-id="nono"]').disabled,
      summary:document.getElementById('stripSummary').textContent,
      dsChip:document.querySelector('#stripBody [data-strip-seat="deepseek"]')?.textContent||'',
      dsStatus:document.querySelector('#stripBody [data-strip-seat="deepseek"]')?.getAttribute('data-seat-status')||'',
      nonoChip:document.querySelector('#stripBody [data-strip-seat="nono"]')?.textContent||'',
      nonoStatus:document.querySelector('#stripBody [data-strip-seat="nono"]')?.getAttribute('data-seat-status')||'',
      planHasDeepseek:document.querySelector('#stripBody [data-strip-row="participants"]').textContent.includes('DeepSeek')};
  })()`);
  check('balance unavailable: zero balance marks DeepSeek + Nono 余额不可用 and switches host to eligible Gemini', beforeBal === 'deepseek' && balState.active === 'gemini' && balState.hostName === 'Gemini' && balState.deepseekPillDisabled === true && balState.nonoPillDisabled === true && balState.dsStatus === 'balance_unavailable' && balState.dsChip.includes('余额不可用') && balState.nonoStatus === 'balance_unavailable' && balState.nonoChip.includes('余额不可用') && balState.planHasDeepseek === false && balState.summary.includes('参会 4'), JSON.stringify(balState));

  await closeStatus();
  await evaluate(`(function(){if(document.getElementById('stripBody').hidden)document.getElementById('stripToggle').click(); return true;})()`);
  await evaluate(`document.querySelector('#stripBody [data-strip-seat="deepseek"][data-seat-status="balance_unavailable"]').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'balance jump opened status');
  check('balance unavailable: chip jumps to balance row and highlights it', await evaluate(`(function(){var r=document.querySelector('.quota-row[data-quota="deepseek"]'); return !!r && r.classList.contains('strip-jump');})()`));

  balancePlan.deepseek = { result: { balance: 'CNY 110.00' } };
  await evaluate(`document.querySelector('[data-quota-refresh="deepseek"]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent === '余额 CNY 110.00'`, 4000, 'deepseek balance restored');
  await sleep(160);
  const balRestored = await evaluate(`(function(){return {dsStatus:document.querySelector('#stripBody [data-strip-seat="deepseek"]')?.getAttribute('data-seat-status')||'', nonoStatus:document.querySelector('#stripBody [data-strip-seat="nono"]')?.getAttribute('data-seat-status')||'', nonoPillDisabled:document.querySelector('#hostPills [data-host-id="nono"]').disabled, dsPillDisabled:document.querySelector('#hostPills [data-host-id="deepseek"]').disabled, summary:document.getElementById('stripSummary').textContent};})()`);
  check('balance restored: seats become eligible again without stale unavailable status', balRestored.dsStatus === 'participating' && balRestored.nonoStatus === 'configured_idle' && balRestored.nonoPillDisabled === false && balRestored.dsPillDisabled === false && balRestored.summary.includes('参会 5'), JSON.stringify(balRestored));
  await closeStatus();

  // failure status display and jump from seeded error
  resetMock();
  await seedAndReload(makeState({
    serious: false, hostId: 'gemini', guest: { chatgpt: true, claude: false },
    topics: [{ id: 't1', name: '失败话题', stamp: '', round: '', draft: '', messages: [
      { text: '测试失败场景', ts: 1 },
      { seatId: 'gemini', role: 'host', text: '开场内容完整。', ts: 2 },
      { seatId: 'grok', role: 'error', text: '请求超时，请重试。', ts: 3 }
    ] }]
  }));
  const failStrip = await evaluate(`(function(){document.getElementById('stripToggle').click(); return {summary:document.getElementById('stripSummary').textContent, chip:document.querySelector('#stripBody [data-strip-row="failures"] [data-strip-seat="grok"]')?.textContent||'', status:document.querySelector('#stripBody [data-strip-row="failures"] [data-strip-seat="grok"]')?.getAttribute('data-seat-status')||'', topbar:document.getElementById('stripSummary').textContent};})()`);
  check('status enum: failed seat shows 超时失败 in summary/failures row', failStrip.summary.includes('失败席 Grok') && failStrip.status === 'timeout_failed' && failStrip.chip.includes('超时失败'), JSON.stringify(failStrip));
  await evaluate(`document.querySelector('#stripBody [data-strip-row="failures"] [data-strip-seat="grok"]').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'failure jump opened status');
  check('status enum: failure chip jumps to settings and highlights seat card', await evaluate(`(function(){var c=document.querySelector('[data-seat-card="grok"]'); return !!c && c.classList.contains('strip-jump');})()`));
  await closeStatus();

  // mid-round lineup edits apply to next round only
  resetMock();
  sendDelay = 500;
  await seedAndReload(makeState({ serious: true, hostId: 'gemini', guest: { chatgpt: true, claude: false } }));
  sendCalls.length = 0;
  await typeDraft('认真讨论一个主题');
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`document.getElementById('sendBtn').dataset.state === 'busy'`, 3000, 'round busy');
  await sleep(120);
  await openStatus();
  check('mid-round: host pills and guest toggles stay editable while busy', await evaluate(`(function(){return !document.querySelector('#hostPills [data-host-id="doubao"]').disabled && !document.querySelector('[data-seat-card="chatgpt"] [data-guest]').disabled && !document.querySelector('[data-seat-card="claude"] [data-guest]').disabled;})()`));
  await evaluate(`document.querySelector('#hostPills [data-host-id="doubao"]').click(); true;`);
  await evaluate(`document.querySelector('[data-seat-card="chatgpt"] [data-guest]').click(); true;`);
  await evaluate(`document.querySelector('[data-seat-card="claude"] [data-guest]').click(); true;`);
  const midOrder = await evaluate(`(function(){return {order:document.getElementById('order').textContent, active:document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id'), stripNote:document.getElementById('stripNote')?.textContent||'', summary:document.getElementById('stripSummary').textContent};})()`);
  check('mid-round: order keeps current frozen plan and notes next round', midOrder.order.includes('本轮 · Gemini 开场') && midOrder.order.includes('ChatGPT') && !midOrder.order.includes('Claude') && midOrder.order.includes('阵容已修改，下一轮生效') && midOrder.stripNote === '阵容已修改，下一轮生效' && midOrder.active === 'doubao', JSON.stringify(midOrder));
  await waitFor(`document.getElementById('sendBtn').dataset.state !== 'busy' && document.getElementById('waiting').hidden`, 15000, 'first mid-round round finished');
  await sleep(200);
  const round1Calls = sendCalls.map(c => c.seatId);
  check('mid-round: current round finishes with frozen lineup + invited snapshot', JSON.stringify(round1Calls) === JSON.stringify(['gemini', 'chatgpt', 'grok', 'doubao', 'deepseek', 'gemini']), JSON.stringify(round1Calls));
  const round1State = (await stored()).topics.find(t => t.id === 't1');
  check('mid-round: first round has 7 messages and no error rows', round1State.messages.length === 7 && !round1State.messages.some(m => m.role === 'error') && !round1State.run, JSON.stringify({ count: round1State.messages.length, run: round1State.run }));
  await closeStatus();
  const nextStrip = await evaluate(`(function(){return {summary:document.getElementById('stripSummary').textContent, hostName:document.getElementById('hostName').textContent, note:!!document.getElementById('stripNote')};})()`);
  check('mid-round: after round, strip/topbar reflect new lineup (Doubao host, Claude in, ChatGPT out)', nextStrip.hostName === '豆包' && nextStrip.summary.includes('主持 豆包') && nextStrip.summary.includes('参会 5') && nextStrip.summary.includes('主笔 Gemini') && nextStrip.note === false, JSON.stringify(nextStrip));

  sendCalls.length = 0;
  sendDelay = 40;
  await typeDraft('第二轮用新阵容');
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitRoundEnd(15000);
  const round2Calls = sendCalls.map(c => c.seatId);
  check('mid-round: next round actually uses edited host/guests', JSON.stringify(round2Calls) === JSON.stringify(['doubao', 'gemini', 'grok', 'deepseek', 'claude', 'doubao']), JSON.stringify(round2Calls));
  const round2State = (await stored()).topics.find(t => t.id === 't1');
  check('mid-round: second round completes with new lineup and no errors', round2State.messages.length === 14 && !round2State.messages.some(m => m.role === 'error') && !round2State.run, JSON.stringify({ count: round2State.messages.length }));

  // =====================================================================
  // Phase 4: code block max-height with internal scrolling + full copy
  // =====================================================================
  resetMock();
  const codeLines = [];
  for (let i = 1; i <= 40; i++) codeLines.push('line ' + i + ' 这是一段很长的代码块内容，用来验证限高和内部滚动。');
  const codeMsg = '前言说明\n```\n' + codeLines.join('\n') + '\n```\n结尾说明';
  await seedAndReload(makeState({
    serious: true, hostId: 'gemini',
    topics: [{ id: 't1', name: '代码块', stamp: '', round: '', draft: '', messages: [
      { text: '给我一段长代码', ts: 1 },
      { seatId: 'gemini', role: 'summary', text: codeMsg, ts: 2 }
    ] }]
  }));
  const preInfo = await evaluate(`(function(){var p=document.querySelector('.snippet pre'); if(!p) return null; var cs=getComputedStyle(p); var r=p.getBoundingClientRect(); p.scrollTop=40; return {maxHeight:cs.maxHeight, overflowY:cs.overflowY, scrollHeight:p.scrollHeight, clientHeight:p.clientHeight, scrollTop:p.scrollTop, height:r.height};})()`);
  check('code block: limited height with internal scroll', !!preInfo && preInfo.maxHeight === '240px' && preInfo.overflowY === 'auto' && preInfo.scrollHeight > preInfo.clientHeight + 100 && preInfo.scrollTop > 0 && preInfo.height <= 262, JSON.stringify(preInfo));
  await evaluate(`document.querySelector('.snippet [data-copy]').click(); true;`);
  await waitFor(`window.__copiedTexts && window.__copiedTexts.length === 1`, 3000, 'code copy captured');
  const copied = await evaluate(`window.__copiedTexts[0]`);
  check('code block: copy copies the full code, not just visible part', copied.includes('line 1 ') && copied.includes('line 40 ') && copied.split('\n').length === 40, copied.slice(0, 40) + ' ... ' + copied.slice(-40));

  check('no page runtime errors / CSP errors', pageErrors.length === 0, pageErrors.join(' | ').slice(0, 600));

  const failed = results.filter(r => !r.ok);
  fs.writeFileSync(path.join(PROJ, 'tests', 'v140-acceptance.log'), results.map(r => (r.ok ? 'PASS ' : 'FAIL ') + r.name + (r.ok ? '' : ' — ' + r.detail)).join('\n') + `\nRESULT pass=${results.length - failed.length} fail=${failed.length}\n`);
  console.log(`\nRESULT pass=${results.length - failed.length} fail=${failed.length}`);
  if (failed.length) process.exitCode = 1;
}

let exitCode = 0;
try {
  await main();
} catch (e) {
  console.error('TEST HARNESS ERROR:', e && e.stack || e);
  console.error('PAGE ERRORS:', pageErrors.join(' | ').slice(0, 2000));
  exitCode = 2;
} finally {
  try { if (ws) ws.close(); } catch (e) {}
  try { if (chromeProc) chromeProc.kill('SIGKILL'); } catch (e) {}
  try { if (mockServer) mockServer.close(); } catch (e) {}
  try { if (staticServer) staticServer.close(); } catch (e) {}
  try { if (profileDir) fs.rmSync(profileDir, { recursive: true, force: true }); } catch (e) {}
  await sleep(200);
  process.exit(exitCode);
}
