#!/usr/bin/env python3
"""Build assets/office.html from the desktop office.html (Android shell only).

Mobile-only adaptations:
  1. Android WebView bridge shim (keeps the desktop chrome.webview message contract).
  2. Viewport meta + narrow-screen/touch CSS for phones.
  3. Light/dark theme tokens following the system (prefers-color-scheme + native sync hook),
     with every color routed through tokens (no hardcoded color literals in the page CSS/JS).
  4. Enter inserts a newline; only the send button sends; three-state send button.
  5. Long-press bubble copy: raw message text hook, menu CSS/JS, copy toast.
The desktop office.html, core worker, DOM ids, and interface contracts are not modified.
"""
from pathlib import Path
import re

root = Path(__file__).resolve().parent.parent
src = (root / 'scripts' / 'office.desktop.html').read_text(encoding='utf-8')

old_viewport = '<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">'
new_viewport = '<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover">'
assert old_viewport in src
src = src.replace(old_viewport, new_viewport, 1)

old_scheme = '<meta name="color-scheme" content="dark">'
new_scheme = '<meta name="color-scheme" content="light dark">'
assert old_scheme in src
src = src.replace(old_scheme, new_scheme, 1)

# Two token sets: dark (default :root), light (html[data-theme=light] and system light media query).
# Every color literal in the page CSS is mapped to one of these tokens; JS style colors use var(--...).
THEME_TOKENS = {'c-bg-page': ('#090E15', '#E9EEF5'),
 'c-bg-app': ('#0E141D', '#F3F6FA'),
 'c-bg-bar': ('#121B26', '#FFFFFF'),
 'c-bg-raise': ('#17222F', '#EEF3F9'),
 'c-bg-hover': ('#1F2C3C', '#E1E9F2'),
 'c-bg-sunken': ('#0B1119', '#F7F9FC'),
 'c-line': ('#1F2C3B', '#DCE5EE'),
 'c-line-strong': ('#2B3D52', '#C3D0DE'),
 'c-text': ('#E7EFF8', '#17212E'),
 'c-text-2': ('#9DB0C4', '#4D5F73'),
 'c-text-3': ('#7E91A6', '#5E7084'),
 'c-accent': ('#4DA3FF', '#1F6FEB'),
 'c-accent-hi': ('#7CBCFF', '#1A5FD6'),
 'c-accent-soft': ('rgba(77, 163, 255, .14)', 'rgba(31, 111, 235, .11)'),
 'c-cyan': ('#4DD0E1', '#0E7C8A'),
 'c-me-bg': ('#95EC69', '#95EC69'),
 'c-me-text': ('#0B1E10', '#0B1E10'),
 'c-danger': ('#FF6B6B', '#D93A3A'),
 'c-danger-soft': ('rgba(255, 107, 107, .10)', 'rgba(217, 58, 58, .08)'),
 'c-danger-line': ('rgba(255, 107, 107, .42)', 'rgba(217, 58, 58, .40)'),
 'c-danger-text': ('#FFB4B4', '#B42323'),
 'c-ok': ('#3DDC97', '#128A58'),
 'c-app-border': ('rgba(31, 44, 59, .6)', 'rgba(148, 169, 192, .45)'),
 'c-icon': ('#C9D8E8', '#33475B'),
 'c-line-hover': ('#3B5878', '#A9BED4'),
 'c-accent-09': ('rgba(77, 163, 255, .09)', 'rgba(31, 111, 235, .07)'),
 'c-accent-12': ('rgba(77, 163, 255, .12)', 'rgba(31, 111, 235, .09)'),
 'c-accent-16': ('rgba(77, 163, 255, .16)', 'rgba(31, 111, 235, .14)'),
 'c-accent-18': ('rgba(77, 163, 255, .18)', 'rgba(31, 111, 235, .16)'),
 'c-accent-20': ('rgba(77, 163, 255, .20)', 'rgba(31, 111, 235, .18)'),
 'c-accent-24': ('rgba(77, 163, 255, .24)', 'rgba(31, 111, 235, .22)'),
 'c-accent-32': ('rgba(77, 163, 255, .32)', 'rgba(31, 111, 235, .28)'),
 'c-accent-35': ('rgba(77, 163, 255, .35)', 'rgba(31, 111, 235, .30)'),
 'c-accent-45': ('rgba(77, 163, 255, .45)', 'rgba(31, 111, 235, .38)'),
 'c-accent-50': ('rgba(77, 163, 255, .5)', 'rgba(31, 111, 235, .45)'),
 'c-accent-55': ('rgba(77, 163, 255, .55)', 'rgba(31, 111, 235, .50)'),
 'c-accent-70': ('rgba(77, 163, 255, .7)', 'rgba(31, 111, 235, .65)'),
 'c-accent-text': ('#BBDCFF', '#174EA6'),
 'c-accent-label': ('#8CC4FF', '#1758B8'),
 'c-on-accent': ('#06121F', '#FFFFFF'),
 'c-input-border': ('#263547', '#C5D2E0'),
 'c-input-bg': ('#0D1520', '#FFFFFF'),
 'c-placeholder': ('#8598AC', '#627488'),
 'c-chip-bg': ('rgba(255, 255, 255, .04)', 'rgba(23, 33, 46, .045)'),
 'c-chip-border': ('rgba(255, 255, 255, .05)', 'rgba(23, 33, 46, .08)'),
 'c-host-badge-text': ('#7FE3F0', '#0B6E7A'),
 'c-cyan-14': ('rgba(77, 208, 225, .14)', 'rgba(14, 124, 138, .10)'),
 'c-cyan-40': ('rgba(77, 208, 225, .40)', 'rgba(14, 124, 138, .35)'),
 'c-duty-badge-text': ('#BFD6FF', '#1C4D9C'),
 'c-duty-badge-bg': ('#1A2E49', '#E3EDFC'),
 'c-duty-badge-border': ('#395575', '#B9CEEA'),
 'c-summary-accent': ('#7C8CFF', '#4658D8'),
 'c-on-summary': ('#0A1024', '#FFFFFF'),
 'c-danger-12': ('rgba(255, 107, 107, .12)', 'rgba(217, 58, 58, .09)'),
 'c-danger-16': ('rgba(255, 107, 107, .16)', 'rgba(217, 58, 58, .12)'),
 'c-danger-20': ('rgba(255, 107, 107, .20)', 'rgba(217, 58, 58, .16)'),
 'c-danger-30': ('rgba(255, 107, 107, .30)', 'rgba(217, 58, 58, .28)'),
 'c-danger-40': ('rgba(255, 107, 107, .4)', 'rgba(217, 58, 58, .35)'),
 'c-bubble-host-bg': ('#0F2836', '#E6F5F8'),
 'c-bubble-host-border': ('#2A617A', '#96C8D2'),
 'c-bubble-talk-bg': ('#17222F', '#FFFFFF'),
 'c-bubble-talk-border': ('#243447', '#D7E2EE'),
 'c-bubble-summary-bg': ('#161F36', '#EEF0FF'),
 'c-bubble-summary-border': ('#3D4F8F', '#B9C2F5'),
 'c-bubble-error-text': ('#FFC2C2', '#A32222'),
 'c-error-detail': ('#FFD8D8', '#7F1D1D'),
 'c-empty-bg': ('rgba(11, 17, 25, .35)', 'rgba(255, 255, 255, .65)'),
 'c-switch-off-bg': ('#2A3A4C', '#B8C4D2'),
 'c-switch-thumb': ('#E7EFF8', '#FFFFFF'),
 'c-ok-text': ('#6FE0B0', '#0C7049'),
 'c-ok-soft': ('rgba(61, 220, 151, .12)', 'rgba(18, 138, 88, .10)'),
 'c-ok-line': ('rgba(61, 220, 151, .28)', 'rgba(18, 138, 88, .30)'),
 'c-radio-border': ('#3A4F66', '#9AAEC4'),
 'c-version-text': ('#7E91A6', '#5E7084'),
 'c-disabled-text': ('#97A3B2', '#5E7084'),
 'c-disabled-bg': ('#151E28', '#EEF2F6'),
 'c-disabled-border': ('#354250', '#D3DCE6'),
 'c-unconfigured-bg': ('#1C2530', '#EBF0F5'),
 'c-unconfigured-text': ('#A2AFBE', '#64768A'),
 'c-unconfigured-border': ('#334254', '#D0DAE4'),
 'c-order-text': ('#AFC2D7', '#40556B'),
 'c-waiting-text': ('#9DCFFF', '#1758B8'),
 'c-waiting-bg': ('#101D2B', '#E8F1FB'),
 'c-code-bg': ('#0B121E', '#F1F5FA'),
 'c-code-border': ('#354760', '#CFDAE6'),
 'c-code-divider': ('#243247', '#DCE5EF'),
 'c-code-btn-text': ('#A9D6FF', '#1758B8'),
 'c-memory-warning-text': ('#B6D6F8', '#23466B'),
 'c-memory-warning-bg': ('#12283D', '#EAF3FC'),
 'c-memory-warning-border': ('#274768', '#C4DAF0'),
 'c-memory-warning-strong': ('#DEEFFF', '#12375C'),
 'c-memo-fact': ('#E4F1FF', '#17212E'),
 'c-quote-border': ('#4178AC', '#9FB8D0'),
 'c-quote-text': ('#B6C6D8', '#4A5F75'),
 'c-summary-text': ('#C2D5E8', '#33485E'),
 'c-fault-bg': ('#372327', '#FDECEC'),
 'c-nono-badge-text': ('#FFBAAF', '#8F2D26'),
 'c-nono-badge-border': ('#894B49', '#E3A5A0'),
 'c-nono-badge-bg': ('#392128', '#FCEBE9'),
 'c-nono-status': ('#A7C8E5', '#4D6277'),
 'c-nono-status-warn': ('#C3AD99', '#8A5A2B'),
 'c-dot-nono': ('#FF8679', '#D9534F'),
 'c-shadow': ('rgba(0, 0, 0, .45)', 'rgba(23, 33, 46, .18)'),
 'c-menu-text': ('#DCEBFF', '#123E8A'),
 'c-toast-bg': ('rgba(11, 17, 25, .94)', 'rgba(23, 33, 46, .92)'),
 'c-toast-border': ('#33485E', '#3A4B5E'),
 'c-toast-text': ('#E7EFF8', '#FFFFFF'),
 'c-send-disabled-bg': ('#243444', '#E8EEF5'),
 'c-send-disabled-text': ('#91A3B7', '#526478'),
 'c-send-busy-bg': ('rgba(77, 163, 255, .22)', 'rgba(31, 111, 235, .13)'),
 'c-send-busy-text': ('#BBDCFF', '#174EA6'),
 'c-seat-chatgpt': ('#10B981', '#047857'),
 'c-seat-gemini': ('#6EA8FF', '#1D5FD0'),
 'c-seat-grok': ('#9FB3C8', '#4B6178'),
 'c-seat-doubao': ('#4FC3F7', '#0A6E9E'),
 'c-seat-deepseek': ('#8B7CFF', '#4B3BC4'),
 'c-seat-nono': ('#4DD0E1', '#0A6B78'),
 'c-seat-claude': ('#D97757', '#A33D1F'),
 'c-seat-me': ('#33475B', '#33475B'),
 'c-seat-default': ('#9FB3C8', '#4B6178'),
 'c-avatar-me-text': ('#E7EFF8', '#E7EFF8'),
 'c-avatar-text': ('#06121A', '#06121A')}

COLOR_MAP = {'#06121f': 'c-on-accent',
 '#0a1024': 'c-on-summary',
 '#0b121e': 'c-code-bg',
 '#0d1520': 'c-input-bg',
 '#0e1620': 'c-input-bg',
 '#0f2836': 'c-bubble-host-bg',
 '#101d2b': 'c-waiting-bg',
 '#12283d': 'c-memory-warning-bg',
 '#151e28': 'c-disabled-bg',
 '#161f36': 'c-bubble-summary-bg',
 '#17222f': 'c-bubble-talk-bg',
 '#1a2e49': 'c-duty-badge-bg',
 '#1c2530': 'c-unconfigured-bg',
 '#243247': 'c-code-divider',
 '#243447': 'c-bubble-talk-border',
 '#263547': 'c-input-border',
 '#274768': 'c-memory-warning-border',
 '#2a3a4c': 'c-switch-off-bg',
 '#2a617a': 'c-bubble-host-border',
 '#334254': 'c-unconfigured-border',
 '#354250': 'c-disabled-border',
 '#354760': 'c-code-border',
 '#372327': 'c-fault-bg',
 '#392128': 'c-nono-badge-bg',
 '#395575': 'c-duty-badge-border',
 '#3a4f66': 'c-radio-border',
 '#3b5878': 'c-line-hover',
 '#3d4f8f': 'c-bubble-summary-border',
 '#4178ac': 'c-quote-border',
 '#4f6176': 'c-version-text',
 '#5e7186': 'c-placeholder',
 '#6fe0b0': 'c-ok-text',
 '#7c8cff': 'c-summary-accent',
 '#7fe3f0': 'c-host-badge-text',
 '#8598ac': 'c-placeholder',
 '#894b49': 'c-nono-badge-border',
 '#8cc4ff': 'c-accent-label',
 '#97a3b2': 'c-disabled-text',
 '#9db0c4': 'c-text-2',
 '#9dcfff': 'c-waiting-text',
 '#a2afbe': 'c-unconfigured-text',
 '#a7c8e5': 'c-nono-status',
 '#a9d6ff': 'c-code-btn-text',
 '#afc2d7': 'c-order-text',
 '#b6c6d8': 'c-quote-text',
 '#b6d6f8': 'c-memory-warning-text',
 '#bbdcff': 'c-accent-text',
 '#bfd6ff': 'c-duty-badge-text',
 '#c2d5e8': 'c-summary-text',
 '#c3ad99': 'c-nono-status-warn',
 '#c9d8e8': 'c-icon',
 '#deefff': 'c-memory-warning-strong',
 '#e4f1ff': 'c-memo-fact',
 '#ff8679': 'c-dot-nono',
 '#ffb4b4': 'c-danger-text',
 '#ffbaaf': 'c-nono-badge-text',
 '#ffc2c2': 'c-bubble-error-text',
 '#ffd8d8': 'c-error-detail',
 'rgba(11,17,25,.35)': 'c-empty-bg',
 'rgba(255,107,107,.08)': 'c-danger-soft',
 'rgba(255,107,107,.12)': 'c-danger-12',
 'rgba(255,107,107,.16)': 'c-danger-16',
 'rgba(255,107,107,.2)': 'c-danger-20',
 'rgba(255,107,107,.3)': 'c-danger-30',
 'rgba(255,107,107,.4)': 'c-danger-40',
 'rgba(255,107,107,.42)': 'c-danger-line',
 'rgba(255,255,255,.04)': 'c-chip-bg',
 'rgba(255,255,255,.05)': 'c-chip-border',
 'rgba(31,44,59,.6)': 'c-app-border',
 'rgba(61,220,151,.12)': 'c-ok-soft',
 'rgba(61,220,151,.28)': 'c-ok-line',
 'rgba(77,163,255,.09)': 'c-accent-09',
 'rgba(77,163,255,.12)': 'c-accent-12',
 'rgba(77,163,255,.14)': 'c-accent-soft',
 'rgba(77,163,255,.16)': 'c-accent-16',
 'rgba(77,163,255,.18)': 'c-accent-18',
 'rgba(77,163,255,.2)': 'c-accent-20',
 'rgba(77,163,255,.24)': 'c-accent-24',
 'rgba(77,163,255,.32)': 'c-accent-32',
 'rgba(77,163,255,.35)': 'c-accent-35',
 'rgba(77,163,255,.45)': 'c-accent-45',
 'rgba(77,163,255,.5)': 'c-accent-50',
 'rgba(77,163,255,.7)': 'c-accent-70',
 'rgba(77,208,225,.14)': 'c-cyan-14',
 'rgba(77,208,225,.4)': 'c-cyan-40'}


def norm_color(value: str) -> str:
    s = re.sub(r'\s+', '', value.strip().lower())
    m = re.fullmatch(r'rgba\((\d+),(\d+),(\d+),([\d.]+)\)', s)
    if m:
        return 'rgba(%s,%s,%s,%s)' % (m.group(1), m.group(2), m.group(3), format(float(m.group(4)), 'g'))
    return s


COLOR_MAP = {norm_color(k): v for k, v in COLOR_MAP.items()}


def token_vars(mode_index: int) -> str:
    lines = []
    for name, pair in THEME_TOKENS.items():
        lines.append('      --%s: %s;' % (name, pair[mode_index]))
    return '\n'.join(lines)


def build_theme_css(fonts: str) -> str:
    dark = token_vars(0)
    light = token_vars(1)
    return (
        '    :root {\n'
        + fonts
        + dark + '\n'
        + '      color-scheme: dark;\n'
        + '    }\n'
        + '    html[data-theme="light"] {\n'
        + light + '\n'
        + '      color-scheme: light;\n'
        + '    }\n'
        + '    @media (prefers-color-scheme: light) {\n'
        + '      :root:not([data-theme="dark"]) {\n'
        + light + '\n'
        + '        color-scheme: light;\n'
        + '      }\n'
        + '    }\n'
    )


style_start = src.index('<style>') + len('<style>')
style_end = src.index('</style>')
style = src[style_start:style_end]
root_start = style.index(':root')
root_end = style.index('}', root_start) + 1
orig_root = style[root_start:root_end]
font_lines = [ln for ln in orig_root.splitlines() if '--font-sans' in ln or '--font-mono' in ln]
assert len(font_lines) == 2
fonts = '\n'.join(font_lines) + '\n'
body_css = style[root_end:]


def replace_color(match):
    key = norm_color(match.group(0))
    if key not in COLOR_MAP:
        raise AssertionError('unmapped color literal in CSS: ' + match.group(0))
    return 'var(--' + COLOR_MAP[key] + ')'


body_css = re.sub(r'#[0-9a-fA-F]{3,8}\b|rgba?\([^)]*\)', replace_color, body_css)
style = style[:root_start] + build_theme_css(fonts) + body_css
src = src[:style_start] + style + src[style_end:]

# Theme boot script: sets data-theme before first paint (cold start follows system),
# listens for live system theme changes, and exposes a hook for the native shell to sync.
theme_boot = '''  <script>
  (function () {
    var root = document.documentElement;
    function apply(mode) {
      mode = mode === 'light' ? 'light' : 'dark';
      root.setAttribute('data-theme', mode);
      root.style.colorScheme = mode;
      return mode;
    }
    window.__officeSetTheme = apply;
    try {
      var mq = window.matchMedia ? window.matchMedia('(prefers-color-scheme: light)') : null;
      apply(mq && mq.matches ? 'light' : 'dark');
      if (mq) {
        var onChange = function (event) { apply(event.matches ? 'light' : 'dark'); };
        if (mq.addEventListener) mq.addEventListener('change', onChange);
        else if (mq.addListener) mq.addListener(onChange);
      }
    } catch (e) {
      apply('dark');
    }
  })();
  </script>
'''
assert '  <style>' in src
src = src.replace('  <style>', theme_boot + '  <style>', 1)

css = r'''
    /* ---------- Android WebView 壳层适配（触屏 / 窄屏） ---------- */
    html { -webkit-text-size-adjust: 100%; text-size-adjust: 100%; }
    body { overscroll-behavior: none; -webkit-tap-highlight-color: transparent; background: var(--c-bg-app); }
    button, input, textarea { touch-action: manipulation; }
    .switch-thumb { background: var(--c-switch-thumb); }
    .chat-input { overflow-y: auto; overscroll-behavior: contain; -webkit-overflow-scrolling: touch; }
    .send-btn { white-space: nowrap; min-width: 72px; }
    .send-btn.is-empty, .send-btn.is-blocked { background: var(--c-send-disabled-bg); color: var(--c-send-disabled-text); opacity: 1; }
    .send-btn.is-busy { background: var(--c-send-busy-bg); color: var(--c-send-busy-text); opacity: 1; }
    .send-btn:disabled { opacity: 1; cursor: not-allowed; }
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
      padding: 6px; border-radius: 999px; background: var(--c-bg-raise); border: 1px solid var(--c-line-strong);
      box-shadow: 0 8px 26px var(--c-shadow); max-width: calc(100vw - 24px);
    }
    .bubble-copy-menu[hidden] { display: none !important; }
    .bubble-copy-menu button {
      height: 38px; padding: 0 18px; border-radius: 999px; border: 1px solid var(--c-accent-55);
      background: var(--c-accent-18); color: var(--c-menu-text); font-size: 14px; font-weight: 600; white-space: nowrap;
      touch-action: manipulation;
    }
    .bubble-copy-toast {
      position: fixed; z-index: 10000; left: 50%; bottom: calc(158px + env(safe-area-inset-bottom, 0px));
      transform: translate(-50%, 6px); opacity: 0; pointer-events: none;
      padding: 8px 16px; border-radius: 999px; background: var(--c-toast-bg); border: 1px solid var(--c-toast-border);
      color: var(--c-toast-text); font-size: 13px; line-height: 18px; white-space: nowrap;
      transition: opacity .15s ease, transform .15s ease;
    }
    .bubble-copy-toast.show { opacity: 1; transform: translate(-50%, 0); }
'''
assert '  </style>' in src
src = src.replace('  </style>', css + '  </style>', 1)

# Verify no hardcoded color literals remain in the generated style outside token blocks.
final_style = src[src.index('<style>') + 7:src.index('</style>')]
stripped = re.sub(r':root\s*\{[^}]*\}', '', final_style)
stripped = re.sub(r'html\[data-theme="light"\]\s*\{[^}]*\}', '', stripped)
stripped = re.sub(r'@media \(prefers-color-scheme: light\)\s*\{[\s\S]*?\n    \}', '', stripped)
if re.search(r'#[0-9a-fA-F]{3,8}\b|rgba?\(', stripped):
    raise AssertionError('hardcoded color left in mobile CSS: ' + re.search(r'#[0-9a-fA-F]{3,8}\b|rgba?\([^)]*\)', stripped).group(0))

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


# ---------- Mobile-only JS patches ----------
# 1) Seat identity colors & fallback avatar colors come from tokens (theme switches live).
old_me = "    var ME = { id: 'me', name: '我', abbr: '我', color: '#33475B', textColor: '#E7EFF8', avatar: '' };"
new_me = "    var ME = { id: 'me', name: '我', abbr: '我', color: 'var(--c-seat-me)', textColor: 'var(--c-avatar-me-text)', avatar: '' };"
assert old_me in src
src = src.replace(old_me, new_me, 1)

for old_color, token in [
    ("'#10B981'", 'c-seat-chatgpt'),
    ("'#6EA8FF'", 'c-seat-gemini'),
    ("'#9FB3C8'", 'c-seat-grok'),
    ("'#4FC3F7'", 'c-seat-doubao'),
    ("'#8B7CFF'", 'c-seat-deepseek'),
    ("'#4DD0E1'", 'c-seat-nono'),
    ("'#D97757'", 'c-seat-claude'),
]:
    needle = 'color: ' + old_color
    assert needle in src, needle
    src = src.replace(needle, "color: 'var(--" + token + ")'", 1)

old_unknown = "var seat = seatById(msg.seatId) || { id: msg.seatId || 'unknown', name: '未知席位', color: '#9FB3C8', abbr: '?', avatar: '' };"
new_unknown = "var seat = seatById(msg.seatId) || { id: msg.seatId || 'unknown', name: '未知席位', color: 'var(--c-seat-default)', abbr: '?', avatar: '' };"
assert old_unknown in src
src = src.replace(old_unknown, new_unknown, 1)

old_avatar = """    function avatarUrl(seat) {
      if(DEFAULT_SEATS.some(s=>s.id===seat.id))return '/avatars/'+seat.id+'.png';
      if (seat.avatar) return seat.avatar;
      var abbr = String(seat.abbr || seat.name || '?');
      var fontSize = abbr.length >= 4 ? 21 : (abbr.length === 3 ? 25 : 30);
      var textColor = seat.textColor || '#06121A';
      var svg = '<svg xmlns="http://www.w3.org/2000/svg" width="80" height="80" viewBox="0 0 80 80">' +
        '<rect width="80" height="80" fill="' + (seat.color || '#33475B') + '"/>' +
        '<text x="40" y="41" text-anchor="middle" dominant-baseline="central" font-family="Arial, Microsoft YaHei, sans-serif" font-size="' + fontSize + '" font-weight="700" fill="' + textColor + '">' +
        escapeHtml(abbr) + '</text></svg>';
      return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
    }"""
new_avatar = """    function resolveCssColor(value) {
      var raw = String(value || '');
      var m = /^var\\((--[A-Za-z0-9_-]+)\\)$/.exec(raw);
      if (!m) return raw;
      try { return getComputedStyle(document.documentElement).getPropertyValue(m[1]).trim(); } catch (e) { return ''; }
    }
    function avatarUrl(seat) {
      if(DEFAULT_SEATS.some(s=>s.id===seat.id))return '/avatars/'+seat.id+'.png';
      if (seat.avatar) return seat.avatar;
      var abbr = String(seat.abbr || seat.name || '?');
      var fontSize = abbr.length >= 4 ? 21 : (abbr.length === 3 ? 25 : 30);
      var textColor = resolveCssColor(seat.textColor || 'var(--c-avatar-text)');
      var fillColor = resolveCssColor(seat.color || 'var(--c-seat-default)');
      var svg = '<svg xmlns="http://www.w3.org/2000/svg" width="80" height="80" viewBox="0 0 80 80">' +
        '<rect width="80" height="80" fill="' + fillColor + '"/>' +
        '<text x="40" y="41" text-anchor="middle" dominant-baseline="central" font-family="Arial, Microsoft YaHei, sans-serif" font-size="' + fontSize + '" font-weight="700" fill="' + textColor + '">' +
        escapeHtml(abbr) + '</text></svg>';
      return 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
    }"""
assert old_avatar in src
src = src.replace(old_avatar, new_avatar, 1)

# 2) Enter inserts a newline; only the send button sends. Three distinguishable send button states.
old_placeholder = 'placeholder="说点什么…（Enter 发送，Shift+Enter 换行）"'
new_placeholder = 'placeholder="说点什么…（回车换行）"'
assert old_placeholder in src
src = src.replace(old_placeholder, new_placeholder, 1)

old_send_state = """    function updateSendState() {
      const last=getActiveTopic()?.messages.at(-1);
      els.sendBtn.textContent=busy?'讨论中…':'发送';
      els.sendBtn.disabled = busy || last?.role==='error' || els.messageInput.value.trim().length === 0;
    }"""
new_send_state = """    function updateSendState() {
      const last=getActiveTopic()?.messages.at(-1);
      const empty=els.messageInput.value.trim().length === 0;
      const blocked=!busy && last?.role==='error';
      const mode=busy?'busy':blocked?'blocked':empty?'empty':'ready';
      els.sendBtn.classList.toggle('is-busy', mode==='busy');
      els.sendBtn.classList.toggle('is-empty', mode==='empty');
      els.sendBtn.classList.toggle('is-blocked', mode==='blocked');
      els.sendBtn.setAttribute('data-state', mode);
      els.sendBtn.setAttribute('aria-disabled', mode==='ready'?'false':'true');
      els.sendBtn.textContent=mode==='busy'?'等待回复…':mode==='blocked'?'请先重试':mode==='empty'?'请输入内容':'发送';
      els.sendBtn.disabled = mode !== 'ready';
    }"""
assert old_send_state in src
src = src.replace(old_send_state, new_send_state, 1)

old_enter = """      els.messageInput.addEventListener('keydown', function (event) {
        var composing = event.isComposing || event.keyCode === 229;
        if (event.key === 'Enter' && !event.shiftKey && !composing) {
          event.preventDefault();
          sendMessage();
        }
      });"""
new_enter = """      var inputComposing = false;
      els.messageInput.addEventListener('compositionstart', function () {
        inputComposing = true;
      });
      els.messageInput.addEventListener('compositionend', function () {
        inputComposing = false;
        updateSendState();
        autoGrowInput();
      });
      els.messageInput.addEventListener('keydown', function (event) {
        if (event.key === 'Enter' && (event.isComposing || event.keyCode === 229 || inputComposing)) {
          // 中文输入法组合中回车只确认候选，不发送也不阻止默认输入法行为
          return;
        }
        // 其余回车保持 textarea 默认行为：插入换行；只有发送按钮会发送消息
      });"""
assert old_enter in src
src = src.replace(old_enter, new_enter, 1)

old_busy = """      busy=true;
      els.topicList.inert=true;"""
new_busy = """      busy=true;
      updateSendState();
      els.topicList.inert=true;"""
assert old_busy in src
src = src.replace(old_busy, new_busy, 1)

old_finally = """        busy=false;
        els.topicList.inert=false;"""
new_finally = """        busy=false;
        updateSendState();
        els.topicList.inert=false;"""
assert old_finally in src
src = src.replace(old_finally, new_finally, 1)

# 3) Verify no hardcoded color literal remains outside the token blocks (HTML/JS).
outside_style = src[:src.index('<style>')] + src[src.index('</style>') + len('</style>'):]
boot_script = outside_style[:outside_style.index('</script>') + 9]
outside_style_rest = outside_style[outside_style.index('</script>') + 9:]
if re.search(r'#[0-9a-fA-F]{3,8}\b|rgba?\(', outside_style_rest):
    raise AssertionError('hardcoded color left outside token blocks: ' + re.search(r'#[0-9a-fA-F]{3,8}\b|rgba?\([^)]*\)', outside_style_rest).group(0))

out = root / 'assets' / 'office.html'
out.write_text(src, encoding='utf-8')
print('wrote', out, len(src.encode('utf-8')), 'bytes')
