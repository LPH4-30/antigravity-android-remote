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
- **双分组真实用量监控**：按 **Gemini 系列** 与 **Claude / GPT 系列** 拆分为「本周累计 + 近 5 小时滚动窗口」真实本地 Token 消耗统计与缓存命中率，支持自定义分组提醒上限。
  > **注意**：由于目前技术限制（Antigravity 桌面端尚未开放云端账号实时剩余额度的本地查询接口），手机端暂无法直接获取官方云端的实时剩余百分比；当前展示的均为本机真实对话记录统计的参考消耗，官方精确剩余额度请以电脑端为准，后续如有可行方案会持续更新跟进。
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

> **关于后台常驻与开机自启**：
> - **一键开机自启（Windows 推荐）**：首次配对或绑定中转服务器后，可运行 `cd bridge && .\install-autostart.ps1 -StartNow` 将伴侣服务注册为开机后台常驻（无需管理员权限；卸载运行 `.\uninstall-autostart.ps1`）。开启后，**查看历史会话、工作区改动、终端日志、蜂群看板与用量统计**均在开机后全自动在线；若系统环境变量配置了 `GEMINI_API_KEY`，远程执行任务也可 24 小时全自动无人值守。
> - **零 API Key 桌面账号模式说明**：如果使用免密钥直连本机 Antigravity 桌面端账号，由于桌面端重启后会刷新本地临时通行证，因此**重启 Antigravity 桌面端后**需要在 Antigravity 内置终端里重新运行一次 `npm start` 拉起伴侣服务（桌面端不关则一直保持在线）。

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
