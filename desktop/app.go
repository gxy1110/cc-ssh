package main

import (
	"context"
	_ "embed"
	"encoding/json"
	"log"
	"os"
	"path/filepath"
	"sync/atomic"

	"github.com/energye/systray"
	"github.com/gxy1110/cc-ssh/core/pkg/app"
	"github.com/wailsapp/wails/v2/pkg/runtime"
)

//go:embed assets/tray.ico
var trayIcon []byte

type desktopConfig struct {
	ListenAddr string `json:"listen_addr"`
}

// DesktopApp bridges Wails window lifecycle, Windows DPAPI vault protection, and System Tray.
type DesktopApp struct {
	ctx      context.Context
	inst     *app.Instance
	quitting atomic.Bool
}

func NewDesktopApp(inst *app.Instance) *DesktopApp {
	return &DesktopApp{inst: inst}
}

func (a *DesktopApp) startup(ctx context.Context) {
	a.ctx = ctx
	go a.runTray()
}

func (a *DesktopApp) beforeClose(ctx context.Context) bool {
	if a.quitting.Load() {
		return false // allow process to exit cleanly
	}
	// Minimize to system tray so local MCP server stays online for Antigravity / Claude / Cursor.
	runtime.WindowHide(ctx)
	return true
}

func (a *DesktopApp) shutdown(_ context.Context) {
	systray.Quit()
	if a.inst != nil {
		_ = a.inst.Close()
	}
}

// GetServerURL is exposed to the Wails bootstrap HTML so WebView2 navigates directly
// to the embedded local core (full WebSocket, Clipboard, and SFTP download support).
func (a *DesktopApp) GetServerURL() string {
	if a.inst == nil {
		return ""
	}
	return a.inst.URL()
}

func (a *DesktopApp) runTray() {
	systray.Run(func() {
		systray.SetIcon(trayIcon)
		systray.SetTitle("cc-ssh")
		systray.SetTooltip("cc-ssh — SSH 客户端 & 本地 MCP 网关 (" + a.inst.MCPURL() + ")")

		mShow := systray.AddMenuItem("显示 cc-ssh 主窗口", "Restore window")
		mBrowser := systray.AddMenuItem("在浏览器中打开 WebUI", "Open in default browser")
		mCopyMCP := systray.AddMenuItem("复制本机 MCP 端点地址", "Copy local MCP endpoint URL")
		systray.AddSeparator()
		mQuit := systray.AddMenuItem("彻底退出 cc-ssh", "Quit and stop MCP server")

		systray.SetOnClick(func(menu systray.IMenu) {
			runtime.WindowShow(a.ctx)
			runtime.WindowUnminimise(a.ctx)
		})
		systray.SetOnDClick(func(menu systray.IMenu) {
			runtime.WindowShow(a.ctx)
			runtime.WindowUnminimise(a.ctx)
		})

		mShow.Click(func() {
			runtime.WindowShow(a.ctx)
			runtime.WindowUnminimise(a.ctx)
		})
		mBrowser.Click(func() {
			runtime.BrowserOpenURL(a.ctx, a.inst.URL())
		})
		mCopyMCP.Click(func() {
			_ = runtime.ClipboardSetText(a.ctx, a.inst.MCPURL())
		})
		mQuit.Click(func() {
			a.quitting.Store(true)
			systray.Quit()
			runtime.Quit(a.ctx)
		})
	}, func() {
		log.Printf("system tray exited")
	})
}

func resolveDesktopDataDir() string {
	// Portable mode: if cc-ssh.portable exists beside executable, store data locally.
	if exe, err := os.Executable(); err == nil {
		dir := filepath.Dir(exe)
		if _, err := os.Stat(filepath.Join(dir, "cc-ssh.portable")); err == nil {
			return filepath.Join(dir, "data")
		}
	}
	cfgDir, err := os.UserConfigDir()
	if err != nil || cfgDir == "" {
		return "./data"
	}
	return filepath.Join(cfgDir, "cc-ssh")
}

func loadDesktopConfig(dataDir string) desktopConfig {
	cfg := desktopConfig{ListenAddr: "127.0.0.1:2280"}
	p := filepath.Join(dataDir, "desktop.json")
	raw, err := os.ReadFile(p)
	if err != nil {
		return cfg
	}
	_ = json.Unmarshal(raw, &cfg)
	if cfg.ListenAddr == "" {
		cfg.ListenAddr = "127.0.0.1:2280"
	}
	return cfg
}
