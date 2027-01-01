# 智能体办公室（Android）v1.1.1

多 AI 群聊安卓应用：群聊页 + 状态与设置页，七席（ChatGPT、Gemini、Grok、豆包、DeepSeek、Claude、诺诺克隆主持席），闲聊/认真双模式、共享笔记本、Key 加密保存、GitHub Release 检查更新。

- 包名：`com.agentoffice.app`，版本 1.1.1（versionCode 4）
- v1.1.1：聊天气泡长按复制整条消息、长按选中复制，复制成功轻提示。
- v1.1.0：新增 Claude 席位与自动更新。
- 源码在 `android/`，构建与测试见 `android/README.md`。签名密钥库不含在仓库中。
- 本仓库只保留手机端，电脑端已移除。

## 制作说明（来源标注）
- 施工单与验收：Muse（诺诺）
- 界面骨架与安卓移植：Claude Code（经 ccswitch 接入 DeepSeek 模型）
- 核心功能：Codex
- v1.1.0 Claude 席位与自动更新、v1.1.1 气泡可复制：Codex
- APP 图标：Muse 生成
- 无第三方代码；席位头像为自制占位图（诺诺头像除外）
- 协议：MIT（见 LICENSE）
