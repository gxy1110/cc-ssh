package sshmgr

import (
	"context"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"sort"
	"sync"
	"time"

	"golang.org/x/crypto/ssh"
)

const maxScrollbackBytes = 256 * 1024

// SessionInfo is the public metadata view of an active PTY session (safe for UI & AI watch).
type SessionInfo struct {
	ID           string `json:"id"`
	UserID       string `json:"user_id,omitempty"`
	HostID       string `json:"host_id"`
	HostAlias    string `json:"host_alias"`
	OwnerType    string `json:"owner_type"` // "human" | "ai"
	OwnerName    string `json:"owner_name"`
	TakenOverBy  string `json:"taken_over_by"`
	Cols         int    `json:"cols"`
	Rows         int    `json:"rows"`
	ViewerCount  int    `json:"viewer_count"`
	CreatedAt    int64  `json:"created_at"`
	LastActiveAt int64  `json:"last_active_at"`
	Closed       bool   `json:"closed"`
}

// PTYSession represents a live interactive SSH PTY with multi-viewer live streaming
// and human takeover support for AI-created sessions.
type PTYSession struct {
	ID        string
	UserID    string
	HostID    string
	HostAlias string
	OwnerType string
	OwnerName string
	CreatedAt int64

	sshSess *ssh.Session
	stdin   io.WriteCloser

	mu           sync.Mutex
	cols         int
	rows         int
	takenOverBy  string
	lastActiveAt int64
	closed       bool
	scrollback   []byte
	totalBytes   int64
	subs         map[string]chan []byte
}

// SessionHub tracks all live Human and AI PTY sessions.
type SessionHub struct {
	mgr      *Manager
	mu       sync.RWMutex
	sessions map[string]*PTYSession
}

func NewSessionHub(mgr *Manager) *SessionHub {
	return &SessionHub{
		mgr:      mgr,
		sessions: make(map[string]*PTYSession),
	}
}

func newSessionID() string {
	b := make([]byte, 8)
	_, _ = rand.Read(b)
	return "pty_" + hex.EncodeToString(b)
}

// OpenPTY opens a new interactive SSH PTY session under the default admin user.
func (h *SessionHub) OpenPTY(ctx context.Context, hostID, hostAlias, ownerType, ownerName string, cols, rows int) (*PTYSession, error) {
	return h.OpenPTYForUser(ctx, "admin", hostID, hostAlias, ownerType, ownerName, cols, rows)
}

// OpenPTYForUser opens a new interactive SSH PTY session strictly scoped to userID.
func (h *SessionHub) OpenPTYForUser(ctx context.Context, userID, hostID, hostAlias, ownerType, ownerName string, cols, rows int) (*PTYSession, error) {
	if userID == "" {
		userID = "admin"
	}
	if cols <= 0 {
		cols = 120
	}
	if rows <= 0 {
		rows = 36
	}

	client, err := h.mgr.GetClient(ctx, hostID)
	if err != nil {
		return nil, err
	}
	sess, err := client.NewSession()
	if err != nil {
		// Retry once on dropped pooled connection.
		h.mgr.evictClient(hostID, client)
		client, err = h.mgr.GetClient(ctx, hostID)
		if err != nil {
			return nil, err
		}
		sess, err = client.NewSession()
		if err != nil {
			return nil, fmt.Errorf("new ssh session: %w", err)
		}
	}

	modes := ssh.TerminalModes{
		ssh.ECHO:          1,
		ssh.TTY_OP_ISPEED: 14400,
		ssh.TTY_OP_OSPEED: 14400,
	}
	if err := sess.RequestPty("xterm-256color", rows, cols, modes); err != nil {
		_ = sess.Close()
		return nil, fmt.Errorf("request pty: %w", err)
	}
	stdin, err := sess.StdinPipe()
	if err != nil {
		_ = sess.Close()
		return nil, err
	}
	stdout, err := sess.StdoutPipe()
	if err != nil {
		_ = sess.Close()
		return nil, err
	}
	stderr, err := sess.StderrPipe()
	if err != nil {
		_ = sess.Close()
		return nil, err
	}
	if err := sess.Shell(); err != nil {
		_ = sess.Close()
		return nil, fmt.Errorf("start shell: %w", err)
	}

	now := time.Now().Unix()
	ps := &PTYSession{
		ID:           newSessionID(),
		UserID:       userID,
		HostID:       hostID,
		HostAlias:    hostAlias,
		OwnerType:    ownerType,
		OwnerName:    ownerName,
		CreatedAt:    now,
		sshSess:      sess,
		stdin:        stdin,
		cols:         cols,
		rows:         rows,
		lastActiveAt: now,
		subs:         make(map[string]chan []byte),
	}

	h.mu.Lock()
	h.sessions[ps.ID] = ps
	h.mu.Unlock()

	var wg sync.WaitGroup
	wg.Add(2)
	go func() {
		defer wg.Done()
		ps.pumpReader(stdout)
	}()
	go func() {
		defer wg.Done()
		ps.pumpReader(stderr)
	}()

	go func() {
		_ = sess.Wait()
		wg.Wait()
		ps.markClosed()
		// Keep closed session briefly for final pty_read / UI status before cleanup.
		time.AfterFunc(2*time.Minute, func() {
			h.mu.Lock()
			delete(h.sessions, ps.ID)
			h.mu.Unlock()
		})
	}()

	return ps, nil
}

func (ps *PTYSession) pumpReader(r io.Reader) {
	buf := make([]byte, 8192)
	for {
		n, err := r.Read(buf)
		if n > 0 {
			chunk := make([]byte, n)
			copy(chunk, buf[:n])
			ps.appendOutput(chunk)
		}
		if err != nil {
			return
		}
	}
}

func (ps *PTYSession) appendOutput(chunk []byte) {
	ps.mu.Lock()
	ps.lastActiveAt = time.Now().Unix()
	ps.totalBytes += int64(len(chunk))
	ps.scrollback = append(ps.scrollback, chunk...)
	if len(ps.scrollback) > maxScrollbackBytes {
		excess := len(ps.scrollback) - maxScrollbackBytes
		ps.scrollback = append([]byte(nil), ps.scrollback[excess:]...)
	}
	subs := make([]chan []byte, 0, len(ps.subs))
	for _, ch := range ps.subs {
		subs = append(subs, ch)
	}
	ps.mu.Unlock()

	for _, ch := range subs {
		select {
		case ch <- chunk:
		default:
			// Slow viewer drops a chunk rather than stalling the PTY.
		}
	}
}

func (ps *PTYSession) markClosed() {
	ps.mu.Lock()
	if ps.closed {
		ps.mu.Unlock()
		return
	}
	ps.closed = true
	for k, ch := range ps.subs {
		close(ch)
		delete(ps.subs, k)
	}
	ps.mu.Unlock()
}

// Info returns a snapshot of session metadata.
func (ps *PTYSession) Info() SessionInfo {
	ps.mu.Lock()
	defer ps.mu.Unlock()
	return SessionInfo{
		ID:           ps.ID,
		UserID:       ps.UserID,
		HostID:       ps.HostID,
		HostAlias:    ps.HostAlias,
		OwnerType:    ps.OwnerType,
		OwnerName:    ps.OwnerName,
		TakenOverBy:  ps.takenOverBy,
		Cols:         ps.cols,
		Rows:         ps.rows,
		ViewerCount:  len(ps.subs),
		CreatedAt:    ps.CreatedAt,
		LastActiveAt: ps.lastActiveAt,
		Closed:       ps.closed,
	}
}

// Subscribe attaches a live viewer (WebUI/App) and returns (subID, outputCh, currentScrollback).
func (ps *PTYSession) Subscribe() (string, <-chan []byte, []byte) {
	ps.mu.Lock()
	defer ps.mu.Unlock()

	snap := make([]byte, len(ps.scrollback))
	copy(snap, ps.scrollback)

	ch := make(chan []byte, 64)
	if ps.closed {
		close(ch)
		return "", ch, snap
	}
	subID := newSessionID()
	ps.subs[subID] = ch
	return subID, ch, snap
}

// Unsubscribe detaches a live viewer.
func (ps *PTYSession) Unsubscribe(subID string) {
	if subID == "" {
		return
	}
	ps.mu.Lock()
	if ch, ok := ps.subs[subID]; ok {
		delete(ps.subs, subID)
		close(ch)
	}
	ps.mu.Unlock()
}

// Write sends input bytes to the PTY. When fromAI is true and a human has taken over, writes are blocked.
func (ps *PTYSession) Write(data []byte, fromAI bool) error {
	ps.mu.Lock()
	if ps.closed {
		ps.mu.Unlock()
		return errors.New("pty session is closed")
	}
	if fromAI && ps.takenOverBy != "" {
		by := ps.takenOverBy
		ps.mu.Unlock()
		return fmt.Errorf("pty session has been taken over by human operator (%s)", by)
	}
	ps.lastActiveAt = time.Now().Unix()
	stdin := ps.stdin
	ps.mu.Unlock()

	_, err := stdin.Write(data)
	return err
}

// Resize updates the PTY window dimensions.
func (ps *PTYSession) Resize(cols, rows int) error {
	if cols <= 0 || rows <= 0 {
		return nil
	}
	ps.mu.Lock()
	if ps.closed {
		ps.mu.Unlock()
		return nil
	}
	ps.cols = cols
	ps.rows = rows
	sess := ps.sshSess
	ps.mu.Unlock()
	return sess.WindowChange(rows, cols)
}

// TakeOver lets a human operator lock AI writes and control the session directly.
func (ps *PTYSession) TakeOver(operator string) {
	if operator == "" {
		operator = "operator"
	}
	ps.mu.Lock()
	ps.takenOverBy = operator
	ps.mu.Unlock()
}

// ReleaseTakeOver allows AI writes to resume on this session.
func (ps *PTYSession) ReleaseTakeOver() {
	ps.mu.Lock()
	ps.takenOverBy = ""
	ps.mu.Unlock()
}

// ReadDelta returns unread PTY output starting at byte cursor, plus the updated cursor and closed state.
func (ps *PTYSession) ReadDelta(cursor int64, maxBytes int) ([]byte, int64, bool) {
	if maxBytes <= 0 {
		maxBytes = 64 * 1024
	}
	ps.mu.Lock()
	defer ps.mu.Unlock()

	bufStart := ps.totalBytes - int64(len(ps.scrollback))
	if cursor < bufStart {
		cursor = bufStart
	}
	if cursor >= ps.totalBytes {
		return nil, ps.totalBytes, ps.closed
	}
	offset := int(cursor - bufStart)
	avail := ps.scrollback[offset:]
	if len(avail) > maxBytes {
		avail = avail[:maxBytes]
	}
	out := make([]byte, len(avail))
	copy(out, avail)
	return out, cursor + int64(len(out)), ps.closed
}

// Close terminates the underlying SSH PTY session.
func (ps *PTYSession) Close() error {
	ps.mu.Lock()
	sess := ps.sshSess
	stdin := ps.stdin
	ps.mu.Unlock()
	if stdin != nil {
		_ = stdin.Close()
	}
	if sess != nil {
		_ = sess.Close()
	}
	ps.markClosed()
	return nil
}

// Get retrieves a session by ID.
func (h *SessionHub) Get(id string) (*PTYSession, bool) {
	h.mu.RLock()
	defer h.mu.RUnlock()
	ps, ok := h.sessions[id]
	return ps, ok
}

// GetForUser retrieves a session by ID only if it belongs to userID.
func (h *SessionHub) GetForUser(userID, id string) (*PTYSession, bool) {
	if userID == "" {
		userID = "admin"
	}
	h.mu.RLock()
	defer h.mu.RUnlock()
	ps, ok := h.sessions[id]
	if !ok || ps.UserID != userID {
		return nil, false
	}
	return ps, true
}

// List returns metadata for all active (and recently closed) sessions, newest first.
func (h *SessionHub) List() []SessionInfo {
	h.mu.RLock()
	out := make([]SessionInfo, 0, len(h.sessions))
	for _, ps := range h.sessions {
		out = append(out, ps.Info())
	}
	h.mu.RUnlock()
	sort.Slice(out, func(i, j int) bool {
		return out[i].CreatedAt > out[j].CreatedAt
	})
	return out
}

// ListForUser returns metadata only for sessions owned by userID, newest first.
func (h *SessionHub) ListForUser(userID string) []SessionInfo {
	if userID == "" {
		userID = "admin"
	}
	h.mu.RLock()
	out := make([]SessionInfo, 0)
	for _, ps := range h.sessions {
		if ps.UserID == userID {
			out = append(out, ps.Info())
		}
	}
	h.mu.RUnlock()
	sort.Slice(out, func(i, j int) bool {
		return out[i].CreatedAt > out[j].CreatedAt
	})
	return out
}

// CloseSession closes and removes a session by ID.
func (h *SessionHub) CloseSession(id string) error {
	h.mu.Lock()
	ps, ok := h.sessions[id]
	if ok {
		delete(h.sessions, id)
	}
	h.mu.Unlock()
	if !ok {
		return errors.New("session not found")
	}
	return ps.Close()
}

// CloseSessionForUser closes and removes a session only if owned by userID.
func (h *SessionHub) CloseSessionForUser(userID, id string) error {
	if userID == "" {
		userID = "admin"
	}
	h.mu.Lock()
	ps, ok := h.sessions[id]
	if !ok || ps.UserID != userID {
		h.mu.Unlock()
		return errors.New("session not found")
	}
	delete(h.sessions, id)
	h.mu.Unlock()
	return ps.Close()
}

// CloseUserSessions terminates every tracked PTY session belonging to userID.
func (h *SessionHub) CloseUserSessions(userID string) {
	if userID == "" {
		userID = "admin"
	}
	h.mu.Lock()
	var targets []*PTYSession
	for k, ps := range h.sessions {
		if ps.UserID == userID {
			targets = append(targets, ps)
			delete(h.sessions, k)
		}
	}
	h.mu.Unlock()
	for _, ps := range targets {
		_ = ps.Close()
	}
}

// CloseAll terminates every tracked PTY session.
func (h *SessionHub) CloseAll() {
	h.mu.Lock()
	all := make([]*PTYSession, 0, len(h.sessions))
	for k, ps := range h.sessions {
		all = append(all, ps)
		delete(h.sessions, k)
	}
	h.mu.Unlock()
	for _, ps := range all {
		_ = ps.Close()
	}
}
