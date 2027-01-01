# 智能体办公室 · Android 端 v1.1.1

多 AI 群聊 Android 应用：群聊页 + 状态与设置页，七个 AI 席位（ChatGPT、Gemini、Grok、豆包、DeepSeek、Claude、诺诺克隆主持席），支持闲聊/认真双模式、共享笔记本、Android Keystore 加密保存 Key、GitHub Release 检查更新。

- 包名：`com.agentoffice.app`
- 当前版本：`1.1.1`（versionCode 4）
- 更新仓库：`https://github.com/123557675/agent-office`
- 权限：`INTERNET`、`REQUEST_INSTALL_PACKAGES`（仅用于下载更新 APK 后调起系统安装）

## 本版（v1.1.1）改动

- 聊天气泡长按弹出「复制整条消息」按钮，复制整条消息的纯文本（含代码块原文/报错详情）；我发的气泡、七席气泡、报错气泡均支持。
- 复制成功显示轻提示「已复制」；复制失败提示可长按选中文字复制。
- 保留原生长按选词/拖选复制：取消 WebView 长按拦截，气泡文本允许 `user-select: text`。
- 长按检测使用 passive 触摸监听，拖动/滚动不会触发复制菜单，不影响滚动与原有代码块一键复制。
- 版本升至 1.1.1 / versionCode 4，`AndroidManifest.xml` 与 `AppVersion.java` 同步（构建脚本会校验）。

## 目录结构

```
AndroidManifest.xml
src/com/agentoffice/app/   Java 源码
assets/office.html         由 scripts/office.desktop.html 经 adapt_office_html.py 生成
assets/avatars/            7 个头像
res/                       图标、主题、网络安全配置
scripts/                   build_apk.sh / adapt_office_html.py / office.desktop.html
tests/                     JVM 后端测试、更新检查测试、UI 验收脚本（sk-test-* 为虚构夹具）
```

关键类：`MainActivity`（WebView 壳、桥接、更新/安装）、`OfficeService`（API 调用与配置校验）、`SecureConfigStore`（Android Keystore AES-GCM）、`AppVersion`（版本号与更新接口唯一来源）、`UpdateService`（GitHub Release 检查）、`UpdateManager`（下载 APK 并调起安装）、`UpdateApkProvider`（只读 `content://` 提供 APK）、`OfficeApp`/`Diag`（启动/崩溃日志）。

`scripts/adapt_office_html.py` 是 Android 壳层补丁脚本：保留桌面端核心脚本与契约不变，只注入 `chrome.webview` 桥接垫片、窄屏/触控 CSS、气泡长按复制样式与脚本，以及 `data-msg-text` 纯文本钩子。修改 `scripts/office.desktop.html` 后运行该脚本重新生成 `assets/office.html`。

## 版本号管理

版本号只维护在 `src/com/agentoffice/app/AppVersion.java`：

```java
public static final String VERSION_NAME = "1.1.1";
public static final int VERSION_CODE = 4;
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

输出：`build/office-android-1.1.1.apk`（v2/v3 签名）。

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

## 安全说明

- API Key 由 `SecureConfigStore` 使用 Android Keystore AES-256-GCM 加密保存到应用私有目录，不写入 `localStorage`，不写日志；页面只显示 `•••• 后四位`。
- 本仓库不包含任何真实 API Key、签名密钥库或用户数据。
- 话题、消息、主持人、认真模式、共享笔记保存在 WebView `localStorage`；同签名覆盖安装不会丢失。
