// Headless Chrome regression for the status-page balance card (DeepSeek / 豆包).
// No Android emulator, real API key or external network required: the native bridge is mocked in Node.
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const PROJ = process.env.OFFICE_PROJ || path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const BASE = process.env.OFFICE_TOOLCHAIN || path.resolve(PROJ, '../../toolchain');
const OUT = process.argv[2] || path.join(PROJ, 'build', 'balance-screenshots');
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
const results_ = results;

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.on('error', reject);
    s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
  });
}

// ---------- static page + mock bridge ----------
const seats = {
  chatgpt: { model: 'gpt-test', key: '•••• 0001', url: '' },
  gemini: { model: 'gemini-test', key: '•••• 0002', url: '' },
  grok: { model: 'grok-test', key: '•••• 0003', url: '' },
  doubao: { model: 'doubao-test', key: '•••• 0004', url: '' },
  deepseek: { model: 'deepseek-chat', key: '•••• 0005', url: '' },
  claude: { model: 'claude-opus-4-8', key: '•••• 0006', url: '' }
};
const balancePlan = {};
const balanceCalls = [];
const saveCalls = [];
function defaultBalance(seat) {
  if (seat === 'deepseek') return { balance: 'CNY 110.00' };
  if (seat === 'doubao') return { balance: '未知', reason: '官方无 API Key 余额接口' };
  return { balance: '未知' };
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

async function startMockBridge() {
  mockServer = http.createServer(async (req, res) => {
    try {
      const u = new URL(req.url, 'http://127.0.0.1');
      if (u.pathname === '/control' && req.method === 'POST') {
        const p = await readJson(req);
        if (p.action === 'plan') {
          balancePlan[p.seat] = { result: p.result, delayMs: p.delayMs || 0 };
        } else if (p.action === 'clearPlans') {
          for (const k of Object.keys(balancePlan)) delete balancePlan[k];
        } else if (p.action === 'clearCalls') {
          balanceCalls.length = 0;
        }
        sendJson(res, 200, { ok: true });
        return;
      }
      if (u.pathname === '/bridge' && req.method === 'POST') {
        const q = await readJson(req);
        const seq = q.seq || 0, action = q.action || '', seatId = q.seatId || '';
        let result = null;
        if (action === 'load') {
          result = seats[seatId] ? { ...seats[seatId] } : {};
        } else if (action === 'save') {
          const old = seats[seatId] || { model: '', key: '', url: '' };
          const model = String(q.model || '').trim();
          const url = String(q.url || '').trim().replace(/\/+$/, '');
          const key = String(q.key || '').trim() || old.key;
          saveCalls.push({ seatId, model, url, keyProvided: !!String(q.key || '').trim() });
          seats[seatId] = { model, key, url };
          result = { ...seats[seatId] };
        } else if (action === 'clear') {
          seats[seatId] = { model: '', key: '', url: '' };
          result = { ...seats[seatId] };
        } else if (action === 'balance') {
          balanceCalls.push({ seatId, at: Date.now() });
          const plan = balancePlan[seatId] || {};
          if (plan.delayMs) await sleep(plan.delayMs);
          result = Object.prototype.hasOwnProperty.call(plan, 'result') ? plan.result : defaultBalance(seatId);
        } else {
          result = {};
        }
        sendJson(res, 200, { seq, result });
        return;
      }
      res.writeHead(404); res.end('not found');
    } catch (e) {
      sendJson(res, 500, { error: String(e && e.message || e) });
    }
  });
  await new Promise((resolve, reject) => { mockServer.once('error', reject); mockServer.listen(0, '127.0.0.1', resolve); });
  bridgePort = mockServer.address().port;
}
async function setPlan(seat, plan) {
  await fetch(`http://127.0.0.1:${bridgePort}/control`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ action: 'plan', seat, result: plan.result, delayMs: plan.delayMs || 0 }) });
}
async function clearPlans() {
  await fetch(`http://127.0.0.1:${bridgePort}/control`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ action: 'clearPlans' }) });
}
async function clearCalls() {
  await fetch(`http://127.0.0.1:${bridgePort}/control`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ action: 'clearCalls' }) });
}
async function startStatic(port) {
  staticServer = http.createServer((req, res) => {
    try {
      const u = new URL(req.url, 'http://127.0.0.1');
      let rel = decodeURIComponent(u.pathname);
      if (rel === '/') rel = '/office.html';
      if (rel === '/favicon.ico') { res.writeHead(204); res.end(); return; }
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
  profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'office-balance-chrome-'));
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
async function setColorScheme(scheme) {
  await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }] });
  await waitFor(`document.documentElement.getAttribute('data-theme') === ${JSON.stringify(scheme)}`, 3000, 'theme ' + scheme);
  await sleep(120);
}
async function shotPair(base) {
  await setColorScheme('dark');
  await shot(base + '-深色.png');
  await setColorScheme('light');
  await shot(base + '-浅色.png');
  await setColorScheme('dark');
}
async function auditContrast(selectors) {
  return await evaluate(`(function(){
    var selectors = ${JSON.stringify(selectors)};
    function parse(s) { s = String(s || '').trim().toLowerCase(); if (s === 'transparent') return [0,0,0,0]; var m = /^rgba?\\(([^)]+)\\)$/.exec(s); if (!m) return [0,0,0,0]; var p = m[1].split(',').map(function(x){ return x.trim(); }); return [Number(p[0]), Number(p[1]), Number(p[2]), p.length > 3 ? Number(p[3]) : 1]; }
    function over(fg, bg) { var fa = fg[3], ba = bg[3], a = fa + ba * (1 - fa); if (a <= 0) return [0,0,0,0]; return [(fg[0]*fa + bg[0]*ba*(1-fa)) / a, (fg[1]*fa + bg[1]*ba*(1-fa)) / a, (fg[2]*fa + bg[2]*ba*(1-fa)) / a, a]; }
    function lum(c) { function ch(v){ v = v / 255; return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); } return 0.2126*ch(c[0]) + 0.7152*ch(c[1]) + 0.0722*ch(c[2]); }
    function effectiveBg(el) { var chain = []; for (var n = el; n && n.nodeType === 1; n = n.parentElement) chain.push(n); var bg = [0,0,0,0]; for (var i = chain.length - 1; i >= 0; i--) { var c = parse(getComputedStyle(chain[i]).backgroundColor); if (c[3] > 0) bg = over(c, bg); } if (bg[3] < 0.999) bg = over(bg, [255,255,255,1]); return bg; }
    var failures = [], checked = 0;
    selectors.forEach(function(sel){
      var els; try { els = Array.prototype.slice.call(document.querySelectorAll(sel)); } catch (e) { return; }
      els.forEach(function(el){
        var cs = getComputedStyle(el); if (cs.display === 'none' || cs.visibility === 'hidden' || el.hidden || Number(cs.opacity) === 0) return;
        var r = el.getBoundingClientRect(); if (r.width === 0 || r.height === 0) return;
        if (el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA' && !(el.textContent || '').trim()) return;
        var fg = parse(cs.color); if (fg[3] === 0) return;
        var bg = effectiveBg(el), fgSolid = over(fg, bg), l1 = lum(fgSolid), l2 = lum(bg);
        if (l1 < l2) { var t = l1; l1 = l2; l2 = t; }
        var ratio = (l1 + 0.05) / (l2 + 0.05);
        var disabledLike = !!el.disabled || Number(cs.opacity) < 0.9;
        var min = disabledLike ? 3.0 : 4.5;
        checked++;
        if (ratio < min) failures.push({ sel: sel, text: (el.textContent || '').trim().slice(0, 22), ratio: Math.round(ratio * 100) / 100, min: min, color: cs.color, bg: 'rgb(' + Math.round(bg[0]) + ',' + Math.round(bg[1]) + ',' + Math.round(bg[2]) + ')' });
      });
    });
    return { checked: checked, failures: failures };
  })()`);
}

async function main() {
  const webPort = await freePort();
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
    source: `window.OfficeBridge = { postMessage: function(raw) { window.__officeBridgeSend(String(raw)); } };`
  });
  await send('Emulation.setDeviceMetricsOverride', { width: VIEW_W, height: VIEW_H, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: VIEW_H });
  await send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
  await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: 'dark' }] });
  const loaded = once('Page.loadEventFired');
  await send('Page.navigate', { url: `http://127.0.0.1:${webPort}/office.html` });
  await loaded;
  await waitFor(`Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).length === 6 && Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).every(function (x) { return x.textContent.trim() !== ''; })`, 10000, 'initial config loads');
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'status view open');

  // ---------- initial state ----------
  check('version note is v1.4.0', await evaluate(`document.getElementById('versionNote').textContent === '智能体办公室 · v1.4.0'`));
  check('balance card shows DeepSeek and 豆包 rows', await evaluate(`(function(){var c=document.getElementById('balanceCard');return !!c && c.querySelector('#balanceCardTitle').textContent==='余额' && !!c.querySelector('[data-quota="deepseek"]') && !!c.querySelector('[data-quota="doubao"]');})()`));
  check('quota rows start unknown with manual refresh buttons', await evaluate(`document.getElementById('quota-deepseek').textContent==='余额 未知' && document.getElementById('quota-doubao').textContent==='余额 未知' && !document.querySelector('[data-quota-refresh="deepseek"]').disabled && !document.querySelector('[data-quota-refresh="doubao"]').disabled`));
  check('seat-card balances mirror initial unknown', await evaluate(`document.getElementById('bal-deepseek').textContent==='余额 未知' && document.getElementById('bal-doubao').textContent==='余额 未知'`));
  await shotPair('余额-初始');

  // ---------- DeepSeek manual refresh from balance card ----------
  await setPlan('deepseek', { result: { balance: 'CNY 110.00' }, delayMs: 450 });
  await clearCalls();
  await evaluate(`document.querySelector('[data-quota-refresh="deepseek"]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额查询中…' && document.getElementById('bal-deepseek').textContent==='余额查询中…'`, 2000, 'deepseek loading text synced');
  check('loading disables both DeepSeek refresh buttons', await evaluate(`document.querySelector('[data-quota-refresh="deepseek"]').disabled && document.querySelector('[data-refresh="deepseek"]').disabled`));
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额 CNY 110.00' && document.getElementById('bal-deepseek').textContent==='余额 CNY 110.00'`, 4000, 'deepseek CNY result synced');
  check('DeepSeek refresh shows CNY and re-enables buttons', await evaluate(`!document.querySelector('[data-quota-refresh="deepseek"]').disabled && !document.querySelector('[data-refresh="deepseek"]').disabled`));
  check('DeepSeek refresh called bridge once for deepseek', balanceCalls.length === 1 && balanceCalls[0].seatId === 'deepseek', JSON.stringify(balanceCalls));
  await shotPair('余额-DeepSeek-CNY');

  // ---------- manual refresh from the seat card stays in sync ----------
  await setPlan('deepseek', { result: { balance: 'CNY 110.00 · USD 5.50' } });
  await evaluate(`document.querySelector('#apiList [data-refresh="deepseek"]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额 CNY 110.00 · USD 5.50' && document.getElementById('bal-deepseek').textContent==='余额 CNY 110.00 · USD 5.50'`, 4000, 'seat refresh synced to balance card');
  check('seat-card DeepSeek refresh updates balance card with multi currency', balanceCalls.length === 2);

  // ---------- 豆包 stays unknown with reason, no crash ----------
  await clearCalls();
  await evaluate(`document.querySelector('[data-quota-refresh="doubao"]').click(); true;`);
  await waitFor(`document.getElementById('quota-doubao').textContent==='余额 未知 · 官方无 API Key 余额接口' && document.getElementById('bal-doubao').textContent==='余额 未知 · 官方无 API Key 余额接口'`, 4000, 'doubao unknown synced');
  check('豆包 displays unknown with official-API reason and stays usable', await evaluate(`!document.querySelector('[data-quota-refresh="doubao"]').disabled && !document.querySelector('[data-refresh="doubao"]').disabled`));
  check('豆包 refresh called bridge once for doubao', balanceCalls.length === 1 && balanceCalls[0].seatId === 'doubao', JSON.stringify(balanceCalls));
  await shotPair('余额-豆包-未知');

  // ---------- failure / empty result -> unknown, no stale reason ----------
  await setPlan('deepseek', { result: { balance: '未知', reason: '查询失败（HTTP 500）' } });
  await evaluate(`document.querySelector('[data-quota-refresh="deepseek"]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额 未知 · 查询失败（HTTP 500）' && document.getElementById('bal-deepseek').textContent==='余额 未知 · 查询失败（HTTP 500）'`, 4000, 'deepseek failure shown as unknown');
  check('DeepSeek failure shows unknown + reason without crashing', true);
  await setPlan('deepseek', { result: null });
  await evaluate(`document.querySelector('[data-quota-refresh="deepseek"]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额 未知' && document.getElementById('bal-deepseek').textContent==='余额 未知'`, 4000, 'deepseek null result -> unknown');
  check('DeepSeek null result resets to plain unknown', await evaluate(`!document.querySelector('[data-quota-refresh="deepseek"]').disabled`));

  // ---------- refresh-all also covers both rows and keeps legacy seats ----------
  await setPlan('deepseek', { result: { balance: 'CNY 42.00' } });
  await setPlan('doubao', { result: { balance: '未知', reason: '官方无 API Key 余额接口' } });
  await setPlan('chatgpt', { result: { balance: '$1.50' } });
  await setPlan('gemini', { result: { balance: '未知', reason: '未查到公开余额接口' } });
  await setPlan('grok', { result: { balance: '$9' } });
  await setPlan('claude', { result: { balance: '未知' } });
  await clearCalls();
  await evaluate(`document.getElementById('refreshAll').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额 CNY 42.00' && document.getElementById('quota-doubao').textContent==='余额 未知 · 官方无 API Key 余额接口' && document.getElementById('bal-chatgpt').textContent==='余额 $1.50' && document.getElementById('bal-gemini').textContent==='余额 未知 · 未查到公开余额接口' && document.getElementById('bal-grok').textContent==='余额 $9' && document.getElementById('bal-claude').textContent==='余额 未知'`, 5000, 'refreshAll results');
  check('refresh-all queries six seats (including DeepSeek/豆包) and skips nono', balanceCalls.length === 6 && ['chatgpt','gemini','grok','doubao','deepseek','claude'].every(id => balanceCalls.some(c => c.seatId === id)) && !balanceCalls.some(c => c.seatId === 'nono'), JSON.stringify(balanceCalls.map(c => c.seatId)));
  check('refresh-all re-enables button', await evaluate(`!document.getElementById('refreshAll').disabled`));

  // ---------- saving DeepSeek config resets both displays ----------
  await evaluate(`document.querySelector('[data-seat-card="deepseek"] [data-save]').click(); true;`);
  await waitFor(`document.getElementById('quota-deepseek').textContent==='余额 未知' && document.getElementById('bal-deepseek').textContent==='余额 未知'`, 4000, 'save resets deepseek balance');
  check('saving DeepSeek config resets balance card and seat balance', saveCalls.some(s => s.seatId === 'deepseek') && await evaluate(`!document.querySelector('[data-quota-refresh="deepseek"]').disabled`));

  // ---------- layout / theme contrast ----------
  const overflow = await evaluate(`(function(){var c=document.getElementById('balanceCard');return {sw:c.scrollWidth,cw:c.clientWidth,row:document.querySelector('[data-quota="doubao"]').scrollWidth,roww:document.querySelector('[data-quota="doubao"]').clientWidth};})()`);
  check('balance card has no horizontal overflow with long reason', overflow.sw <= overflow.cw + 1 && overflow.row <= overflow.roww + 1, JSON.stringify(overflow));
  await evaluate(`document.getElementById('statusScroll').scrollTop = 0; true;`);
  const selectors = ['#balanceCard .card-title', '#balanceCard .card-head .card-desc', '.quota-name', '.quota-val', '.quota-row .mini-btn', '#balanceCard .card-foot'];
  for (const scheme of ['light', 'dark']) {
    await setColorScheme(scheme);
    const audit = await auditContrast(selectors);
    check(`balance card contrast readable (${scheme})`, audit.checked >= 9 && audit.failures.length === 0, JSON.stringify({ checked: audit.checked, failures: audit.failures }));
  }
  await setColorScheme('dark');
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'status view reopen');
  await setColorScheme('light');
  check('light mode keeps balance card themed', await evaluate(`getComputedStyle(document.getElementById('balanceCard')).backgroundColor === 'rgb(255, 255, 255)'`));

  check('no page runtime errors / CSP errors', pageErrors.length === 0, pageErrors.join(' | ').slice(0, 600));
  const failed = results.filter(r => !r.ok);
  fs.writeFileSync(path.join(OUT, 'result.log'), results.map(r => (r.ok ? 'PASS ' : 'FAIL ') + r.name + (r.ok ? '' : ' — ' + r.detail)).join('\n') + `\nRESULT pass=${results.length - failed.length} fail=${failed.length}\n`);
  console.log(`\nRESULT pass=${results.length - failed.length} fail=${failed.length}`);
  if (failed.length) process.exitCode = 1;
}

let exitCode = 0;
try {
  await main();
} catch (e) {
  console.error('TEST HARNESS ERROR:', e && e.stack || e);
  exitCode = 2;
} finally {
  try { if (ws) ws.close(); } catch (e) {}
  try { if (chromeProc) chromeProc.kill('SIGKILL'); } catch (e) {}
  try { if (staticServer) staticServer.close(); } catch (e) {}
  try { if (mockServer) mockServer.close(); } catch (e) {}
  try { if (profileDir) fs.rmSync(profileDir, { recursive: true, force: true }); } catch (e) {}
  await sleep(200);
  process.exit(exitCode);
}
