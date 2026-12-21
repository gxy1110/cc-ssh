package sshmgr

import (
	"bufio"
	"bytes"
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gxy1110/cc-ssh/core/internal/vault"
	"golang.org/x/crypto/ssh"
	"golang.org/x/net/proxy"
)

const (
	defaultDialTimeout = 15 * time.Second
	maxJumpDepth       = 5
)

type pooledClient struct {
	client        *ssh.Client
	hostUpdatedAt int64
	stopCh        chan struct{}
}

// ExecResult captures the outcome of a single non-interactive SSH command.
type ExecResult struct {
	Stdout     string `json:"stdout"`
	Stderr     string `json:"stderr"`
	ExitCode   int    `json:"exit_code"`
	Truncated  bool   `json:"truncated"`
	DurationMs int64  `json:"duration_ms"`
}

// TestResult captures latency and remote SSH banner from a connectivity check.
type TestResult struct {
	OK            bool   `json:"ok"`
	LatencyMs     int64  `json:"latency_ms"`
	ServerVersion string `json:"server_version,omitempty"`
	Error         string `json:"error,omitempty"`
}

// Manager maintains pooled SSH connections, ProxyJump dialing, KeepAlive, and PTY sessions.
type Manager struct {
	vault *vault.Vault

	mu       sync.Mutex
	pool     map[string]*pooledClient
	Sessions *SessionHub
}

// NewManager creates an SSH connection manager backed by v.
func NewManager(v *vault.Vault) *Manager {
	m := &Manager{
		vault: v,
		pool:  make(map[string]*pooledClient),
	}
	m.Sessions = NewSessionHub(m)
	return m
}

// GetClient returns an active pooled *ssh.Client for hostID, dialing or reconnecting as needed.
func (m *Manager) GetClient(ctx context.Context, hostID string) (*ssh.Client, error) {
	return m.getClientInternal(ctx, hostID, make(map[string]bool))
}

func (m *Manager) getClientInternal(ctx context.Context, hostID string, visited map[string]bool) (*ssh.Client, error) {
	if len(visited) >= maxJumpDepth {
		return nil, fmt.Errorf("jump host chain exceeded max depth (%d)", maxJumpDepth)
	}
	if visited[hostID] {
		return nil, errors.New("jump host cycle detected")
	}
	visited[hostID] = true
	defer delete(visited, hostID)

	h, err := m.vault.GetHostByID(hostID)
	if err != nil {
		return nil, err
	}

	m.mu.Lock()
	if pc, ok := m.pool[hostID]; ok {
		if pc.hostUpdatedAt == h.UpdatedAt {
			client := pc.client
			m.mu.Unlock()
			return client, nil
		}
		// Host configuration changed: evict stale client.
		delete(m.pool, hostID)
		close(pc.stopCh)
		_ = pc.client.Close()
	}
	m.mu.Unlock()

	client, err := m.dialHost(ctx, h, visited)
	if err != nil {
		return nil, err
	}

	pc := &pooledClient{
		client:        client,
		hostUpdatedAt: h.UpdatedAt,
		stopCh:        make(chan struct{}),
	}

	m.mu.Lock()
	if existing, ok := m.pool[hostID]; ok {
		if existing.hostUpdatedAt == h.UpdatedAt {
			m.mu.Unlock()
			_ = client.Close()
			return existing.client, nil
		}
		close(existing.stopCh)
		_ = existing.client.Close()
	}
	m.pool[hostID] = pc
	m.mu.Unlock()

	keepAlive := h.KeepAliveSec
	if keepAlive <= 0 {
		keepAlive = 30
	}
	go m.keepAliveLoop(hostID, pc, time.Duration(keepAlive)*time.Second)

	return client, nil
}

func (m *Manager) keepAliveLoop(hostID string, pc *pooledClient, interval time.Duration) {
	ticker := time.NewTicker(interval)
	defer ticker.Stop()

	for {
		select {
		case <-pc.stopCh:
			return
		case <-ticker.C:
			done := make(chan error, 1)
			go func() {
				_, _, err := pc.client.SendRequest("keepalive@openssh.com", true, nil)
				done <- err
			}()
			select {
			case <-pc.stopCh:
				return
			case err := <-done:
				if err != nil {
					m.evictClient(hostID, pc.client)
					return
				}
			case <-time.After(10 * time.Second):
				m.evictClient(hostID, pc.client)
				return
			}
		}
	}
}

func (m *Manager) evictClient(hostID string, client *ssh.Client) {
	m.mu.Lock()
	if pc, ok := m.pool[hostID]; ok && pc.client == client {
		delete(m.pool, hostID)
		close(pc.stopCh)
	}
	m.mu.Unlock()
	if client != nil {
		_ = client.Close()
	}
}

// CloseHost closes any pooled SSH connection for hostID.
func (m *Manager) CloseHost(hostID string) {
	m.mu.Lock()
	pc, ok := m.pool[hostID]
	if ok {
		delete(m.pool, hostID)
		close(pc.stopCh)
	}
	m.mu.Unlock()
	if ok && pc.client != nil {
		_ = pc.client.Close()
	}
}

// CloseAll closes all active PTY sessions and pooled SSH connections.
func (m *Manager) CloseAll() {
	m.Sessions.CloseAll()
	m.mu.Lock()
	items := make([]*pooledClient, 0, len(m.pool))
	for k, pc := range m.pool {
		items = append(items, pc)
		delete(m.pool, k)
	}
	m.mu.Unlock()
	for _, pc := range items {
		close(pc.stopCh)
		if pc.client != nil {
			_ = pc.client.Close()
		}
	}
}

// TestConnection performs a fresh SSH handshake check for hostID.
func (m *Manager) TestConnection(ctx context.Context, hostID string) TestResult {
	start := time.Now()
	h, err := m.vault.GetHostByID(hostID)
	if err != nil {
		return TestResult{OK: false, Error: err.Error()}
	}
	client, err := m.dialHost(ctx, h, map[string]bool{hostID: true})
	if err != nil {
		return TestResult{
			OK:        false,
			LatencyMs: time.Since(start).Milliseconds(),
			Error:     err.Error(),
		}
	}
	banner := string(client.ServerVersion())
	_ = client.Close()
	return TestResult{
		OK:            true,
		LatencyMs:     time.Since(start).Milliseconds(),
		ServerVersion: banner,
	}
}

// Exec runs a single command on hostID with optional cwd, timeout, and output size cap.
func (m *Manager) Exec(ctx context.Context, hostID, command, cwd string, timeout time.Duration, maxBytes int) (*ExecResult, error) {
	if timeout <= 0 {
		timeout = 60 * time.Second
	}
	if maxBytes <= 0 {
		maxBytes = 256 * 1024
	}
	execCtx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()

	start := time.Now()
	client, err := m.GetClient(execCtx, hostID)
	if err != nil {
		return nil, err
	}

	sess, err := client.NewSession()
	if err != nil {
		// Transparent one-time reconnect when pooled connection dropped.
		m.evictClient(hostID, client)
		client, err = m.GetClient(execCtx, hostID)
		if err != nil {
			return nil, err
		}
		sess, err = client.NewSession()
		if err != nil {
			return nil, fmt.Errorf("create ssh session: %w", err)
		}
	}
	defer sess.Close()

	stdoutBuf := &limitedBuffer{limit: maxBytes}
	stderrBuf := &limitedBuffer{limit: maxBytes}
	sess.Stdout = stdoutBuf
	sess.Stderr = stderrBuf

	fullCmd := command
	if strings.TrimSpace(cwd) != "" {
		fullCmd = "cd " + shellSingleQuote(cwd) + " && " + command
	}

	done := make(chan error, 1)
	go func() {
		done <- sess.Run(fullCmd)
	}()

	var runErr error
	select {
	case runErr = <-done:
	case <-execCtx.Done():
		_ = sess.Signal(ssh.SIGKILL)
		_ = sess.Close()
		return &ExecResult{
			Stdout:     stdoutBuf.String(),
			Stderr:     stderrBuf.String(),
			ExitCode:   -1,
			Truncated:  stdoutBuf.truncated || stderrBuf.truncated,
			DurationMs: time.Since(start).Milliseconds(),
		}, fmt.Errorf("command timed out after %s", timeout)
	}

	exitCode := 0
	if runErr != nil {
		var exitErr *ssh.ExitError
		if errors.As(runErr, &exitErr) {
			exitCode = exitErr.ExitStatus()
		} else {
			return nil, runErr
		}
	}

	return &ExecResult{
		Stdout:     stdoutBuf.String(),
		Stderr:     stderrBuf.String(),
		ExitCode:   exitCode,
		Truncated:  stdoutBuf.truncated || stderrBuf.truncated,
		DurationMs: time.Since(start).Milliseconds(),
	}, nil
}

func (m *Manager) dialHost(ctx context.Context, h *vault.Host, visited map[string]bool) (*ssh.Client, error) {
	cfg, err := buildSSHConfig(h)
	if err != nil {
		return nil, err
	}
	targetAddr := net.JoinHostPort(h.Address, strconv.Itoa(h.Port))

	var rawConn net.Conn
	if h.JumpHostID != "" {
		jumpClient, err := m.getClientInternal(ctx, h.JumpHostID, visited)
		if err != nil {
			return nil, fmt.Errorf("connect jump host: %w", err)
		}
		rawConn, err = jumpClient.Dial("tcp", targetAddr)
		if err != nil {
			return nil, fmt.Errorf("dial through jump host: %w", err)
		}
	} else {
		rawConn, err = dialNetwork(ctx, h, targetAddr)
		if err != nil {
			return nil, err
		}
	}

	// Enforce context cancellation during SSH handshake.
	type hsRes struct {
		c     ssh.Conn
		chans <-chan ssh.NewChannel
		reqs  <-chan *ssh.Request
		err   error
	}
	resCh := make(chan hsRes, 1)
	go func() {
		c, chans, reqs, hsErr := ssh.NewClientConn(rawConn, targetAddr, cfg)
		resCh <- hsRes{c: c, chans: chans, reqs: reqs, err: hsErr}
	}()

	select {
	case <-ctx.Done():
		_ = rawConn.Close()
		return nil, ctx.Err()
	case r := <-resCh:
		if r.err != nil {
			_ = rawConn.Close()
			return nil, fmt.Errorf("ssh handshake failed: %w", r.err)
		}
		return ssh.NewClient(r.c, r.chans, r.reqs), nil
	}
}

func buildSSHConfig(h *vault.Host) (*ssh.ClientConfig, error) {
	var auths []ssh.AuthMethod

	if h.AuthType == "key" && strings.TrimSpace(h.PrivateKey) != "" {
		var (
			signer ssh.Signer
			err    error
		)
		if h.Passphrase != "" {
			signer, err = ssh.ParsePrivateKeyWithPassphrase([]byte(h.PrivateKey), []byte(h.Passphrase))
		} else {
			signer, err = ssh.ParsePrivateKey([]byte(h.PrivateKey))
		}
		if err != nil {
			return nil, fmt.Errorf("parse private key: %w", err)
		}
		auths = append(auths, ssh.PublicKeys(signer))
	}

	if h.Password != "" {
		pwd := h.Password
		auths = append(auths,
			ssh.Password(pwd),
			ssh.KeyboardInteractive(func(user, instruction string, questions []string, echos []bool) ([]string, error) {
				answers := make([]string, len(questions))
				for i := range questions {
					answers[i] = pwd
				}
				return answers, nil
			}),
		)
	}

	if len(auths) == 0 {
		return nil, errors.New("no authentication credentials configured for host")
	}

	return &ssh.ClientConfig{
		User:            h.Username,
		Auth:            auths,
		HostKeyCallback: ssh.InsecureIgnoreHostKey(), // TODO: optional TOFU known_hosts store
		Timeout:         defaultDialTimeout,
	}, nil
}

func dialNetwork(ctx context.Context, h *vault.Host, targetAddr string) (net.Conn, error) {
	baseDialer := &net.Dialer{Timeout: defaultDialTimeout, KeepAlive: 30 * time.Second}
	switch h.ProxyType {
	case "socks5":
		if strings.TrimSpace(h.ProxyAddr) == "" {
			return nil, errors.New("socks5 proxy address is empty")
		}
		var auth *proxy.Auth
		if h.ProxyUser != "" {
			auth = &proxy.Auth{User: h.ProxyUser, Password: h.ProxyPass}
		}
		d, err := proxy.SOCKS5("tcp", h.ProxyAddr, auth, baseDialer)
		if err != nil {
			return nil, fmt.Errorf("init socks5 dialer: %w", err)
		}
		if cd, ok := d.(proxy.ContextDialer); ok {
			return cd.DialContext(ctx, "tcp", targetAddr)
		}
		return d.Dial("tcp", targetAddr)

	case "http":
		if strings.TrimSpace(h.ProxyAddr) == "" {
			return nil, errors.New("http proxy address is empty")
		}
		return dialHTTPConnect(ctx, baseDialer, h.ProxyAddr, h.ProxyUser, h.ProxyPass, targetAddr)

	default:
		return baseDialer.DialContext(ctx, "tcp", targetAddr)
	}
}

func dialHTTPConnect(ctx context.Context, baseDialer *net.Dialer, proxyAddr, user, pass, targetAddr string) (net.Conn, error) {
	conn, err := baseDialer.DialContext(ctx, "tcp", proxyAddr)
	if err != nil {
		return nil, fmt.Errorf("dial http proxy: %w", err)
	}
	var reqBuf strings.Builder
	reqBuf.WriteString("CONNECT " + targetAddr + " HTTP/1.1\r\n")
	reqBuf.WriteString("Host: " + targetAddr + "\r\n")
	if user != "" {
		cred := base64.StdEncoding.EncodeToString([]byte(user + ":" + pass))
		reqBuf.WriteString("Proxy-Authorization: Basic " + cred + "\r\n")
	}
	reqBuf.WriteString("\r\n")

	if _, err := io.WriteString(conn, reqBuf.String()); err != nil {
		_ = conn.Close()
		return nil, fmt.Errorf("write http connect: %w", err)
	}
	br := bufio.NewReader(conn)
	resp, err := http.ReadResponse(br, &http.Request{Method: http.MethodConnect})
	if err != nil {
		_ = conn.Close()
		return nil, fmt.Errorf("read http proxy response: %w", err)
	}
	_ = resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		_ = conn.Close()
		return nil, fmt.Errorf("http proxy rejected CONNECT: %s", resp.Status)
	}
	return &bufferedConn{Conn: conn, r: br}, nil
}

type bufferedConn struct {
	net.Conn
	r *bufio.Reader
}

func (b *bufferedConn) Read(p []byte) (int, error) {
	return b.r.Read(p)
}

type limitedBuffer struct {
	buf       bytes.Buffer
	limit     int
	truncated bool
}

func (l *limitedBuffer) Write(p []byte) (int, error) {
	if l.limit <= 0 {
		return l.buf.Write(p)
	}
	remain := l.limit - l.buf.Len()
	if remain <= 0 {
		l.truncated = true
		return len(p), nil
	}
	if len(p) > remain {
		_, _ = l.buf.Write(p[:remain])
		l.truncated = true
		return len(p), nil
	}
	return l.buf.Write(p)
}

func (l *limitedBuffer) String() string {
	return l.buf.String()
}

func shellSingleQuote(s string) string {
	return "'" + strings.ReplaceAll(s, "'", `'\''`) + "'"
}
