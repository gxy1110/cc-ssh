package api

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net/http"
	"os"
	"path"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
	"github.com/gxy1110/cc-ssh/core/internal/mcp"
	"github.com/gxy1110/cc-ssh/core/internal/monitor"
	"github.com/gxy1110/cc-ssh/core/internal/sftp"
	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	"github.com/gxy1110/cc-ssh/core/internal/vault"
)

const sessionCookieName = "cc_ssh_session"

type userCtxKey struct{}

type uiSession struct {
	userID    string
	username  string
	role      string
	expiresAt time.Time
	lastSeen  time.Time
}

// Server serves the WebUI REST/WebSocket API, MCP Streamable HTTP endpoint, and embedded WebUI SPA.
type Server struct {
	version      string
	vault        *vault.Vault
	ssh          *sshmgr.Manager
	sftp         *sftp.Service
	mon          *monitor.Collector
	mcp          *mcp.Server
	webFS        fs.FS
	idleLockMins int

	mu       sync.Mutex
	sessions map[string]*uiSession
	upgrader websocket.Upgrader
}

func NewServer(
	version string,
	v *vault.Vault,
	mgr *sshmgr.Manager,
	sftpSvc *sftp.Service,
	mon *monitor.Collector,
	mcpSrv *mcp.Server,
	webFS fs.FS,
	idleLockMins int,
) *Server {
	s := &Server{
		version:      version,
		vault:        v,
		ssh:          mgr,
		sftp:         sftpSvc,
		mon:          mon,
		mcp:          mcpSrv,
		webFS:        webFS,
		idleLockMins: idleLockMins,
		sessions:     make(map[string]*uiSession),
		upgrader: websocket.Upgrader{
			ReadBufferSize:  8192,
			WriteBufferSize: 8192,
			CheckOrigin: func(r *http.Request) bool {
				return true
			},
		},
	}
	return s
}

// Handler builds the top-level HTTP handler.
func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()

	// MCP Streamable HTTP endpoint (uses Bearer Token auth, independent of WebUI session cookie).
	mux.Handle("/mcp", s.mcp)

	// Auth endpoints (public / bootstrap).
	mux.HandleFunc("GET /api/auth/status", s.handleAuthStatus)
	mux.HandleFunc("POST /api/auth/setup", s.handleAuthSetup)
	mux.HandleFunc("POST /api/auth/login", s.handleAuthLogin)
	mux.HandleFunc("POST /api/auth/logout", s.handleAuthLogout)
	mux.HandleFunc("POST /api/auth/lock", s.requireAdmin(s.handleAuthLock))
	mux.HandleFunc("POST /api/auth/change-password", s.requireAuth(s.handleChangePassword))
	mux.HandleFunc("POST /api/auth/auto-unlock", s.requireAdmin(s.handleAutoUnlock))

	// User Management (Admin only).
	mux.HandleFunc("GET /api/users", s.requireAdmin(s.handleListUsers))
	mux.HandleFunc("POST /api/users", s.requireAdmin(s.handleCreateUser))
	mux.HandleFunc("DELETE /api/users/{id}", s.requireAdmin(s.handleDeleteUser))
	mux.HandleFunc("POST /api/users/{id}/reset-password", s.requireAdmin(s.handleResetUserPassword))

	// Hosts.
	mux.HandleFunc("GET /api/hosts", s.requireAuth(s.handleListHosts))
	mux.HandleFunc("POST /api/hosts", s.requireAuth(s.handleSaveHost))
	mux.HandleFunc("PUT /api/hosts/{id}", s.requireAuth(s.handleSaveHost))
	mux.HandleFunc("DELETE /api/hosts/{id}", s.requireAuth(s.handleDeleteHost))
	mux.HandleFunc("POST /api/hosts/{id}/test", s.requireAuth(s.handleTestHost))
	mux.HandleFunc("POST /api/hosts/{id}/exec", s.requireAuth(s.handleExecHost))

	// PTY Sessions & Live AI Watch/Takeover.
	mux.HandleFunc("GET /api/sessions", s.requireAuth(s.handleListSessions))
	mux.HandleFunc("POST /api/sessions", s.requireAuth(s.handleCreateSession))
	mux.HandleFunc("POST /api/sessions/{id}/takeover", s.requireAuth(s.handleTakeOverSession))
	mux.HandleFunc("POST /api/sessions/{id}/release", s.requireAuth(s.handleReleaseSession))
	mux.HandleFunc("DELETE /api/sessions/{id}", s.requireAuth(s.handleCloseSession))
	mux.HandleFunc("GET /api/ws/terminal/{id}", s.requireAuth(s.handleTerminalWS))

	// SFTP.
	mux.HandleFunc("GET /api/sftp/{host_id}/list", s.requireAuth(s.handleSFTPList))
	mux.HandleFunc("GET /api/sftp/{host_id}/read", s.requireAuth(s.handleSFTPRead))
	mux.HandleFunc("GET /api/sftp/{host_id}/preview", s.requireAuth(s.handleSFTPPreview))
	mux.HandleFunc("PUT /api/sftp/{host_id}/write", s.requireAuth(s.handleSFTPWrite))
	mux.HandleFunc("POST /api/sftp/{host_id}/mkdir", s.requireAuth(s.handleSFTPMkdir))
	mux.HandleFunc("POST /api/sftp/{host_id}/rename", s.requireAuth(s.handleSFTPRename))
	mux.HandleFunc("POST /api/sftp/{host_id}/chmod", s.requireAuth(s.handleSFTPChmod))
	mux.HandleFunc("DELETE /api/sftp/{host_id}/remove", s.requireAuth(s.handleSFTPRemove))
	mux.HandleFunc("POST /api/sftp/{host_id}/batch-remove", s.requireAuth(s.handleSFTPBatchRemove))
	mux.HandleFunc("POST /api/sftp/{host_id}/batch-chmod", s.requireAuth(s.handleSFTPBatchChmod))
	mux.HandleFunc("GET /api/sftp/{host_id}/download", s.requireAuth(s.handleSFTPDownload))
	mux.HandleFunc("POST /api/sftp/{host_id}/download-zip", s.requireAuth(s.handleSFTPDownloadZip))
	mux.HandleFunc("POST /api/sftp/{host_id}/upload", s.requireAuth(s.handleSFTPUpload))

	// Real-time Server Monitor.
	mux.HandleFunc("GET /api/monitor/{host_id}", s.requireAuth(s.handleMonitorSnapshot))
	mux.HandleFunc("GET /api/ws/monitor/{host_id}", s.requireAuth(s.handleMonitorWS))

	// Snippets.
	mux.HandleFunc("GET /api/snippets", s.requireAuth(s.handleListSnippets))
	mux.HandleFunc("POST /api/snippets", s.requireAuth(s.handleSaveSnippet))
	mux.HandleFunc("PUT /api/snippets/{id}", s.requireAuth(s.handleSaveSnippet))
	mux.HandleFunc("DELETE /api/snippets/{id}", s.requireAuth(s.handleDeleteSnippet))

	// MCP Tokens, Audit & Encrypted Backup.
	mux.HandleFunc("GET /api/mcp/tokens", s.requireAuth(s.handleListTokens))
	mux.HandleFunc("POST /api/mcp/tokens", s.requireAuth(s.handleCreateToken))
	mux.HandleFunc("POST /api/mcp/tokens/{id}/revoke", s.requireAuth(s.handleRevokeToken))
	mux.HandleFunc("DELETE /api/mcp/tokens/{id}", s.requireAuth(s.handleDeleteToken))
	mux.HandleFunc("GET /api/mcp/tools", s.requireAuth(s.handleListMCPTools))
	mux.HandleFunc("GET /api/audit", s.requireAuth(s.handleListAudit))
	mux.HandleFunc("POST /api/backup/export", s.requireAuth(s.handleBackupExport))
	mux.HandleFunc("POST /api/backup/import", s.requireAuth(s.handleBackupImport))

	// Embedded WebUI SPA fallback.
	mux.HandleFunc("/", s.handleSPA)

	return mux
}

// --- Session Auth ---

func (s *Server) createSessionForUser(w http.ResponseWriter, u *vault.UserInfo) {
	if u == nil {
		u = &vault.UserInfo{ID: vault.DefaultAdminUserID, Username: "admin", Role: vault.RoleAdmin}
	}
	http.SetCookie(w, s.NewSessionCookieForUser(u.ID, u.Username, u.Role))
}

// NewSessionCookie creates a startup cookie bound to the primary admin account
// (used only after in-process device unlock).
func (s *Server) NewSessionCookie() *http.Cookie {
	u, err := s.vault.PrimaryAdmin()
	if err != nil || u == nil {
		u = &vault.UserInfo{ID: vault.DefaultAdminUserID, Username: "admin", Role: vault.RoleAdmin}
	}
	return s.NewSessionCookieForUser(u.ID, u.Username, u.Role)
}

// NewSessionCookieForUser creates an HttpOnly session cookie scoped to a specific user.
func (s *Server) NewSessionCookieForUser(userID, username, role string) *http.Cookie {
	b := make([]byte, 32)
	_, _ = rand.Read(b)
	token := hex.EncodeToString(b)
	now := time.Now()
	if userID == "" {
		userID = vault.DefaultAdminUserID
	}
	if username == "" {
		username = "admin"
	}
	if role == "" {
		role = vault.RoleUser
	}
	s.mu.Lock()
	s.sessions[token] = &uiSession{
		userID:    userID,
		username:  username,
		role:      role,
		expiresAt: now.Add(24 * time.Hour),
		lastSeen:  now,
	}
	s.mu.Unlock()

	return &http.Cookie{
		Name:     sessionCookieName,
		Value:    token,
		Path:     "/",
		HttpOnly: true,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   86400,
	}
}

func (s *Server) authenticateRequest(r *http.Request) *uiSession {
	if !s.vault.Status().Unlocked {
		return nil
	}
	c, err := r.Cookie(sessionCookieName)
	if err != nil || c.Value == "" {
		return nil
	}
	now := time.Now()
	s.mu.Lock()
	defer s.mu.Unlock()
	sess, ok := s.sessions[c.Value]
	if !ok {
		return nil
	}
	if now.After(sess.expiresAt) {
		delete(s.sessions, c.Value)
		return nil
	}
	if s.idleLockMins > 0 && now.Sub(sess.lastSeen) > time.Duration(s.idleLockMins)*time.Minute {
		delete(s.sessions, c.Value)
		return nil
	}
	sess.lastSeen = now
	cp := *sess
	return &cp
}

func (s *Server) clearAllSessions() {
	s.mu.Lock()
	s.sessions = make(map[string]*uiSession)
	s.mu.Unlock()
}

func (s *Server) clearUserSessions(userID string) {
	s.mu.Lock()
	for k, sess := range s.sessions {
		if sess.userID == userID {
			delete(s.sessions, k)
		}
	}
	s.mu.Unlock()
}

func currentUser(r *http.Request) *uiSession {
	if u, ok := r.Context().Value(userCtxKey{}).(*uiSession); ok && u != nil {
		return u
	}
	return &uiSession{userID: vault.DefaultAdminUserID, username: "admin", role: vault.RoleAdmin}
}

func (s *Server) requireAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		sess := s.authenticateRequest(r)
		if sess == nil {
			writeErr(w, http.StatusUnauthorized, "authentication required or vault locked")
			return
		}
		ctx := context.WithValue(r.Context(), userCtxKey{}, sess)
		next(w, r.WithContext(ctx))
	}
}

func (s *Server) requireAdmin(next http.HandlerFunc) http.HandlerFunc {
	return s.requireAuth(func(w http.ResponseWriter, r *http.Request) {
		if currentUser(r).role != vault.RoleAdmin {
			writeErr(w, http.StatusForbidden, "admin privileges required")
			return
		}
		next(w, r)
	})
}

func (s *Server) handleAuthStatus(w http.ResponseWriter, r *http.Request) {
	st := s.vault.Status()
	sess := s.authenticateRequest(r)
	resp := map[string]any{
		"initialized":         st.Initialized,
		"unlocked":            st.Unlocked,
		"auto_unlock_enabled": st.AutoUnlockEnabled,
		"multi_user":          st.MultiUser,
		"authenticated":       sess != nil,
		"version":             s.version,
	}
	if sess != nil {
		resp["user"] = map[string]any{
			"id":       sess.userID,
			"username": sess.username,
			"role":     sess.role,
		}
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleAuthSetup(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request")
		return
	}
	u, err := s.vault.SetupWithUser(body.Username, body.Password)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	s.createSessionForUser(w, u)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "user": u})
}

func (s *Server) handleAuthLogin(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request")
		return
	}
	st := s.vault.Status()
	if !st.Initialized {
		writeErr(w, http.StatusBadRequest, "vault is not initialized yet")
		return
	}
	u, err := s.vault.AuthenticateUser(body.Username, body.Password)
	if err != nil {
		writeErr(w, http.StatusUnauthorized, "invalid username or password")
		return
	}
	s.createSessionForUser(w, u)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "user": u})
}

func (s *Server) handleAuthLogout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(sessionCookieName); err == nil && c.Value != "" {
		s.mu.Lock()
		delete(s.sessions, c.Value)
		s.mu.Unlock()
	}
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    "",
		Path:     "/",
		HttpOnly: true,
		MaxAge:   -1,
	})
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleAuthLock(w http.ResponseWriter, r *http.Request) {
	s.ssh.CloseAll()
	s.vault.Lock()
	s.clearAllSessions()
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    "",
		Path:     "/",
		HttpOnly: true,
		MaxAge:   -1,
	})
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleChangePassword(w http.ResponseWriter, r *http.Request) {
	var body struct {
		OldPassword string `json:"old_password"`
		NewPassword string `json:"new_password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request")
		return
	}
	u := currentUser(r)
	if err := s.vault.ChangeUserPassword(u.userID, body.OldPassword, body.NewPassword); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleAutoUnlock(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enable bool `json:"enable"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request")
		return
	}
	if err := s.vault.EnableAutoUnlock(body.Enable); err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":                  true,
		"auto_unlock_enabled": s.vault.Status().AutoUnlockEnabled,
	})
}

// --- User Management (Admin) ---

func (s *Server) handleListUsers(w http.ResponseWriter, r *http.Request) {
	users, err := s.vault.ListUsers()
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"users": users})
}

func (s *Server) handleCreateUser(w http.ResponseWriter, r *http.Request) {
	var req vault.CreateUserRequest
	if err := decodeJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid user payload")
		return
	}
	u, err := s.vault.CreateUser(req)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": u})
}

func (s *Server) handleDeleteUser(w http.ResponseWriter, r *http.Request) {
	targetID := r.PathValue("id")
	if targetID == currentUser(r).userID {
		writeErr(w, http.StatusBadRequest, "cannot delete currently logged-in account")
		return
	}
	hostIDs, err := s.vault.DeleteUser(targetID)
	if err != nil {
		if errors.Is(err, vault.ErrUserNotFound) {
			writeErr(w, http.StatusNotFound, err.Error())
			return
		}
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	for _, hid := range hostIDs {
		s.ssh.CloseHost(hid)
	}
	s.ssh.Sessions.CloseUserSessions(targetID)
	s.clearUserSessions(targetID)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleResetUserPassword(w http.ResponseWriter, r *http.Request) {
	targetID := r.PathValue("id")
	var body struct {
		Password string `json:"password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid request")
		return
	}
	if err := s.vault.ResetUserPassword(targetID, body.Password); err != nil {
		if errors.Is(err, vault.ErrUserNotFound) {
			writeErr(w, http.StatusNotFound, err.Error())
			return
		}
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	s.clearUserSessions(targetID)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// --- Hosts ---

func (s *Server) handleListHosts(w http.ResponseWriter, r *http.Request) {
	hosts, err := s.vault.ListHostsForUser(currentUser(r).userID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"hosts": hosts})
}

func (s *Server) handleSaveHost(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	var in vault.SaveHostInput
	if id := r.PathValue("id"); id != "" {
		// PUT clients with a reduced editor must not clear omitted settings.
		old, err := s.vault.GetHostByIDForUser(u.userID, id)
		if err != nil {
			writeErr(w, http.StatusNotFound, "host not found")
			return
		}
		in = vault.SaveHostInput{Alias: old.Alias, Group: old.Group, Tags: old.Tags,
			Description: old.Description, AIEnabled: old.AIEnabled, Address: old.Address,
			Port: old.Port, Username: old.Username, AuthType: old.AuthType,
			JumpHostID: old.JumpHostID, ProxyType: old.ProxyType, ProxyAddr: old.ProxyAddr,
			ProxyUser: old.ProxyUser, KeepAliveSec: old.KeepAliveSec}
	}
	if err := decodeJSON(r, &in); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid host payload")
		return
	}
	if pathID := r.PathValue("id"); pathID != "" {
		in.ID = pathID
	}
	host, err := s.vault.SaveHostForUser(u.userID, in)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"host": host})
}

func (s *Server) handleDeleteHost(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	if err := s.vault.DeleteHostForUser(u.userID, id); err != nil {
		if errors.Is(err, vault.ErrHostNotFound) {
			writeErr(w, http.StatusNotFound, err.Error())
			return
		}
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	s.ssh.CloseHost(id)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleTestHost(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	if _, err := s.vault.GetHostByIDForUser(u.userID, id); err != nil {
		writeErr(w, http.StatusNotFound, "host not found")
		return
	}
	res := s.ssh.TestConnection(r.Context(), id)
	writeJSON(w, http.StatusOK, res)
}

func (s *Server) handleExecHost(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	h, err := s.vault.GetHostByIDForUser(u.userID, id)
	if err != nil {
		writeErr(w, http.StatusNotFound, "host not found")
		return
	}
	var body struct {
		Command    string `json:"command"`
		Cwd        string `json:"cwd"`
		TimeoutSec int    `json:"timeout_sec"`
	}
	if err := decodeJSON(r, &body); err != nil || strings.TrimSpace(body.Command) == "" {
		writeErr(w, http.StatusBadRequest, "command is required")
		return
	}
	timeout := time.Duration(body.TimeoutSec) * time.Second
	if timeout <= 0 {
		timeout = 30 * time.Second
	} else if timeout > 120*time.Second {
		timeout = 120 * time.Second
	}
	res, execErr := s.ssh.Exec(r.Context(), h.ID, body.Command, body.Cwd, timeout, 128*1024)
	status := "ok"
	if execErr != nil {
		status = "error"
	} else if res != nil && res.ExitCode != 0 {
		status = "exit_" + strconv.Itoa(res.ExitCode)
	}
	detail := strings.TrimSpace(body.Command)
	if len(detail) > 120 {
		detail = detail[:120] + "..."
	}
	var durMs int64
	if res != nil {
		durMs = res.DurationMs
	}
	_ = s.vault.AddAudit(vault.AuditEntry{
		UserID:     u.userID,
		ActorType:  "human",
		ActorName:  u.username,
		HostAlias:  h.Alias,
		Action:     "exec_snippet",
		Detail:     detail,
		Status:     status,
		DurationMs: durMs,
	})
	if execErr != nil {
		if res != nil {
			writeJSON(w, http.StatusOK, map[string]any{
				"stdout":      res.Stdout,
				"stderr":      strings.TrimSpace(res.Stderr + "\n" + execErr.Error()),
				"exit_code":   res.ExitCode,
				"truncated":   res.Truncated,
				"duration_ms": res.DurationMs,
			})
			return
		}
		writeErr(w, http.StatusBadGateway, execErr.Error())
		return
	}
	writeJSON(w, http.StatusOK, res)
}

// --- PTY Sessions & WebSocket Terminal ---

func (s *Server) handleListSessions(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"sessions": s.ssh.Sessions.ListForUser(currentUser(r).userID)})
}

func (s *Server) handleCreateSession(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	var body struct {
		HostID string `json:"host_id"`
		Cols   int    `json:"cols"`
		Rows   int    `json:"rows"`
	}
	if err := decodeJSON(r, &body); err != nil || body.HostID == "" {
		writeErr(w, http.StatusBadRequest, "host_id is required")
		return
	}
	h, err := s.vault.GetHostByIDForUser(u.userID, body.HostID)
	if err != nil {
		writeErr(w, http.StatusNotFound, "host not found")
		return
	}
	sess, err := s.ssh.Sessions.OpenPTYForUser(r.Context(), u.userID, h.ID, h.Alias, "human", u.username, body.Cols, body.Rows)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	_ = s.vault.AddAudit(vault.AuditEntry{
		UserID:    u.userID,
		ActorType: "human",
		ActorID:   u.userID,
		ActorName: u.username,
		HostAlias: h.Alias,
		Action:    "pty_open",
		Detail:    "session=" + sess.ID,
		Status:    "ok",
	})
	writeJSON(w, http.StatusOK, map[string]any{"session": sess.Info()})
}

func (s *Server) handleTakeOverSession(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	sess, ok := s.ssh.Sessions.GetForUser(u.userID, id)
	if !ok {
		writeErr(w, http.StatusNotFound, "session not found")
		return
	}
	sess.TakeOver(u.username)
	_ = s.vault.AddAudit(vault.AuditEntry{
		UserID:    u.userID,
		ActorType: "human",
		ActorID:   u.userID,
		ActorName: u.username,
		HostAlias: sess.HostAlias,
		Action:    "pty_takeover",
		Detail:    "session=" + sess.ID,
		Status:    "ok",
	})
	writeJSON(w, http.StatusOK, map[string]any{"session": sess.Info()})
}

func (s *Server) handleReleaseSession(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	sess, ok := s.ssh.Sessions.GetForUser(u.userID, id)
	if !ok {
		writeErr(w, http.StatusNotFound, "session not found")
		return
	}
	sess.ReleaseTakeOver()
	writeJSON(w, http.StatusOK, map[string]any{"session": sess.Info()})
}

func (s *Server) handleCloseSession(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	if err := s.ssh.Sessions.CloseSessionForUser(u.userID, id); err != nil {
		writeErr(w, http.StatusNotFound, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleTerminalWS(w http.ResponseWriter, r *http.Request) {
	u := currentUser(r)
	id := r.PathValue("id")
	sess, ok := s.ssh.Sessions.GetForUser(u.userID, id)
	if !ok {
		writeErr(w, http.StatusNotFound, "session not found")
		return
	}
	conn, err := s.upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer conn.Close()

	subID, outCh, snap := sess.Subscribe()
	defer sess.Unsubscribe(subID)

	var writeMu sync.Mutex
	sendText := func(v any) error {
		writeMu.Lock()
		defer writeMu.Unlock()
		_ = conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		return conn.WriteJSON(v)
	}
	sendBinary := func(b []byte) error {
		writeMu.Lock()
		defer writeMu.Unlock()
		_ = conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		return conn.WriteMessage(websocket.BinaryMessage, b)
	}

	_ = sendText(map[string]any{"type": "meta", "session": sess.Info()})
	if len(snap) > 0 {
		_ = sendBinary(snap)
	}

	done := make(chan struct{})
	go func() {
		defer close(done)
		for chunk := range outCh {
			if err := sendBinary(chunk); err != nil {
				return
			}
		}
		_ = sendText(map[string]any{"type": "closed", "session": sess.Info()})
	}()

	type wsCmd struct {
		Type string `json:"type"`
		Data string `json:"data"`
		Cols int    `json:"cols"`
		Rows int    `json:"rows"`
	}

	for {
		mt, msg, err := conn.ReadMessage()
		if err != nil {
			break
		}
		if mt == websocket.BinaryMessage {
			info := sess.Info()
			if info.OwnerType == "ai" && info.TakenOverBy == "" {
				continue // Watch-only mode until taken over.
			}
			_ = sess.Write(msg, false)
			continue
		}
		var cmd wsCmd
		if err := json.Unmarshal(msg, &cmd); err != nil {
			continue
		}
		switch cmd.Type {
		case "input":
			info := sess.Info()
			if info.OwnerType == "ai" && info.TakenOverBy == "" {
				continue
			}
			_ = sess.Write([]byte(cmd.Data), false)
		case "resize":
			_ = sess.Resize(cmd.Cols, cmd.Rows)
		case "takeover":
			sess.TakeOver(u.username)
			_ = sendText(map[string]any{"type": "meta", "session": sess.Info()})
		case "release":
			sess.ReleaseTakeOver()
			_ = sendText(map[string]any{"type": "meta", "session": sess.Info()})
		case "ping":
			_ = sendText(map[string]any{"type": "pong"})
		}
	}
	// Unsubscribe before waiting so the writer goroutine exits immediately when the client disconnects.
	sess.Unsubscribe(subID)
	<-done
}

// --- SFTP ---

func (s *Server) requireUserHostForSFTP(w http.ResponseWriter, r *http.Request, hostID string) bool {
	if _, err := s.vault.GetHostByIDForUser(currentUser(r).userID, hostID); err != nil {
		writeErr(w, http.StatusBadGateway, "host not found")
		return false
	}
	return true
}

func (s *Server) handleSFTPList(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	dirPath := r.URL.Query().Get("path")
	resolved, entries, err := s.sftp.List(r.Context(), hostID, dirPath)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"path": resolved, "entries": entries})
}

func (s *Server) handleSFTPRead(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	filePath := r.URL.Query().Get("path")
	if filePath == "" {
		writeErr(w, http.StatusBadRequest, "path is required")
		return
	}
	data, total, truncated, err := s.sftp.ReadFile(r.Context(), hostID, filePath, 0, sftp.EditorLimit)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"path":       filePath,
		"content":    string(data),
		"total_size": total,
		"truncated":  truncated,
	})
}

func (s *Server) handleSFTPWrite(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		Path    string `json:"path"`
		Content string `json:"content"`
		Backup  bool   `json:"backup"`
	}
	if err := decodeJSON(r, &body); err != nil || body.Path == "" {
		writeErr(w, http.StatusBadRequest, "path and content are required")
		return
	}
	if err := s.sftp.SaveEditorFile(r.Context(), hostID, body.Path, []byte(body.Content), body.Backup); err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleSFTPMkdir(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		Path string `json:"path"`
	}
	if err := decodeJSON(r, &body); err != nil || body.Path == "" {
		writeErr(w, http.StatusBadRequest, "path is required")
		return
	}
	if err := s.sftp.Mkdir(r.Context(), hostID, body.Path); err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleSFTPRename(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		OldPath string `json:"old_path"`
		NewPath string `json:"new_path"`
	}
	if err := decodeJSON(r, &body); err != nil || body.OldPath == "" || body.NewPath == "" {
		writeErr(w, http.StatusBadRequest, "old_path and new_path are required")
		return
	}
	if err := s.sftp.Rename(r.Context(), hostID, body.OldPath, body.NewPath); err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleSFTPChmod(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		Path string `json:"path"`
		Mode string `json:"mode"` // octal e.g. "0644" or "755"
	}
	if err := decodeJSON(r, &body); err != nil || body.Path == "" || body.Mode == "" {
		writeErr(w, http.StatusBadRequest, "path and octal mode are required")
		return
	}
	parsed, err := strconv.ParseUint(body.Mode, 8, 32)
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid octal mode")
		return
	}
	if err := s.sftp.Chmod(r.Context(), hostID, body.Path, os.FileMode(parsed)); err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleSFTPRemove(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	target := r.URL.Query().Get("path")
	if target == "" {
		writeErr(w, http.StatusBadRequest, "path is required")
		return
	}
	if err := s.sftp.Remove(r.Context(), hostID, target); err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// Once bytes have been sent, abort an incomplete transfer rather than report success.
type downloadWriter struct {
	http.ResponseWriter
	started bool
}

func (d *downloadWriter) Write(data []byte) (int, error) {
	d.started = true
	return d.ResponseWriter.Write(data)
}

func (d *downloadWriter) fail(err error) {
	if d.started {
		panic(http.ErrAbortHandler)
	}
	d.Header().Del("Content-Disposition")
	writeErr(d.ResponseWriter, http.StatusBadGateway, err.Error())
}

func (s *Server) handleSFTPDownload(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	target := r.URL.Query().Get("path")
	if target == "" {
		writeErr(w, http.StatusBadRequest, "path is required")
		return
	}
	filename := path.Base(target)
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename=%q`, filename))
	stream := &downloadWriter{ResponseWriter: w}
	if _, _, err := s.sftp.DownloadStream(r.Context(), hostID, target, stream); err != nil {
		stream.fail(err)
	}
}

func (s *Server) handleSFTPPreview(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	target := r.URL.Query().Get("path")
	if target == "" {
		writeErr(w, http.StatusBadRequest, "path is required")
		return
	}
	data, contentType, filename, err := s.sftp.ReadPreview(r.Context(), hostID, target, 25*1024*1024)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Content-Disposition", fmt.Sprintf(`inline; filename=%q`, filename))
	w.Header().Set("Cache-Control", "private, max-age=60")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	if strings.Contains(contentType, "svg") {
		w.Header().Set("Content-Security-Policy", "sandbox")
	}
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

func (s *Server) handleSFTPBatchRemove(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		Paths []string `json:"paths"`
	}
	if err := decodeJSON(r, &body); err != nil || len(body.Paths) == 0 {
		writeErr(w, http.StatusBadRequest, "paths array is required")
		return
	}
	n, err := s.sftp.BatchRemove(r.Context(), hostID, body.Paths)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "deleted": n})
}

func (s *Server) handleSFTPBatchChmod(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		Paths []string `json:"paths"`
		Mode  string   `json:"mode"`
	}
	if err := decodeJSON(r, &body); err != nil || len(body.Paths) == 0 || body.Mode == "" {
		writeErr(w, http.StatusBadRequest, "paths and octal mode are required")
		return
	}
	parsed, err := strconv.ParseUint(body.Mode, 8, 32)
	if err != nil {
		writeErr(w, http.StatusBadRequest, "invalid octal mode")
		return
	}
	n, err := s.sftp.BatchChmod(r.Context(), hostID, body.Paths, os.FileMode(parsed))
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "updated": n})
}

func (s *Server) handleSFTPDownloadZip(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	var body struct {
		Paths []string `json:"paths"`
	}
	if err := decodeJSON(r, &body); err != nil || len(body.Paths) == 0 {
		writeErr(w, http.StatusBadRequest, "paths array is required")
		return
	}
	filename := fmt.Sprintf("cc-ssh-files-%s.zip", time.Now().Format("20060102-150405"))
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename=%q`, filename))
	stream := &downloadWriter{ResponseWriter: w}
	if err := s.sftp.DownloadZipStream(r.Context(), hostID, body.Paths, stream); err != nil {
		stream.fail(err)
	}
}

func (s *Server) handleSFTPUpload(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	if !s.requireUserHostForSFTP(w, r, hostID) {
		return
	}
	dirPath := r.URL.Query().Get("path")
	if dirPath == "" {
		dirPath = "."
	}
	mr, err := r.MultipartReader()
	if err != nil {
		writeErr(w, http.StatusBadRequest, "multipart form required")
		return
	}
	uploaded := 0
	for {
		part, err := mr.NextPart()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		name := path.Base(strings.ReplaceAll(part.FileName(), "\\", "/"))
		if name == "" || name == "." || name == "/" {
			_ = part.Close()
			continue
		}
		dest := path.Join(dirPath, name)
		_, upErr := s.sftp.UploadStream(r.Context(), hostID, dest, part)
		_ = part.Close()
		if upErr != nil {
			writeErr(w, http.StatusBadGateway, upErr.Error())
			return
		}
		uploaded++
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "uploaded": uploaded})
}

// --- Real-time Monitor ---

func (s *Server) handleMonitorSnapshot(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	h, err := s.vault.GetHostByIDForUser(currentUser(r).userID, hostID)
	if err != nil {
		writeErr(w, http.StatusNotFound, "host not found")
		return
	}
	m, err := s.mon.Collect(r.Context(), h.ID, h.Alias)
	if err != nil {
		writeErr(w, http.StatusBadGateway, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, m)
}

func (s *Server) handleMonitorWS(w http.ResponseWriter, r *http.Request) {
	hostID := r.PathValue("host_id")
	h, err := s.vault.GetHostByIDForUser(currentUser(r).userID, hostID)
	if err != nil {
		writeErr(w, http.StatusNotFound, "host not found")
		return
	}
	conn, err := s.upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	defer conn.Close()

	stop := make(chan struct{})
	go func() {
		defer close(stop)
		for {
			if _, _, err := conn.ReadMessage(); err != nil {
				return
			}
		}
	}()

	push := func() error {
		m, err := s.mon.Collect(r.Context(), h.ID, h.Alias)
		_ = conn.SetWriteDeadline(time.Now().Add(10 * time.Second))
		if err != nil {
			return conn.WriteJSON(map[string]any{"error": err.Error()})
		}
		return conn.WriteJSON(m)
	}

	intervalMs, _ := strconv.Atoi(r.URL.Query().Get("interval_ms"))
	if intervalMs < 1000 {
		intervalMs = 2000
	} else if intervalMs > 10000 {
		intervalMs = 10000
	}

	if err := push(); err != nil {
		return
	}
	ticker := time.NewTicker(time.Duration(intervalMs) * time.Millisecond)
	defer ticker.Stop()

	for {
		select {
		case <-stop:
			return
		case <-ticker.C:
			if err := push(); err != nil {
				return
			}
		}
	}
}

// --- Snippets ---

func (s *Server) handleListSnippets(w http.ResponseWriter, r *http.Request) {
	items, err := s.vault.ListSnippetsForUser(currentUser(r).userID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"snippets": items})
}

func (s *Server) handleSaveSnippet(w http.ResponseWriter, r *http.Request) {
	var in vault.Snippet
	if err := decodeJSON(r, &in); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid snippet")
		return
	}
	if id := r.PathValue("id"); id != "" {
		in.ID = id
	}
	saved, err := s.vault.SaveSnippetForUser(currentUser(r).userID, in)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"snippet": saved})
}

func (s *Server) handleDeleteSnippet(w http.ResponseWriter, r *http.Request) {
	if err := s.vault.DeleteSnippetForUser(currentUser(r).userID, r.PathValue("id")); err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// --- MCP Tokens, Audit & Encrypted Backup ---

func (s *Server) handleListTokens(w http.ResponseWriter, r *http.Request) {
	tokens, err := s.vault.ListMCPTokensForUser(currentUser(r).userID)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"tokens": tokens})
}

func (s *Server) handleCreateToken(w http.ResponseWriter, r *http.Request) {
	var req vault.CreateTokenRequest
	if err := decodeJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "invalid token request")
		return
	}
	tok, raw, err := s.vault.CreateMCPTokenForUser(currentUser(r).userID, req)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"token":     tok,
		"raw_token": raw,
	})
}

func (s *Server) handleRevokeToken(w http.ResponseWriter, r *http.Request) {
	if err := s.vault.RevokeMCPTokenForUser(currentUser(r).userID, r.PathValue("id")); err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleDeleteToken(w http.ResponseWriter, r *http.Request) {
	if err := s.vault.DeleteMCPTokenForUser(currentUser(r).userID, r.PathValue("id")); err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleListMCPTools(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"tools": mcp.AllToolNames})
}

func (s *Server) handleListAudit(w http.ResponseWriter, r *http.Request) {
	limit, _ := strconv.Atoi(r.URL.Query().Get("limit"))
	offset, _ := strconv.Atoi(r.URL.Query().Get("offset"))
	hostAlias := r.URL.Query().Get("host_alias")
	actorType := r.URL.Query().Get("actor_type")
	items, total, err := s.vault.ListAuditForUser(currentUser(r).userID, limit, offset, hostAlias, actorType)
	if err != nil {
		writeErr(w, http.StatusInternalServerError, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"items": items, "total": total})
}

func (s *Server) handleBackupExport(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Password string `json:"password"`
	}
	if err := decodeJSON(r, &body); err != nil {
		writeErr(w, http.StatusBadRequest, "password is required")
		return
	}
	data, err := s.vault.ExportBackupForUser(currentUser(r).userID, body.Password)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	filename := fmt.Sprintf("cc-ssh-backup-%s.ccssh", time.Now().Format("20060102-150405"))
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename=%q`, filename))
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(data)
}

func (s *Server) handleBackupImport(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Password string          `json:"password"`
		Mode     string          `json:"mode"`
		Bundle   json.RawMessage `json:"bundle"`
	}
	if err := decodeJSON(r, &body); err != nil || len(body.Bundle) == 0 {
		writeErr(w, http.StatusBadRequest, "password and bundle are required")
		return
	}
	res, err := s.vault.ImportBackupForUser(currentUser(r).userID, body.Bundle, body.Password, body.Mode)
	if err != nil {
		writeErr(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, res)
}

// --- Embedded WebUI SPA ---

func (s *Server) handleSPA(w http.ResponseWriter, r *http.Request) {
	if s.webFS == nil {
		http.NotFound(w, r)
		return
	}
	clean := strings.TrimPrefix(path.Clean("/"+r.URL.Path), "/")
	if clean == "" {
		clean = "index.html"
	}
	if f, err := s.webFS.Open(clean); err == nil {
		stat, stErr := f.Stat()
		_ = f.Close()
		if stErr == nil && !stat.IsDir() {
			http.FileServer(http.FS(s.webFS)).ServeHTTP(w, r)
			return
		}
	}
	// Fallback to index.html for client-side routes.
	indexBytes, err := fs.ReadFile(s.webFS, "index.html")
	if err != nil {
		http.NotFound(w, r)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(indexBytes)
}

func decodeJSON(r *http.Request, dst any) error {
	defer r.Body.Close()
	dec := json.NewDecoder(io.LimitReader(r.Body, 16*1024*1024))
	return dec.Decode(dst)
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func writeErr(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]any{"error": msg})
}
