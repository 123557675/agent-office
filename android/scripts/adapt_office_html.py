#!/usr/bin/env python3
"""Build assets/office.html from the desktop office.html.

Only shell-level changes are made:
  1. Android WebView bridge shim (keeps the desktop chrome.webview message contract).
  2. Viewport meta + narrow-screen/touch CSS for phones.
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
'''
assert '  </style>' in src
src = src.replace('  </style>', css + '  </style>', 1)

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

out = root / 'assets' / 'office.html'
out.write_text(src, encoding='utf-8')
print('wrote', out, len(src.encode('utf-8')), 'bytes')
