package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strings"
	"syscall"
	"time"

	"github.com/gxy1110/cc-ssh/core/internal/api"
	"github.com/gxy1110/cc-ssh/core/internal/mcp"
	"github.com/gxy1110/cc-ssh/core/internal/monitor"
	"github.com/gxy1110/cc-ssh/core/internal/sftp"
	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	"github.com/gxy1110/cc-ssh/core/internal/vault"
	"github.com/gxy1110/cc-ssh/core/webembed"
)

var version = "dev"

func main() {
	log.SetOutput(os.Stderr)
	log.SetFlags(log.LstdFlags | log.Lshortfile)

	if len(os.Args) < 2 {
		runServe(nil)
		return
	}

	switch os.Args[1] {
	case "serve":
		runServe(os.Args[2:])
	case "mcp":
		runMCP(os.Args[2:])
	case "version", "-v", "--version":
		fmt.Printf("cc-ssh %s\n", version)
	case "help", "-h", "--help":
		printUsage()
	default:
		// If started with flags directly (e.g. cc-ssh --listen :2280), default to serve.
		if strings.HasPrefix(os.Args[1], "-") {
			runServe(os.Args[1:])
			return
		}
		fmt.Fprintf(os.Stderr, "unknown subcommand: %s\n", os.Args[1])
		printUsage()
		os.Exit(1)
	}
}

func printUsage() {
	fmt.Fprintf(os.Stderr, `cc-ssh %s — All-platform SSH client & zero-exposure MCP server

Usage:
  cc-ssh serve [--listen 0.0.0.0:2280] [--data-dir ./data] [--idle-lock 0]
  cc-ssh mcp stdio [--data-dir ./data] [--token-env CC_SSH_MCP_TOKEN]
  cc-ssh mcp bridge --url http://127.0.0.1:2280/mcp [--token-env CC_SSH_MCP_TOKEN]
  cc-ssh version
`, version)
}

func runServe(args []string) {
	fs := flag.NewFlagSet("serve", flag.ExitOnError)
	listen := fs.String("listen", envOr("CC_SSH_LISTEN", "0.0.0.0:2280"), "HTTP listen address")
	dataDir := fs.String("data-dir", envOr("CC_SSH_DATA_DIR", "./data"), "Directory for encrypted vault database")
	idleLock := fs.Int("idle-lock", 0, "WebUI idle session expiry in minutes (0 = disabled)")
	_ = fs.Parse(args)

	dbPath := filepath.Join(*dataDir, "vault.db")
	machineKeyPath := filepath.Join(*dataDir, "machine.key")

	v, err := vault.Open(dbPath, machineKeyPath)
	if err != nil {
		log.Fatalf("open vault: %v", err)
	}
	defer v.Close()

	if unlocked, err := v.TryAutoUnlock(); err != nil {
		log.Printf("auto-unlock warning: %v", err)
	} else if unlocked {
		log.Printf("vault auto-unlocked via local machine key")
	}

	mgr := sshmgr.NewManager(v)
	defer mgr.CloseAll()

	sftpSvc := sftp.NewService(mgr)
	monCol := monitor.NewCollector(mgr)
	mcpSrv := mcp.NewServer(version, v, mgr, sftpSvc, monCol)

	webFS, err := webembed.FS()
	if err != nil {
		log.Printf("warning: embedded web UI unavailable: %v", err)
	}

	apiSrv := api.NewServer(version, v, mgr, sftpSvc, monCol, mcpSrv, webFS, *idleLock)
	httpSrv := &http.Server{
		Addr:              *listen,
		Handler:           apiSrv.Handler(),
		ReadHeaderTimeout: 15 * time.Second,
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	go func() {
		log.Printf("cc-ssh %s listening on http://%s (WebUI + Streamable HTTP /mcp)", version, *listen)
		if err := httpSrv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("http server error: %v", err)
		}
	}()

	<-ctx.Done()
	log.Printf("shutting down cc-ssh...")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = httpSrv.Shutdown(shutdownCtx)
}

func runMCP(args []string) {
	if len(args) == 0 {
		fmt.Fprintln(os.Stderr, "expected 'mcp stdio' or 'mcp bridge'")
		os.Exit(1)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	switch args[0] {
	case "bridge":
		fs := flag.NewFlagSet("mcp bridge", flag.ExitOnError)
		endpoint := fs.String("url", envOr("CC_SSH_MCP_URL", "http://127.0.0.1:2280/mcp"), "Remote or local cc-ssh Streamable HTTP /mcp URL")
		tokenEnv := fs.String("token-env", "CC_SSH_MCP_TOKEN", "Environment variable holding the Bearer token")
		tokenDirect := fs.String("token", "", "Direct Bearer token (prefer --token-env)")
		_ = fs.Parse(args[1:])

		tok := strings.TrimSpace(*tokenDirect)
		if tok == "" {
			tok = strings.TrimSpace(os.Getenv(*tokenEnv))
		}
		if err := mcp.RunBridge(ctx, *endpoint, tok, os.Stdin, os.Stdout); err != nil && !errors.Is(err, context.Canceled) {
			log.Fatalf("mcp bridge error: %v", err)
		}

	case "stdio":
		fs := flag.NewFlagSet("mcp stdio", flag.ExitOnError)
		dataDir := fs.String("data-dir", envOr("CC_SSH_DATA_DIR", "./data"), "Directory containing vault.db")
		tokenEnv := fs.String("token-env", "CC_SSH_MCP_TOKEN", "Environment variable holding the Bearer token")
		tokenDirect := fs.String("token", "", "Direct Bearer token (prefer --token-env)")
		masterEnv := fs.String("master-env", "CC_SSH_MASTER_PASSWORD", "Optional env var with master password if auto-unlock is off")
		_ = fs.Parse(args[1:])

		tok := strings.TrimSpace(*tokenDirect)
		if tok == "" {
			tok = strings.TrimSpace(os.Getenv(*tokenEnv))
		}
		v, err := vault.Open(filepath.Join(*dataDir, "vault.db"), filepath.Join(*dataDir, "machine.key"))
		if err != nil {
			log.Fatalf("open vault: %v", err)
		}
		defer v.Close()

		unlocked, _ := v.TryAutoUnlock()
		if !unlocked {
			if pwd := os.Getenv(*masterEnv); pwd != "" {
				if err := v.Unlock(pwd); err != nil {
					log.Fatalf("unlock vault: %v", err)
				}
			} else {
				log.Fatalf("vault is locked; enable auto-unlock or connect via 'cc-ssh mcp bridge' to a running unlocked cc-ssh server")
			}
		}

		mgr := sshmgr.NewManager(v)
		defer mgr.CloseAll()
		mcpSrv := mcp.NewServer(version, v, mgr, sftp.NewService(mgr), monitor.NewCollector(mgr))
		if err := mcpSrv.ServeStdio(ctx, os.Stdin, os.Stdout, tok); err != nil && !errors.Is(err, context.Canceled) {
			log.Fatalf("mcp stdio error: %v", err)
		}

	default:
		fmt.Fprintf(os.Stderr, "unknown mcp subcommand: %s\n", args[0])
		os.Exit(1)
	}
}

func envOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}
