# cc-ssh Android 客户端（Jetpack Compose + DesignKit + gomobile）

* **DesignKit 双主题原生体验**：完整接入 [`gxy1110/designkit`](https://github.com/gxy1110/designkit) 的 `:designkit-core` 与 `:designkit-components`，原生支持 **Miuix** 与 **Material 3 Expressive** 双风格切换、默认亮色/暗色/AMOLED 纯黑、液态玻璃悬浮底栏（API 33+ 实时采样，低版本自动降级实色）、折叠顶栏与 `PagerNavigationSpringSpec` 弹性翻页，平板端自动切换侧边栏。
* **本机 Go Core + 局域网网关双模式**：
  * **本机模式**：通过 `gomobile` 将 Go 核心引擎打包为 `ccsshcore.aar` 内嵌到 App 中，手机离线即可直连 SSH、管理 SFTP/监控并按需开启本机或局域网 MCP 网关。
  * **局域网网关模式**：一键切换到 iStoreOS / Linux 上的 `cc-ssh` 服务端（如 `http://192.168.31.62:2280`）。
* **Android Keystore 硬件级保护**：自动解锁密钥通过 `AndroidKeyStore`（AES-256-GCM）加密存储；支持与 Windows/Linux 完全互通的 `.ccssh` 加密备份导入导出。
* **触控快捷按键栏**：终端工作台底部配备 `ESC`、`TAB`、`Ctrl+C`、`Ctrl+D`、`方向键`、`|`、`/` 等高频运维快捷键。

> UI 组件库源自 `gxy1110/designkit`（GPL-3.0-or-later，许可文件保留于 `android/LICENSE-DESIGNKIT`）。
