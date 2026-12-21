package app

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"path/filepath"
	"time"

	"github.com/gxy1110/cc-ssh/core/internal/api"
	"github.com/gxy1110/cc-ssh/core/internal/mcp"
	"github.com/gxy1110/cc-ssh/core/internal/monitor"
	"github.com/gxy1110/cc-ssh/core/internal/sftp"
	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	"github.com/gxy1110/cc-ssh/core/internal/vault"
	"github.com/gxy1110/cc-ssh/core/webembed"
)

// MachineKeyStore re-exports the vault auto-unlock key storage interface for desktop/mobile hosts.
type MachineKeyStore = vault.MachineKeyStore

// Config controls how an embedded cc-ssh core instance is started.
type Config struct {
	Version            string
	ListenAddr         string
	FallbackRandomPort bool
	DataDir            string
	IdleLockMins       int
	KeyStore           MachineKeyStore
	DisableWebUI       bool
	DeviceSession      bool // mobile only, requires a supplied device keystore
}

// Instance represents a running embedded cc-ssh core (Vault + SSH + SFTP + Monitor + MCP + API).
type Instance struct {
	vault        *vault.Vault
	ssh          *sshmgr.Manager
	httpSrv      *http.Server
	ln           net.Listener
	listenAddr   string
	deviceCookie string
}

// Start initializes the encrypted vault, tries auto-unlock, and starts the HTTP/WS/MCP server.
func Start(cfg Config) (*Instance, error) {
	if cfg.Version == "" {
		cfg.Version = "dev"
	}
	if cfg.ListenAddr == "" {
		cfg.ListenAddr = "127.0.0.1:2280"
	}
	if cfg.DataDir == "" {
		cfg.DataDir = "./data"
	}

	dbPath := filepath.Join(cfg.DataDir, "vault.db")
	machineKeyPath := filepath.Join(cfg.DataDir, "machine.key")
	v, err := vault.Open(dbPath, machineKeyPath)
	if err != nil {
		return nil, fmt.Errorf("open vault: %w", err)
	}
	if cfg.KeyStore != nil {
		v.SetMachineKeyStore(cfg.KeyStore)
	}
	unlocked, err := v.TryAutoUnlock()
	if err != nil {
		log.Printf("auto-unlock warning: %v", err)
	} else if unlocked {
		log.Printf("vault auto-unlocked")
	}

	mgr := sshmgr.NewManager(v)
	sftpSvc := sftp.NewService(mgr)
	monCol := monitor.NewCollector(mgr)
	mcpSrv := mcp.NewServer(cfg.Version, v, mgr, sftpSvc, monCol)

	embeddedFS, fsErr := webembed.FS()
	if cfg.DisableWebUI || fsErr != nil {
		embeddedFS = nil
	}

	apiSrv := api.NewServer(cfg.Version, v, mgr, sftpSvc, monCol, mcpSrv, embeddedFS, cfg.IdleLockMins)

	ln, err := net.Listen("tcp", cfg.ListenAddr)
	if err != nil && cfg.FallbackRandomPort {
		ln, err = net.Listen("tcp", "127.0.0.1:0")
	}
	if err != nil {
		mgr.CloseAll()
		_ = v.Close()
		return nil, fmt.Errorf("listen %s: %w", cfg.ListenAddr, err)
	}

	handler := apiSrv.Handler()
	if cfg.DeviceSession {
		// The Android LAN toggle shares only MCP. Keep the SSH workspace local.
		local := handler
		handler = http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			ip, _, _ := net.SplitHostPort(r.RemoteAddr)
			if !net.ParseIP(ip).IsLoopback() {
				if r.URL.Path != "/mcp" {
					http.NotFound(w, r)
					return
				}
				mcpSrv.ServeHTTP(w, r)
				return
			}
			local.ServeHTTP(w, r)
		})
	}
	httpSrv := &http.Server{
		Handler:           handler,
		ReadHeaderTimeout: 15 * time.Second,
	}

	inst := &Instance{
		vault:      v,
		ssh:        mgr,
		httpSrv:    httpSrv,
		ln:         ln,
		listenAddr: ln.Addr().String(),
	}

	if cfg.DeviceSession && cfg.KeyStore != nil && unlocked {
		inst.deviceCookie = apiSrv.NewSessionCookie().String()
	}
	go func() {
		if err := httpSrv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Printf("cc-ssh http serve error: %v", err)
		}
	}()

	return inst, nil
}

// TakeDeviceCookie transfers the startup session to the native client once.
func (i *Instance) TakeDeviceCookie() string {
	cookie := i.deviceCookie
	i.deviceCookie = ""
	return cookie
}

// ListenAddr returns the bound host:port string.
func (i *Instance) ListenAddr() string {
	return i.listenAddr
}

// URL returns the local HTTP base URL suitable for opening in WebView or browser.
func (i *Instance) URL() string {
	host, port, err := net.SplitHostPort(i.listenAddr)
	if err != nil {
		return "http://" + i.listenAddr
	}
	if host == "" || host == "0.0.0.0" || host == "::" {
		host = "127.0.0.1"
	}
	return fmt.Sprintf("http://%s:%s", host, port)
}

// MCPURL returns the Streamable HTTP MCP endpoint URL.
func (i *Instance) MCPURL() string {
	return i.URL() + "/mcp"
}

// Close gracefully stops the HTTP server, active SSH/PTY sessions, and vault.
func (i *Instance) Close() error {
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = i.httpSrv.Shutdown(ctx)
	i.ssh.CloseAll()
	return i.vault.Close()
}
