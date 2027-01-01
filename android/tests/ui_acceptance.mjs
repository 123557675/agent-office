import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const PROJ = process.env.OFFICE_PROJ || path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const BASE = process.env.OFFICE_TOOLCHAIN || path.resolve(PROJ, '../../toolchain');
const OUT = process.argv[2] || path.join(PROJ, 'build', 'screenshots');
const CHROME = process.env.CHROME_PATH || path.join(BASE, 'chrome-linux64/chrome');
const JAVA = process.env.JAVA_PATH || path.join(BASE, 'jdk17/bin/java');
const VIEW_W = 393, VIEW_H = 874, DPR = 3;

fs.mkdirSync(OUT, { recursive: true });
const sleep = ms => new Promise(r => setTimeout(r, ms));
const results = [];
function check(name, ok, detail) {
  results.push({ name, ok: !!ok, detail: detail === undefined ? '' : String(detail) });
  console.log((ok ? 'PASS ' : 'FAIL ') + name + (ok || detail === undefined ? '' : ' — ' + detail));
}
function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.on('error', reject);
    s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
  });
}

let staticServer, javaProc, chromeProc, ws;
let profileDir = '';

async function startStatic(port) {
  staticServer = http.createServer((req, res) => {
    try {
      const u = new URL(req.url, 'http://127.0.0.1');
      let rel = decodeURIComponent(u.pathname);
      if (rel === '/' ) rel = '/office.html';
      if (rel === '/favicon.ico') { res.writeHead(204); res.end(); return; }
      const ok = rel === '/office.html' || /^\/avatars\/(chatgpt|deepseek|doubao|gemini|grok|nono|claude)\.png$/.test(rel);
      if (!ok) { res.writeHead(404, {'Content-Type':'text/plain'}); res.end('not found'); return; }
      const file = path.join(PROJ, 'assets', rel);
      const data = fs.readFileSync(file);
      const type = rel.endsWith('.html') ? 'text/html; charset=utf-8' : 'image/png';
      res.writeHead(200, { 'Content-Type': type, 'Content-Length': data.length, 'Cache-Control': 'no-store' });
      res.end(data);
    } catch (e) { res.writeHead(500); res.end('error'); }
  });
  await new Promise((resolve, reject) => { staticServer.once('error', reject); staticServer.listen(port, '127.0.0.1', resolve); });
}

async function startJava() {
  const bridgePort = await freePort();
  const apiPort = await freePort();
  javaProc = spawn(JAVA, ['-cp', `${PROJ}/tests/build:${PROJ}/tests/lib/json-20240303.jar`, 'com.agentoffice.app.UiMockServer', String(bridgePort), String(apiPort)], { stdio: ['ignore', 'pipe', 'pipe'] });
  let stderr = '';
  javaProc.stderr.on('data', d => { stderr += d.toString(); });
  await new Promise((resolve, reject) => {
    let buf = '';
    const timer = setTimeout(() => reject(new Error('java harness timeout: ' + stderr)), 15000);
    javaProc.stdout.on('data', d => {
      buf += d.toString();
      if (buf.includes('READY')) { clearTimeout(timer); resolve(); }
    });
    javaProc.on('exit', code => { clearTimeout(timer); reject(new Error('java exited ' + code + ': ' + stderr)); });
  });
  return { bridgePort, apiPort };
}

async function startChrome() {
  const cdpPort = await freePort();
  profileDir = fs.mkdtempSync(path.join(os.tmpdir(), 'office-chrome-'));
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
      const r = await fetch(`http://127.0.0.1:${cdpPort}/json/list`);
      const arr = await r.json();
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
}

// minimal CDP client
let nextId = 1;
const pending = new Map();
const handlers = new Map();
function setupWs() {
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
    const fn = p => { const list = handlers.get(method); const i = list.indexOf(fn); if (i >= 0) list.splice(i, 1); resolve(p); };
    on(method, fn);
  });
}

const pageErrors = [];
let bridgePort = 0;
async function evaluate(expression, awaitPromise = false) {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise });
  if (r.exceptionDetails) throw new Error('evaluate failed: ' + JSON.stringify(r.exceptionDetails.exception && r.exceptionDetails.exception.description || r.exceptionDetails));
  return r.result ? r.result.value : undefined;
}
async function waitFor(expression, timeout = 10000, label = 'condition') {
  const start = Date.now();
  let last;
  while (Date.now() - start < timeout) {
    try { last = await evaluate(expression); if (last) return last; } catch (e) { last = e.message; }
    await sleep(80);
  }
  throw new Error(`waitFor timeout (${label}): last=${last}`);
}
async function shot(name) {
  const r = await send('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
  const file = path.join(OUT, name);
  fs.writeFileSync(file, Buffer.from(r.data, 'base64'));
  console.log('SHOT ' + name);
}

async function longPressSelector(selector, index = 0, holdMs = 650) {
  await evaluate(`(function(){ var els=document.querySelectorAll(${JSON.stringify(selector)}); var el=els[${index}]; if(!el) throw new Error('longpress target missing: '+${JSON.stringify(selector)}); el.scrollIntoView({block:'center'}); return true; })()`);
  await sleep(180);
  const pt = await evaluate(`(function(){ var els=document.querySelectorAll(${JSON.stringify(selector)}); var r=els[${index}].getBoundingClientRect(); return {x: Math.round(r.left + Math.min(r.width/2, 60)), y: Math.round(r.top + Math.min(r.height/2, 24))}; })()`);
  await send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: pt.x, y: pt.y, id: 1, radiusX: 2, radiusY: 2, force: 1 }] });
  await sleep(holdMs);
  await send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  await sleep(150);
}
async function copiedCount() { return await evaluate(`window.__copiedTexts.length`); }
async function lastCopied() { return await evaluate(`window.__copiedTexts[window.__copiedTexts.length - 1]`); }
async function clickCopyMenuAndWait(prevCount) {
  await evaluate(`document.querySelector('.bubble-copy-menu button').click(); true;`);
  await waitFor(`window.__copiedTexts.length === ${prevCount + 1}`, 3000, 'clipboard captured');
}

async function main() {
  const webPort = await freePort();
  await startStatic(webPort);
  const ports = await startJava();
  bridgePort = ports.bridgePort;
  await startChrome();
  setupWs();

  on('Runtime.exceptionThrown', p => {
    const d = p.exceptionDetails;
    pageErrors.push('exception: ' + (d.exception && d.exception.description || d.text));
  });
  on('Runtime.consoleAPICalled', p => {
    if (p.type === 'error') pageErrors.push('console.error: ' + p.args.map(a => a.value || a.description || '').join(' '));
  });
  on('Log.entryAdded', p => {
    if (p.entry && p.entry.level === 'error') pageErrors.push('log: ' + p.entry.text);
  });
  on('Runtime.bindingCalled', async p => {
    if (p.name !== '__officeBridgeSend') return;
    try {
      const r = await fetch(`http://127.0.0.1:${bridgePort}/bridge`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, body: p.payload
      });
      if (r.status === 200) {
        const text = await r.text();
        const expr = `window.__officeNativeReceive(${JSON.stringify(text)}); true;`;
        await send('Runtime.evaluate', { expression: expr, contextId: p.executionContextId });
      }
    } catch (e) {
      pageErrors.push('bridge forward error: ' + e.message);
    }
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
  await send('Emulation.setDeviceMetricsOverride', {
    width: VIEW_W, height: VIEW_H, deviceScaleFactor: DPR, mobile: true, screenWidth: VIEW_W, screenHeight: VIEW_H
  });
  await send('Emulation.setTouchEmulationEnabled', { enabled: true, maxTouchPoints: 5 });
  await send('Emulation.setUserAgentOverride', {
    userAgent: 'Mozilla/5.0 (Linux; Android 15; 24129PN74C Build/AQ3A.240812.002; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36'
  });

  const loaded = once('Page.loadEventFired');
  await send('Page.navigate', { url: `http://127.0.0.1:${webPort}/office.html` });
  await loaded;

  // initial config loads from the native bridge
  await waitFor(`Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).length === 6 && Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).every(function (x) { return x.textContent.trim() !== ''; })`, 10000, 'initial config loads');
  await waitFor(`document.getElementById('hostName').textContent === 'Gemini'`, 3000, 'default host');
  await sleep(350);

  const layout = await evaluate(`(function(){
    var app=document.getElementById('app').getBoundingClientRect();
    var l=document.getElementById('messageList').getBoundingClientRect();
    var c=document.querySelector('.composer').getBoundingClientRect();
    return {w:innerWidth,h:innerHeight,appW:Math.round(app.width),appH:Math.round(app.height),listW:Math.round(l.width),composerBottom:Math.round(c.bottom),composerH:Math.round(c.height)};
  })()`);
  check('mobile viewport 393 CSS px', layout.w === 393, JSON.stringify(layout));
  check('empty chat initial state', await evaluate(`!!document.querySelector('#messageList .empty-state') && document.querySelectorAll('#messageList .msg-row').length === 0`));
  check('chat and status are separate full views', await evaluate(`!document.getElementById('viewChat').hidden && document.getElementById('viewStatus').hidden`));
  await shot('01-群聊页.png');

  // open status page and configure seats through the real UI
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden && document.getElementById('viewChat').hidden`, 3000, 'status view open');
  await sleep(350);

  async function configureSeat(id, model, key) {
    await evaluate(`(function(){
      var card=document.querySelector('[data-seat-card="${id}"]');
      var m=card.querySelector('#model-${id}'), k=card.querySelector('#key-${id}'), u=card.querySelector('#url-${id}');
      if(!m||!k||!u) throw new Error('missing fields ${id}');
      if(${JSON.stringify(model)}!==null){ m.value=${JSON.stringify(model)}; m.dispatchEvent(new Event('input',{bubbles:true})); }
      k.value=${JSON.stringify(key)}; k.dispatchEvent(new Event('input',{bubbles:true}));
      u.value=''; u.dispatchEvent(new Event('input',{bubbles:true}));
      return true;
    })()`);
    await evaluate(`document.querySelector('[data-seat-card="${id}"] [data-save]').click(); true;`);
    await waitFor(`(function(){ var c=document.querySelector('[data-seat-card="${id}"]'); var h=c.querySelector('[role=status]').textContent; return h.indexOf('已加密保存')===0 && !c.querySelector('[data-save]').disabled; })()`, 8000, 'save ' + id);
  }

  // Claude seat: default model name, blank url, guest switch, host pill disabled before key
  check('Claude seat card exists with avatar', await evaluate(`(function(){var c=document.querySelector('[data-seat-card="claude"]'); return !!c && !!c.querySelector('img.avatar-mini') && c.querySelector('img.avatar-mini').getAttribute('src')==='/avatars/claude.png';})()`));
  check('Claude default model is claude-opus-4-8 and url is blank', await evaluate(`document.querySelector('#model-claude').value === 'claude-opus-4-8' && document.querySelector('#url-claude').value === ''`));
  check('Claude guest toggle exists and defaults off', await evaluate(`!!document.querySelector('[data-seat-card="claude"] [data-guest]') && document.querySelector('[data-seat-card="claude"] [data-guest]').getAttribute('aria-checked') === 'false'`));
  check('Claude host pill disabled before key', await evaluate(`document.querySelector('#hostPills [data-host-id="claude"]').disabled === true`));

  // Update card: version from native, check update, download error handling (mock bridge)
  check('update card visible on Android bridge with version', await evaluate(`(function(){return !document.getElementById('updateCard').hidden && document.getElementById('appVersion').textContent === 'v1.1.1' && document.getElementById('versionNote').textContent === '智能体办公室 · v1.1.1';})()`));
  await evaluate(`document.getElementById('checkUpdateBtn').click(); true;`);
  await waitFor(`document.getElementById('updateStatus').textContent.indexOf('发现新版本 v9.9.9') >= 0 && !document.getElementById('downloadUpdateBtn').hidden && !document.getElementById('checkUpdateBtn').disabled`, 5000, 'update found');
  check('update found shows latest version and download button', await evaluate(`document.getElementById('downloadUpdateBtn').textContent === '下载并安装 v9.9.9' && document.getElementById('updateStatus').textContent.indexOf('当前 v1.1.1') >= 0`));
  await evaluate(`document.getElementById('downloadUpdateBtn').click(); true;`);
  await waitFor(`document.getElementById('updateStatus').textContent.indexOf('测试环境不下载 APK') >= 0 && !document.getElementById('downloadUpdateBtn').disabled`, 5000, 'download error shown');
  check('download failure shows message without crash', await evaluate(`document.getElementById('updateStatus').classList.contains('warn') && document.getElementById('updateStatus').textContent === '测试环境不下载 APK'`));
  await evaluate(`document.getElementById('checkUpdateBtn').click(); true;`);
  await waitFor(`document.getElementById('updateStatus').textContent.indexOf('发现新版本 v9.9.9') >= 0 && !document.getElementById('downloadUpdateBtn').hidden`, 5000, 'update found again');
  await sleep(200);
  await evaluate(`(function(){var s=document.getElementById('statusScroll'); var el=document.querySelector('[data-seat-card="claude"]'); s.scrollTop += el.getBoundingClientRect().top - s.getBoundingClientRect().top - 12; return true;})()`);
  await sleep(350);
  await shot('03b-Claude与检查更新.png');
  await evaluate(`document.getElementById('statusScroll').scrollTop = 0; true;`);
  await sleep(250);

  await configureSeat('chatgpt', 'gpt-5.2', 'sk-test-chatgpt-0001');
  await configureSeat('gemini', 'gemini-3.5-flash-lite', 'sk-test-gemini-0002');
  await configureSeat('grok', 'grok-4.7', 'sk-test-grok-0003');
  await configureSeat('doubao', 'doubao-seed-2-1-lite-260915', 'sk-test-doubao-0004');
  await configureSeat('deepseek', 'deepseek-v4-pro', 'sk-test-deepseek-0005');
  await configureSeat('claude', null, 'sk-test-claude-0006');
  check('Claude saved with default model', await evaluate(`document.querySelector('#model-claude').value === 'claude-opus-4-8' && document.querySelector('[data-seat-card="claude"] .key-badge').textContent === '已配置' && !document.querySelector('[data-seat-card="claude"] [data-clear]').hidden`));
  check('Claude host pill disabled until guest invited', await evaluate(`document.querySelector('#hostPills [data-host-id="claude"]').disabled === true`));

  // ChatGPT special guest on
  await evaluate(`document.querySelector('[data-seat-card="chatgpt"] [data-guest]').click(); true;`);
  check('ChatGPT guest toggle on', await evaluate(`document.querySelector('[data-seat-card="chatgpt"] [data-guest]').getAttribute('aria-checked') === 'true'`));
  check('API fields single column on narrow screen', await evaluate(`getComputedStyle(document.querySelector('[data-seat-card="gemini"] .seat-fields')).gridTemplateColumns.split(' ').length === 1`));
  check('Nono clone note shown', await evaluate(`document.getElementById('nonoStatus').textContent.indexOf('复用 DeepSeek 官方 API') >= 0`));

  // choose Nono as host
  await waitFor(`!document.querySelector('#hostPills [data-host-id="nono"]').disabled`, 3000, 'nono host enabled');
  await evaluate(`document.querySelector('#hostPills [data-host-id="nono"]').click(); true;`);
  await waitFor(`document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id') === 'nono'`, 3000, 'nono host active');
  const orderText = await evaluate(`document.getElementById('order').textContent`);
  check('turn order includes all six seats with Nono host', orderText.replace(/\s+/g, ' ').indexOf('诺诺 开场 → ChatGPT → Gemini → Grok → 豆包 → DeepSeek → 诺诺 总结') >= 0, orderText);
  await evaluate(`document.getElementById('statusScroll').scrollTop = 0; true;`);
  await sleep(350);
  await shot('02-状态页-上.png');

  // mid API screenshot (Nono clone card + last seats)
  await evaluate(`(function(){ var s=document.getElementById('statusScroll'); var el=document.querySelector('.seat-card.nono'); s.scrollTop += el.getBoundingClientRect().top - s.getBoundingClientRect().top - 90; return true; })()`);
  await sleep(350);
  await shot('03-状态页-API与诺诺.png');

  await evaluate(`(function(){ var s=document.getElementById('statusScroll'); s.scrollTop = s.scrollHeight; return true; })()`);
  await sleep(350);
  await shot('04-状态页-下.png');

  // back to chat and run a real casual round
  await evaluate(`document.getElementById('closeStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewChat').hidden && document.getElementById('viewStatus').hidden`, 3000, 'chat view restored');
  const question1 = '我们决定下周三办部门分享会，30 分钟；请记住：回答时先说结论。帮我们定个主题和提纲。';
  await evaluate(`(function(){ var i=document.getElementById('messageInput'); i.value=${JSON.stringify(question1)}; i.dispatchEvent(new Event('input',{bubbles:true})); return true; })()`);
  check('send enabled with text', await evaluate(`!document.getElementById('sendBtn').disabled`));
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`document.querySelectorAll('#messageList .msg-row').length === 8 && document.getElementById('sendBtn').textContent === '发送' && document.getElementById('waiting').hidden`, 20000, 'casual round finish');
  const casualState = await evaluate(`(function(){
    return {
      rows: document.querySelectorAll('#messageList .msg-row').length,
      me: document.querySelectorAll('#messageList .msg-row.me').length,
      host: document.querySelectorAll('#messageList .msg-row[data-kind="host"]').length,
      talk: document.querySelectorAll('#messageList .msg-row[data-kind="talk"]').length,
      summary: document.querySelectorAll('#messageList .msg-row[data-kind="summary"]').length,
      error: document.querySelectorAll('#messageList .msg-row[data-kind="error"]').length,
      nonoBadge: document.querySelectorAll('#messageList .nono-badge').length,
      texts: Array.from(document.querySelectorAll('#messageList .bubble')).map(function(b){return b.textContent.trim();})
    };
  })()`);
  check('casual round: 1 me + host + 5 discuss + summary', casualState.rows === 8 && casualState.me === 1 && casualState.host === 1 && casualState.talk === 5 && casualState.summary === 1 && casualState.error === 0, JSON.stringify({rows:casualState.rows,me:casualState.me,host:casualState.host,talk:casualState.talk,summary:casualState.summary,error:casualState.error}));
  check('casual replies are non-empty and not error', casualState.texts.length === 8 && casualState.texts.every(t => t.length > 5));
  check('casual summary is complete under 120-char limit', casualState.texts[7].indexOf('散会。') >= 0 && casualState.texts[7].length <= 120, casualState.texts[7].length + ' / ' + casualState.texts[7]);
  check('Nono non-person badge in chat', casualState.nonoBadge >= 2, casualState.nonoBadge);

  // ---------- bubble copy: my bubble + seat bubble + selection CSS + drag cancel ----------
  check('bubbles allow native text selection CSS', await evaluate(`(function(){ var b=document.querySelector('#messageList .bubble'); var s=getComputedStyle(b); return (s.userSelect || s.webkitUserSelect) === 'text'; })()`));
  let cc = await copiedCount();
  await longPressSelector('#messageList .msg-row.me .bubble', 0);
  check('long press my bubble shows copy menu', await evaluate(`!!document.querySelector('.bubble-copy-menu') && !document.querySelector('.bubble-copy-menu').hidden && document.querySelector('.bubble-copy-menu button').textContent.trim() === '复制整条消息'`));
  await clickCopyMenuAndWait(cc);
  const myCopied = await lastCopied();
  check('copy my bubble copies whole plain text + 已复制 toast', myCopied === question1 && await evaluate(`!!document.querySelector('.bubble-copy-toast.show') && document.querySelector('.bubble-copy-toast').textContent.trim() === '已复制'`), JSON.stringify(myCopied));
  await sleep(250);
  const hostText = await evaluate(`document.querySelector('#messageList .msg-row[data-kind="host"] .bubble').closest('.msg-row').getAttribute('data-msg-text')`);
  cc = await copiedCount();
  await longPressSelector('#messageList .msg-row[data-kind="host"] .bubble', 0);
  check('long press seat bubble shows copy menu', await evaluate(`!document.querySelector('.bubble-copy-menu').hidden`));
  await clickCopyMenuAndWait(cc);
  const seatCopied = await lastCopied();
  check('copy seat bubble copies whole plain text', seatCopied === hostText && hostText.length > 10, JSON.stringify({copied: seatCopied.slice(0, 30), len: hostText.length}));
  await sleep(250);
  // drag gesture (scroll / selection) must not trigger the copy menu
  const bpt = await evaluate(`(function(){ var r=document.querySelector('#messageList .msg-row[data-kind="host"] .bubble').getBoundingClientRect(); return {x: Math.round(r.left + 40), y: Math.round(r.top + 20)}; })()`);
  await send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: bpt.x, y: bpt.y, id: 1, radiusX: 2, radiusY: 2, force: 1 }] });
  await sleep(120);
  await send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: bpt.x + 5, y: bpt.y + 60, id: 1, radiusX: 2, radiusY: 2, force: 1 }] });
  await sleep(600);
  await send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
  await sleep(150);
  check('drag gesture does not trigger copy menu', await evaluate(`!document.querySelector('.bubble-copy-menu') || document.querySelector('.bubble-copy-menu').hidden`));

  // shared notebook worker should extract the two facts from the user's first message
  await waitFor(`/^[1-9]/.test(document.getElementById('noteCount').textContent)`, 5000, 'notes worker finished');
  const noteCount = await evaluate(`document.getElementById('noteCount').textContent`);
  check('shared notebook auto-extracted notes', /^[1-9]/.test(noteCount), noteCount);

  await evaluate(`document.getElementById('messageList').scrollTop = 0; true;`);
  await sleep(350);
  await shot('05-真跑一轮-上.png');
  await evaluate(`(function(){ var l=document.getElementById('messageList'); l.scrollTop=l.scrollHeight; return true; })()`);
  await sleep(350);
  await shot('06-真跑一轮-下.png');

  // serious round
  await evaluate(`document.getElementById('seriousToggle').click(); true;`);
  await waitFor(`document.getElementById('seriousToggle').getAttribute('aria-checked') === 'true' && !document.getElementById('seriousBanner').hidden`, 3000, 'serious mode on');
  const bannerText = await evaluate(`document.getElementById('seriousBanner').textContent.trim()`);
  check('serious banner text from desktop source', bannerText === '认真模式 · 主笔起草，后续审稿，主持定版', bannerText);
  check('casual reply footnote mode hint', (await evaluate(`document.getElementById('modeHint').textContent`)).indexOf('结构化输出') >= 0);
  const question2 = '把分享会提纲按 30 分钟排细一点，给出完整定版。';
  await evaluate(`(function(){ var i=document.getElementById('messageInput'); i.value=${JSON.stringify(question2)}; i.dispatchEvent(new Event('input',{bubbles:true})); return true; })()`);
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`document.querySelectorAll('#messageList .msg-row').length === 16 && document.getElementById('sendBtn').textContent === '发送' && document.getElementById('waiting').hidden`, 25000, 'serious round finish');
  const seriousState = await evaluate(`(function(){
    var duty=Array.from(document.querySelectorAll('#messageList .badge-duty')).map(function(x){return x.textContent;});
    return {
      rows: document.querySelectorAll('#messageList .msg-row').length,
      error: document.querySelectorAll('#messageList .msg-row[data-kind="error"]').length,
      duty: duty,
      summaryText: document.querySelectorAll('#messageList .msg-row[data-kind="summary"] .badge-summary')[1].textContent,
      banner: !document.getElementById('seriousBanner').hidden,
      lastText: Array.from(document.querySelectorAll('#messageList .bubble')).slice(-1)[0].textContent
    };
  })()`);
  check('serious round adds 8 messages, no errors', seriousState.rows === 16 && seriousState.error === 0, JSON.stringify({rows:seriousState.rows,error:seriousState.error}));
  check('serious duty badges: 1 主笔 + 4 审稿', seriousState.duty.filter(x => x === '主笔').length === 1 && seriousState.duty.filter(x => x === '审稿').length === 4, JSON.stringify(seriousState.duty));
  check('serious summary badge is 定版', seriousState.summaryText === '定版', seriousState.summaryText);

  // scroll to start of second round for screenshot
  await evaluate(`(function(){
    var l=document.getElementById('messageList'); var rows=document.querySelectorAll('#messageList .msg-row'); var el=rows[8];
    l.scrollTop += el.getBoundingClientRect().top - l.getBoundingClientRect().top - 10; return true;
  })()`);
  await sleep(350);
  await shot('07-认真模式-上.png');
  await evaluate(`(function(){ var l=document.getElementById('messageList'); l.scrollTop=l.scrollHeight; return true; })()`);
  await sleep(350);
  await shot('08-认真模式-定版.png');

  // persistence + no key in localStorage
  const lsCheck = await evaluate(`(function(){
    var raw=localStorage.getItem('office-app-v1-state')||'';
    return {
      len: raw.length,
      hasChatKey: raw.indexOf('sk-test-chatgpt') >= 0,
      hasGemKey: raw.indexOf('sk-test-gemini') >= 0,
      hasPlainKeyField: raw.indexOf('"key"') >= 0,
      hasMessages: raw.indexOf('把分享会提纲按 30 分钟排细一点') >= 0
    };
  })()`);
  check('localStorage has chat state but no API keys', lsCheck.len > 1000 && !lsCheck.hasChatKey && !lsCheck.hasGemKey && !lsCheck.hasPlainKeyField, JSON.stringify(lsCheck));
  check('localStorage persists messages', lsCheck.hasMessages);

  const reloaded = once('Page.loadEventFired');
  await send('Page.reload', { ignoreCache: true });
  await reloaded;
  await waitFor(`Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).length === 6 && Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).every(function (x) { return x.textContent.trim() !== ''; })`, 10000, 'config loads after reload');
  await waitFor(`document.querySelectorAll('#messageList .msg-row').length === 16`, 5000, 'messages restored after reload');
  const afterReload = await evaluate(`(function(){
    return {
      host: document.getElementById('hostName').textContent,
      serious: document.getElementById('seriousToggle').getAttribute('aria-checked'),
      banner: !document.getElementById('seriousBanner').hidden,
      rows: document.querySelectorAll('#messageList .msg-row').length,
      notes: document.getElementById('noteCount').textContent,
      keyValue: document.getElementById('key-gemini').value,
      keyPlaceholder: document.getElementById('key-gemini').placeholder,
      claudeKeyPlaceholder: document.getElementById('key-claude').placeholder,
      claudeModel: document.getElementById('model-claude').value,
      okBadges: document.querySelectorAll('#apiList .key-badge.ok').length,
      guest: document.querySelector('[data-seat-card="chatgpt"] [data-guest]').getAttribute('aria-checked'),
      claudeGuest: document.querySelector('[data-seat-card="claude"] [data-guest]').getAttribute('aria-checked')
    };
  })()`);
  check('reload restores host/Nono, serious mode, messages, notes', afterReload.host === '诺诺（非本人）' && afterReload.serious === 'true' && afterReload.banner === true && afterReload.rows === 16 && /^[1-9]/.test(afterReload.notes), JSON.stringify(afterReload));
  check('reload restores API config as masked only', afterReload.keyValue === '' && afterReload.keyPlaceholder.indexOf('••••') === 0 && afterReload.claudeKeyPlaceholder.indexOf('••••') === 0 && afterReload.claudeModel === 'claude-opus-4-8' && afterReload.okBadges === 6 && afterReload.guest === 'true' && afterReload.claudeGuest === 'false', JSON.stringify(afterReload));

  // shared notebook survives reload
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'status view open after reload');
  await evaluate(`(function(){ var s=document.getElementById('statusScroll'); var el=document.getElementById('memoryCard'); s.scrollTop += el.getBoundingClientRect().top - s.getBoundingClientRect().top - 10; return true; })()`);
  await sleep(350);
  const noteFacts = await evaluate(`Array.from(document.querySelectorAll('#noteList .memo-fact')).map(function(x){return x.textContent;})`);
  check('shared notebook notes restored after reload', noteFacts.length >= 2 && noteFacts.join(' | ').indexOf('先说结论') >= 0, JSON.stringify(noteFacts));
  await shot('09-共享笔记本-重启后.png');

  // ---------- Claude invited: host in casual round ----------
  await evaluate(`document.querySelector('[data-seat-card="claude"] [data-guest]').click(); true;`);
  await waitFor(`document.querySelector('[data-seat-card="claude"] [data-guest]').getAttribute('aria-checked') === 'true' && !document.querySelector('#hostPills [data-host-id="claude"]').disabled`, 3000, 'claude invited');
  await evaluate(`document.querySelector('#hostPills [data-host-id="claude"]').click(); true;`);
  await waitFor(`document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id') === 'claude'`, 3000, 'claude host active');
  const claudeOrder = await evaluate(`document.getElementById('order').textContent`);
  check('Claude host order includes all invited seats', claudeOrder.replace(/\s+/g, ' ').indexOf('Claude 开场 → ChatGPT → Gemini → Grok → 豆包 → DeepSeek → Claude 总结') >= 0, claudeOrder);
  await evaluate(`document.getElementById('closeStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewChat').hidden`, 3000, 'chat view before claude host round');
  const seriousNow = await evaluate(`document.getElementById('seriousToggle').getAttribute('aria-checked') === 'true'`);
  if (seriousNow) await evaluate(`document.getElementById('seriousToggle').click(); true;`);
  await evaluate(`(function(){ var i=document.getElementById('messageInput'); i.value='Claude 当主持试一轮：分享会怎么排？'; i.dispatchEvent(new Event('input',{bubbles:true})); return true; })()`);
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`document.querySelectorAll('#messageList .msg-row').length === 24 && document.getElementById('sendBtn').textContent === '发送' && document.getElementById('waiting').hidden`, 25000, 'claude host casual round finish');
  const claudeHostState = await evaluate(`(function(){
    var rows=Array.from(document.querySelectorAll('#messageList .msg-row'));
    var round=rows.slice(16);
    return {
      rows: rows.length,
      error: document.querySelectorAll('#messageList .msg-row[data-kind="error"]').length,
      hostName: document.getElementById('hostName').textContent,
      names: round.map(function(r){var n=r.querySelector('.msg-name');return n?n.textContent.trim():'我';}),
      hostCount: round.filter(function(r){return r.getAttribute('data-kind')==='host';}).length,
      summaryCount: round.filter(function(r){return r.getAttribute('data-kind')==='summary';}).length,
      talkCount: round.filter(function(r){return r.getAttribute('data-kind')==='talk';}).length
    };
  })()`);
  check('Claude can host a casual round (1 me + host + 5 discuss + summary)', claudeHostState.rows === 24 && claudeHostState.error === 0 && claudeHostState.hostName === 'Claude' && claudeHostState.hostCount === 1 && claudeHostState.talkCount === 5 && claudeHostState.summaryCount === 1, JSON.stringify(claudeHostState));
  check('Claude host replies appear in round', claudeHostState.names.filter(function(n){return n === 'Claude';}).length === 2 && claudeHostState.names.indexOf('Claude') === 1 && claudeHostState.names[claudeHostState.names.length - 1] === 'Claude', JSON.stringify(claudeHostState.names));

  // ---------- Claude as 主笔 in serious mode ----------
  // Clear the other discussants' configs through the real bridge so Claude is the first eligible discussant.
  for (const id of ['chatgpt', 'grok', 'doubao', 'deepseek']) {
    await evaluate(`window.OfficeBridge.postMessage(JSON.stringify({seq:9000,action:'clear',seatId:${JSON.stringify(id)},message:{}})); true;`);
    await sleep(180);
  }
  await sleep(300);
  const reloaded2 = once('Page.loadEventFired');
  await send('Page.reload', { ignoreCache: true });
  await reloaded2;
  await waitFor(`Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).length === 6 && Array.from(document.querySelectorAll('#apiList .seat-card [role=status]')).every(function (x) { return x.textContent.trim() !== ''; })`, 10000, 'config loads after clearing');
  check('only Gemini and Claude remain configured', await evaluate(`document.querySelectorAll('#apiList .key-badge.ok').length === 2 && document.querySelector('[data-seat-card="claude"] [data-guest]').getAttribute('aria-checked') === 'true'`));
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'status view for claude writer test');
  await evaluate(`document.querySelector('#hostPills [data-host-id="gemini"]').click(); true;`);
  await waitFor(`document.querySelector('#hostPills .host-pill.is-active').getAttribute('data-host-id') === 'gemini'`, 3000, 'gemini host for claude writer');
  const claudeWriterOrder = await evaluate(`document.getElementById('order').textContent`);
  check('Claude is first discussant when only eligible discussant', claudeWriterOrder.replace(/\s+/g, ' ').indexOf('Gemini 开场 → Claude → Gemini 总结') >= 0, claudeWriterOrder);
  await evaluate(`document.getElementById('closeStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewChat').hidden`, 3000, 'chat view for claude writer');
  const seriousNow2 = await evaluate(`document.getElementById('seriousToggle').getAttribute('aria-checked') === 'true'`);
  if (!seriousNow2) await evaluate(`document.getElementById('seriousToggle').click(); true;`);
  await waitFor(`document.getElementById('seriousToggle').getAttribute('aria-checked') === 'true' && document.getElementById('seriousBanner').hidden === false`, 3000, 'serious on for claude writer');
  await evaluate(`(function(){ var i=document.getElementById('messageInput'); i.value='请按认真模式把分享会提纲写细。'; i.dispatchEvent(new Event('input',{bubbles:true})); return true; })()`);
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`document.querySelectorAll('#messageList .msg-row').length === 28 && document.getElementById('sendBtn').textContent === '发送' && document.getElementById('waiting').hidden`, 25000, 'claude writer serious round finish');
  const claudeWriterState = await evaluate(`(function(){
    var rows=Array.from(document.querySelectorAll('#messageList .msg-row'));
    var round=rows.slice(24);
    var claudeRow=round.filter(function(r){var n=r.querySelector('.msg-name');return n&&n.textContent.trim()==='Claude';})[0];
    var duty=round.map(function(r){var b=r.querySelector('.badge-duty');return b?b.textContent.trim():'';}).filter(Boolean);
    return {
      rows: rows.length,
      error: document.querySelectorAll('#messageList .msg-row[data-kind="error"]').length,
      roundRoles: round.map(function(r){return r.getAttribute('data-kind');}),
      claudeBadge: claudeRow?claudeRow.querySelector('.badge-duty')?claudeRow.querySelector('.badge-duty').textContent.trim():'':'missing',
      duty: duty,
      summaryBadge: round[round.length-1].querySelector('.badge-summary')?round[round.length-1].querySelector('.badge-summary').textContent.trim():'',
      claudeText: claudeRow?claudeRow.querySelector('.bubble').textContent.trim():''
    };
  })()`);
  check('Claude is 主笔 in serious mode (host + 主笔 + 定版)', claudeWriterState.rows === 28 && claudeWriterState.error === 0 && claudeWriterState.claudeBadge === '主笔' && claudeWriterState.duty.length === 1 && claudeWriterState.duty[0] === '主笔' && claudeWriterState.summaryBadge === '定版' && claudeWriterState.claudeText.indexOf('Claude 主笔初稿') >= 0, JSON.stringify({rows:claudeWriterState.rows,error:claudeWriterState.error,roles:claudeWriterState.roundRoles,claudeBadge:claudeWriterState.claudeBadge,duty:claudeWriterState.duty,summaryBadge:claudeWriterState.summaryBadge}));

  // ---------- Claude 主笔气泡含代码块：代码块一键复制仍可用；长按复制整条消息保留原始纯文本 ----------
  const claudeRowIdx = await evaluate(`Array.from(document.querySelectorAll('#messageList .msg-row')).findIndex(function(r){ return (r.getAttribute('data-msg-text') || '').indexOf('Claude 主笔初稿') === 0; })`);
  const codeMeta = await evaluate(`(function(){
    var rows=document.querySelectorAll('#messageList .msg-row');
    var row=rows[${claudeRowIdx}];
    var btn=row ? row.querySelector('.snippet button[data-copy]') : null;
    var code=row ? row.querySelector('.snippet code') : null;
    return {idx:${claudeRowIdx}, hasSnippet:!!(row&&row.querySelector('.snippet')), hasBtn:!!btn, btnText:btn?btn.textContent.trim():'', codeText:code?code.textContent:''};
  })()`);
  check('Claude 主笔 bubble renders code block with original copy button', codeMeta.idx === 26 && codeMeta.hasSnippet && codeMeta.hasBtn && codeMeta.btnText === '复制' && codeMeta.codeText.indexOf('主题：把 AI 接进日常工作流') >= 0, JSON.stringify(codeMeta));
  cc = await copiedCount();
  await evaluate(`document.querySelectorAll('#messageList .msg-row')[${claudeRowIdx}].querySelector('.snippet button[data-copy]').click(); true;`);
  await waitFor(`window.__copiedTexts.length === ${cc + 1}`, 3000, 'code block copied');
  await sleep(100);
  const codeCopied = await lastCopied();
  const codeBtnText = await evaluate(`document.querySelectorAll('#messageList .msg-row')[${claudeRowIdx}].querySelector('.snippet button[data-copy]').textContent.trim()`);
  check('code block one-click copy still works', codeCopied === codeMeta.codeText && codeBtnText === '已复制', JSON.stringify({codeCopied, codeBtnText}));
  await sleep(250);
  const claudeRaw = await evaluate(`document.querySelectorAll('#messageList .msg-row')[${claudeRowIdx}].getAttribute('data-msg-text')`);
  cc = await copiedCount();
  await longPressSelector('#messageList .msg-row .bubble', claudeRowIdx);
  check('long press Claude bubble shows copy menu', await evaluate(`!document.querySelector('.bubble-copy-menu').hidden`));
  await sleep(150);
  await shot('10-气泡长按复制菜单.png');
  await clickCopyMenuAndWait(cc);
  const claudeCopied = await lastCopied();
  check('copy Claude bubble copies entire raw plain text incl code fences', claudeCopied === claudeRaw && claudeCopied.indexOf('```') >= 0 && claudeCopied.indexOf('Claude 主笔初稿') === 0 && await evaluate(`!!document.querySelector('.bubble-copy-toast.show') && document.querySelector('.bubble-copy-toast').textContent.trim() === '已复制'`), JSON.stringify({len: claudeCopied.length, head: claudeCopied.slice(0, 24)}));
  await sleep(120);
  await shot('11-已复制提示.png');

  // ---------- error bubble copy ----------
  await evaluate(`document.getElementById('openStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewStatus').hidden`, 3000, 'status view for error test');
  await configureSeat('claude', 'claude-opus-4-8', 'sk-test-error');
  await evaluate(`document.getElementById('closeStatusBtn').click(); true;`);
  await waitFor(`!document.getElementById('viewChat').hidden`, 3000, 'chat view for error test');
  await evaluate(`(function(){ var i=document.getElementById('messageInput'); i.value='触发报错气泡复制测试'; i.dispatchEvent(new Event('input',{bubbles:true})); return true; })()`);
  await evaluate(`document.getElementById('sendBtn').click(); true;`);
  await waitFor(`document.querySelectorAll('#messageList .msg-row').length === 31 && document.querySelectorAll('#messageList .msg-row[data-kind="error"]').length === 1 && document.getElementById('sendBtn').textContent === '发送' && document.getElementById('waiting').hidden`, 25000, 'error round finish');
  const errRaw = await evaluate(`document.querySelector('#messageList .msg-row[data-kind="error"]').getAttribute('data-msg-text')`);
  check('error bubble carries title + detail plain text', errRaw.indexOf('Key 无效') === 0 && errRaw.indexOf('HTTP 401') > 0 && errRaw.indexOf('\n') > 0, JSON.stringify(errRaw.slice(0, 90)));
  cc = await copiedCount();
  await longPressSelector('#messageList .msg-row[data-kind="error"] .bubble', 0);
  check('long press error bubble shows copy menu', await evaluate(`!document.querySelector('.bubble-copy-menu').hidden`));
  await clickCopyMenuAndWait(cc);
  const errCopied = await lastCopied();
  check('copy error bubble copies title + detail plain text', errCopied === errRaw && errCopied.indexOf('HTTP 401') > 0 && errCopied.indexOf('\n') > 0, JSON.stringify(errCopied.slice(0, 90)));

  check('no page runtime errors / CSP errors', pageErrors.length === 0, pageErrors.join(' | ').slice(0, 500));

  const failed = results.filter(r => !r.ok);
  fs.writeFileSync(path.join(PROJ, 'tests', 'ui-acceptance.log'), results.map(r => (r.ok ? 'PASS ' : 'FAIL ') + r.name + (r.ok ? '' : ' — ' + r.detail)).join('\n') + `\nRESULT pass=${results.length - failed.length} fail=${failed.length}\n`);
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
  try { if (javaProc) javaProc.kill('SIGKILL'); } catch (e) {}
  try { if (staticServer) staticServer.close(); } catch (e) {}
  try { if (profileDir) fs.rmSync(profileDir, { recursive: true, force: true }); } catch (e) {}
  await sleep(200);
  process.exit(exitCode);
}
