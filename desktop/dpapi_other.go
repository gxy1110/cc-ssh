//go:build !windows

package main

import "github.com/gxy1110/cc-ssh/core/pkg/app"

func newPlatformKeyStore(_ string) app.MachineKeyStore {
	return nil
}
