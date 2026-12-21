package mcp

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"

	"github.com/gxy1110/cc-ssh/core/internal/monitor"
	"github.com/gxy1110/cc-ssh/core/internal/sftp"
	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	"github.com/gxy1110/cc-ssh/core/internal/vault"
)

func TestMCPStreamableHTTPStrictAliasIsolationAndAuth(t *testing.T) {
	dir := t.TempDir()
	v, err := vault.Open(filepath.Join(dir, "vault.db"), "")
	if err != nil {
		t.Fatalf("open vault: %v", err)
	}
	defer v.Close()
	if err := v.Setup("MasterSecret123!"); err != nil {
		t.Fatalf("setup vault: %v", err)
	}

	_, err = v.SaveHost(vault.SaveHostInput{
		Alias:       "nas-istoreos",
		Group:       "Home",
		Tags:        []string{"nas", "home"},
		Description: "Home iStoreOS NAS",
		AIEnabled:   true,
		Address:     "192.168.50.2",
		Port:        22,
		Username:    "root",
		AuthType:    "password",
		Password:    "UltraSecretPwd!",
	})
	if err != nil {
		t.Fatalf("save host 1: %v", err)
	}
	_, err = v.SaveHost(vault.SaveHostInput{
		Alias:       "prod-locked",
		Group:       "Prod",
		Tags:        []string{"prod"},
		Description: "Human only server",
		AIEnabled:   false,
		Address:     "10.10.10.10",
		Port:        2222,
		Username:    "ops",
		AuthType:    "password",
		Password:    "ProdSecret!",
	})
	if err != nil {
		t.Fatalf("save host 2: %v", err)
	}

	_, rawToken, err := v.CreateMCPToken(vault.CreateTokenRequest{
		Name:         "test-agent",
		AllowedTools: []string{"list_servers", "exec_command"},
	})
	if err != nil {
		t.Fatalf("create mcp token: %v", err)
	}

	mgr := sshmgr.NewManager(v)
	defer mgr.CloseAll()
	srv := NewServer("test", v, mgr, sftp.NewService(mgr), monitor.NewCollector(mgr))

	// 1. Unauthorized request must fail with 401.
	reqUnauth := httptest.NewRequest(http.MethodPost, "/mcp", strings.NewReader(`{"jsonrpc":"2.0","id":1,"method":"ping"}`))
	recUnauth := httptest.NewRecorder()
	srv.ServeHTTP(recUnauth, reqUnauth)
	if recUnauth.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401, got %d", recUnauth.Code)
	}

	postRPC := func(payload string) (int, string) {
		req := httptest.NewRequest(http.MethodPost, "/mcp", bytes.NewBufferString(payload))
		req.Header.Set("Authorization", "Bearer "+rawToken)
		req.Header.Set("Content-Type", "application/json")
		rec := httptest.NewRecorder()
		srv.ServeHTTP(rec, req)
		return rec.Code, rec.Body.String()
	}

	// 2. initialize
	code, body := postRPC(`{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}`)
	if code != http.StatusOK || !strings.Contains(body, `"cc-ssh"`) {
		t.Fatalf("initialize failed: code=%d body=%s", code, body)
	}

	// 3. tools/list must respect AllowedTools scope.
	code, body = postRPC(`{"jsonrpc":"2.0","id":2,"method":"tools/list"}`)
	if code != http.StatusOK || !strings.Contains(body, "list_servers") || strings.Contains(body, "sftp_write") {
		t.Fatalf("tools/list did not enforce scope: %s", body)
	}

	// 4. list_servers must strictly omit IP, port, username, password, and non-AI hosts.
	code, body = postRPC(`{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_servers","arguments":{}}}`)
	if code != http.StatusOK {
		t.Fatalf("list_servers failed: %d %s", code, body)
	}
	if !strings.Contains(body, "nas-istoreos") {
		t.Fatalf("expected nas-istoreos in response: %s", body)
	}
	for _, forbidden := range []string{"192.168.50.2", "UltraSecretPwd!", "root", "prod-locked", "10.10.10.10"} {
		if strings.Contains(body, forbidden) {
			t.Fatalf("strict alias isolation violated, found %q in: %s", forbidden, body)
		}
	}

	// 5. Calling a disallowed tool must return isError=true.
	code, body = postRPC(`{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"sftp_write","arguments":{"alias":"nas-istoreos","path":"/tmp/x","content":"hi"}}}`)
	var parsed rpcResponse
	if err := json.Unmarshal([]byte(body), &parsed); err != nil {
		t.Fatalf("unmarshal response: %v", err)
	}
	if code != http.StatusOK || !strings.Contains(body, `"isError":true`) {
		t.Fatalf("expected tool scope denial, got %s", body)
	}
}
