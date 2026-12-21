package vault

import (
	"crypto/subtle"
	"database/sql"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"

	_ "modernc.org/sqlite"
)

var (
	ErrVaultNotInitialized = errors.New("vault is not initialized")
	ErrVaultLocked         = errors.New("vault is locked")
	ErrInvalidPassword     = errors.New("invalid master password")
	ErrInvalidAlias        = errors.New("alias must match ^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$")
	ErrHostNotFound        = errors.New("host not found")
	ErrTokenInvalid        = errors.New("invalid or expired mcp token")

	aliasRE = regexp.MustCompile(`^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$`)
)

const (
	metaKDFSalt           = "kdf_salt"
	metaWrappedDEK        = "wrapped_dek"
	metaDEKVerifier       = "dek_verifier"
	metaMachineWrappedDEK = "machine_wrapped_dek"
	verifierMagic         = "cc-ssh-vault-v1"
)

// MachineKeyStore abstracts persistence of the local auto-unlock wrapping key
// (0600 file on Linux/iStoreOS, Windows DPAPI on Desktop, Android Keystore on Mobile).
type MachineKeyStore interface {
	ReadKey() ([]byte, error)
	WriteKey(key []byte) error
	DeleteKey() error
	Exists() bool
}

type fileMachineKeyStore struct {
	path string
}

func (f *fileMachineKeyStore) ReadKey() ([]byte, error) {
	if f.path == "" {
		return nil, errors.New("machine key path is not configured")
	}
	raw, err := os.ReadFile(f.path)
	if err != nil {
		return nil, err
	}
	return base64.StdEncoding.DecodeString(strings.TrimSpace(string(raw)))
}

func (f *fileMachineKeyStore) WriteKey(key []byte) error {
	if f.path == "" {
		return errors.New("machine key path is not configured")
	}
	if err := os.MkdirAll(filepath.Dir(f.path), 0o700); err != nil {
		return err
	}
	return os.WriteFile(f.path, []byte(base64.StdEncoding.EncodeToString(key)), 0o600)
}

func (f *fileMachineKeyStore) DeleteKey() error {
	if f.path == "" {
		return nil
	}
	return os.Remove(f.path)
}

func (f *fileMachineKeyStore) Exists() bool {
	if f.path == "" {
		return false
	}
	_, err := os.Stat(f.path)
	return err == nil
}

// Vault manages encrypted SQLite storage for hosts, snippets, MCP tokens, and audit logs.
type Vault struct {
	mu             sync.RWMutex
	db             *sql.DB
	machineKeyPath string
	keyStore       MachineKeyStore
	dek            []byte
}

// Open opens or creates the vault SQLite database at dbPath.
func Open(dbPath string, machineKeyPath string) (*Vault, error) {
	if err := os.MkdirAll(filepath.Dir(dbPath), 0o700); err != nil {
		return nil, fmt.Errorf("create data dir: %w", err)
	}
	db, err := sql.Open("sqlite", dbPath)
	if err != nil {
		return nil, fmt.Errorf("open sqlite: %w", err)
	}
	// Single open connection avoids SQLITE_BUSY under concurrent goroutines.
	db.SetMaxOpenConns(1)

	v := &Vault{
		db:             db,
		machineKeyPath: machineKeyPath,
		keyStore:       &fileMachineKeyStore{path: machineKeyPath},
	}
	if err := v.migrate(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return v, nil
}

// SetMachineKeyStore overrides the auto-unlock key storage backend (e.g. Windows DPAPI or Android Keystore).
func (v *Vault) SetMachineKeyStore(ks MachineKeyStore) {
	v.mu.Lock()
	defer v.mu.Unlock()
	if ks != nil {
		v.keyStore = ks
	}
}

func (v *Vault) migrate() error {
	stmts := []string{
		`PRAGMA journal_mode=WAL;`,
		`PRAGMA busy_timeout=5000;`,
		`PRAGMA foreign_keys=ON;`,
		`CREATE TABLE IF NOT EXISTS vault_meta (
			key TEXT PRIMARY KEY,
			value TEXT NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS hosts (
			id TEXT PRIMARY KEY,
			alias TEXT NOT NULL UNIQUE,
			group_name TEXT NOT NULL DEFAULT '',
			tags_json TEXT NOT NULL DEFAULT '[]',
			description TEXT NOT NULL DEFAULT '',
			ai_enabled INTEGER NOT NULL DEFAULT 0,
			keep_alive_sec INTEGER NOT NULL DEFAULT 30,
			jump_host_id TEXT NOT NULL DEFAULT '',
			auth_type TEXT NOT NULL DEFAULT 'password',
			proxy_type TEXT NOT NULL DEFAULT '',
			secret_blob TEXT NOT NULL,
			created_at INTEGER NOT NULL,
			updated_at INTEGER NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS snippets (
			id TEXT PRIMARY KEY,
			name TEXT NOT NULL,
			category TEXT NOT NULL DEFAULT 'General',
			command TEXT NOT NULL,
			description TEXT NOT NULL DEFAULT '',
			created_at INTEGER NOT NULL,
			updated_at INTEGER NOT NULL
		);`,
		`CREATE TABLE IF NOT EXISTS mcp_tokens (
			id TEXT PRIMARY KEY,
			name TEXT NOT NULL,
			token_hash TEXT NOT NULL UNIQUE,
			token_prefix TEXT NOT NULL,
			allowed_aliases_json TEXT NOT NULL DEFAULT '[]',
			allowed_tags_json TEXT NOT NULL DEFAULT '[]',
			allowed_tools_json TEXT NOT NULL DEFAULT '[]',
			expires_at INTEGER NOT NULL DEFAULT 0,
			revoked INTEGER NOT NULL DEFAULT 0,
			created_at INTEGER NOT NULL,
			last_used_at INTEGER NOT NULL DEFAULT 0
		);`,
		`CREATE TABLE IF NOT EXISTS audit_logs (
			id INTEGER PRIMARY KEY AUTOINCREMENT,
			timestamp INTEGER NOT NULL,
			actor_type TEXT NOT NULL,
			actor_id TEXT NOT NULL DEFAULT '',
			actor_name TEXT NOT NULL DEFAULT '',
			host_alias TEXT NOT NULL DEFAULT '',
			action TEXT NOT NULL,
			detail TEXT NOT NULL DEFAULT '',
			status TEXT NOT NULL,
			duration_ms INTEGER NOT NULL DEFAULT 0,
			output_preview TEXT NOT NULL DEFAULT ''
		);`,
		`CREATE INDEX IF NOT EXISTS idx_audit_logs_ts ON audit_logs(timestamp DESC);`,
	}
	for _, stmt := range stmts {
		if _, err := v.db.Exec(stmt); err != nil {
			return fmt.Errorf("migrate stmt failed: %w", err)
		}
	}
	return nil
}

// Close zeroes memory keys and closes the underlying SQLite handle.
func (v *Vault) Close() error {
	v.Lock()
	return v.db.Close()
}

func (v *Vault) getMetaLocked(key string) (string, bool, error) {
	var val string
	err := v.db.QueryRow(`SELECT value FROM vault_meta WHERE key = ?`, key).Scan(&val)
	if errors.Is(err, sql.ErrNoRows) {
		return "", false, nil
	}
	if err != nil {
		return "", false, err
	}
	return val, true, nil
}

func (v *Vault) setMetaLocked(key, val string) error {
	_, err := v.db.Exec(
		`INSERT INTO vault_meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value`,
		key, val,
	)
	return err
}

func (v *Vault) deleteMetaLocked(key string) error {
	_, err := v.db.Exec(`DELETE FROM vault_meta WHERE key = ?`, key)
	return err
}

// Status reports whether the vault is initialized, currently unlocked, and has auto-unlock configured.
func (v *Vault) Status() VaultStatus {
	v.mu.RLock()
	defer v.mu.RUnlock()

	_, initOK, _ := v.getMetaLocked(metaWrappedDEK)
	_, autoOK, _ := v.getMetaLocked(metaMachineWrappedDEK)
	if autoOK && (v.keyStore == nil || !v.keyStore.Exists()) {
		autoOK = false
	}
	return VaultStatus{
		Initialized:       initOK,
		Unlocked:          len(v.dek) > 0,
		AutoUnlockEnabled: autoOK,
	}
}

// Setup initializes a new vault with the given master password and leaves it unlocked.
func (v *Vault) Setup(masterPassword string) error {
	if len(masterPassword) < 6 {
		return errors.New("master password must be at least 6 characters")
	}

	v.mu.Lock()
	defer v.mu.Unlock()

	if _, exists, err := v.getMetaLocked(metaWrappedDEK); err != nil {
		return err
	} else if exists {
		return errors.New("vault is already initialized")
	}

	salt, err := randomBytes(16)
	if err != nil {
		return err
	}
	dek, err := randomBytes(32)
	if err != nil {
		return err
	}
	kek := deriveKey(masterPassword, salt)
	defer zeroBytes(kek)

	wrappedDEK, err := encryptAESGCM(kek, dek)
	if err != nil {
		zeroBytes(dek)
		return err
	}
	verifier, err := encryptAESGCM(dek, []byte(verifierMagic))
	if err != nil {
		zeroBytes(dek)
		return err
	}

	if err := v.setMetaLocked(metaKDFSalt, base64.StdEncoding.EncodeToString(salt)); err != nil {
		zeroBytes(dek)
		return err
	}
	if err := v.setMetaLocked(metaWrappedDEK, wrappedDEK); err != nil {
		zeroBytes(dek)
		return err
	}
	if err := v.setMetaLocked(metaDEKVerifier, verifier); err != nil {
		zeroBytes(dek)
		return err
	}

	v.dek = dek
	return nil
}

// Unlock decrypts the DEK into memory using the master password.
func (v *Vault) Unlock(masterPassword string) error {
	v.mu.Lock()
	defer v.mu.Unlock()

	dek, err := v.unwrapDEKWithPasswordLocked(masterPassword)
	if err != nil {
		return err
	}
	if v.dek != nil {
		zeroBytes(v.dek)
	}
	v.dek = dek
	return nil
}

func (v *Vault) unwrapDEKWithPasswordLocked(masterPassword string) ([]byte, error) {
	saltB64, ok, err := v.getMetaLocked(metaKDFSalt)
	if err != nil {
		return nil, err
	}
	if !ok {
		return nil, ErrVaultNotInitialized
	}
	wrapped, ok, err := v.getMetaLocked(metaWrappedDEK)
	if err != nil {
		return nil, err
	}
	if !ok {
		return nil, ErrVaultNotInitialized
	}
	salt, err := base64.StdEncoding.DecodeString(saltB64)
	if err != nil {
		return nil, err
	}
	kek := deriveKey(masterPassword, salt)
	defer zeroBytes(kek)

	dek, err := decryptAESGCM(kek, wrapped)
	if err != nil {
		return nil, ErrInvalidPassword
	}
	verifier, ok, err := v.getMetaLocked(metaDEKVerifier)
	if err != nil {
		zeroBytes(dek)
		return nil, err
	}
	if ok {
		plain, err := decryptAESGCM(dek, verifier)
		if err != nil || subtle.ConstantTimeCompare(plain, []byte(verifierMagic)) != 1 {
			zeroBytes(dek)
			return nil, ErrInvalidPassword
		}
	}
	return dek, nil
}

// VerifyPassword checks the master password without disturbing the current lock state.
func (v *Vault) VerifyPassword(masterPassword string) bool {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.unwrapDEKWithPasswordLocked(masterPassword)
	if err != nil {
		return false
	}
	zeroBytes(dek)
	return true
}

// Lock zeroes the in-memory DEK.
func (v *Vault) Lock() {
	v.mu.Lock()
	defer v.mu.Unlock()
	if v.dek != nil {
		zeroBytes(v.dek)
		v.dek = nil
	}
}

// ChangeMasterPassword re-wraps the existing DEK under a new master password.
func (v *Vault) ChangeMasterPassword(oldPwd, newPwd string) error {
	if len(newPwd) < 6 {
		return errors.New("new master password must be at least 6 characters")
	}
	v.mu.Lock()
	defer v.mu.Unlock()

	dek, err := v.unwrapDEKWithPasswordLocked(oldPwd)
	if err != nil {
		return err
	}
	salt, err := randomBytes(16)
	if err != nil {
		zeroBytes(dek)
		return err
	}
	kek := deriveKey(newPwd, salt)
	defer zeroBytes(kek)

	wrappedDEK, err := encryptAESGCM(kek, dek)
	if err != nil {
		zeroBytes(dek)
		return err
	}
	if err := v.setMetaLocked(metaKDFSalt, base64.StdEncoding.EncodeToString(salt)); err != nil {
		zeroBytes(dek)
		return err
	}
	if err := v.setMetaLocked(metaWrappedDEK, wrappedDEK); err != nil {
		zeroBytes(dek)
		return err
	}
	if v.dek != nil {
		zeroBytes(v.dek)
	}
	v.dek = dek
	return nil
}

// EnableAutoUnlock toggles machine-key auto-unlock (0600 file, Windows DPAPI, or Android Keystore).
func (v *Vault) EnableAutoUnlock(enable bool) error {
	v.mu.Lock()
	defer v.mu.Unlock()

	if len(v.dek) == 0 {
		return ErrVaultLocked
	}
	if v.keyStore == nil {
		return errors.New("machine key store is not configured")
	}
	if !enable {
		_ = v.keyStore.DeleteKey()
		return v.deleteMetaLocked(metaMachineWrappedDEK)
	}

	mKey, err := randomBytes(32)
	if err != nil {
		return err
	}
	defer zeroBytes(mKey)

	wrapped, err := encryptAESGCM(mKey, v.dek)
	if err != nil {
		return err
	}
	if err := v.keyStore.WriteKey(mKey); err != nil {
		return fmt.Errorf("write machine key: %w", err)
	}
	return v.setMetaLocked(metaMachineWrappedDEK, wrapped)
}

// TryAutoUnlock unlocks the vault automatically if machine-key wrapping is enabled and present.
func (v *Vault) TryAutoUnlock() (bool, error) {
	v.mu.Lock()
	defer v.mu.Unlock()

	if len(v.dek) > 0 {
		return true, nil
	}
	if v.keyStore == nil || !v.keyStore.Exists() {
		return false, nil
	}
	wrapped, ok, err := v.getMetaLocked(metaMachineWrappedDEK)
	if err != nil || !ok {
		return false, err
	}
	mKey, err := v.keyStore.ReadKey()
	if err != nil {
		return false, nil
	}
	defer zeroBytes(mKey)

	dek, err := decryptAESGCM(mKey, wrapped)
	if err != nil {
		return false, err
	}
	v.dek = dek
	return true, nil
}

func (v *Vault) requireDEKLocked() ([]byte, error) {
	if len(v.dek) == 0 {
		return nil, ErrVaultLocked
	}
	return v.dek, nil
}

func (v *Vault) decodeHostRowLocked(dek []byte, row hostRow) (*Host, error) {
	plain, err := decryptAESGCM(dek, row.secretBlob)
	if err != nil {
		return nil, fmt.Errorf("decrypt host %s: %w", row.alias, err)
	}
	var sec hostSecrets
	if err := json.Unmarshal(plain, &sec); err != nil {
		return nil, err
	}
	var tags []string
	_ = json.Unmarshal([]byte(row.tagsJSON), &tags)
	if sec.Port <= 0 {
		sec.Port = 22
	}
	keepAlive := row.keepAliveSec
	if keepAlive <= 0 {
		keepAlive = 30
	}
	return &Host{
		ID:           row.id,
		Alias:        row.alias,
		Group:        row.groupName,
		Tags:         ensureSlice(tags),
		Description:  row.description,
		AIEnabled:    row.aiEnabled != 0,
		Address:      sec.Address,
		Port:         sec.Port,
		Username:     sec.Username,
		AuthType:     row.authType,
		Password:     sec.Password,
		PrivateKey:   sec.PrivateKey,
		Passphrase:   sec.Passphrase,
		JumpHostID:   row.jumpHostID,
		ProxyType:    row.proxyType,
		ProxyAddr:    sec.ProxyAddr,
		ProxyUser:    sec.ProxyUser,
		ProxyPass:    sec.ProxyPass,
		KeepAliveSec: keepAlive,
		CreatedAt:    row.createdAt,
		UpdatedAt:    row.updatedAt,
	}, nil
}

type hostRow struct {
	id           string
	alias        string
	groupName    string
	tagsJSON     string
	description  string
	aiEnabled    int
	keepAliveSec int
	jumpHostID   string
	authType     string
	proxyType    string
	secretBlob   string
	createdAt    int64
	updatedAt    int64
}

func (v *Vault) listAllHostsLocked(dek []byte) ([]*Host, error) {
	rows, err := v.db.Query(`
		SELECT id, alias, group_name, tags_json, description, ai_enabled,
		       keep_alive_sec, jump_host_id, auth_type, proxy_type, secret_blob,
		       created_at, updated_at
		FROM hosts
		ORDER BY group_name ASC, alias ASC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	var out []*Host
	for rows.Next() {
		var r hostRow
		if err := rows.Scan(
			&r.id, &r.alias, &r.groupName, &r.tagsJSON, &r.description, &r.aiEnabled,
			&r.keepAliveSec, &r.jumpHostID, &r.authType, &r.proxyType, &r.secretBlob,
			&r.createdAt, &r.updatedAt,
		); err != nil {
			return nil, err
		}
		h, err := v.decodeHostRowLocked(dek, r)
		if err != nil {
			return nil, err
		}
		out = append(out, h)
	}
	return out, rows.Err()
}

// ListHosts returns all hosts with secret values omitted (for authenticated human UI).
func (v *Vault) ListHosts() ([]HostPublic, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	all, err := v.listAllHostsLocked(dek)
	if err != nil {
		return nil, err
	}
	res := make([]HostPublic, 0, len(all))
	for _, h := range all {
		res = append(res, h.ToPublic())
	}
	return res, nil
}

// GetHostByID returns a fully decrypted host record for internal SSH dialing.
func (v *Vault) GetHostByID(id string) (*Host, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	return v.getHostWhereLocked(dek, "id = ?", id)
}

// GetHostByAlias returns a fully decrypted host record by alias.
func (v *Vault) GetHostByAlias(alias string) (*Host, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	return v.getHostWhereLocked(dek, "alias = ?", alias)
}

func (v *Vault) getHostWhereLocked(dek []byte, where string, arg any) (*Host, error) {
	var r hostRow
	err := v.db.QueryRow(`
		SELECT id, alias, group_name, tags_json, description, ai_enabled,
		       keep_alive_sec, jump_host_id, auth_type, proxy_type, secret_blob,
		       created_at, updated_at
		FROM hosts WHERE `+where, arg).Scan(
		&r.id, &r.alias, &r.groupName, &r.tagsJSON, &r.description, &r.aiEnabled,
		&r.keepAliveSec, &r.jumpHostID, &r.authType, &r.proxyType, &r.secretBlob,
		&r.createdAt, &r.updatedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrHostNotFound
	}
	if err != nil {
		return nil, err
	}
	return v.decodeHostRowLocked(dek, r)
}

// SaveHost creates or updates a host while preserving existing secrets unless explicitly updated.
func (v *Vault) SaveHost(in SaveHostInput) (*HostPublic, error) {
	in.Alias = strings.TrimSpace(in.Alias)
	if !aliasRE.MatchString(in.Alias) {
		return nil, ErrInvalidAlias
	}
	in.Address = strings.TrimSpace(in.Address)
	in.Username = strings.TrimSpace(in.Username)
	if in.Address == "" {
		return nil, errors.New("host address is required")
	}
	if in.Username == "" {
		return nil, errors.New("username is required")
	}
	if in.Port <= 0 || in.Port > 65535 {
		in.Port = 22
	}
	if in.AuthType != "key" {
		in.AuthType = "password"
	}
	if in.ProxyType != "socks5" && in.ProxyType != "http" {
		in.ProxyType = ""
	}
	if in.KeepAliveSec <= 0 {
		in.KeepAliveSec = 30
	}

	v.mu.Lock()
	defer v.mu.Unlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}

	now := time.Now().Unix()
	var existing *Host
	if in.ID != "" {
		existing, err = v.getHostWhereLocked(dek, "id = ?", in.ID)
		if err != nil {
			return nil, err
		}
		if in.JumpHostID == in.ID {
			return nil, errors.New("jump_host_id cannot reference the host itself")
		}
	}

	host := &Host{
		ID:           in.ID,
		Alias:        in.Alias,
		Group:        strings.TrimSpace(in.Group),
		Tags:         normalizeTags(in.Tags),
		Description:  strings.TrimSpace(in.Description),
		AIEnabled:    in.AIEnabled,
		Address:      in.Address,
		Port:         in.Port,
		Username:     in.Username,
		AuthType:     in.AuthType,
		JumpHostID:   strings.TrimSpace(in.JumpHostID),
		ProxyType:    in.ProxyType,
		ProxyAddr:    strings.TrimSpace(in.ProxyAddr),
		ProxyUser:    strings.TrimSpace(in.ProxyUser),
		KeepAliveSec: in.KeepAliveSec,
		CreatedAt:    now,
		UpdatedAt:    now,
	}

	if existing != nil {
		host.CreatedAt = existing.CreatedAt
		host.Password = existing.Password
		host.PrivateKey = existing.PrivateKey
		host.Passphrase = existing.Passphrase
		host.ProxyPass = existing.ProxyPass
		if in.UpdatePassword {
			host.Password = in.Password
		}
		if in.UpdatePrivateKey {
			host.PrivateKey = in.PrivateKey
		}
		if in.UpdatePassphrase {
			host.Passphrase = in.Passphrase
		}
		if in.UpdateProxyPass {
			host.ProxyPass = in.ProxyPass
		}
	} else {
		id, err := randomHex(12)
		if err != nil {
			return nil, err
		}
		host.ID = id
		host.Password = in.Password
		host.PrivateKey = in.PrivateKey
		host.Passphrase = in.Passphrase
		host.ProxyPass = in.ProxyPass
	}

	if err := v.upsertHostLocked(dek, host); err != nil {
		return nil, err
	}
	pub := host.ToPublic()
	return &pub, nil
}

func (v *Vault) upsertHostLocked(dek []byte, h *Host) error {
	sec := hostSecrets{
		Address:    h.Address,
		Port:       h.Port,
		Username:   h.Username,
		Password:   h.Password,
		PrivateKey: h.PrivateKey,
		Passphrase: h.Passphrase,
		ProxyAddr:  h.ProxyAddr,
		ProxyUser:  h.ProxyUser,
		ProxyPass:  h.ProxyPass,
	}
	secJSON, err := json.Marshal(sec)
	if err != nil {
		return err
	}
	defer zeroBytes(secJSON)

	blob, err := encryptAESGCM(dek, secJSON)
	if err != nil {
		return err
	}
	tagsJSON, err := json.Marshal(ensureSlice(h.Tags))
	if err != nil {
		return err
	}
	aiInt := 0
	if h.AIEnabled {
		aiInt = 1
	}

	_, err = v.db.Exec(`
		INSERT INTO hosts (
			id, alias, group_name, tags_json, description, ai_enabled,
			keep_alive_sec, jump_host_id, auth_type, proxy_type, secret_blob,
			created_at, updated_at
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT(id) DO UPDATE SET
			alias = excluded.alias,
			group_name = excluded.group_name,
			tags_json = excluded.tags_json,
			description = excluded.description,
			ai_enabled = excluded.ai_enabled,
			keep_alive_sec = excluded.keep_alive_sec,
			jump_host_id = excluded.jump_host_id,
			auth_type = excluded.auth_type,
			proxy_type = excluded.proxy_type,
			secret_blob = excluded.secret_blob,
			updated_at = excluded.updated_at
	`,
		h.ID, h.Alias, h.Group, string(tagsJSON), h.Description, aiInt,
		h.KeepAliveSec, h.JumpHostID, h.AuthType, h.ProxyType, blob,
		h.CreatedAt, h.UpdatedAt,
	)
	return err
}

// DeleteHost removes a host by ID.
func (v *Vault) DeleteHost(id string) error {
	v.mu.Lock()
	defer v.mu.Unlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return err
	}
	_, _ = v.db.Exec(`UPDATE hosts SET jump_host_id = '' WHERE jump_host_id = ?`, id)
	res, err := v.db.Exec(`DELETE FROM hosts WHERE id = ?`, id)
	if err != nil {
		return err
	}
	n, _ := res.RowsAffected()
	if n == 0 {
		return ErrHostNotFound
	}
	return nil
}

// ListHostsForAI returns strictly redacted host views accessible to the given MCP token.
func (v *Vault) ListHostsForAI(tok *MCPToken) ([]HostAIView, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	all, err := v.listAllHostsLocked(dek)
	if err != nil {
		return nil, err
	}
	out := make([]HostAIView, 0)
	for _, h := range all {
		if !h.AIEnabled {
			continue
		}
		if !TokenAllowsHost(tok, h) {
			continue
		}
		out = append(out, h.ToAIView())
	}
	return out, nil
}

// ResolveHostForAI resolves an alias only if the host is AI-enabled and allowed by tok.
func (v *Vault) ResolveHostForAI(tok *MCPToken, alias string) (*Host, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	h, err := v.getHostWhereLocked(dek, "alias = ?", strings.TrimSpace(alias))
	if err != nil {
		return nil, ErrHostNotFound
	}
	if !h.AIEnabled || !TokenAllowsHost(tok, h) {
		return nil, ErrHostNotFound
	}
	return h, nil
}

// ResolveHostsByTagsForAI resolves all AI-enabled authorized hosts matching any of the given tags.
func (v *Vault) ResolveHostsByTagsForAI(tok *MCPToken, tags []string) ([]*Host, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	all, err := v.listAllHostsLocked(dek)
	if err != nil {
		return nil, err
	}
	want := make(map[string]struct{}, len(tags))
	for _, t := range tags {
		if s := strings.TrimSpace(t); s != "" {
			want[strings.ToLower(s)] = struct{}{}
		}
	}
	var out []*Host
	for _, h := range all {
		if !h.AIEnabled || !TokenAllowsHost(tok, h) {
			continue
		}
		if len(want) == 0 {
			out = append(out, h)
			continue
		}
		for _, ht := range h.Tags {
			if _, ok := want[strings.ToLower(ht)]; ok {
				out = append(out, h)
				break
			}
		}
	}
	return out, nil
}

// CollectSecretsForRedaction returns all non-empty decrypted passwords/passphrases in the vault
// so MCP output scrubbers can redact accidental secret echoes.
func (v *Vault) CollectSecretsForRedaction() []string {
	v.mu.RLock()
	defer v.mu.RUnlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil
	}
	all, err := v.listAllHostsLocked(dek)
	if err != nil {
		return nil
	}
	var secrets []string
	for _, h := range all {
		if h.Password != "" {
			secrets = append(secrets, h.Password)
		}
		if h.Passphrase != "" {
			secrets = append(secrets, h.Passphrase)
		}
		if h.ProxyPass != "" {
			secrets = append(secrets, h.ProxyPass)
		}
	}
	return secrets
}

// --- Snippets ---

func (v *Vault) ListSnippets() ([]Snippet, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return nil, err
	}
	rows, err := v.db.Query(`SELECT id, name, category, command, description, created_at, updated_at FROM snippets ORDER BY category ASC, name ASC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]Snippet, 0)
	for rows.Next() {
		var s Snippet
		if err := rows.Scan(&s.ID, &s.Name, &s.Category, &s.Command, &s.Description, &s.CreatedAt, &s.UpdatedAt); err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rows.Err()
}

func (v *Vault) SaveSnippet(in Snippet) (*Snippet, error) {
	in.Name = strings.TrimSpace(in.Name)
	in.Command = strings.TrimSpace(in.Command)
	if in.Name == "" || in.Command == "" {
		return nil, errors.New("snippet name and command are required")
	}
	if strings.TrimSpace(in.Category) == "" {
		in.Category = "General"
	}

	v.mu.Lock()
	defer v.mu.Unlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return nil, err
	}
	now := time.Now().Unix()
	if in.ID == "" {
		id, err := randomHex(10)
		if err != nil {
			return nil, err
		}
		in.ID = id
		in.CreatedAt = now
	}
	if in.CreatedAt == 0 {
		in.CreatedAt = now
	}
	in.UpdatedAt = now
	_, err := v.db.Exec(`
		INSERT INTO snippets (id, name, category, command, description, created_at, updated_at)
		VALUES (?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT(id) DO UPDATE SET
			name = excluded.name,
			category = excluded.category,
			command = excluded.command,
			description = excluded.description,
			updated_at = excluded.updated_at
	`, in.ID, in.Name, in.Category, in.Command, in.Description, in.CreatedAt, in.UpdatedAt)
	if err != nil {
		return nil, err
	}
	return &in, nil
}

func (v *Vault) DeleteSnippet(id string) error {
	v.mu.Lock()
	defer v.mu.Unlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return err
	}
	_, err := v.db.Exec(`DELETE FROM snippets WHERE id = ?`, id)
	return err
}

// --- MCP Tokens ---

// CreateMCPToken generates a new agent Bearer token and returns its raw value once.
func (v *Vault) CreateMCPToken(req CreateTokenRequest) (*MCPToken, string, error) {
	req.Name = strings.TrimSpace(req.Name)
	if req.Name == "" {
		return nil, "", errors.New("token name is required")
	}
	v.mu.Lock()
	defer v.mu.Unlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return nil, "", err
	}

	id, err := randomHex(10)
	if err != nil {
		return nil, "", err
	}
	secretHex, err := randomHex(24)
	if err != nil {
		return nil, "", err
	}
	rawToken := "ccssh_" + secretHex
	prefix := rawToken[:14] + "..."
	tokenHash := sha256Hex(rawToken)
	now := time.Now().Unix()
	var expiresAt int64
	if req.ExpiresInDays > 0 {
		expiresAt = now + int64(req.ExpiresInDays)*86400
	}

	aliases := normalizeTags(req.AllowedAliases)
	tags := normalizeTags(req.AllowedTags)
	tools := normalizeTags(req.AllowedTools)

	aJSON, _ := json.Marshal(aliases)
	tJSON, _ := json.Marshal(tags)
	tlJSON, _ := json.Marshal(tools)

	_, err = v.db.Exec(`
		INSERT INTO mcp_tokens (
			id, name, token_hash, token_prefix, allowed_aliases_json,
			allowed_tags_json, allowed_tools_json, expires_at, revoked, created_at, last_used_at
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, 0)
	`, id, req.Name, tokenHash, prefix, string(aJSON), string(tJSON), string(tlJSON), expiresAt, now)
	if err != nil {
		return nil, "", err
	}

	tok := &MCPToken{
		ID:             id,
		Name:           req.Name,
		TokenPrefix:    prefix,
		AllowedAliases: aliases,
		AllowedTags:    tags,
		AllowedTools:   tools,
		ExpiresAt:      expiresAt,
		Revoked:        false,
		CreatedAt:      now,
	}
	return tok, rawToken, nil
}

func (v *Vault) ListMCPTokens() ([]MCPToken, error) {
	v.mu.RLock()
	defer v.mu.RUnlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return nil, err
	}
	rows, err := v.db.Query(`
		SELECT id, name, token_prefix, allowed_aliases_json, allowed_tags_json,
		       allowed_tools_json, expires_at, revoked, created_at, last_used_at
		FROM mcp_tokens ORDER BY created_at DESC
	`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := make([]MCPToken, 0)
	for rows.Next() {
		var tok MCPToken
		var aJSON, tJSON, tlJSON string
		var revokedInt int
		if err := rows.Scan(
			&tok.ID, &tok.Name, &tok.TokenPrefix, &aJSON, &tJSON, &tlJSON,
			&tok.ExpiresAt, &revokedInt, &tok.CreatedAt, &tok.LastUsedAt,
		); err != nil {
			return nil, err
		}
		tok.Revoked = revokedInt != 0
		_ = json.Unmarshal([]byte(aJSON), &tok.AllowedAliases)
		_ = json.Unmarshal([]byte(tJSON), &tok.AllowedTags)
		_ = json.Unmarshal([]byte(tlJSON), &tok.AllowedTools)
		tok.AllowedAliases = ensureSlice(tok.AllowedAliases)
		tok.AllowedTags = ensureSlice(tok.AllowedTags)
		tok.AllowedTools = ensureSlice(tok.AllowedTools)
		out = append(out, tok)
	}
	return out, rows.Err()
}

// AuthenticateMCPToken validates a raw Bearer token and records last_used_at.
func (v *Vault) AuthenticateMCPToken(rawToken string) (*MCPToken, error) {
	rawToken = strings.TrimSpace(rawToken)
	if rawToken == "" {
		return nil, ErrTokenInvalid
	}
	v.mu.Lock()
	defer v.mu.Unlock()

	hash := sha256Hex(rawToken)
	var tok MCPToken
	var aJSON, tJSON, tlJSON string
	var revokedInt int
	err := v.db.QueryRow(`
		SELECT id, name, token_prefix, allowed_aliases_json, allowed_tags_json,
		       allowed_tools_json, expires_at, revoked, created_at, last_used_at
		FROM mcp_tokens WHERE token_hash = ?
	`, hash).Scan(
		&tok.ID, &tok.Name, &tok.TokenPrefix, &aJSON, &tJSON, &tlJSON,
		&tok.ExpiresAt, &revokedInt, &tok.CreatedAt, &tok.LastUsedAt,
	)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, ErrTokenInvalid
	}
	if err != nil {
		return nil, err
	}
	tok.Revoked = revokedInt != 0
	if tok.Revoked {
		return nil, ErrTokenInvalid
	}
	now := time.Now().Unix()
	if tok.ExpiresAt > 0 && now > tok.ExpiresAt {
		return nil, ErrTokenInvalid
	}
	_ = json.Unmarshal([]byte(aJSON), &tok.AllowedAliases)
	_ = json.Unmarshal([]byte(tJSON), &tok.AllowedTags)
	_ = json.Unmarshal([]byte(tlJSON), &tok.AllowedTools)
	tok.AllowedAliases = ensureSlice(tok.AllowedAliases)
	tok.AllowedTags = ensureSlice(tok.AllowedTags)
	tok.AllowedTools = ensureSlice(tok.AllowedTools)
	tok.LastUsedAt = now
	_, _ = v.db.Exec(`UPDATE mcp_tokens SET last_used_at = ? WHERE id = ?`, now, tok.ID)
	return &tok, nil
}

func (v *Vault) RevokeMCPToken(id string) error {
	v.mu.Lock()
	defer v.mu.Unlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return err
	}
	_, err := v.db.Exec(`UPDATE mcp_tokens SET revoked = 1 WHERE id = ?`, id)
	return err
}

func (v *Vault) DeleteMCPToken(id string) error {
	v.mu.Lock()
	defer v.mu.Unlock()
	if _, err := v.requireDEKLocked(); err != nil {
		return err
	}
	_, err := v.db.Exec(`DELETE FROM mcp_tokens WHERE id = ?`, id)
	return err
}

// TokenAllowsHost checks whether tok is permitted to access h.
func TokenAllowsHost(tok *MCPToken, h *Host) bool {
	if tok == nil {
		return false
	}
	// If neither alias filter nor tag filter is configured, all AI-enabled hosts are allowed.
	if len(tok.AllowedAliases) == 0 && len(tok.AllowedTags) == 0 {
		return true
	}
	for _, a := range tok.AllowedAliases {
		if strings.EqualFold(a, h.Alias) {
			return true
		}
	}
	for _, allowedTag := range tok.AllowedTags {
		for _, hostTag := range h.Tags {
			if strings.EqualFold(allowedTag, hostTag) {
				return true
			}
		}
	}
	return false
}

// TokenAllowsTool checks whether tok is permitted to call toolName.
func TokenAllowsTool(tok *MCPToken, toolName string) bool {
	if tok == nil {
		return false
	}
	if len(tok.AllowedTools) == 0 {
		return true
	}
	for _, t := range tok.AllowedTools {
		if t == toolName {
			return true
		}
	}
	return false
}

// --- Audit Logs ---

func (v *Vault) AddAudit(e AuditEntry) error {
	if e.Timestamp == 0 {
		e.Timestamp = time.Now().Unix()
	}
	if len(e.OutputPreview) > 2048 {
		e.OutputPreview = e.OutputPreview[:2048] + "...(truncated)"
	}
	v.mu.Lock()
	defer v.mu.Unlock()
	_, err := v.db.Exec(`
		INSERT INTO audit_logs (
			timestamp, actor_type, actor_id, actor_name, host_alias,
			action, detail, status, duration_ms, output_preview
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
	`, e.Timestamp, e.ActorType, e.ActorID, e.ActorName, e.HostAlias,
		e.Action, e.Detail, e.Status, e.DurationMs, e.OutputPreview)
	return err
}

func (v *Vault) ListAudit(limit, offset int, hostAlias, actorType string) ([]AuditEntry, int, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	if offset < 0 {
		offset = 0
	}
	v.mu.RLock()
	defer v.mu.RUnlock()

	var conds []string
	var args []any
	if s := strings.TrimSpace(hostAlias); s != "" {
		conds = append(conds, "host_alias = ?")
		args = append(args, s)
	}
	if s := strings.TrimSpace(actorType); s != "" {
		conds = append(conds, "actor_type = ?")
		args = append(args, s)
	}
	where := ""
	if len(conds) > 0 {
		where = " WHERE " + strings.Join(conds, " AND ")
	}

	var total int
	if err := v.db.QueryRow("SELECT COUNT(*) FROM audit_logs"+where, args...).Scan(&total); err != nil {
		return nil, 0, err
	}

	queryArgs := append(append([]any{}, args...), limit, offset)
	rows, err := v.db.Query(`
		SELECT id, timestamp, actor_type, actor_id, actor_name, host_alias,
		       action, detail, status, duration_ms, output_preview
		FROM audit_logs`+where+` ORDER BY timestamp DESC, id DESC LIMIT ? OFFSET ?
	`, queryArgs...)
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()

	out := make([]AuditEntry, 0)
	for rows.Next() {
		var e AuditEntry
		if err := rows.Scan(
			&e.ID, &e.Timestamp, &e.ActorType, &e.ActorID, &e.ActorName, &e.HostAlias,
			&e.Action, &e.Detail, &e.Status, &e.DurationMs, &e.OutputPreview,
		); err != nil {
			return nil, 0, err
		}
		out = append(out, e)
	}
	return out, total, rows.Err()
}

func normalizeTags(tags []string) []string {
	seen := make(map[string]struct{}, len(tags))
	out := make([]string, 0, len(tags))
	for _, raw := range tags {
		s := strings.TrimSpace(raw)
		if s == "" {
			continue
		}
		key := strings.ToLower(s)
		if _, ok := seen[key]; ok {
			continue
		}
		seen[key] = struct{}{}
		out = append(out, s)
	}
	return out
}
