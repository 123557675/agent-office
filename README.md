# 智能体办公室 · Agent Office

多 AI 群聊桌面应用：六席（ChatGPT、Gemini、Grok、豆包、DeepSeek、诺诺克隆）在一个群里轮流发言，主持人开场与总结。支持闲聊/认真双模式、长期记忆（共享笔记本）、每席独立 API Key 与自定义中转地址、ChatGPT 特邀嘉宾模式。

## 来源与制作

- 代码由 AI 协作完成，无第三方代码：
  - 施工单与验收：Muse（诺诺）
  - 界面骨架与安卓移植：Claude Code（经 ccswitch 接入 DeepSeek 模型）
  - 核心功能（API 接入、轮次调度、双模式、长期记忆、克隆席位）：Codex
  - APP 图标：Muse 生成
- 席位头像为自制占位图（纯色圆 + 缩写）；诺诺头像为原创卡通形象。
- 本仓库采用 MIT License，见 [LICENSE](LICENSE)。

## 结构

| 路径 | 说明 |
|---|---|
| `office.html` | 群聊界面（单文件） |
| `Office.cs` | Windows 桌面宿主与后端逻辑（API 调用、轮次、记忆） |
| `avatars/` | 六席头像（占位图 + 诺诺） |
| `build.ps1` | 构建脚本 |

## 使用

1. Windows 上运行 `build.ps1` 构建，或直接运行已打包的 exe。
2. 状态页为每席填入自己的 API Key（只存本地加密保存，不回显明文）；自定义地址留空走官方，填了走 OpenAI 兼容中转。
3. 选主持人，发消息即开一轮：主持开场 → 各席发言 → 主持总结。

> 仓库中不含任何 API Key。Key 只保存在你本机，请勿提交到版本控制。
