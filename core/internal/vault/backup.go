package vault

import (
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"time"
)

const backupFormatID = "cc-ssh-backup"

type backupEnvelope struct {
	Format     string `json:"format"`
	Version    int    `json:"version"`
	ExportedAt int64  `json:"exported_at"`
	KDF        string `json:"kdf"`
	Salt       string `json:"salt"`
	Payload    string `json:"payload"`
}

type backupPayload struct {
	Hosts    []backupHost `json:"hosts"`
	Snippets []Snippet    `json:"snippets"`
}

type backupHost struct {
	Host
	JumpHostAlias string `json:"jump_host_alias,omitempty"`
}

// ExportBackup exports all hosts and snippets into a portable AES-256-GCM encrypted .ccssh bundle.
func (v *Vault) ExportBackup(backupPassword string) ([]byte, error) {
	if len(backupPassword) < 6 {
		return nil, errors.New("backup password must be at least 6 characters")
	}

	v.mu.RLock()
	defer v.mu.RUnlock()

	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}
	hosts, err := v.listAllHostsLocked(dek)
	if err != nil {
		return nil, err
	}

	idToAlias := make(map[string]string, len(hosts))
	for _, h := range hosts {
		idToAlias[h.ID] = h.Alias
	}

	bHosts := make([]backupHost, 0, len(hosts))
	for _, h := range hosts {
		bHosts = append(bHosts, backupHost{
			Host:          *h,
			JumpHostAlias: idToAlias[h.JumpHostID],
		})
	}

	rows, err := v.db.Query(`SELECT id, name, category, command, description, created_at, updated_at FROM snippets ORDER BY category ASC, name ASC`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	snippets := make([]Snippet, 0)
	for rows.Next() {
		var s Snippet
		if err := rows.Scan(&s.ID, &s.Name, &s.Category, &s.Command, &s.Description, &s.CreatedAt, &s.UpdatedAt); err != nil {
			return nil, err
		}
		snippets = append(snippets, s)
	}

	payloadJSON, err := json.Marshal(backupPayload{
		Hosts:    bHosts,
		Snippets: snippets,
	})
	if err != nil {
		return nil, err
	}
	defer zeroBytes(payloadJSON)

	salt, err := randomBytes(16)
	if err != nil {
		return nil, err
	}
	key := deriveKey(backupPassword, salt)
	defer zeroBytes(key)

	enc, err := encryptAESGCM(key, payloadJSON)
	if err != nil {
		return nil, err
	}
	env := backupEnvelope{
		Format:     backupFormatID,
		Version:    1,
		ExportedAt: time.Now().Unix(),
		KDF:        "argon2id",
		Salt:       base64.StdEncoding.EncodeToString(salt),
		Payload:    enc,
	}
	return json.MarshalIndent(env, "", "  ")
}

// ImportBackup restores hosts and snippets from an encrypted .ccssh bundle.
// mode may be "merge" (default) or "replace".
func (v *Vault) ImportBackup(data []byte, backupPassword string, mode string) (*ImportResult, error) {
	if mode != "replace" {
		mode = "merge"
	}

	var env backupEnvelope
	if err := json.Unmarshal(data, &env); err != nil {
		return nil, fmt.Errorf("invalid backup file: %w", err)
	}
	if env.Format != backupFormatID || env.Version != 1 {
		return nil, errors.New("unsupported backup format or version")
	}
	salt, err := base64.StdEncoding.DecodeString(env.Salt)
	if err != nil {
		return nil, fmt.Errorf("invalid backup salt: %w", err)
	}
	key := deriveKey(backupPassword, salt)
	defer zeroBytes(key)

	plain, err := decryptAESGCM(key, env.Payload)
	if err != nil {
		return nil, errors.New("failed to decrypt backup: wrong password or corrupted file")
	}
	defer zeroBytes(plain)

	var payload backupPayload
	if err := json.Unmarshal(plain, &payload); err != nil {
		return nil, fmt.Errorf("corrupted backup payload: %w", err)
	}

	v.mu.Lock()
	defer v.mu.Unlock()
	dek, err := v.requireDEKLocked()
	if err != nil {
		return nil, err
	}

	if mode == "replace" {
		if _, err := v.db.Exec(`DELETE FROM hosts`); err != nil {
			return nil, err
		}
		if _, err := v.db.Exec(`DELETE FROM snippets`); err != nil {
			return nil, err
		}
	}

	// Load existing aliases so merge updates matching aliases cleanly.
	existingHosts, err := v.listAllHostsLocked(dek)
	if err != nil {
		return nil, err
	}
	aliasToID := make(map[string]string, len(existingHosts)+len(payload.Hosts))
	for _, h := range existingHosts {
		aliasToID[h.Alias] = h.ID
	}

	type resolvedPair struct {
		host      *Host
		jumpAlias string
	}
	now := time.Now().Unix()
	resolved := make([]resolvedPair, 0, len(payload.Hosts))
	for _, bh := range payload.Hosts {
		h := bh.Host
		if !aliasRE.MatchString(h.Alias) {
			continue
		}
		if existingID, ok := aliasToID[h.Alias]; ok {
			h.ID = existingID
		} else if h.ID == "" {
			id, err := randomHex(12)
			if err != nil {
				return nil, err
			}
			h.ID = id
		}
		aliasToID[h.Alias] = h.ID
		h.JumpHostID = "" // resolved in second pass via JumpHostAlias
		if h.CreatedAt == 0 {
			h.CreatedAt = now
		}
		h.UpdatedAt = now
		resolved = append(resolved, resolvedPair{host: &h, jumpAlias: bh.JumpHostAlias})
	}

	// Second pass: restore multi-hop JumpHostID references by alias.
	for _, pair := range resolved {
		if pair.jumpAlias != "" {
			if targetID, ok := aliasToID[pair.jumpAlias]; ok && targetID != pair.host.ID {
				pair.host.JumpHostID = targetID
			}
		}
	}

	for _, pair := range resolved {
		if err := v.upsertHostLocked(dek, pair.host); err != nil {
			return nil, err
		}
	}

	snippetsImported := 0
	for _, s := range payload.Snippets {
		if s.Name == "" || s.Command == "" {
			continue
		}
		if s.ID == "" {
			id, err := randomHex(10)
			if err != nil {
				return nil, err
			}
			s.ID = id
		}
		if s.Category == "" {
			s.Category = "General"
		}
		if s.CreatedAt == 0 {
			s.CreatedAt = now
		}
		s.UpdatedAt = now
		_, err := v.db.Exec(`
			INSERT INTO snippets (id, name, category, command, description, created_at, updated_at)
			VALUES (?, ?, ?, ?, ?, ?, ?)
			ON CONFLICT(id) DO UPDATE SET
				name = excluded.name,
				category = excluded.category,
				command = excluded.command,
				description = excluded.description,
				updated_at = excluded.updated_at
		`, s.ID, s.Name, s.Category, s.Command, s.Description, s.CreatedAt, s.UpdatedAt)
		if err != nil {
			return nil, err
		}
		snippetsImported++
	}

	return &ImportResult{
		HostsImported:    len(resolved),
		SnippetsImported: snippetsImported,
	}, nil
}
