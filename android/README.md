# 智能体办公室 Android v1.4.1

包名 com.agentoffice.app，versionCode 9，最低 API 26，目标 API 35。手机页面以 assets/office.html 为准。源码包只含 Android 工程，已排除桌面模板、旧页面生成器、真实 Key、签名密钥库和构建产物。

## v1.4.1 单独追问

长按席位发言，选择单独追问。输入框显示目标与被选原话。问答留在当前话题，追问只发送给被选席位。使用独立的 follow 请求和回复类型，不创建轮次。文字草稿保存被追问消息的索引，消息引用不复制到笔记。新附图仍用原视觉设置。凯撒的提问全文自动进入共享笔记，模型答复仅在手动引用并确认后进入共享笔记。

复查时可在 android/ 运行 python tests/static_release.py 新版APK 原版源码ZIP。专项界面测试使用 Playwright，在安装 Playwright 并设置 CHROME_PATH 后执行 node tests/follow_acceptance.cjs。测试使用虚拟页面和模拟桥接，不需要真实 Key。

## v1.4.0 变更

### 话题草稿与滚动保护

- 每个话题在原有话题库 `state.topics[]` 中增加 `draft` 文本字段，按话题 ID 读取与保存；输入后 300ms 防抖写入 `office-app-v1-state`，不新增存储键。切换话题、打开状态页、切后台（`visibilitychange` 隐藏、`pagehide`、`beforeunload`）及失焦（`blur`）强制保存；Android 外壳在 `MainActivity.onPause()` / `onDestroy()` 调用页面 `__officeFlushDraft()` 再强制保存一次。发送成功时用户消息入列与 `draft` 清空在同一次 `saveState()` 写入完成。状态页话题列表显示「草稿」标记。
- 未发送图片只保存在页面内存 `drafts` Map（按话题 ID），不进入 `draft` 字符串、不写入 localStorage，也不保存任何临时路径或 `content://` 地址；切走、删除当前话题或发送后立即清除。切话题时调用原生 `removePhoto` 删除未发送图片，并提示「已切换话题，未发送图片已移除，请重新选择」。草稿不进入消息列表，不参与共享笔记本整理或跨话题召回。
- 滚动跟随只由用户最后一次滚动手势的落点决定：手势结束时 `scrollTop >= scrollHeight - clientHeight` 即恢复跟随，否则离开跟随，不设任何像素阈值。支持触摸、鼠标/滚轮和键盘翻页手势；列表使用 `overflow-anchor: none` 与 `ResizeObserver` 保护。离开跟随后，新消息、回复逐段增长、图片加载、错误气泡出现、键盘/视口高度变化五类高度变化都不会拉动视口（保持离开时的 `scrollTop`），底部出现「回到底部 / 有新消息」条，点击后回到最新并恢复跟随；用户自己滚回底部也会恢复跟随。
- 图片消息按宽高比占位：`PhotoStore.importPhoto` 返回原始宽高 `w` / `h`，发送时保存到消息的 `photoW` / `photoH`；页面按最大 170×240 计算占位宽高并写入 `aspect-ratio`，旧图片消息从标签里的「宽×高」解析，无尺寸时用固定 4:3 占位，图片加载前后布局尺寸不变。
- 代码块 `.snippet pre` 限定最大高度 240px，内部纵向滚动（`overflow-y: auto`、`overscroll-behavior: contain`），复制按钮仍复制完整代码。

### 顶部只读状态条

- 群聊页顶部新增可折叠只读状态条 `#runStrip`：默认折叠显示摘要（参会数、主持、主笔、轮次进度、失败席），展开后分「参会席位 / 主持 / 主笔 / 轮次进度 / 失败席 / 席位状态」六行。条内无输入控件，仅可点击状态标签跳转到状态页对应席位设置或余额区并高亮。
- 状态枚举：`未配Key`、`余额不可用`、`超时失败`、`特邀不参会`、`已配未参会`，分别携带 `data-seat-status`，点击跳设置或余额。DeepSeek 官方余额接口新增读取 `is_available=false` 并在结果里返回 `available=false`；页面据此（或余额数值全部不大于 0）标记「余额不可用」，豆包仍保持官方无 API Key 接口的未知状态，不编造余额。
- 主持、主笔、参会只从可用且允许参会的席位中选择：已配置 Key/模型、余额可用、特邀席已开启特邀；诺诺仅可主持且依赖 DeepSeek 官方配置，界面统一标注「诺诺（非本人）」。切换特邀开关不会自动把该席设为主持或默认主持；原主持失效时只在已配置且非特邀、非诺诺的席位中回退。
- 轮次进行中仍可在状态页修改主持与特邀（以及配置），当前轮冻结 `run.plan` 与 `run.invited` 快照继续跑完，状态条和状态页提示「阵容已修改，下一轮生效」；下一轮按新阵容生成计划。
- 版本号升至 1.4.0（versionCode 8），更新检查与覆盖安装逻辑不变。

### 保留的 v1.3.1 余额能力

- 状态页「余额」区显示 DeepSeek、豆包两席余额并提供手动刷新，原「刷新全部余额」及席位卡片余额行同步保留；仅使用已保存配置查询。
- DeepSeek：`GET https://api.deepseek.com/user/balance`，`Authorization: Bearer <key>`，按 `CNY 110.00` 等显示币种与余额；仅官方 `api.deepseek.com`（含 `/v1`）或留空地址查询，自定义中转不发送 Key。无 Key、失败、异常或断网显示未知并带简短原因，不崩溃、不回显 Key。
- 豆包：火山方舟数据面 API Key 仅用于模型调用，余额/用量查询属于管控面且只支持 Access Key 签名或 SSO，无可用 API Key 接口，固定显示「未知 · 官方无 API Key 余额接口」，不猜测请求。

## 构建

使用 Bash、Python 3、JDK 17 和 Android SDK 35（build-tools 35.0.0）。导出 `JAVA_HOME`、`ANDROID_SDK_ROOT`、`SIGNING_KEYSTORE`、`SIGNING_STORE_PASS`、`SIGNING_KEY_ALIAS` 后在 `android/` 运行 `bash scripts/build_apk.sh`。签名文件必须外部提供，脚本默认密钥口令和库口令相同。正式覆盖安装须与原包证书一致，不要卸载旧应用或清空数据。v1.4.0 发布包使用的证书 SHA-256 为 `05:06:84:0E:5A:FB:8C:6F:D2:81:81:7F:C5:F2:B3:D9:71:3D:F5:E4:41:95:C8:20:BF:E2:D4:E0:42:24:9B:93`（与 v1.3.0 / v1.3.1 相同）。

## 代码位置

- `MainActivity.java`：新增 `onPause()` / `onDestroy()` 调用页面 `__officeFlushDraft()` 保存草稿；系统选图、后台调度、站内资源、更新桥接与长按复制菜单保持不变。
- `SecureConfigStore.java` / `ConfigStore.java`：Key 加密存储，本轮未改动。
- `PhotoStore.java`：私有目录 photos、SQLite 索引 attachments.db、图片解码压缩不变；`importPhoto` 返回值补充 `w` / `h` 供宽高比占位。
- `OfficeService.java`：DeepSeek 余额解析补充 `is_available=false` 到 `available=false` 的信号；原余额接口、模型调用、未知能力图片描述、Google 原生协议等逻辑不变。
- `assets/office.html`：新增草稿生命周期（`scheduleTopicDraftSave` / `flushTopicDraft` / `leaveActiveTopicForSwitch`）、滚动跟随守卫（`isAtLatest` / `setupScrollGuard` / `newMsgBar`）、宽高比占位（`photoDims` / `thumb`）、只读状态条（`renderStatusStrip` / `jumpFromStrip`）、席位可用性与状态枚举（`eligible` / `makePlan` / `ensureHost` / `seatStatus`）及冻结轮次快照（`run.invited`）。受保护的七席配置、双模式、轮次、长记忆、检查更新、气泡复制、白天模式、回车换行、发图片等原有区块保持不变。
- `tests/`：
  - `static_release.py`：检查 APK CRC、内嵌页面、无签名容器、原有约束、余额约束及 v1.4.0 草稿/滚动/占位/代码块/状态条/状态枚举/阵容约束；第二参数传 v1.3.1 源码包时对比受保护文件、页面区块与清单（仅版本号不同）。
  - `OfficeServiceTest.java`、`UpdateServiceTest.java`：纯 JVM 单元测试，不访问外网。
  - `ui_acceptance.mjs`：原有无头 Chrome 页面回归（需 Chrome 与 JDK 17）。
  - `balance_acceptance.mjs`：v1.3.1 余额区无头 Chrome 回归。
  - `v140_acceptance.mjs`：本轮新增，使用 Node 模拟原生桥与无头 Chrome，覆盖话题草稿防抖/切换/后台与销毁钩子/发送同事务清除、未发送图片不落盘与切话题提示、草稿不进笔记本、滚动跟随手势及五类高度变化保护、图片宽高比占位与加载不位移、代码块限高内部滚动与完整复制、只读状态条折叠/展开与跳转、五种席位状态、主持主笔参会资格、诺诺非本人、特邀不自动默认、进行中改阵容下一轮生效；不需要模拟器、真实 Key 或外网。

## 余额依据

- DeepSeek 官方「查询余额」：https://api-docs.deepseek.com/zh-cn/api/get-user-balance/ 。`GET /user/balance`，`Authorization: Bearer <DEEPSEEK_API_KEY>`，返回 `is_available` 与 `balance_infos[]`（`currency` 为 CNY/USD，`total_balance` 为字符串）。
- 火山方舟 Base URL 及鉴权：https://docs.volcengine.com/docs/ark/base-url-and-authentication 。数据面 API Key 用于 `/api/v3` 模型调用；管控面 API 使用 Access Key 签名。
- 火山方舟推理用量：https://docs.volcengine.com/docs/ark/get-inference-usage-api （`GetInferenceUsage`，仅支持 Access Key 鉴权）。
- 火山方舟套餐 AFP 额度：https://docs.volcengine.com/docs/ark/get-afp-usage-api （`GetAFPUsage`，仅支持 Access Key 鉴权）；余额查询能力另见 ArkCLI「用量与诊断」https://docs.volcengine.com/docs/ark/usage-and-diagnostics 。
- https://xiaoxin.run/docs 的账号余额与今日用量。`GET /v1/account`，读取 `balance.wallet` 及 USD 单位（原有）。
- https://totokens.cc/key-usage 的官方查询页。`GET /v1/usage`，读取钱包 `balance`；单把密钥限额和订阅余量不等于钱包余额（原有）。
- https://724codes.com/docs 未找到可凭模型 Key 读取钱包的公开说明。保留未知，未发出猜测请求（原有）。
