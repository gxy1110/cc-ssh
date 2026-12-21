# cc-ssh Windows Desktop（Wails v2）

* **原生轻量窗口**：基于 Windows WebView2，直接内嵌 Go 核心引擎与完整 WebUI（多标签分屏终端、SFTP/CodeMirror 6/图片灯箱、实时监控、MCP 网关）。
* **Windows DPAPI 凭据保护**：开启「自动解锁」后，自动解锁密钥通过当前 Windows 用户账户的 DPAPI（`CryptProtectData`）加密存储于 `%APPDATA%\cc-ssh\machine.dpapi`，无明文密钥落盘。
* **系统托盘后台常驻**：点击关闭按钮最小化至系统托盘，本机 MCP 网关（默认 `http://127.0.0.1:2280/mcp`）保持常驻在线供 Antigravity / Claude Code / Cursor 调用；右键托盘菜单可彻底退出。
* **绿色便携模式**：在 `cc-ssh.exe` 同目录新建空文件 `cc-ssh.portable`，加密库与配置将保存在同目录 `./data/` 下。
* **附带 `cc-ssh-cli.exe`**：可直接用于 `cc-ssh-cli mcp bridge --url http://192.168.x.x:2280/mcp` 桥接局域网 iStoreOS 网关。
