# 智能体办公室 · Android 端 v1.2.0

多 AI 群聊 Android 应用：群聊页 + 状态与设置页，七个 AI 席位（ChatGPT、Gemini、Grok、豆包、DeepSeek、Claude、诺诺克隆主持席），支持闲聊/认真双模式、共享笔记本、Android Keystore 加密保存 Key、GitHub Release 检查更新。

- 包名：`com.agentoffice.app`
- 当前版本：`1.2.0`（versionCode 5）
- 更新仓库：`https://github.com/123557675/agent-office`
- 权限：`INTERNET`、`REQUEST_INSTALL_PACKAGES`（仅用于下载更新 APK 后调起系统安装）

## 本版（v1.2.0，只改手机端）改动

### 1. 白天模式跟随系统（不新增手动强制开关）

- 页面内置浅/深两套主题 Token（`assets/office.html` 的 `:root` 与 `html[data-theme="light"]` / `@media (prefers-color-scheme: light)`），群聊页、状态页全部卡片/表单/弹窗/Toast 的颜色均从 Token 取；CSS 与页面脚本中除 Token 定义外无硬编码颜色。
- 默认跟随系统：页面启动脚本在首屏样式生效前读取 `prefers-color-scheme` 设置 `data-theme`，并监听系统主题变化实时更新；原生壳在 `onPageCommitVisible` / `onPageFinished` / `onConfigurationChanged` 调用 `window.__officeSetTheme(...)` 同步系统主题。
- 原生层：`res/values/` 与 `res/values-night/` 提供浅/深颜色 Token 与 `AppTheme`（含 API 30+ cutout 变体），冷启动窗口背景/WebView 背景与系统一致；`MainActivity` 在 `onConfigurationChanged(uiMode)` 中实时更新窗口背景、状态栏/导航栏图标深浅、WebView 背景与页面主题，不重建页面；原生确认弹窗按当前系统深浅选用 `Theme_Material(_Light)_Dialog_Alert`；WebView 禁用系统强制暗色（`setAlgorithmicDarkeningAllowed(false)` / `FORCE_DARK_OFF`）避免二次改色。
- 不提供手动主题开关。

### 2. 回车换行 / 发送按钮三态

- 聊天输入框取消回车发送；手机软键盘回车在输入框内插入换行，只有点击「发送」按钮才会发送。
- 发送按钮三档（`data-state` 与文案可区分）：
  - 可发送：`发送`（`ready`，可用）；
  - 无内容（含纯空格/全角空白）：`请输入内容`（`empty`，禁用）；
  - 等待响应：`等待回复…`（`busy`，禁用）。
  - 报错后保持桌面端原有“需先重试”轮次逻辑：`请先重试`（`blocked`，禁用），可用报错气泡上的「重试」恢复。
- 中文输入法组合输入期间（`compositionstart` / `isComposing` / keyCode 229）回车不发送、不阻止默认输入法确认候选行为。
- 长文本在输入框内滚动（`max-height: 120px; overflow-y: auto`），输入框随内容增高到上限后内部滚动；保留 `adjustResize`、IME/手势栏 insets 适配与底部安全区；未增加停止生成按钮。

### 3. 保持不变

- Key 仅存 Android Keystore AES-256-GCM 加密配置（`SecureConfigStore`），页面/localStorage 不保存 Key。
- 自定义地址、七席配置、闲聊/认真双模式、轮次调度、共享笔记本与长记忆、检查更新/下载安装、气泡长按复制与代码块一键复制均沿用原逻辑。
- 未改动桌面端 `scripts/office.desktop.html` 与 `desktop/`。

## 目录结构

```
AndroidManifest.xml
src/com/agentoffice/app/   Java 源码
assets/office.html         由 scripts/office.desktop.html 经 adapt_office_html.py 生成
assets/avatars/            7 个头像
res/                       图标、浅/深主题 Token 与样式、网络安全配置
scripts/                   build_apk.sh / adapt_office_html.py / office.desktop.html
tests/                     JVM 后端测试、更新检查测试、UI 验收脚本（sk-test-* 为虚构夹具）
```

关键类：`MainActivity`（WebView 壳、桥接、主题同步、更新/安装）、`OfficeService`（API 调用与配置校验）、`SecureConfigStore`（Android Keystore AES-GCM）、`AppVersion`（版本号与更新接口唯一来源）、`UpdateService`（GitHub Release 检查）、`UpdateManager`（下载 APK 并调起安装）、`UpdateApkProvider`（只读 `content://` 提供 APK）、`OfficeApp`/`Diag`（启动/崩溃日志）。

`scripts/adapt_office_html.py` 是 Android 壳层补丁脚本：保留桌面端核心脚本与契约不变，做手机端适配——`chrome.webview` 桥接垫片、窄屏/触控 CSS、浅/深主题 Token 替换（含 JS 内联席位色改为 Token 引用）、主题启动/实时同步脚本、回车换行与发送按钮三态、`data-msg-text` 纯文本钩子、长按复制菜单/Toast。修改 `scripts/office.desktop.html` 后运行该脚本重新生成 `assets/office.html`。

## 版本号管理

版本号只维护在 `src/com/agentoffice/app/AppVersion.java`：

```java
public static final String VERSION_NAME = "1.2.0";
public static final int VERSION_CODE = 5;
public static final String GITHUB_REPO = "123557675/agent-office";
```

`AndroidManifest.xml` 的 `versionName`/`versionCode` 必须一致，`scripts/build_apk.sh` 构建前会校验。

## 构建 APK

需要：JDK 17、Android SDK（`platforms/android-35`、`build-tools/35.0.0`）。

```bash
export ANDROID_SDK_ROOT=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk17
bash scripts/build_apk.sh
```

输出：`build/office-android-1.2.0.apk`（v2/v3 签名）。

签名密钥库未包含在源码包中；脚本找不到 `scripts/office-release.keystore` 时会自动生成一个本地测试密钥。正式发版请用固定 keystore 并通过环境变量指定：`SIGNING_KEYSTORE`、`SIGNING_STORE_PASS`、`SIGNING_KEY_ALIAS`（或用 `scripts/office-release.keystore` 本地保存，`.gitignore` 已忽略 `*.keystore`）。

## 自动更新（GitHub Release）

- 「状态页 → 版本与更新 → 检查更新」请求 `https://api.github.com/repos/123557675/agent-office/releases/latest`，按 `tag_name` 与 `AppVersion.VERSION_NAME` 比较。
- 有新版显示版本号 +「下载并安装」按钮，下载 Release 中的 `.apk` 附件并调起系统安装器（首次需允许「安装未知应用」）；无新版提示已是最新；网络/接口失败提示检查失败，不崩溃。
- 发版：创建公开 Release，Tag 用高于当前版本的 `vX.Y.Z`，上传 APK 附件（推荐命名 `智能体办公室-Android-vX.Y.Z.apk`，其它 `.apk` 名称也会被选中）。下载 URL 仅允许 `https://github.com` / `*.githubusercontent.com`。

## 测试

```bash
# JVM 测试（无需 Android SDK，需要 JDK 17 + tests/lib/json-20240303.jar）
mkdir -p tests/build
javac --release 11 -encoding UTF-8 -cp tests/lib/json-20240303.jar -d tests/build \
  src/com/agentoffice/app/ConfigStore.java src/com/agentoffice/app/Diag.java \
  src/com/agentoffice/app/AppVersion.java src/com/agentoffice/app/UpdateService.java \
  src/com/agentoffice/app/OfficeService.java \
  tests/com/agentoffice/app/OfficeServiceTest.java \
  tests/com/agentoffice/app/UpdateServiceTest.java \
  tests/com/agentoffice/app/UiMockServer.java
java -cp tests/build:tests/lib/json-20240303.jar com.agentoffice.app.OfficeServiceTest
java -cp tests/build:tests/lib/json-20240303.jar com.agentoffice.app.UpdateServiceTest

# UI 验收（需要 Node 22 + Chrome for Testing；用 OFFICE_TOOLCHAIN / CHROME_PATH / JAVA_PATH 指定路径）
node tests/ui_acceptance.mjs build/screenshots
```

UI 验收覆盖：浅/深主题 Token 完整性、无硬编码颜色、冷启动系统主题、实时切换不重启、群聊页/状态页/复制菜单/Toast 对比度审计、回车换行、IME 组合态、发送按钮三态、键盘/长文本滚动、气泡复制、Claude、更新、双模式轮次、共享笔记、持久化等。

## 安全说明

- API Key 由 `SecureConfigStore` 使用 Android Keystore AES-256-GCM 加密保存到应用私有目录，不写入 `localStorage`，不写日志；页面只显示 `•••• 后四位`。
- 本仓库不包含任何真实 API Key、签名密钥库或用户数据。
- 话题、消息、主持人、认真模式、共享笔记保存在 WebView `localStorage`；同签名覆盖安装不会丢失。
