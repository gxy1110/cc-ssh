package redact

import (
	"errors"
	"strings"
	"testing"
)

func TestScrubberRedactsSecretsAndKeys(t *testing.T) {
	scrubber := New([]string{"s3cr3tPass!", "short", "s3cr3t"})
	input := "login failed with s3cr3tPass! and key:\n-----BEGIN OPENSSH PRIVATE KEY-----\nabc123\n-----END OPENSSH PRIVATE KEY-----\nend"
	got := scrubber.Scrub(input)
	if strings.Contains(got, "s3cr3tPass!") || strings.Contains(got, "abc123") {
		t.Fatalf("expected secrets redacted, got: %s", got)
	}
	if !strings.Contains(got, "[REDACTED]") || !strings.Contains(got, "[REDACTED_PRIVATE_KEY]") {
		t.Fatalf("expected redaction markers, got: %s", got)
	}
}

func TestSanitizeErrorStripsHostAddressAndUser(t *testing.T) {
	scrubber := New([]string{"superSecret99"})
	err := errors.New("ssh: handshake failed for admin@192.168.10.25:2222 (dial tcp 192.168.10.25:2222: i/o timeout) pass=superSecret99")
	got := scrubber.SanitizeError(err, "prod-db", "192.168.10.25", "admin")
	if strings.Contains(got, "192.168.10.25") || strings.Contains(got, "admin") || strings.Contains(got, "superSecret99") {
		t.Fatalf("sensitive info leaked in error: %s", got)
	}
	if !strings.Contains(got, "<prod-db>") {
		t.Fatalf("expected alias placeholder in error, got: %s", got)
	}
}
