#!/usr/bin/env python3
"""Build assets/office.html from the desktop office.html.

Only shell-level changes are made:
  1. Android WebView bridge shim (keeps the desktop chrome.webview message contract).
  2. Viewport meta + narrow-screen/touch CSS for phones.
  3. Mobile-only long-press bubble copy: raw message text hook on .msg-row, menu CSS/JS,
     copy toast. Desktop office.html is not modified.
The original core script, worker, DOM ids, and interface contracts are left untouched.
"""
from pathlib import Path

root = Path(__file__).resolve().parent.parent
src = (root / 'scripts' / 'office.desktop.html').read_text(encoding='utf-8')

old_viewport = '<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">'
new_viewport = '<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover">'
assert old_viewport in src
src = src.replace(old_viewport, new_viewport, 1)

css = r'''
    /* ---------- Android WebView 壳层适配（触屏 / 窄屏） ---------- */
    html { -webkit-text-size-adjust: 100%; text-size-adjust: 100%; }
    body { overscroll-behavior: none; -webkit-tap-highlight-color: transparent; }
    button, input, textarea { touch-action: manipulation; }
    @media (max-width: 640px) {
      .composer { padding-left: 10px; padding-right: 10px; padding-bottom: calc(12px + env(safe-area-inset-bottom, 0px)); }
      .input-row { gap: 6px; }
      .send-btn { padding: 0 14px; }
      .msg-body, .msg-row.me .msg-body { max-width: 84%; }
      .msg-row[data-kind="summary"] .msg-body { max-width: 92%; }
      .seat-fields { grid-template-columns: 1fr; }
      .mini-btn, .text-btn, .attempt button, .msg-body button { min-height: 36px; }
      .text-btn { padding: 0 7px; }
      .status-scroll { padding-bottom: 30px; }
      .topic-row { min-height: 50px; }
      .memory-input { min-height: 112px; }
    }
    /* ---------- 聊天气泡：长按复制 / 原生文字选择（仅 Android 壳层） ---------- */
    #messageList .bubble, #messageList .bubble * {
      -webkit-user-select: text; user-select: text; -webkit-touch-callout: default;
    }
    .bubble-copy-menu {
      position: fixed; z-index: 9999; left: 50%; bottom: calc(104px + env(safe-area-inset-bottom, 0px));
      transform: translateX(-50%); display: flex; align-items: center; gap: 8px;
      padding: 6px; border-radius: 999px; background: #1F2C3C; border: 1px solid #3A506A;
      box-shadow: 0 8px 26px rgba(0,0,0,.45); max-width: calc(100vw - 24px);
    }
    .bubble-copy-menu[hidden] { display: none !important; }
    .bubble-copy-menu button {
      height: 38px; padding: 0 18px; border-radius: 999px; border: 1px solid rgba(77,163,255,.55);
      background: rgba(77,163,255,.18); color: #DCEBFF; font-size: 14px; font-weight: 600; white-space: nowrap;
      touch-action: manipulation;
    }
    .bubble-copy-toast {
      position: fixed; z-index: 10000; left: 50%; bottom: calc(158px + env(safe-area-inset-bottom, 0px));
      transform: translate(-50%, 6px); opacity: 0; pointer-events: none;
      padding: 8px 16px; border-radius: 999px; background: rgba(11,17,25,.94); border: 1px solid #33485E;
      color: #E7EFF8; font-size: 13px; line-height: 18px; white-space: nowrap;
      transition: opacity .15s ease, transform .15s ease;
    }
    .bubble-copy-toast.show { opacity: 1; transform: translate(-50%, 0); }
'''
assert '  </style>' in src
src = src.replace('  </style>', css + '  </style>', 1)

# Mobile-only markup hook: carry exact raw message plain text on each message row
# so long-press copy works for my bubbles, all seven seats and error bubbles.
old_me = """'<div class="msg-row me" data-kind="me">' +"""
new_me = """'<div class="msg-row me" data-kind="me" data-msg-text="' + escapeHtml(msg.text) + '">' +"""
assert old_me in src
src = src.replace(old_me, new_me, 1)
old_seat = """'<div class="msg-row" data-kind="' + kind + '">' +"""
new_seat = """'<div class="msg-row" data-kind="' + kind + '" data-msg-text="' + escapeHtml(msg.text) + '">' +"""
assert old_seat in src
src = src.replace(old_seat, new_seat, 1)

bridge = r'''  <script>
  /* Android 壳层桥接：保留桌面端 chrome.webview 的收发契约，不改核心脚本。 */
  (function () {
    if (window.chrome && window.chrome.webview && window.chrome.webview.postMessage) return;
    window.__officeAndroidBridge = true;
    var listeners = [];
    window.chrome = window.chrome || {};
    window.chrome.webview = {
      addEventListener: function (type, fn) {
        if (type === 'message' && typeof fn === 'function') listeners.push(fn);
      },
      removeEventListener: function (type, fn) {
        if (type !== 'message') return;
        for (var i = listeners.length - 1; i >= 0; i--) if (listeners[i] === fn) listeners.splice(i, 1);
      },
      postMessage: function (obj) {
        window.OfficeBridge.postMessage(JSON.stringify(obj));
      }
    };
    window.__officeNativeReceive = function (payload) {
      var data = typeof payload === 'string' ? JSON.parse(payload) : payload;
      var copy = listeners.slice();
      for (var i = 0; i < copy.length; i++) {
        try { copy[i]({ data: data }); } catch (e) {}
      }
    };
    window.__officeHandleBack = function () {
      var status = document.getElementById('viewStatus');
      if (!status || status.hidden) return false;
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
      return true;
    };
  })();
  </script>
'''
marker = '  <script id="noteWorker" type="text/plain">'
assert marker in src
src = src.replace(marker, bridge + marker, 1)

copy_script = r'''  <script>
  /* Android 壳层：聊天气泡长按弹出「复制整条消息」，同时保留原生长按选词/拖选复制。 */
  (function () {
    if (!window.__officeAndroidBridge) return;
    var menu = null, toast = null, toastTimer = null, activeBubble = null;
    var pressTimer = null, pressFired = false, startX = 0, startY = 0, pressBubble = null, lastShow = 0, menuShownAt = 0;

    function ensureUi() {
      if (!menu) {
        menu = document.createElement('div');
        menu.className = 'bubble-copy-menu';
        menu.hidden = true;
        menu.setAttribute('role', 'menu');
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.textContent = '复制整条消息';
        btn.setAttribute('role', 'menuitem');
        btn.addEventListener('click', function (ev) {
          ev.preventDefault();
          ev.stopPropagation();
          var b = activeBubble;
          hideMenu();
          if (b && b.isConnected) copyBubble(b);
        });
        menu.appendChild(btn);
        document.body.appendChild(menu);
      }
      if (!toast) {
        toast = document.createElement('div');
        toast.className = 'bubble-copy-toast';
        toast.setAttribute('role', 'status');
        toast.setAttribute('aria-live', 'polite');
        toast.textContent = '已复制';
        document.body.appendChild(toast);
      }
    }
    function bubbleText(bubble) {
      var row = bubble && bubble.closest ? bubble.closest('.msg-row') : null;
      if (row) {
        var raw = row.getAttribute('data-msg-text');
        if (raw !== null) return raw;
      }
      var clone = bubble.cloneNode(true);
      var btns = clone.querySelectorAll('button');
      for (var i = 0; i < btns.length; i++) btns[i].parentNode.removeChild(btns[i]);
      return (clone.innerText || clone.textContent || '').trim();
    }
    function showToast(text) {
      ensureUi();
      toast.textContent = text || '已复制';
      toast.classList.add('show');
      clearTimeout(toastTimer);
      toastTimer = setTimeout(function () { toast.classList.remove('show'); }, 1500);
    }
    function fallbackCopy(text) {
      var ta = document.createElement('textarea');
      ta.value = text;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.left = '-9999px';
      ta.style.top = '0';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      var ok = false;
      try {
        ta.focus();
        ta.select();
        ta.setSelectionRange(0, ta.value.length);
        ok = document.execCommand('copy');
      } catch (e) { ok = false; }
      document.body.removeChild(ta);
      return ok;
    }
    function copyText(text, done) {
      var finished = false;
      function finish(ok) { if (!finished) { finished = true; done(!!ok); } }
      try {
        if (navigator.clipboard && navigator.clipboard.writeText) {
          navigator.clipboard.writeText(text).then(
            function () { finish(true); },
            function () { finish(fallbackCopy(text)); }
          );
          return;
        }
      } catch (e) {}
      finish(fallbackCopy(text));
    }
    function copyBubble(bubble) {
      var text = bubbleText(bubble);
      try { window.getSelection && window.getSelection().removeAllRanges(); } catch (e) {}
      copyText(text, function (ok) {
        showToast(ok ? '已复制' : '复制失败，请长按选中文字复制');
      });
    }
    function hideMenu() {
      if (menu) menu.hidden = true;
      activeBubble = null;
    }
    function showMenu(bubble) {
      if (!bubble || !bubble.isConnected) return;
      ensureUi();
      activeBubble = bubble;
      menuShownAt = Date.now();
      menu.hidden = false;
    }
    function cancelPress() {
      if (pressTimer) { clearTimeout(pressTimer); pressTimer = null; }
      pressFired = false;
      pressBubble = null;
    }
    document.addEventListener('touchstart', function (ev) {
      if (ev.touches && ev.touches.length !== 1) { cancelPress(); return; }
      var t = ev.target && ev.target.closest ? ev.target.closest('#messageList .bubble') : null;
      if (!t) return;
      cancelPress();
      pressBubble = t;
      startX = ev.touches[0].clientX;
      startY = ev.touches[0].clientY;
      pressTimer = setTimeout(function () {
        pressTimer = null;
        pressFired = true;
      }, 480);
    }, { passive: true });
    document.addEventListener('touchmove', function (ev) {
      if (!pressBubble || !ev.touches || !ev.touches[0]) return;
      if (Math.abs(ev.touches[0].clientX - startX) > 10 || Math.abs(ev.touches[0].clientY - startY) > 10) {
        cancelPress();
        hideMenu();
      }
    }, { passive: true });
    document.addEventListener('touchend', function () {
      if (!pressBubble) return;
      var b = pressBubble, longPress = pressFired;
      if (pressTimer) { clearTimeout(pressTimer); pressTimer = null; }
      pressFired = false;
      pressBubble = null;
      if (!longPress) return;
      if (Date.now() - lastShow < 350) return;
      lastShow = Date.now();
      showMenu(b);
    }, { passive: true });
    document.addEventListener('touchcancel', function () { cancelPress(); }, { passive: true });
    document.addEventListener('contextmenu', function (ev) {
      var b = ev.target && ev.target.closest ? ev.target.closest('#messageList .bubble') : null;
      if (!b) return;
      if (Date.now() - lastShow < 600) return;
      lastShow = Date.now();
      showMenu(b);
    }, { passive: true });
    document.addEventListener('click', function (ev) {
      if (!menu || menu.hidden) return;
      if (Date.now() - menuShownAt < 450) return;
      if (ev.target && ev.target.closest && ev.target.closest('.bubble-copy-menu')) return;
      hideMenu();
    }, true);
    document.addEventListener('scroll', function () { hideMenu(); }, true);
    window.addEventListener('resize', hideMenu);
    window.addEventListener('blur', hideMenu);
  })();
  </script>
'''
assert '</body>' in src
src = src.replace('</body>', copy_script + '</body>', 1)

# Mobile-only wording: when the installed build is newer than the latest GitHub
# release, "已是最新" should show the installed version, not the older release tag.
old_latest_ui = "setUpdateStatus('已是最新版本 v'+(r.latest||r.current||''),false);"
new_latest_ui = "setUpdateStatus('已是最新版本 v'+(r.current||r.latest||''),false);"
assert old_latest_ui in src
src = src.replace(old_latest_ui, new_latest_ui, 1)

out = root / 'assets' / 'office.html'
out.write_text(src, encoding='utf-8')
print('wrote', out, len(src.encode('utf-8')), 'bytes')
