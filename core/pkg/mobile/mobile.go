package mobile

import (
	"errors"

	"github.com/gxy1110/cc-ssh/core/pkg/app"
)

// KeyStoreBridge is implemented by Android (Kotlin) using Android Keystore
// to protect the local auto-unlock key with hardware-backed AES-GCM.
type KeyStoreBridge interface {
	ReadKey() ([]byte, error)
	WriteKey(key []byte) error
	DeleteKey() error
	Exists() bool
}

type bridgeAdapter struct {
	b KeyStoreBridge
}

func (a *bridgeAdapter) ReadKey() ([]byte, error) { return a.b.ReadKey() }
func (a *bridgeAdapter) WriteKey(k []byte) error  { return a.b.WriteKey(k) }
func (a *bridgeAdapter) DeleteKey() error         { return a.b.DeleteKey() }
func (a *bridgeAdapter) Exists() bool             { return a.b.Exists() }

// Engine wraps an embedded cc-ssh core instance for gomobile Android bindings.
type Engine struct {
	inst *app.Instance
}

// Start boots the embedded cc-ssh Go core inside the Android app process.
// listenAddr defaults to "127.0.0.1:2280" (or "0.0.0.0:2280" to expose LAN MCP from Android).
func Start(dataDir string, listenAddr string, version string, ks KeyStoreBridge) (*Engine, error) {
	if dataDir == "" {
		return nil, errors.New("dataDir is required")
	}
	if listenAddr == "" {
		listenAddr = "127.0.0.1:2280"
	}
	var store app.MachineKeyStore
	if ks != nil {
		store = &bridgeAdapter{b: ks}
	}
	inst, err := app.Start(app.Config{
		Version:            version,
		ListenAddr:         listenAddr,
		FallbackRandomPort: true,
		DataDir:            dataDir,
		KeyStore:           store,
		DisableWebUI:       false,
		DeviceSession:      true,
	})
	if err != nil {
		return nil, err
	}
	return &Engine{inst: inst}, nil
}

// TakeDeviceCookie is a private process handoff, never part of the REST API.
func (e *Engine) TakeDeviceCookie() string {
	if e == nil || e.inst == nil {
		return ""
	}
	return e.inst.TakeDeviceCookie()
}

// BaseUrl returns the local HTTP base URL (e.g. http://127.0.0.1:2280).
func (e *Engine) BaseUrl() string {
	if e == nil || e.inst == nil {
		return ""
	}
	return e.inst.URL()
}

// McpUrl returns the Streamable HTTP MCP endpoint URL.
func (e *Engine) McpUrl() string {
	if e == nil || e.inst == nil {
		return ""
	}
	return e.inst.MCPURL()
}

// ListenAddr returns the bound host:port address.
func (e *Engine) ListenAddr() string {
	if e == nil || e.inst == nil {
		return ""
	}
	return e.inst.ListenAddr()
}

// Stop gracefully closes all SSH sessions, HTTP server, and the encrypted vault.
func (e *Engine) Stop() error {
	if e == nil || e.inst == nil {
		return nil
	}
	err := e.inst.Close()
	e.inst = nil
	return err
}
