# 智能体办公室 Android v1.3.0

包名 com.agentoffice.app，versionCode 6，最低 API 26，目标 API 35。手机页面以 assets/office.html 为准。源码包只含 Android 工程，已排除桌面模板及旧页面生成器。

## 构建

使用 Bash、Python 3、JDK 17 和 Android SDK 35（build-tools 35.0.0）。导出 JAVA_HOME、ANDROID_SDK_ROOT、SIGNING_KEYSTORE、SIGNING_STORE_PASS、SIGNING_KEY_ALIAS 后在 android/ 运行 bash scripts/build_apk.sh。签名文件必须外部提供，脚本默认密钥口令和库口令相同。正式覆盖安装须与原包证书一致，不要卸载旧应用或清空数据。

## 代码位置

- MainActivity.java 负责系统选图、后台调度、站内资源响应和原有更新桥接。
- PhotoStore.java 负责私有目录 photos、SQLite 索引 attachments.db、图片解码及独立压缩。图片长边和质量逐级下调，默认处理图上限 768 KB。
- OfficeService.java 负责按席位组装请求和按同一主机查询钱包。未知能力仅发送图片描述。Google 官方纯文字沿用原生协议，视觉请求使用同主机 OpenAI 兼容端点。
- assets/office.html 负责界面、话题和轮次。视觉设置和大小上限即时保存，模型地址与密钥仍需点击保存。长记忆工作线程收到文字，附件 ID 仅用于聊天记录关联。
- tests/ 下的原有回归工具使用模拟数据。tests/static_release.py 可用 Python 3 检查 APK 与页面、关键静态约束。可选第二参数为原版源码包。证书需单独用 apksigner verify --verbose --print-certs 对比。

## 余额依据

- https://xiaoxin.run/docs 的账号余额与今日用量。GET /v1/account，读取 balance.wallet 及 USD 单位。
- https://totokens.cc/key-usage 的官方查询页。GET /v1/usage，读取钱包 balance。单把密钥限额和订阅余量不等于钱包余额。
- https://724codes.com/docs 未找到可凭模型 Key 读取钱包的公开说明。保留未知，未发出猜测请求。
