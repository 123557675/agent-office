# 智能体办公室（Android + Windows 桌面端）v1.1.0

多 AI 群聊桌面/安卓应用：群聊页 + 状态与设置页，六名常规 AI 席位（ChatGPT、Gemini、Grok、豆包、DeepSeek、Claude）加「诺诺」克隆主持席。

- Android 包名：`com.agentoffice.app`
- 当前版本：`1.1.0`（versionCode 3）
- 更新仓库：`https://github.com/123557675/agent-office`
- 权限：`INTERNET`、`REQUEST_INSTALL_PACKAGES`（仅用于下载更新 APK 后调起系统安装）

## 目录结构

```
android/    Android 工程（无 Gradle，脚本直接调用 aapt2/javac/d8/zipalign/apksigner）
desktop/    Windows 桌面端源码（Office.cs + WebView2 + office.html）
```

### android/

- `src/com/agentoffice/app/`：`MainActivity`（WebView 壳、桥接、更新/安装）、`OfficeService`（API 调用与配置校验，移植自 `Office.cs`）、`SecureConfigStore`（Android Keystore AES-GCM）、`AppVersion`（版本号与更新接口唯一来源）、`UpdateService`（GitHub Release 检查，纯 Java）、`UpdateManager`（下载 APK 并调起系统安装）、`UpdateApkProvider`（只读 content:// 提供 APK 给安装器）、`OfficeApp`/`Diag`（启动日志与崩溃日志）。
- `assets/office.html`：由 `scripts/office.desktop.html` 经 `scripts/adapt_office_html.py` 生成（注入 Android 桥接垫片和窄屏 CSS，主脚本与桌面端逐字节一致）。
- `assets/avatars/`：7 个头像（含 `claude.png`）。
- `scripts/build_apk.sh`：构建脚本；要求 JDK 17、Android SDK Platform 35、Build-Tools 35.0.0。
- `tests/`：JVM 后端测试、更新检查测试、393×874 无头浏览器 UI 验收脚本；测试里的 `sk-test-*` / `sk-ant-claude-key-*` 均为虚构夹具，不是真实 Key。

### desktop/

- `Office.cs`：C# WinForms + WebView2 壳，已加入 Claude 路由（`https://api.anthropic.com/v1`）和头像白名单。
- `office.html`：与安卓同源页面，已加入 Claude 席位（默认模型 `claude-opus-4-8`、默认不参会、可当主持人、认真模式主笔规则一致）；桌面端不显示更新卡片。
- `build.ps1`：Windows 下用 .NET Framework `csc.exe` 编译，已加入 `avatars\claude.png` 资源。
- `avatars/`：7 个头像。

## 版本号管理

版本号只维护在 `android/src/com/agentoffice/app/AppVersion.java`：

```java
public static final String VERSION_NAME = "1.1.0";
public static final int VERSION_CODE = 3;
public static final String GITHUB_REPO = "123557675/agent-office";
```

`AndroidManifest.xml` 的 `versionName`/`versionCode` 必须与之一致，`build_apk.sh` 构建前会校验，不一致直接报错。

## 构建 Android APK

需要：JDK 17、Android SDK（`platforms/android-35`、`build-tools/35.0.0`）。

```bash
export ANDROID_SDK_ROOT=/path/to/android-sdk
export JAVA_HOME=/path/to/jdk17
bash android/scripts/build_apk.sh
```

输出：`android/build/office-android-1.1.0.apk`（v2/v3 签名）。

签名密钥库**未包含在源码包中**（避免泄露）。脚本在找不到 `scripts/office-release.keystore` 时会自动生成一个本地测试密钥；正式发版请自备并妥善保存同一份 keystore，否则新版本无法覆盖安装旧版本。可用环境变量指定：`SIGNING_KEYSTORE`、`SIGNING_STORE_PASS`、`SIGNING_KEY_ALIAS`。

## 自动更新（GitHub Release）

- App 内「状态页 → 版本与更新 → 检查更新」请求：
  `https://api.github.com/repos/123557675/agent-office/releases/latest`
- 比较 `tag_name`（如 `v1.2.0`，兼容带/不带 `v`）与 `AppVersion.VERSION_NAME`：
  - 没有更新：提示「已是最新版本」；
  - 有更新：显示版本号和「下载并安装」按钮，点击后下载 Release 中的 `.apk` 附件并调起系统安装器；
  - 网络/接口错误：提示「检查失败」，不崩溃。
- 发版步骤：在 GitHub 仓库创建公开 Release，Tag 用高于当前版本的 `vX.Y.Z`，并上传 APK 附件（推荐命名 `智能体办公室-Android-vX.Y.Z.apk`，其它 `.apk` 名称也会被选中）。
- 下载 URL 仅允许 `https` 且域名为 `github.com` / `*.githubusercontent.com`。首次安装更新需在系统设置里允许本应用「安装未知应用」。
- 注意：GitHub 未登录 API 限流为每 IP 每小时 60 次；仓库或 Release 不存在（404）会提示检查失败。

## 测试

```bash
# 1) 编译并运行 JVM 测试（无需 Android SDK，只需要 JDK 17 + tests/lib/json-20240303.jar）
mkdir -p android/tests/build
javac --release 11 -encoding UTF-8 -cp android/tests/lib/json-20240303.jar -d android/tests/build \
  android/src/com/agentoffice/app/ConfigStore.java android/src/com/agentoffice/app/Diag.java \
  android/src/com/agentoffice/app/AppVersion.java android/src/com/agentoffice/app/UpdateService.java \
  android/src/com/agentoffice/app/OfficeService.java \
  android/tests/com/agentoffice/app/OfficeServiceTest.java \
  android/tests/com/agentoffice/app/UpdateServiceTest.java \
  android/tests/com/agentoffice/app/UiMockServer.java
java -cp android/tests/build:android/tests/lib/json-20240303.jar com.agentoffice.app.OfficeServiceTest
java -cp android/tests/build:android/tests/lib/json-20240303.jar com.agentoffice.app.UpdateServiceTest

# 2) UI 验收（可选：需要 Chrome for Testing + Node 22；用 OFFICE_TOOLCHAIN / CHROME_PATH / JAVA_PATH 指定路径）
node android/tests/ui_acceptance.mjs android/build/screenshots
```

## 桌面端构建

在 Windows 上进入 `desktop/` 运行 `powershell -ExecutionPolicy Bypass -File build.ps1`（脚本会下载 WebView2 SDK 并调用系统 `csc.exe`）。本次源码更新未在 Windows 上实际编译桌面 exe，需在 Windows 环境验证。

## 安全说明

- API Key 只经 `SecureConfigStore` 用 Android Keystore AES-256-GCM 加密保存到应用私有目录，不写入 `localStorage`，不写日志；页面只显示 `•••• 后四位`。
- 本仓库不包含任何真实 API Key、签名密钥库或用户数据。
- 共享笔记、话题、消息、主持人、认真模式均保存在 WebView `localStorage`；覆盖安装（同签名）不会丢失。

## 制作说明（来源标注）

- 施工单与验收：Muse（诺诺）
- 界面骨架与安卓移植：Claude Code（经 ccswitch 接入 DeepSeek 模型）
- 核心功能：Codex
- v1.1.0 Claude 席位与自动更新：Codex
- APP 图标：Muse 生成
- 无第三方代码；席位头像为自制占位图（诺诺头像除外）
- 协议：MIT（见 LICENSE）
