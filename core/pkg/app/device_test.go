package app

import (
	"net/http"
	"testing"
)

type memoryKey struct{ data []byte }

func (k *memoryKey) Exists() bool             { return len(k.data) > 0 }
func (k *memoryKey) DeleteKey() error         { k.data = nil; return nil }
func (k *memoryKey) WriteKey(b []byte) error  { k.data = append([]byte(nil), b...); return nil }
func (k *memoryKey) ReadKey() ([]byte, error) { return append([]byte(nil), k.data...), nil }

func TestDeviceSession(t *testing.T) {
	cfg := Config{DataDir: t.TempDir(), ListenAddr: "127.0.0.1:0", DeviceSession: true, KeyStore: &memoryKey{}}
	start := func() *Instance {
		i, e := Start(cfg)
		if e != nil {
			t.Fatal(e)
		}
		return i
	}
	i := start()
	if i.TakeDeviceCookie() != "" {
		t.Fatal("no session before setup")
	}
	if err := i.vault.Setup("sample-test-only"); err != nil {
		t.Fatal(err)
	}
	if err := i.vault.EnableAutoUnlock(true); err != nil {
		t.Fatal(err)
	}
	if err := i.Close(); err != nil {
		t.Fatal(err)
	}
	i = start()
	raw := i.TakeDeviceCookie()
	if raw == "" || i.TakeDeviceCookie() != "" {
		t.Fatal("expected exactly one native startup cookie")
	}
	cookie, err := http.ParseSetCookie(raw)
	if err != nil || !cookie.HttpOnly {
		t.Fatal("bad session cookie")
	}
	check := func(add bool, want int) {
		t.Helper()
		req, _ := http.NewRequest("GET", i.URL()+"/api/hosts", nil)
		if add {
			req.AddCookie(cookie)
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		if resp.StatusCode != want {
			t.Fatalf("got %d, want %d", resp.StatusCode, want)
		}
	}
	check(false, 401)
	check(true, 200)
	if err := i.vault.EnableAutoUnlock(false); err != nil {
		t.Fatal(err)
	}
	i.vault.Lock()
	check(true, 401)
	if err := i.Close(); err != nil {
		t.Fatal(err)
	}
	i = start()
	defer i.Close()
	if i.TakeDeviceCookie() != "" || i.vault.Status().Unlocked {
		t.Fatal("disabled device unlock was ignored")
	}
	check(true, 401)
}
