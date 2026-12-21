package main

import (
	"embed"
	"log"
	"os"

	"github.com/gxy1110/cc-ssh/core/pkg/app"
	"github.com/wailsapp/wails/v2"
	"github.com/wailsapp/wails/v2/pkg/options"
	"github.com/wailsapp/wails/v2/pkg/options/assetserver"
	"github.com/wailsapp/wails/v2/pkg/options/windows"
)

//go:embed all:frontend
var assets embed.FS

var version = "dev"

func main() {
	dataDir := resolveDesktopDataDir()
	cfg := loadDesktopConfig(dataDir)
	if envListen := os.Getenv("CC_SSH_LISTEN"); envListen != "" {
		cfg.ListenAddr = envListen
	}

	inst, err := app.Start(app.Config{
		Version:            version,
		ListenAddr:         cfg.ListenAddr,
		FallbackRandomPort: true,
		DataDir:            dataDir,
		KeyStore:           newPlatformKeyStore(dataDir),
	})
	if err != nil {
		log.Fatalf("start cc-ssh core: %v", err)
	}

	deskApp := NewDesktopApp(inst)
	err = wails.Run(&options.App{
		Title:         "cc-ssh",
		Width:         1360,
		Height:        860,
		MinWidth:      960,
		MinHeight:     620,
		AssetServer:   &assetserver.Options{Assets: assets},
		OnStartup:     deskApp.startup,
		OnBeforeClose: deskApp.beforeClose,
		OnShutdown:    deskApp.shutdown,
		Bind:          []interface{}{deskApp},
		Windows: &windows.Options{
			WebviewIsTransparent: false,
			WindowIsTranslucent:  false,
			Theme:                windows.SystemDefault,
		},
	})
	if err != nil {
		log.Fatalf("wails run error: %v", err)
	}
}
