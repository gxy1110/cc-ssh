package vault

import (
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestVaultLifecycleEncryptionAndStrictAIIsolation(t *testing.T) {
	dir := t.TempDir()
	dbPath := filepath.Join(dir, "vault.db")
	keyPath := filepath.Join(dir, "machine.key")

	v, err := Open(dbPath, keyPath)
	if err != nil {
		t.Fatalf("open vault: %v", err)
	}
	defer v.Close()

	if st := v.Status(); st.Initialized || st.Unlocked {
		t.Fatalf("expected uninitialized locked vault, got %+v", st)
	}

	if err := v.Setup("MasterPass123!"); err != nil {
		t.Fatalf("setup vault: %v", err)
	}

	// Add an AI-enabled host and a private (non-AI) host.
	h1, err := v.SaveHost(SaveHostInput{
		Alias:       "istoreos-home",
		Group:       "Home",
		Tags:        []string{"nas", "openwrt"},
		Description: "Home router NAS",
		AIEnabled:   true,
		Address:     "192.168.100.1",
		Port:        2222,
		Username:    "root",
		AuthType:    "password",
		Password:    "TopSecretRouterPwd!",
	})
	if err != nil {
		t.Fatalf("save h1: %v", err)
	}
	if !h1.HasPassword {
		t.Fatalf("expected HasPassword=true")
	}

	_, err = v.SaveHost(SaveHostInput{
		Alias:       "finance-private",
		Group:       "Private",
		Tags:        []string{"sensitive"},
		Description: "Do not expose to AI",
		AIEnabled:   false,
		Address:     "10.0.0.99",
		Port:        22,
		Username:    "admin",
		AuthType:    "password",
		Password:    "FinanceSecret!",
		JumpHostID:  h1.ID,
	})
	if err != nil {
		t.Fatalf("save h2: %v", err)
	}

	// Verify raw SQLite file contains NO plaintext IP or password.
	rawDB, err := os.ReadFile(dbPath)
	if err != nil {
		t.Fatalf("read raw db: %v", err)
	}
	rawStr := string(rawDB)
	for _, leaked := range []string{"192.168.100.1", "TopSecretRouterPwd!", "10.0.0.99", "FinanceSecret!"} {
		if strings.Contains(rawStr, leaked) {
			t.Fatalf("plaintext secret %q found in sqlite file!", leaked)
		}
	}

	// Verify scoped MCP token only sees allowed AI-enabled hosts.
	tok, rawTok, err := v.CreateMCPToken(CreateTokenRequest{
		Name:        "home-agent",
		AllowedTags: []string{"nas"},
	})
	if err != nil {
		t.Fatalf("create token: %v", err)
	}
	authTok, err := v.AuthenticateMCPToken(rawTok)
	if err != nil || authTok.ID != tok.ID {
		t.Fatalf("authenticate token failed: %v", err)
	}

	aiHosts, err := v.ListHostsForAI(authTok)
	if err != nil {
		t.Fatalf("list ai hosts: %v", err)
	}
	if len(aiHosts) != 1 || aiHosts[0].Alias != "istoreos-home" {
		t.Fatalf("unexpected AI host view: %+v", aiHosts)
	}
	if _, err := v.ResolveHostForAI(authTok, "finance-private"); err == nil {
		t.Fatalf("expected non-AI host to be denied")
	}

	// Test lock, wrong password, and auto-unlock.
	if err := v.EnableAutoUnlock(true); err != nil {
		t.Fatalf("enable auto unlock: %v", err)
	}
	v.Lock()
	if _, err := v.ListHosts(); err != ErrVaultLocked {
		t.Fatalf("expected ErrVaultLocked, got %v", err)
	}
	if err := v.Unlock("wrongpass"); err != ErrInvalidPassword {
		t.Fatalf("expected ErrInvalidPassword, got %v", err)
	}
	ok, err := v.TryAutoUnlock()
	if err != nil || !ok {
		t.Fatalf("expected TryAutoUnlock true, got ok=%v err=%v", ok, err)
	}

	// Test encrypted backup export & import into a fresh vault.
	bundle, err := v.ExportBackup("BackupPass999!")
	if err != nil {
		t.Fatalf("export backup: %v", err)
	}
	if strings.Contains(string(bundle), "TopSecretRouterPwd!") || strings.Contains(string(bundle), "192.168.100.1") {
		t.Fatalf("backup bundle leaked plaintext secrets")
	}

	v2, err := Open(filepath.Join(dir, "vault2.db"), "")
	if err != nil {
		t.Fatalf("open v2: %v", err)
	}
	defer v2.Close()
	if err := v2.Setup("OtherMaster999!"); err != nil {
		t.Fatalf("setup v2: %v", err)
	}
	res, err := v2.ImportBackup(bundle, "BackupPass999!", "merge")
	if err != nil {
		t.Fatalf("import backup: %v", err)
	}
	if res.HostsImported != 2 {
		t.Fatalf("expected 2 hosts imported, got %+v", res)
	}
	restoredFinance, err := v2.GetHostByAlias("finance-private")
	if err != nil {
		t.Fatalf("get restored finance host: %v", err)
	}
	restoredHome, err := v2.GetHostByAlias("istoreos-home")
	if err != nil {
		t.Fatalf("get restored home host: %v", err)
	}
	if restoredFinance.JumpHostID != restoredHome.ID {
		t.Fatalf("expected JumpHostID remapped to %s, got %s", restoredHome.ID, restoredFinance.JumpHostID)
	}
}
