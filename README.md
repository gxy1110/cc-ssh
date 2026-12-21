# cc-ssh

cc-ssh 是一款跨平台 SSH 客户端，支持多会话终端、跳板机、代理、SFTP 文件管理、在线编辑、系统监控和命令片段。

* **连接与恢复**　切换工具页保留终端连接。网络中断时尝试重新附着已有会话，服务端已结束的 SSH 会话需要重新连接。不会自动重发命令。
* **移动端**　手机浏览器采用单页导航，平板在空间允许时显示主机列表，桌面支持分屏、拖动标签排序、双击人工标签新建连接和 Alt+Enter 专注模式。
* **凭据与备份**　主机密码和私钥由加密库保管。Android 本机模式可通过系统 Keystore 自动解锁，详见 [Android 说明](android/README.md)。
* **可选 MCP 扩展**　按需为指定主机开放 AI 权限，并配置 Token 的主机、工具范围和有效期。正常使用 SSH 无需配置 MCP。

* **多平台覆盖**：
  * **Linux / iStoreOS**：Go 静态单二进制（内嵌完整 WebUI + `pm2` 托管）与多架构 Docker 镜像（`ghcr.io/gxy1110/cc-ssh:latest`）
  * **Windows 桌面端**：Wails v2 原生轻量客户端（复用 WebUI + Windows DPAPI 密钥保护 + 系统托盘常驻 MCP + 附带 `cc-ssh-cli.exe`）
  * **Android 客户端**：Kotlin Jetpack Compose（完整接入 [`gxy1110/designkit`](https://github.com/gxy1110/designkit) 双主题与液态玻璃底栏 + `gomobile` 内嵌 Go Core + Android Keystore 保护 + 本机/局域网网关双模式）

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

1. 在 WebUI 的 **MCP 扩展**页面创建一个 Agent Token（可限定允许访问的主机别名/标签和工具范围）。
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
