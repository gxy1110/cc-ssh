package api

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"

	"github.com/gxy1110/cc-ssh/core/internal/mcp"
	"github.com/gxy1110/cc-ssh/core/internal/monitor"
	"github.com/gxy1110/cc-ssh/core/internal/sftp"
	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	"github.com/gxy1110/cc-ssh/core/internal/vault"
)

func TestAPIAuthHostCRUDAndBackupFlow(t *testing.T) {
	dir := t.TempDir()
	v, err := vault.Open(filepath.Join(dir, "vault.db"), filepath.Join(dir, "machine.key"))
	if err != nil {
		t.Fatalf("open vault: %v", err)
	}
	defer v.Close()

	mgr := sshmgr.NewManager(v)
	defer mgr.CloseAll()
	sftpSvc := sftp.NewService(mgr)
	mon := monitor.NewCollector(mgr)
	mcpSrv := mcp.NewServer("test", v, mgr, sftpSvc, mon)
	apiSrv := NewServer("test", v, mgr, sftpSvc, mon, mcpSrv, nil, 0)
	h := apiSrv.Handler()

	// 1. Unauthenticated /api/hosts -> 401
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/hosts", nil))
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401, got %d", rec.Code)
	}

	// 2. Setup master password -> receives session cookie
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/auth/setup", bytes.NewBufferString(`{"password":"MasterPassword123!"}`)))
	if rec.Code != http.StatusOK {
		t.Fatalf("setup failed: %d %s", rec.Code, rec.Body.String())
	}
	cookies := rec.Result().Cookies()
	if len(cookies) == 0 {
		t.Fatalf("expected session cookie after setup")
	}

	authedReq := func(method, path, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, path, bytes.NewBufferString(body))
		for _, c := range cookies {
			req.AddCookie(c)
		}
		r := httptest.NewRecorder()
		h.ServeHTTP(r, req)
		return r
	}

	// A failed SFTP request must not look like an empty successful download.
	for _, result := range []*httptest.ResponseRecorder{
		authedReq(http.MethodGet, "/api/sftp/missing/download?path=/file", ""),
		authedReq(http.MethodPost, "/api/sftp/missing/download-zip", `{"paths":["/file"]}`),
	} {
		if result.Code != http.StatusBadGateway || result.Header().Get("Content-Disposition") != "" {
			t.Fatalf("download status %d, headers %v", result.Code, result.Header())
		}
	}

	// 3. Create host
	rec = authedReq(http.MethodPost, "/api/hosts", `{
		"alias": "lab-node-01",
		"group": "Lab",
		"tags": ["linux"],
		"ai_enabled": true,
		"address": "10.20.30.40",
		"port": 22,
		"username": "ubuntu",
		"auth_type": "password",
		"keep_alive_sec": 75,
        "proxy_type": "socks5",
        "proxy_addr": "localhost:1080",
        "proxy_user": "lab",
        "password": "InitialSecret!"
	}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("create host failed: %d %s", rec.Code, rec.Body.String())
	}
	var createResp struct {
		Host vault.HostPublic `json:"host"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &createResp)
	if !createResp.Host.HasPassword || createResp.Host.ID == "" {
		t.Fatalf("unexpected created host: %+v", createResp.Host)
	}

	// 4. Update host description without passing password -> password must remain preserved.
	rec = authedReq(http.MethodPut, "/api/hosts/"+createResp.Host.ID, `{
		"alias": "lab-node-01",
		"group": "Lab",
		"description": "Updated description",
		"ai_enabled": true,
		"address": "10.20.30.40",
		"port": 22,
		"username": "ubuntu",
		"auth_type": "password",
		"update_password": false
	}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("update host failed: %d %s", rec.Code, rec.Body.String())
	}
	rawHost, err := v.GetHostByID(createResp.Host.ID)
	if err != nil || rawHost.Password != "InitialSecret!" {
		t.Fatalf("expected password preserved, got err=%v pwd=%q", err, rawHost.Password)
	}

	if rawHost.KeepAliveSec != 75 || rawHost.ProxyType != "socks5" || rawHost.ProxyAddr != "localhost:1080" || rawHost.ProxyUser != "lab" {
		t.Fatal("omitted connection settings must survive a partial edit")
	}
	rec = authedReq(http.MethodPut, "/api/hosts/"+createResp.Host.ID, `{"proxy_type":"","proxy_addr":"","proxy_user":""}`)
	rawHost, err = v.GetHostByID(createResp.Host.ID)
	if rec.Code != http.StatusOK || err != nil || rawHost.ProxyAddr != "" || rawHost.Description != "Updated description" {
		t.Fatal("explicit empty fields must clear the proxy and preserve unrelated fields")
	}

	// 5. Export encrypted backup over API
	rec = authedReq(http.MethodPost, "/api/backup/export", `{"password":"ExportSecret99!"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("backup export failed: %d %s", rec.Code, rec.Body.String())
	}
	if bytes.Contains(rec.Body.Bytes(), []byte("InitialSecret!")) {
		t.Fatalf("backup leaked plaintext password")
	}
}

func TestAPIMultiUserIsolationAndRoles(t *testing.T) {
	dir := t.TempDir()
	v, err := vault.Open(filepath.Join(dir, "vault.db"), "")
	if err != nil {
		t.Fatalf("open vault: %v", err)
	}
	defer v.Close()

	mgr := sshmgr.NewManager(v)
	defer mgr.CloseAll()
	sftpSvc := sftp.NewService(mgr)
	mon := monitor.NewCollector(mgr)
	mcpSrv := mcp.NewServer("test", v, mgr, sftpSvc, mon)
	apiSrv := NewServer("test", v, mgr, sftpSvc, mon, mcpSrv, nil, 0)
	h := apiSrv.Handler()

	doReq := func(cookie *http.Cookie, method, target, body string) *httptest.ResponseRecorder {
		req := httptest.NewRequest(method, target, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		if cookie != nil {
			req.AddCookie(cookie)
		}
		rec := httptest.NewRecorder()
		h.ServeHTTP(rec, req)
		return rec
	}

	// Setup admin
	rec := doReq(nil, http.MethodPost, "/api/auth/setup", `{"username":"admin","password":"AdminPass123!"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("setup failed: %d %s", rec.Code, rec.Body.String())
	}
	adminCookie := rec.Result().Cookies()[0]

	// Admin creates host & standard user bob
	rec = doReq(adminCookie, http.MethodPost, "/api/hosts", `{"alias":"shared-name","address":"10.1.1.1","port":22,"username":"root","password":"p1"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("admin create host failed: %d %s", rec.Code, rec.Body.String())
	}
	var adminHost struct {
		Host vault.HostPublic `json:"host"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &adminHost)

	rec = doReq(adminCookie, http.MethodPost, "/api/users", `{"username":"bob","password":"BobPass123!","role":"user"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("create bob failed: %d %s", rec.Code, rec.Body.String())
	}

	// Login as bob
	rec = doReq(nil, http.MethodPost, "/api/auth/login", `{"username":"bob","password":"BobPass123!"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("bob login failed: %d %s", rec.Code, rec.Body.String())
	}
	bobCookie := rec.Result().Cookies()[0]

	// Bob must see 0 hosts initially and cannot access admin's host ID or admin routes.
	rec = doReq(bobCookie, http.MethodGet, "/api/hosts", "")
	if rec.Code != http.StatusOK || strings.Contains(rec.Body.String(), "shared-name") {
		t.Fatalf("bob leaked admin hosts: %s", rec.Body.String())
	}
	if r := doReq(bobCookie, http.MethodDelete, "/api/hosts/"+adminHost.Host.ID, ""); r.Code != http.StatusNotFound {
		t.Fatalf("expected 404 deleting admin host as bob, got %d", r.Code)
	}
	if r := doReq(bobCookie, http.MethodGet, "/api/monitor/"+adminHost.Host.ID, ""); r.Code != http.StatusNotFound {
		t.Fatalf("expected 404 monitoring admin host as bob, got %d", r.Code)
	}
	if r := doReq(bobCookie, http.MethodGet, "/api/users", ""); r.Code != http.StatusForbidden {
		t.Fatalf("expected 403 listing users as non-admin, got %d", r.Code)
	}
	if r := doReq(bobCookie, http.MethodPost, "/api/auth/lock", ""); r.Code != http.StatusForbidden {
		t.Fatalf("expected 403 locking vault as non-admin, got %d", r.Code)
	}

	// Bob creates his own host with the same alias "shared-name".
	rec = doReq(bobCookie, http.MethodPost, "/api/hosts", `{"alias":"shared-name","address":"10.2.2.2","port":22,"username":"bob","password":"p2"}`)
	if rec.Code != http.StatusOK {
		t.Fatalf("bob create same-alias host failed: %d %s", rec.Code, rec.Body.String())
	}
}
