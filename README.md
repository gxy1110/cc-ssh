# cc-ssh

全平台 SSH 客户端与内置零凭证暴露 MCP（Model Context Protocol）网关。

* **零明文暴露**：不在提示词输入框或明文配置文件中放置任何服务器 IP、端口、账号、密码或私钥。所有连接信息存入本地 **AES-256-GCM + Argon2id** 加密库。
* **严格别名隔离**：AI 智能体通过 MCP 仅可见脱敏后的主机别名（如 `istoreos-home`）、分组、标签与备注，命令回显中的已知密码/私钥自动脱敏为 `[REDACTED]`。
* **主力级 SSH 客户端**：多级跳板机（ProxyJump）、SOCKS5/HTTP 代理、断线自动重连、多标签分屏终端、一体化 SFTP + CodeMirror 6 在线编辑器、FinalShell 风格实时系统监控侧栏、命令片段与广播输入、AI 活跃会话实时围观与人工一键接管。
* **多平台覆盖（已全部实现并通过 GitHub Actions 自动构建）**：
  * **Linux / iStoreOS**：Go 静态单二进制（内嵌完整 WebUI + `pm2` 托管）与多架构 Docker 镜像（`ghcr.io/gxy1110/cc-ssh:latest`）
  * **Windows 桌面端**：Wails v2 原生轻量客户端（复用 WebUI + Windows DPAPI 密钥保护 + 系统托盘常驻 MCP + 附带 `cc-ssh-cli.exe`）
  * **Android 客户端**：Kotlin Jetpack Compose（完整接入 [`gxy1110/designkit`](https://github.com/gxy1110/designkit) 双主题与液态玻璃底栏 + `gomobile` 内嵌 Go Core + Android Keystore 硬件加密 + 本机/局域网网关双模式）

---

## 快速部署（Linux / iStoreOS）

### 方式一：Docker Compose（推荐用于 iStoreOS）

```bash
cd deploy
docker compose up -d
```

默认监听 `http://<你的设备IP>:2280`，打开浏览器设置主密码即可使用。

### 方式二：纯静态单二进制 + pm2

从 [GitHub Releases](https://github.com/gxy1110/cc-ssh/releases) 下载对应架构（`linux-amd64` 或 `linux-arm64`）的二进制文件，放到 `/opt/cc-ssh/cc-ssh` 并赋予可执行权限：

```bash
chmod +x /opt/cc-ssh/cc-ssh
pm2 start deploy/pm2/ecosystem.config.js
pm2 save
```

---

## 接入 AI 智能体（MCP）

1. 在 WebUI 的 **MCP 管理**页面创建一个 Agent Token（可限定允许访问的主机别名/标签和工具范围）。
2. 为需要开放给 AI 的主机打开 **允许 AI 访问** 开关。

### Streamable HTTP（Antigravity / Claude Code / Cursor 等）

```json
{
  "mcpServers": {
    "cc-ssh": {
      "url": "http://127.0.0.1:2280/mcp",
      "headers": {
        "Authorization": "Bearer ccssh_YOUR_TOKEN"
      }
    }
  }
}
```

### Stdio Bridge（兼容仅支持 stdio 的 MCP 客户端）

```json
{
  "mcpServers": {
    "cc-ssh": {
      "command": "cc-ssh",
      "args": ["mcp", "bridge", "--url", "http://192.168.1.2:2280/mcp"],
      "env": {
        "CC_SSH_MCP_TOKEN": "ccssh_YOUR_TOKEN"
      }
    }
  }
}
```

---

## 仓库结构

```text
cc-ssh/
├── core/       # Go 统一核心引擎（Vault / SSH / SFTP / Monitor / MCP / API）
├── web/        # React + TypeScript + Vite + Tailwind + xterm.js + CodeMirror 6
├── desktop/    # Phase 2: Windows Wails 客户端
├── android/    # Phase 3: Android Compose 客户端
├── deploy/     # Dockerfile / docker-compose.yml / pm2 配置
└── .github/    # GitHub Actions CI & 多平台自动发布工作流
```
