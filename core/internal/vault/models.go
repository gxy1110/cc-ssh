package vault

const (
	DefaultAdminUserID = "admin"
	RoleAdmin          = "admin"
	RoleUser           = "user"
)

// UserInfo is the public view of a cc-ssh user account (secrets omitted).
type UserInfo struct {
	ID         string `json:"id"`
	Username   string `json:"username"`
	Role       string `json:"role"` // "admin" | "user"
	CreatedAt  int64  `json:"created_at"`
	HostCount  int    `json:"host_count,omitempty"`
	TokenCount int    `json:"token_count,omitempty"`
}

// CreateUserRequest defines parameters for creating a new isolated user account.
type CreateUserRequest struct {
	Username string `json:"username"`
	Password string `json:"password"`
	Role     string `json:"role"` // "admin" | "user"
}

// VaultStatus describes the current lock/initialization state of the vault.
type VaultStatus struct {
	Initialized       bool `json:"initialized"`
	Unlocked          bool `json:"unlocked"`
	AutoUnlockEnabled bool `json:"auto_unlock_enabled"`
	MultiUser         bool `json:"multi_user"`
}

// Host represents a fully decrypted SSH host entry (internal use only).
type Host struct {
	ID           string   `json:"id"`
	UserID       string   `json:"user_id"`
	Alias        string   `json:"alias"`
	Group        string   `json:"group"`
	Tags         []string `json:"tags"`
	Description  string   `json:"description"`
	AIEnabled    bool     `json:"ai_enabled"`
	Address      string   `json:"address"`
	Port         int      `json:"port"`
	Username     string   `json:"username"`
	AuthType     string   `json:"auth_type"` // "password" | "key"
	Password     string   `json:"password"`
	PrivateKey   string   `json:"private_key"`
	Passphrase   string   `json:"passphrase"`
	JumpHostID   string   `json:"jump_host_id"`
	ProxyType    string   `json:"proxy_type"` // "" | "socks5" | "http"
	ProxyAddr    string   `json:"proxy_addr"`
	ProxyUser    string   `json:"proxy_user"`
	ProxyPass    string   `json:"proxy_pass"`
	KeepAliveSec int      `json:"keep_alive_sec"`
	CreatedAt    int64    `json:"created_at"`
	UpdatedAt    int64    `json:"updated_at"`
}

// HostPublic is returned to the authenticated human WebUI/App; secrets are omitted.
type HostPublic struct {
	ID            string   `json:"id"`
	Alias         string   `json:"alias"`
	Group         string   `json:"group"`
	Tags          []string `json:"tags"`
	Description   string   `json:"description"`
	AIEnabled     bool     `json:"ai_enabled"`
	Address       string   `json:"address"`
	Port          int      `json:"port"`
	Username      string   `json:"username"`
	AuthType      string   `json:"auth_type"`
	HasPassword   bool     `json:"has_password"`
	HasPrivateKey bool     `json:"has_private_key"`
	HasPassphrase bool     `json:"has_passphrase"`
	JumpHostID    string   `json:"jump_host_id"`
	ProxyType     string   `json:"proxy_type"`
	ProxyAddr     string   `json:"proxy_addr"`
	ProxyUser     string   `json:"proxy_user"`
	HasProxyPass  bool     `json:"has_proxy_pass"`
	KeepAliveSec  int      `json:"keep_alive_sec"`
	CreatedAt     int64    `json:"created_at"`
	UpdatedAt     int64    `json:"updated_at"`
}

// HostAIView enforces strict alias isolation for MCP agents:
// NO IP, NO hostname, NO port, NO username, NO credentials.
type HostAIView struct {
	Alias       string   `json:"alias"`
	Group       string   `json:"group"`
	Tags        []string `json:"tags"`
	Description string   `json:"description"`
	AIEnabled   bool     `json:"ai_enabled"`
}

// SaveHostInput carries host metadata and optional secret updates from the UI.
type SaveHostInput struct {
	ID               string   `json:"id"`
	Alias            string   `json:"alias"`
	Group            string   `json:"group"`
	Tags             []string `json:"tags"`
	Description      string   `json:"description"`
	AIEnabled        bool     `json:"ai_enabled"`
	Address          string   `json:"address"`
	Port             int      `json:"port"`
	Username         string   `json:"username"`
	AuthType         string   `json:"auth_type"`
	Password         string   `json:"password"`
	UpdatePassword   bool     `json:"update_password"`
	PrivateKey       string   `json:"private_key"`
	UpdatePrivateKey bool     `json:"update_private_key"`
	Passphrase       string   `json:"passphrase"`
	UpdatePassphrase bool     `json:"update_passphrase"`
	JumpHostID       string   `json:"jump_host_id"`
	ProxyType        string   `json:"proxy_type"`
	ProxyAddr        string   `json:"proxy_addr"`
	ProxyUser        string   `json:"proxy_user"`
	ProxyPass        string   `json:"proxy_pass"`
	UpdateProxyPass  bool     `json:"update_proxy_pass"`
	KeepAliveSec     int      `json:"keep_alive_sec"`
}

type hostSecrets struct {
	Address    string `json:"address"`
	Port       int    `json:"port"`
	Username   string `json:"username"`
	Password   string `json:"password,omitempty"`
	PrivateKey string `json:"private_key,omitempty"`
	Passphrase string `json:"passphrase,omitempty"`
	ProxyAddr  string `json:"proxy_addr,omitempty"`
	ProxyUser  string `json:"proxy_user,omitempty"`
	ProxyPass  string `json:"proxy_pass,omitempty"`
}

// Snippet represents a reusable command snippet in the SSH client.
type Snippet struct {
	ID          string `json:"id"`
	UserID      string `json:"user_id,omitempty"`
	Name        string `json:"name"`
	Category    string `json:"category"`
	Command     string `json:"command"`
	Description string `json:"description"`
	CreatedAt   int64  `json:"created_at"`
	UpdatedAt   int64  `json:"updated_at"`
}

// MCPToken represents an agent-scoped Bearer Token.
type MCPToken struct {
	ID             string   `json:"id"`
	UserID         string   `json:"user_id,omitempty"`
	Name           string   `json:"name"`
	TokenPrefix    string   `json:"token_prefix"`
	AllowedAliases []string `json:"allowed_aliases"` // empty = all AI-enabled hosts (unless AllowedTags set)
	AllowedTags    []string `json:"allowed_tags"`    // empty = all tags (unless AllowedAliases set)
	AllowedTools   []string `json:"allowed_tools"`   // empty = all tools
	ExpiresAt      int64    `json:"expires_at"`      // 0 = never
	Revoked        bool     `json:"revoked"`
	CreatedAt      int64    `json:"created_at"`
	LastUsedAt     int64    `json:"last_used_at"`
}

// CreateTokenRequest defines parameters for minting a new Agent MCP Token.
type CreateTokenRequest struct {
	Name           string   `json:"name"`
	AllowedAliases []string `json:"allowed_aliases"`
	AllowedTags    []string `json:"allowed_tags"`
	AllowedTools   []string `json:"allowed_tools"`
	ExpiresInDays  int      `json:"expires_in_days"`
}

// AuditEntry logs human and AI MCP actions.
type AuditEntry struct {
	ID            int64  `json:"id"`
	UserID        string `json:"user_id,omitempty"`
	Timestamp     int64  `json:"timestamp"`
	ActorType     string `json:"actor_type"` // "mcp" | "human"
	ActorID       string `json:"actor_id"`
	ActorName     string `json:"actor_name"`
	HostAlias     string `json:"host_alias"`
	Action        string `json:"action"`
	Detail        string `json:"detail"`
	Status        string `json:"status"` // "ok" | "error"
	DurationMs    int64  `json:"duration_ms"`
	OutputPreview string `json:"output_preview"`
}

// ImportResult reports how many records were imported from an encrypted backup.
type ImportResult struct {
	HostsImported    int `json:"hosts_imported"`
	SnippetsImported int `json:"snippets_imported"`
}

func (h *Host) ToPublic() HostPublic {
	return HostPublic{
		ID:            h.ID,
		Alias:         h.Alias,
		Group:         h.Group,
		Tags:          ensureSlice(h.Tags),
		Description:   h.Description,
		AIEnabled:     h.AIEnabled,
		Address:       h.Address,
		Port:          h.Port,
		Username:      h.Username,
		AuthType:      h.AuthType,
		HasPassword:   h.Password != "",
		HasPrivateKey: h.PrivateKey != "",
		HasPassphrase: h.Passphrase != "",
		JumpHostID:    h.JumpHostID,
		ProxyType:     h.ProxyType,
		ProxyAddr:     h.ProxyAddr,
		ProxyUser:     h.ProxyUser,
		HasProxyPass:  h.ProxyPass != "",
		KeepAliveSec:  h.KeepAliveSec,
		CreatedAt:     h.CreatedAt,
		UpdatedAt:     h.UpdatedAt,
	}
}

func (h *Host) ToAIView() HostAIView {
	return HostAIView{
		Alias:       h.Alias,
		Group:       h.Group,
		Tags:        ensureSlice(h.Tags),
		Description: h.Description,
		AIEnabled:   h.AIEnabled,
	}
}

func ensureSlice(s []string) []string {
	if s == nil {
		return []string{}
	}
	return s
}
