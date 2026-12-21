//go:build windows

package main

import (
	"errors"
	"os"
	"path/filepath"
	"unsafe"

	"github.com/gxy1110/cc-ssh/core/pkg/app"
	"golang.org/x/sys/windows"
)

// dpapiKeyStore stores the vault auto-unlock wrapping key encrypted by Windows DPAPI
// (CurrentUser scope, bound to the logged-in Windows account credentials).
type dpapiKeyStore struct {
	path string
}

func newPlatformKeyStore(dataDir string) app.MachineKeyStore {
	return &dpapiKeyStore{
		path: filepath.Join(dataDir, "machine.dpapi"),
	}
}

func (s *dpapiKeyStore) Exists() bool {
	_, err := os.Stat(s.path)
	return err == nil
}

func (s *dpapiKeyStore) DeleteKey() error {
	return os.Remove(s.path)
}

func (s *dpapiKeyStore) WriteKey(key []byte) error {
	if len(key) == 0 {
		return errors.New("empty key")
	}
	if err := os.MkdirAll(filepath.Dir(s.path), 0o700); err != nil {
		return err
	}
	inBlob := windows.DataBlob{
		Size: uint32(len(key)),
		Data: &key[0],
	}
	var outBlob windows.DataBlob
	desc, _ := windows.UTF16PtrFromString("cc-ssh vault auto-unlock key")
	if err := windows.CryptProtectData(&inBlob, desc, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &outBlob); err != nil {
		return err
	}
	defer windows.LocalFree(windows.Handle(unsafe.Pointer(outBlob.Data)))

	protected := unsafe.Slice(outBlob.Data, outBlob.Size)
	cp := make([]byte, len(protected))
	copy(cp, protected)
	return os.WriteFile(s.path, cp, 0o600)
}

func (s *dpapiKeyStore) ReadKey() ([]byte, error) {
	raw, err := os.ReadFile(s.path)
	if err != nil {
		return nil, err
	}
	if len(raw) == 0 {
		return nil, errors.New("empty dpapi blob")
	}
	inBlob := windows.DataBlob{
		Size: uint32(len(raw)),
		Data: &raw[0],
	}
	var outBlob windows.DataBlob
	if err := windows.CryptUnprotectData(&inBlob, nil, nil, 0, nil, windows.CRYPTPROTECT_UI_FORBIDDEN, &outBlob); err != nil {
		return nil, err
	}
	defer windows.LocalFree(windows.Handle(unsafe.Pointer(outBlob.Data)))

	plain := unsafe.Slice(outBlob.Data, outBlob.Size)
	out := make([]byte, len(plain))
	copy(out, plain)
	return out, nil
}
