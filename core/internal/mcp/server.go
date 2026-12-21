package mcp

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gxy1110/cc-ssh/core/internal/monitor"
	"github.com/gxy1110/cc-ssh/core/internal/redact"
	"github.com/gxy1110/cc-ssh/core/internal/sftp"
	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	"github.com/gxy1110/cc-ssh/core/internal/vault"
)

const (
	protocolVersion = "2025-03-26"
)

// AllToolNames lists every MCP tool exposed by cc-ssh (used for UI token scope pickers).
var AllToolNames = []string{
	"list_servers",
	"exec_command",
	"exec_batch",
	"pty_open",
	"pty_write",
	"pty_read",
	"pty_close",
	"sftp_list",
	"sftp_read",
	"sftp_write",
	"sftp_stat",
	"get_server_status",
}

// Server implements the cc-ssh Model Context Protocol server over Streamable HTTP and stdio.
type Server struct {
	version string
	vault   *vault.Vault
	ssh     *sshmgr.Manager
	sftp    *sftp.Service
	mon     *monitor.Collector
}

func NewServer(version string, v *vault.Vault, mgr *sshmgr.Manager, sftpSvc *sftp.Service, mon *monitor.Collector) *Server {
	if version == "" {
		version = "dev"
	}
	return &Server{
		version: version,
		vault:   v,
		ssh:     mgr,
		sftp:    sftpSvc,
		mon:     mon,
	}
}

type rpcRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params,omitempty"`
}

type rpcResponse struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      json.RawMessage `json:"id,omitempty"`
	Result  any             `json:"result,omitempty"`
	Error   *rpcError       `json:"error,omitempty"`
}

type rpcError struct {
	Code    int    `json:"code"`
	Message string `json:"message"`
}

type toolDefinition struct {
	Name        string         `json:"name"`
	Description string         `json:"description"`
	InputSchema map[string]any `json:"inputSchema"`
}

type toolCallParams struct {
	Name      string          `json:"name"`
	Arguments json.RawMessage `json:"arguments"`
}

type toolCallResult struct {
	Content []toolContent `json:"content"`
	IsError bool          `json:"isError,omitempty"`
}

type toolContent struct {
	Type string `json:"type"`
	Text string `json:"text"`
}

// ServeHTTP handles MCP Streamable HTTP requests at /mcp.
func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	// Extract Bearer token strictly from Authorization header.
	authHeader := strings.TrimSpace(r.Header.Get("Authorization"))
	var rawToken string
	if strings.HasPrefix(strings.ToLower(authHeader), "bearer ") {
		rawToken = strings.TrimSpace(authHeader[7:])
	}
	tok, err := s.vault.AuthenticateMCPToken(rawToken)
	if err != nil {
		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusUnauthorized)
		_ = json.NewEncoder(w).Encode(map[string]any{
			"jsonrpc": "2.0",
			"error":   rpcError{Code: -32001, Message: "unauthorized: invalid, revoked, or expired bearer token"},
		})
		return
	}

	switch r.Method {
	case http.MethodDelete:
		w.WriteHeader(http.StatusNoContent)
		return
	case http.MethodGet:
		// Server-initiated standalone SSE stream not used; per MCP Streamable HTTP spec return 405.
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	case http.MethodPost:
		// Continue below.
	default:
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}

	body, err := io.ReadAll(io.LimitReader(r.Body, 4*1024*1024))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, rpcResponse{
			JSONRPC: "2.0",
			Error:   &rpcError{Code: -32700, Message: "failed to read request body"},
		})
		return
	}
	trimmed := bytes.TrimSpace(body)
	if len(trimmed) == 0 {
		writeJSON(w, http.StatusBadRequest, rpcResponse{
			JSONRPC: "2.0",
			Error:   &rpcError{Code: -32700, Message: "empty body"},
		})
		return
	}

	sessionID := r.Header.Get("Mcp-Session-Id")
	if sessionID == "" {
		sessionID = newRandomID()
	}
	w.Header().Set("Mcp-Session-Id", sessionID)

	// Support JSON-RPC batch or single message.
	if trimmed[0] == '[' {
		var reqs []rpcRequest
		if err := json.Unmarshal(trimmed, &reqs); err != nil {
			writeJSON(w, http.StatusBadRequest, rpcResponse{
				JSONRPC: "2.0",
				Error:   &rpcError{Code: -32700, Message: "invalid json-rpc batch"},
			})
			return
		}
		resps := make([]rpcResponse, 0, len(reqs))
		for _, req := range reqs {
			if resp := s.handleRequest(r.Context(), tok, req); resp != nil {
				resps = append(resps, *resp)
			}
		}
		if len(resps) == 0 {
			w.WriteHeader(http.StatusAccepted)
			return
		}
		writeJSON(w, http.StatusOK, resps)
		return
	}

	var req rpcRequest
	if err := json.Unmarshal(trimmed, &req); err != nil {
		writeJSON(w, http.StatusBadRequest, rpcResponse{
			JSONRPC: "2.0",
			Error:   &rpcError{Code: -32700, Message: "invalid json-rpc request"},
		})
		return
	}
	resp := s.handleRequest(r.Context(), tok, req)
	if resp == nil {
		w.WriteHeader(http.StatusAccepted)
		return
	}
	writeJSON(w, http.StatusOK, resp)
}

// ServeStdio runs the MCP server over newline-delimited JSON-RPC on r/w.
func (s *Server) ServeStdio(ctx context.Context, r io.Reader, w io.Writer, rawToken string) error {
	tok, err := s.vault.AuthenticateMCPToken(rawToken)
	if err != nil {
		return fmt.Errorf("mcp stdio auth failed: %w", err)
	}
	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	enc := json.NewEncoder(w)

	for scanner.Scan() {
		select {
		case <-ctx.Done():
			return ctx.Err()
		default:
		}
		line := bytes.TrimSpace(scanner.Bytes())
		if len(line) == 0 {
			continue
		}
		var req rpcRequest
		if err := json.Unmarshal(line, &req); err != nil {
			_ = enc.Encode(rpcResponse{
				JSONRPC: "2.0",
				Error:   &rpcError{Code: -32700, Message: "parse error"},
			})
			continue
		}
		// Refresh token validation per request so revocation takes effect immediately.
		liveTok, authErr := s.vault.AuthenticateMCPToken(rawToken)
		if authErr != nil {
			_ = enc.Encode(rpcResponse{
				JSONRPC: "2.0",
				ID:      req.ID,
				Error:   &rpcError{Code: -32001, Message: "token revoked or expired"},
			})
			continue
		}
		_ = tok
		if resp := s.handleRequest(ctx, liveTok, req); resp != nil {
			if err := enc.Encode(resp); err != nil {
				return err
			}
		}
	}
	return scanner.Err()
}

// RunBridge proxies newline-delimited stdio JSON-RPC messages to a remote cc-ssh Streamable HTTP /mcp endpoint.
func RunBridge(ctx context.Context, endpointURL, bearerToken string, r io.Reader, w io.Writer) error {
	if strings.TrimSpace(endpointURL) == "" {
		return errors.New("bridge url is required")
	}
	if strings.TrimSpace(bearerToken) == "" {
		return errors.New("bearer token is required (set CC_SSH_MCP_TOKEN or --token)")
	}

	httpClient := &http.Client{Timeout: 5 * time.Minute}
	scanner := bufio.NewScanner(r)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	sessionID := ""

	for scanner.Scan() {
		select {
		case <-ctx.Done():
			return ctx.Err()
		default:
		}
		line := bytes.TrimSpace(scanner.Bytes())
		if len(line) == 0 {
			continue
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpointURL, bytes.NewReader(line))
		if err != nil {
			return err
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Accept", "application/json, text/event-stream")
		req.Header.Set("Authorization", "Bearer "+bearerToken)
		if sessionID != "" {
			req.Header.Set("Mcp-Session-Id", sessionID)
		}

		resp, err := httpClient.Do(req)
		if err != nil {
			var parsed rpcRequest
			_ = json.Unmarshal(line, &parsed)
			if len(parsed.ID) > 0 {
				b, _ := json.Marshal(rpcResponse{
					JSONRPC: "2.0",
					ID:      parsed.ID,
					Error:   &rpcError{Code: -32000, Message: "bridge transport error: " + err.Error()},
				})
				_, _ = w.Write(append(b, '\n'))
			}
			continue
		}
		if sid := resp.Header.Get("Mcp-Session-Id"); sid != "" {
			sessionID = sid
		}
		respBody, readErr := io.ReadAll(resp.Body)
		_ = resp.Body.Close()
		if readErr != nil {
			continue
		}
		if resp.StatusCode == http.StatusAccepted || len(bytes.TrimSpace(respBody)) == 0 {
			continue
		}
		trimmed := bytes.TrimSpace(respBody)
		// Normalize single-line JSON output for stdio clients.
		var compact bytes.Buffer
		if err := json.Compact(&compact, trimmed); err == nil {
			_, _ = w.Write(append(compact.Bytes(), '\n'))
		} else {
			_, _ = w.Write(append(trimmed, '\n'))
		}
	}
	return scanner.Err()
}

func (s *Server) handleRequest(ctx context.Context, tok *vault.MCPToken, req rpcRequest) *rpcResponse {
	// Notifications have no ID and receive no response body.
	isNotification := len(req.ID) == 0 || string(bytes.TrimSpace(req.ID)) == "null"

	switch req.Method {
	case "initialize":
		return &rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result: map[string]any{
				"protocolVersion": protocolVersion,
				"capabilities": map[string]any{
					"tools": map[string]any{
						"listChanged": false,
					},
				},
				"serverInfo": map[string]any{
					"name":    "cc-ssh",
					"version": s.version,
				},
				"instructions": "cc-ssh provides secure, zero-credential-exposure SSH access to authorized remote servers by alias only. Call list_servers first to discover available server aliases, tags, and descriptions.",
			},
		}

	case "notifications/initialized", "notifications/cancelled":
		return nil

	case "ping":
		if isNotification {
			return nil
		}
		return &rpcResponse{JSONRPC: "2.0", ID: req.ID, Result: map[string]any{}}

	case "tools/list":
		return &rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result: map[string]any{
				"tools": s.visibleTools(tok),
			},
		}

	case "tools/call":
		var params toolCallParams
		if err := json.Unmarshal(req.Params, &params); err != nil {
			return &rpcResponse{
				JSONRPC: "2.0",
				ID:      req.ID,
				Error:   &rpcError{Code: -32602, Message: "invalid tools/call params"},
			}
		}
		res := s.callTool(ctx, tok, params.Name, params.Arguments)
		return &rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Result:  res,
		}

	default:
		if isNotification {
			return nil
		}
		return &rpcResponse{
			JSONRPC: "2.0",
			ID:      req.ID,
			Error:   &rpcError{Code: -32601, Message: "method not found: " + req.Method},
		}
	}
}

func (s *Server) visibleTools(tok *vault.MCPToken) []toolDefinition {
	all := allToolDefinitions()
	out := make([]toolDefinition, 0, len(all))
	for _, td := range all {
		if vault.TokenAllowsTool(tok, td.Name) {
			out = append(out, td)
		}
	}
	return out
}

func (s *Server) callTool(ctx context.Context, tok *vault.MCPToken, name string, rawArgs json.RawMessage) toolCallResult {
	if !vault.TokenAllowsTool(tok, name) {
		return errResult("tool is not permitted for this token: " + name)
	}
	if !s.vault.Status().Unlocked {
		return errResult("cc-ssh vault is currently locked; unlock it in WebUI/App first")
	}

	start := time.Now()
	scrubber := redact.New(s.vault.CollectSecretsForRedaction(tok.UserID))

	var (
		hostAlias string
		detail    string
		res       toolCallResult
	)

	switch name {
	case "list_servers":
		res = s.toolListServers(tok)
	case "exec_command":
		hostAlias, detail, res = s.toolExecCommand(ctx, tok, rawArgs, scrubber)
	case "exec_batch":
		hostAlias, detail, res = s.toolExecBatch(ctx, tok, rawArgs, scrubber)
	case "pty_open":
		hostAlias, detail, res = s.toolPTYOpen(ctx, tok, rawArgs, scrubber)
	case "pty_write":
		hostAlias, detail, res = s.toolPTYWrite(tok, rawArgs, scrubber)
	case "pty_read":
		hostAlias, detail, res = s.toolPTYRead(tok, rawArgs, scrubber)
	case "pty_close":
		hostAlias, detail, res = s.toolPTYClose(tok, rawArgs)
	case "sftp_list":
		hostAlias, detail, res = s.toolSFTPList(ctx, tok, rawArgs, scrubber)
	case "sftp_read":
		hostAlias, detail, res = s.toolSFTPRead(ctx, tok, rawArgs, scrubber)
	case "sftp_write":
		hostAlias, detail, res = s.toolSFTPWrite(ctx, tok, rawArgs, scrubber)
	case "sftp_stat":
		hostAlias, detail, res = s.toolSFTPStat(ctx, tok, rawArgs, scrubber)
	case "get_server_status":
		hostAlias, detail, res = s.toolGetServerStatus(ctx, tok, rawArgs, scrubber)
	default:
		return errResult("unknown tool: " + name)
	}

	// Final scrub pass on all outgoing text content.
	preview := ""
	for i := range res.Content {
		res.Content[i].Text = scrubber.Scrub(res.Content[i].Text)
		if preview == "" {
			preview = res.Content[i].Text
		}
	}

	status := "ok"
	if res.IsError {
		status = "error"
	}
	_ = s.vault.AddAudit(vault.AuditEntry{
		UserID:        tok.UserID,
		ActorType:     "mcp",
		ActorID:       tok.ID,
		ActorName:     tok.Name,
		HostAlias:     hostAlias,
		Action:        name,
		Detail:        scrubber.Scrub(detail),
		Status:        status,
		DurationMs:    time.Since(start).Milliseconds(),
		OutputPreview: preview,
	})
	return res
}

func (s *Server) toolListServers(tok *vault.MCPToken) toolCallResult {
	hosts, err := s.vault.ListHostsForAI(tok)
	if err != nil {
		return errResult("failed to list servers")
	}
	sessions := s.ssh.Sessions.ListForUser(tok.UserID)
	activeByAlias := make(map[string]int)
	for _, sess := range sessions {
		if !sess.Closed {
			activeByAlias[sess.HostAlias]++
		}
	}

	type item struct {
		Alias          string   `json:"alias"`
		Group          string   `json:"group"`
		Tags           []string `json:"tags"`
		Description    string   `json:"description"`
		ActiveSessions int      `json:"active_sessions"`
	}
	items := make([]item, 0, len(hosts))
	for _, h := range hosts {
		items = append(items, item{
			Alias:          h.Alias,
			Group:          h.Group,
			Tags:           h.Tags,
			Description:    h.Description,
			ActiveSessions: activeByAlias[h.Alias],
		})
	}
	return jsonResult(map[string]any{"servers": items, "count": len(items)})
}

func (s *Server) toolExecCommand(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias      string `json:"alias"`
		Command    string `json:"command"`
		Cwd        string `json:"cwd"`
		TimeoutSec int    `json:"timeout_sec"`
		MaxBytes   int    `json:"max_bytes"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" || strings.TrimSpace(args.Command) == "" {
		return args.Alias, args.Command, errResult("alias and command are required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, args.Command, errResult("server alias not found or not authorized")
	}
	timeout := time.Duration(args.TimeoutSec) * time.Second
	if timeout <= 0 || timeout > 10*time.Minute {
		timeout = 60 * time.Second
	}
	res, err := s.ssh.Exec(ctx, h.ID, args.Command, args.Cwd, timeout, args.MaxBytes)
	if err != nil {
		msg := scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr)
		if res != nil {
			return h.Alias, args.Command, jsonErrResult(map[string]any{
				"alias":       h.Alias,
				"error":       msg,
				"stdout":      scrubber.Scrub(res.Stdout),
				"stderr":      scrubber.Scrub(res.Stderr),
				"exit_code":   res.ExitCode,
				"truncated":   res.Truncated,
				"duration_ms": res.DurationMs,
			})
		}
		return h.Alias, args.Command, errResult(msg)
	}
	return h.Alias, args.Command, jsonResult(map[string]any{
		"alias":       h.Alias,
		"stdout":      scrubber.Scrub(res.Stdout),
		"stderr":      scrubber.Scrub(res.Stderr),
		"exit_code":   res.ExitCode,
		"truncated":   res.Truncated,
		"duration_ms": res.DurationMs,
	})
}

func (s *Server) toolExecBatch(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Aliases    []string `json:"aliases"`
		Tags       []string `json:"tags"`
		Command    string   `json:"command"`
		Cwd        string   `json:"cwd"`
		TimeoutSec int      `json:"timeout_sec"`
		MaxBytes   int      `json:"max_bytes"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Command) == "" {
		return "", "", errResult("command and at least one alias or tag are required")
	}

	targetMap := make(map[string]*vault.Host)
	for _, alias := range args.Aliases {
		if h, err := s.vault.ResolveHostForAI(tok, alias); err == nil {
			targetMap[h.ID] = h
		}
	}
	if len(args.Tags) > 0 {
		tagged, err := s.vault.ResolveHostsByTagsForAI(tok, args.Tags)
		if err == nil {
			for _, h := range tagged {
				targetMap[h.ID] = h
			}
		}
	}
	if len(targetMap) == 0 {
		return "", args.Command, errResult("no authorized servers matched the specified aliases or tags")
	}

	timeout := time.Duration(args.TimeoutSec) * time.Second
	if timeout <= 0 || timeout > 5*time.Minute {
		timeout = 60 * time.Second
	}
	maxBytes := args.MaxBytes
	if maxBytes <= 0 || maxBytes > 128*1024 {
		maxBytes = 64 * 1024
	}

	type batchItem struct {
		Alias      string `json:"alias"`
		OK         bool   `json:"ok"`
		ExitCode   int    `json:"exit_code"`
		Stdout     string `json:"stdout"`
		Stderr     string `json:"stderr"`
		Truncated  bool   `json:"truncated,omitempty"`
		DurationMs int64  `json:"duration_ms"`
		Error      string `json:"error,omitempty"`
	}

	hosts := make([]*vault.Host, 0, len(targetMap))
	aliasList := make([]string, 0, len(targetMap))
	for _, h := range targetMap {
		hosts = append(hosts, h)
		aliasList = append(aliasList, h.Alias)
	}

	results := make([]batchItem, len(hosts))
	sem := make(chan struct{}, 8)
	var wg sync.WaitGroup
	for i, h := range hosts {
		wg.Add(1)
		go func(idx int, host *vault.Host) {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()

			res, err := s.ssh.Exec(ctx, host.ID, args.Command, args.Cwd, timeout, maxBytes)
			if err != nil {
				item := batchItem{
					Alias:    host.Alias,
					OK:       false,
					ExitCode: -1,
					Error:    scrubber.SanitizeError(err, host.Alias, host.Address, host.Username, host.ProxyAddr),
				}
				if res != nil {
					item.Stdout = scrubber.Scrub(res.Stdout)
					item.Stderr = scrubber.Scrub(res.Stderr)
					item.DurationMs = res.DurationMs
				}
				results[idx] = item
				return
			}
			results[idx] = batchItem{
				Alias:      host.Alias,
				OK:         res.ExitCode == 0,
				ExitCode:   res.ExitCode,
				Stdout:     scrubber.Scrub(res.Stdout),
				Stderr:     scrubber.Scrub(res.Stderr),
				Truncated:  res.Truncated,
				DurationMs: res.DurationMs,
			}
		}(i, h)
	}
	wg.Wait()

	return strings.Join(aliasList, ","), args.Command, jsonResult(map[string]any{
		"count":   len(results),
		"results": results,
	})
}

func (s *Server) toolPTYOpen(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias string `json:"alias"`
		Cols  int    `json:"cols"`
		Rows  int    `json:"rows"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" {
		return args.Alias, "", errResult("alias is required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, "", errResult("server alias not found or not authorized")
	}
	sess, err := s.ssh.Sessions.OpenPTYForUser(ctx, tok.UserID, h.ID, h.Alias, "ai", tok.Name, args.Cols, args.Rows)
	if err != nil {
		return h.Alias, "open pty", errResult(scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr))
	}
	// Give remote shell brief moment to render initial prompt.
	time.Sleep(250 * time.Millisecond)
	initialOut, cursor, closed := sess.ReadDelta(0, 16*1024)
	return h.Alias, "session=" + sess.ID, jsonResult(map[string]any{
		"session_id":     sess.ID,
		"alias":          h.Alias,
		"cursor":         cursor,
		"initial_output": scrubber.Scrub(string(initialOut)),
		"closed":         closed,
	})
}

func (s *Server) toolPTYWrite(tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		SessionID   string `json:"session_id"`
		Input       string `json:"input"`
		WaitMs      int    `json:"wait_ms"`
		FromCursor  int64  `json:"cursor"`
		AppendEnter bool   `json:"append_enter"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || args.SessionID == "" {
		return "", "", errResult("session_id is required")
	}
	sess, ok := s.ssh.Sessions.GetForUser(tok.UserID, args.SessionID)
	if !ok {
		return "", args.SessionID, errResult("pty session not found")
	}
	if _, err := s.vault.ResolveHostForAI(tok, sess.HostAlias); err != nil {
		return "", args.SessionID, errResult("pty session not authorized")
	}
	payload := args.Input
	if args.AppendEnter {
		payload += "\n"
	}
	if err := sess.Write([]byte(payload), true); err != nil {
		return sess.HostAlias, args.SessionID, errResult(err.Error())
	}
	wait := time.Duration(args.WaitMs) * time.Millisecond
	if wait <= 0 {
		wait = 400 * time.Millisecond
	}
	if wait > 15*time.Second {
		wait = 15 * time.Second
	}
	time.Sleep(wait)

	out, nextCursor, closed := sess.ReadDelta(args.FromCursor, 64*1024)
	info := sess.Info()
	return sess.HostAlias, "session=" + sess.ID + " input=" + strings.TrimSpace(args.Input), jsonResult(map[string]any{
		"session_id":    sess.ID,
		"alias":         sess.HostAlias,
		"output":        scrubber.Scrub(string(out)),
		"cursor":        nextCursor,
		"closed":        closed,
		"taken_over_by": info.TakenOverBy,
	})
}

func (s *Server) toolPTYRead(tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		SessionID string `json:"session_id"`
		Cursor    int64  `json:"cursor"`
		WaitMs    int    `json:"wait_ms"`
		MaxBytes  int    `json:"max_bytes"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || args.SessionID == "" {
		return "", "", errResult("session_id is required")
	}
	sess, ok := s.ssh.Sessions.GetForUser(tok.UserID, args.SessionID)
	if !ok {
		return "", args.SessionID, errResult("pty session not found")
	}
	if _, err := s.vault.ResolveHostForAI(tok, sess.HostAlias); err != nil {
		return "", args.SessionID, errResult("pty session not authorized")
	}
	if args.WaitMs > 0 {
		wait := time.Duration(args.WaitMs) * time.Millisecond
		if wait > 15*time.Second {
			wait = 15 * time.Second
		}
		time.Sleep(wait)
	}
	out, nextCursor, closed := sess.ReadDelta(args.Cursor, args.MaxBytes)
	info := sess.Info()
	return sess.HostAlias, "session=" + sess.ID, jsonResult(map[string]any{
		"session_id":    sess.ID,
		"alias":         sess.HostAlias,
		"output":        scrubber.Scrub(string(out)),
		"cursor":        nextCursor,
		"closed":        closed,
		"taken_over_by": info.TakenOverBy,
	})
}

func (s *Server) toolPTYClose(tok *vault.MCPToken, raw json.RawMessage) (string, string, toolCallResult) {
	var args struct {
		SessionID string `json:"session_id"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || args.SessionID == "" {
		return "", "", errResult("session_id is required")
	}
	sess, ok := s.ssh.Sessions.GetForUser(tok.UserID, args.SessionID)
	if !ok {
		return "", args.SessionID, errResult("pty session not found")
	}
	if _, err := s.vault.ResolveHostForAI(tok, sess.HostAlias); err != nil {
		return "", args.SessionID, errResult("pty session not authorized")
	}
	_ = s.ssh.Sessions.CloseSessionForUser(tok.UserID, args.SessionID)
	return sess.HostAlias, "session=" + args.SessionID, jsonResult(map[string]any{
		"session_id": args.SessionID,
		"closed":     true,
	})
}

func (s *Server) toolSFTPList(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias string `json:"alias"`
		Path  string `json:"path"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" {
		return args.Alias, args.Path, errResult("alias is required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, args.Path, errResult("server alias not found or not authorized")
	}
	resolved, entries, err := s.sftp.List(ctx, h.ID, args.Path)
	if err != nil {
		return h.Alias, args.Path, errResult(scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr))
	}
	return h.Alias, resolved, jsonResult(map[string]any{
		"alias":   h.Alias,
		"path":    resolved,
		"entries": entries,
	})
}

func (s *Server) toolSFTPRead(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias    string `json:"alias"`
		Path     string `json:"path"`
		Offset   int64  `json:"offset"`
		MaxBytes int64  `json:"max_bytes"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" || strings.TrimSpace(args.Path) == "" {
		return args.Alias, args.Path, errResult("alias and path are required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, args.Path, errResult("server alias not found or not authorized")
	}
	if args.MaxBytes <= 0 || args.MaxBytes > 512*1024 {
		args.MaxBytes = 128 * 1024
	}
	data, total, truncated, err := s.sftp.ReadFile(ctx, h.ID, args.Path, args.Offset, args.MaxBytes)
	if err != nil {
		return h.Alias, args.Path, errResult(scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr))
	}
	return h.Alias, args.Path, jsonResult(map[string]any{
		"alias":      h.Alias,
		"path":       args.Path,
		"offset":     args.Offset,
		"total_size": total,
		"truncated":  truncated,
		"content":    scrubber.Scrub(string(data)),
	})
}

func (s *Server) toolSFTPWrite(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias   string `json:"alias"`
		Path    string `json:"path"`
		Content string `json:"content"`
		Backup  bool   `json:"backup"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" || strings.TrimSpace(args.Path) == "" {
		return args.Alias, args.Path, errResult("alias and path are required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, args.Path, errResult("server alias not found or not authorized")
	}
	if err := s.sftp.WriteFile(ctx, h.ID, args.Path, []byte(args.Content), args.Backup); err != nil {
		return h.Alias, args.Path, errResult(scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr))
	}
	return h.Alias, args.Path + " (" + strconv.Itoa(len(args.Content)) + " bytes)", jsonResult(map[string]any{
		"alias":         h.Alias,
		"path":          args.Path,
		"bytes_written": len(args.Content),
		"backup":        args.Backup,
	})
}

func (s *Server) toolSFTPStat(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias string `json:"alias"`
		Path  string `json:"path"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" || strings.TrimSpace(args.Path) == "" {
		return args.Alias, args.Path, errResult("alias and path are required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, args.Path, errResult("server alias not found or not authorized")
	}
	entry, err := s.sftp.Stat(ctx, h.ID, args.Path)
	if err != nil {
		return h.Alias, args.Path, errResult(scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr))
	}
	return h.Alias, args.Path, jsonResult(map[string]any{
		"alias": h.Alias,
		"entry": entry,
	})
}

func (s *Server) toolGetServerStatus(ctx context.Context, tok *vault.MCPToken, raw json.RawMessage, scrubber *redact.Scrubber) (string, string, toolCallResult) {
	var args struct {
		Alias string `json:"alias"`
	}
	if err := json.Unmarshal(raw, &args); err != nil || strings.TrimSpace(args.Alias) == "" {
		return args.Alias, "", errResult("alias is required")
	}
	h, err := s.vault.ResolveHostForAI(tok, args.Alias)
	if err != nil {
		return args.Alias, "", errResult("server alias not found or not authorized")
	}
	m, err := s.mon.Collect(ctx, h.ID, h.Alias)
	if err != nil {
		return h.Alias, "status", errResult(scrubber.SanitizeError(err, h.Alias, h.Address, h.Username, h.ProxyAddr))
	}
	return h.Alias, "status", jsonResult(m)
}

func jsonResult(v any) toolCallResult {
	b, _ := json.MarshalIndent(v, "", "  ")
	return toolCallResult{
		Content: []toolContent{{Type: "text", Text: string(b)}},
	}
}

func jsonErrResult(v any) toolCallResult {
	b, _ := json.MarshalIndent(v, "", "  ")
	return toolCallResult{
		Content: []toolContent{{Type: "text", Text: string(b)}},
		IsError: true,
	}
}

func errResult(msg string) toolCallResult {
	return toolCallResult{
		Content: []toolContent{{Type: "text", Text: msg}},
		IsError: true,
	}
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func newRandomID() string {
	b := make([]byte, 16)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func allToolDefinitions() []toolDefinition {
	return []toolDefinition{
		{
			Name:        "list_servers",
			Description: "List authorized SSH servers using strictly redacted aliases, groups, tags, and descriptions (no IPs, ports, usernames, or secrets).",
			InputSchema: map[string]any{
				"type":       "object",
				"properties": map[string]any{},
			},
		},
		{
			Name:        "exec_command",
			Description: "Execute a single shell command on an authorized server identified by alias.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias", "command"},
				"properties": map[string]any{
					"alias":       map[string]any{"type": "string", "description": "Server alias from list_servers"},
					"command":     map[string]any{"type": "string", "description": "Shell command to execute"},
					"cwd":         map[string]any{"type": "string", "description": "Optional remote working directory"},
					"timeout_sec": map[string]any{"type": "integer", "description": "Timeout in seconds (default 60, max 600)"},
					"max_bytes":   map[string]any{"type": "integer", "description": "Max stdout/stderr bytes to return (default 262144)"},
				},
			},
		},
		{
			Name:        "exec_batch",
			Description: "Execute a shell command concurrently across multiple authorized servers selected by aliases and/or tags.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"command"},
				"properties": map[string]any{
					"aliases":     map[string]any{"type": "array", "items": map[string]any{"type": "string"}, "description": "List of target server aliases"},
					"tags":        map[string]any{"type": "array", "items": map[string]any{"type": "string"}, "description": "Target all authorized servers matching any of these tags"},
					"command":     map[string]any{"type": "string", "description": "Shell command to execute on each matched server"},
					"cwd":         map[string]any{"type": "string", "description": "Optional remote working directory"},
					"timeout_sec": map[string]any{"type": "integer", "description": "Per-host timeout in seconds (default 60, max 300)"},
				},
			},
		},
		{
			Name:        "pty_open",
			Description: "Open a persistent interactive PTY shell session on an authorized server (human operators can watch and take over live in WebUI/App).",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias"},
				"properties": map[string]any{
					"alias": map[string]any{"type": "string", "description": "Server alias"},
					"cols":  map[string]any{"type": "integer", "description": "Terminal columns (default 120)"},
					"rows":  map[string]any{"type": "integer", "description": "Terminal rows (default 36)"},
				},
			},
		},
		{
			Name:        "pty_write",
			Description: "Send input to an open PTY session and read new output after a brief wait.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"session_id", "input"},
				"properties": map[string]any{
					"session_id":   map[string]any{"type": "string", "description": "Session ID returned by pty_open"},
					"input":        map[string]any{"type": "string", "description": "Characters or command to send"},
					"append_enter": map[string]any{"type": "boolean", "description": "Whether to append a newline after input"},
					"cursor":       map[string]any{"type": "integer", "description": "Previous byte cursor to read incremental output from"},
					"wait_ms":      map[string]any{"type": "integer", "description": "Milliseconds to wait for output before reading (default 400, max 15000)"},
				},
			},
		},
		{
			Name:        "pty_read",
			Description: "Poll incremental output from a persistent PTY session using the previous byte cursor.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"session_id"},
				"properties": map[string]any{
					"session_id": map[string]any{"type": "string", "description": "Session ID"},
					"cursor":     map[string]any{"type": "integer", "description": "Byte offset returned by prior pty_open/pty_write/pty_read"},
					"wait_ms":    map[string]any{"type": "integer", "description": "Optional milliseconds to wait before reading (max 15000)"},
					"max_bytes":  map[string]any{"type": "integer", "description": "Max bytes to return (default 65536)"},
				},
			},
		},
		{
			Name:        "pty_close",
			Description: "Close an open persistent PTY session.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"session_id"},
				"properties": map[string]any{
					"session_id": map[string]any{"type": "string", "description": "Session ID to close"},
				},
			},
		},
		{
			Name:        "sftp_list",
			Description: "List files and directories at a remote path over SFTP.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias"},
				"properties": map[string]any{
					"alias": map[string]any{"type": "string", "description": "Server alias"},
					"path":  map[string]any{"type": "string", "description": "Remote directory path (default home directory)"},
				},
			},
		},
		{
			Name:        "sftp_read",
			Description: "Read a remote text/config/log file over SFTP with offset and byte limit.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias", "path"},
				"properties": map[string]any{
					"alias":     map[string]any{"type": "string", "description": "Server alias"},
					"path":      map[string]any{"type": "string", "description": "Remote file path"},
					"offset":    map[string]any{"type": "integer", "description": "Byte offset to start reading from (default 0)"},
					"max_bytes": map[string]any{"type": "integer", "description": "Maximum bytes to read (default 131072, max 524288)"},
				},
			},
		},
		{
			Name:        "sftp_write",
			Description: "Write text content to a remote file over SFTP, optionally creating a .bak backup first.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias", "path", "content"},
				"properties": map[string]any{
					"alias":   map[string]any{"type": "string", "description": "Server alias"},
					"path":    map[string]any{"type": "string", "description": "Remote file path"},
					"content": map[string]any{"type": "string", "description": "Full text content to write"},
					"backup":  map[string]any{"type": "boolean", "description": "Copy existing file to <path>.bak before overwriting"},
				},
			},
		},
		{
			Name:        "sftp_stat",
			Description: "Inspect metadata (size, permissions, type, mtime) of a remote path over SFTP.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias", "path"},
				"properties": map[string]any{
					"alias": map[string]any{"type": "string", "description": "Server alias"},
					"path":  map[string]any{"type": "string", "description": "Remote path"},
				},
			},
		},
		{
			Name:        "get_server_status",
			Description: "Return structured CPU, memory, swap, load, disk, network throughput, and top process metrics for an authorized server.",
			InputSchema: map[string]any{
				"type":     "object",
				"required": []string{"alias"},
				"properties": map[string]any{
					"alias": map[string]any{"type": "string", "description": "Server alias"},
				},
			},
		},
	}
}
