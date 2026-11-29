# Antigravity Android Remote（反重力手机端）

> **由一名热爱折腾的中国高中生独立构建** · 用手机随时随地远程监控并操控电脑上的 Google Antigravity。
>
> *Built independently by a Chinese high school student — a native Android remote-control client, Desktop Companion Bridge, and optional self-hosted Relay server for Google Antigravity.*

---

## 为什么做这个项目？（About the Author）

我是一名普通的高中生，平时课余时间喜欢写代码、折腾 AI Agent 和移动开发。在用电脑上的 **Google Antigravity** 跑长任务和多代理蜂群（Swarm）时，经常遇到「人离开电脑了，但还想在手机上看任务进度、查代码改动、临时切模型或者发一条指令接管继续跑」的痛点。

于是干脆利用课余时间，从零把整套三端系统全部打了出来：
- **原生 Android 客户端**（Kotlin + Jetpack Compose + Material 3）
- **Windows / 桌面端伴侣服务**（Node.js ESM，零密钥直连本机 Antigravity）
- **轻量可自建中转服务器**（支持 Google 登录 / 邮箱登录 / 多主机长连接 / 扫码秒连）

希望这个项目能帮到同样想在手机上随时远程操控 Antigravity 的开发者，也欢迎 Star、Issue 和 PR！

---

## 核心功能亮点

- **零 API Key 直连桌面端**：直接复用本机 Antigravity 桌面环境执行任务，也支持切换为官方 SDK。
- **一键带上下文接管桌面对话**：在手机上直接浏览电脑端所有历史会话（含项目分组与图片预览），发消息即可带上下文无缝接管续聊，并支持从手机相册/文件选择器上传图片、视频和文档。
- **对话内实时切换模型**：随时在对话顶部切换 Gemini 4 系列、Claude 5.5 系列与 GPT-OSS 等模型，无需重开对话。
- **Gemini 风格任务侧边栏**：
  - 顶部实时显示**「运行中任务」呼吸灯与计数**，一眼看清哪些任务正在跑；
  - 支持**按项目 / 按时间**分组、即时搜索、以及全量对话（含桌面对话）的**二次确认安全删除**。
- **双分组实时用量与官方剩余额度监控**：按 **Gemini 系列** 与 **Claude / GPT 系列** 拆分为「本周 + 近 5 小时」双窗口监控，支持通过官方 `agy` CLI 实时读取账号剩余额度百分比与重置时间，并结合本机真实对话记录统计缓存命中率与自定义提醒上限。
- **全屏交互式蜂群看板（Swarm）**：支持蜂巢拓扑与提及连线视图、双指缩放、时间线进度与指令展开。
- **工作区监控**：实时查看 Git 改动（非 Git 目录自动回退最近修改文件）、Diff 对比、以及桌面端终端执行日志。
- **双通道智能切换 + 多种登录方式**：
  - **扫码配对电脑**：手机原生相机扫电脑终端二维码，免注册 1 秒连接；
  - **Google 登录 / 邮箱登录**：通过中转服务器自动列出你名下在线的电脑主机，一键切换；
  - **智能路由**：在家同 Wi-Fi 自动走局域网直连，出门切 5G 自动走 HTTPS 加密中转。

---

## 项目结构

```text
.
├── android/   # 原生 Android 应用 (Kotlin + Jetpack Compose + Material 3)
├── bridge/    # 电脑端伴侣服务 (Node.js >= 22, 负责本地会话、工作区监控、二维码与中转长连)
├── relay/     # 可选自建的公网中转与账号服务 (Node.js >= 20, 支持 Google OAuth & 邮箱登录)
└── docs/      # 通信协议文档 (REST + WebSocket)
```

---

## 快速开始（3 分钟跑起来）

### 1. 启动电脑端伴侣服务（Bridge）

> **彻底独立常驻与断线自动重连（Windows 强烈推荐）**：
> - 首次配对或绑定中转服务器后，只需在 PowerShell 中运行一行命令即可注册为**彻底独立后台常驻服务**（无需管理员权限，支持中文路径，卸载运行 `.\uninstall-autostart.ps1`）：
>   ```powershell
>   cd bridge
>   .\install-autostart.ps1 -StartNow
>   ```
> - **三重自动重连与守护机制**：
>   1. **进程级独立守护**：完全脱离终端和 Antigravity 聊天窗口静默运行，内置单实例锁防止重复启动；若进程意外退出，守护循环会在 **3 秒内自动重新拉起**（日志超过 5 MB 自动轮转）；
>   2. **中继隧道自动重连**：断网恢复、电脑休眠唤醒或中转服重启后，电脑端伴侣服务会自动指数退避重连，保持外网通道在线；
>   3. **手机端双路无感切换**：Android 端在 Wi-Fi 与 5G/蜂窝网络切换时会自动探测局域网/公网并重连。
> - **零 API Key 桌面账号模式提示**：若电脑安装了官方 Antigravity CLI（`agy`），即使在开机独立常驻、未打开桌面端窗口时，也能自动复用本机登录态实现实时额度查看与远程任务；若使用桌面端内置直连模式，重启桌面端后可重新在内置终端运行一次 `npm start`。

确保电脑已安装 **Node.js 22+**，在 Antigravity 终端中运行：

```bash
cd bridge
npm install
npm start
```

启动后终端会直接打印**局域网地址、6 位一次性配对码与二维码**。

> 如需外网访问：
> - **方式 A（推荐，使用固定中转服）**：`node src/index.js --relay https://remoteagy.myzixi.xyz --host-token <你的主机令牌>`（首次绑定后会自动持久化保存，后续直接 `npm start` 即可自动重连）。
> - **方式 B（免服务器临时隧道）**：`node src/index.js --tunnel`（需本机安装 `cloudflared`）。

### 2. 安装并连接 Android 手机端

- 使用 Android Studio 或命令行构建安装：
  ```bash
  cd android
  ./gradlew assembleDebug
  ```
  安装包位于 `android/app/build/outputs/apk/debug/app-debug.apk`。
- 打开 App 后有两种连接方式：
  1. **扫码配对电脑**：直接扫描电脑终端里的二维码，免注册立即使用；
  2. **Google 登录 / 自建邮箱登录**：登录中转服务器账号后，直接点选你的在线电脑主机一键连接。

---

## 自建专属中转服务器（Relay，可选）

如果你有自己的云服务器（推荐 1 核 1G 及以上 Linux + 域名）：

1. 将 `relay/` 目录上传到服务器 `/opt/antigravity-relay`；
2. 复制 `relay/.env.example` 为 `.env`，填写 `RELAY_PUBLIC_URL`（如 `https://your-domain.com`），如需开启 Google 登录再填入 `GOOGLE_CLIENT_ID` 和 `GOOGLE_CLIENT_SECRET`（回调地址填 `https://your-domain.com/auth/google/callback`）；
3. 运行 `bash deploy/deploy.sh` 启动服务并配置开机自启；
4. 使用 Nginx / 宝塔面板为域名开启 HTTPS 证书，并参考 `relay/deploy/nginx-remoteagy.conf` 配置反向代理（需支持 WebSocket Upgrade）。

---

## 实时额度查看与接入指南

为了保证账号安全与版本长期稳定，本项目**完全采用官方公开能力**，不内置任何读取未公开内部接口的代码：

- **推荐：官方 Antigravity CLI 开箱即用（100% 精准对齐桌面端）**
  - 只需在电脑上安装官方 Antigravity CLI（Windows PowerShell 执行 `irm https://antigravity.google/cli/install.ps1 | iex`，macOS/Linux 执行 `curl -fsSL https://antigravity.google/cli/install.sh | bash`）；
  - 官方 CLI 会自动静默复用本机 Antigravity 桌面客户端的统一登录态，电脑端桥接服务启动后会自动识别并定时调用官方 `/usage` 与 `/credits` 命令，手机端监控页、聊天页顶部进度条以及通知栏常驻提醒会自动切换为与桌面端完全一致的真实剩余百分比、刷新时间与 AI 积分。
- **零配置兜底**：若未安装官方 CLI，手机端会自动回退为基于本机对话记录的「本地估算用量」，并在设置页支持开启「通知栏常驻剩余额度」。
- **自定义外部数据源（可选）**：如果你希望对接其他自定义数据源，可在启动桥接服务前配置以下任意一个环境变量（优先级高于官方 CLI）：
  - `BRIDGE_QUOTA_FILE`：指向一个本地 JSON 文件路径（例如 `D:\quota.json`）；
  - `BRIDGE_QUOTA_URL`：指向本机回环 HTTP 接口（仅允许 `127.0.0.1` 或 `localhost`）；
  - `BRIDGE_QUOTA_COMMAND`：指向输出标准 JSON 的本机命令。

标准 JSON 格式示例：

```json
{
  "updatedAt": "2026-11-29T11:20:00+08:00",
  "sourceLabel": "本机额度工具",
  "aiCredits": 0,
  "groups": [
    {
      "id": "gemini",
      "label": "Gemini 系列",
      "weekly": { "remainingPercent": 66, "resetAt": "2026-12-03T19:09:00+08:00" },
      "window5h": { "remainingPercent": 97, "resetAt": "2026-11-29T03:24:00+08:00" }
    },
    {
      "id": "claude_gpt",
      "label": "Claude / GPT 系列",
      "weekly": { "remainingPercent": 50, "resetAt": "2026-12-05T21:48:00+08:00" },
      "window5h": { "remainingPercent": 0, "resetAt": "2026-11-29T02:48:00+08:00" }
    }
  ]
}
```

当外部文件不存在、超时或格式异常时，桥接服务会自动平滑回退到本地估算模式，不影响聊天与任务同步。未来若 Antigravity 官方开放正式额度查询接口，本项目将第一时间提供原生支持。

---

## 安全与隐私说明

- 所有配对令牌与账号密码均采用加密哈希持久化，不明文落盘；
- 仅局域网私有地址允许 HTTP，公网连接强制要求 HTTPS / WSS 加密；
- 删对话、中止任务、注销设备等高危操作均受**二次勾选确认**与服务端校验保护；
- 中转服务器仅负责实时转发，不在云端保存你的对话历史与本地代码。

---

## 测试

```bash
# 电脑端伴侣服务测试
cd bridge && npm test

# 中转服务器测试
cd relay && npm test

# Android 单元测试
cd android && ./gradlew testDebugUnitTest
```

---

## License

MIT License — 欢迎自由使用、修改与二次开发。如果觉得一个高中生做出这套东西还挺酷的，欢迎点个 **Star** 支持一下！
