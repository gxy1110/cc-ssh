package redact

import (
	"regexp"
	"sort"
	"strings"
)

var (
	pemPrivateKeyRE = regexp.MustCompile(`(?s)-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----.*?-----END [A-Z0-9 ]*PRIVATE KEY-----`)
	ipv4PortRE      = regexp.MustCompile(`\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b`)
	ipv6BracketRE   = regexp.MustCompile(`\[[0-9a-fA-F:]+\](?::\d{1,5})?`)
)

// Scrubber redacts known secrets and private key blocks from text outputs.
type Scrubber struct {
	secrets []string
}

// New creates a Scrubber with deduplicated secrets sorted longest-first.
func New(secrets []string) *Scrubber {
	seen := make(map[string]struct{}, len(secrets))
	cleaned := make([]string, 0, len(secrets))
	for _, raw := range secrets {
		s := strings.TrimSpace(raw)
		if len(s) < 4 {
			continue
		}
		if _, ok := seen[s]; ok {
			continue
		}
		seen[s] = struct{}{}
		cleaned = append(cleaned, s)
	}
	sort.Slice(cleaned, func(i, j int) bool {
		return len(cleaned[i]) > len(cleaned[j])
	})
	return &Scrubber{secrets: cleaned}
}

// Scrub replaces private key blocks and known secret substrings with placeholders.
func (s *Scrubber) Scrub(text string) string {
	if text == "" {
		return ""
	}
	out := pemPrivateKeyRE.ReplaceAllString(text, "[REDACTED_PRIVATE_KEY]")
	if s == nil {
		return out
	}
	for _, secret := range s.secrets {
		if strings.Contains(out, secret) {
			out = strings.ReplaceAll(out, secret, "[REDACTED]")
		}
	}
	return out
}

// SanitizeError ensures SSH/network errors returned to MCP agents never leak
// host IP addresses, hostnames, ports, usernames, or credentials.
func (s *Scrubber) SanitizeError(err error, alias string, extraSensitive ...string) string {
	if err == nil {
		return ""
	}
	out := s.Scrub(err.Error())

	target := alias
	if target == "" {
		target = "target-host"
	}
	placeholder := "<" + target + ">"

	// Sort extra sensitive strings longest-first to avoid partial replacements.
	extras := make([]string, 0, len(extraSensitive))
	for _, item := range extraSensitive {
		t := strings.TrimSpace(item)
		if len(t) >= 2 {
			extras = append(extras, t)
		}
	}
	sort.Slice(extras, func(i, j int) bool {
		return len(extras[i]) > len(extras[j])
	})
	for _, item := range extras {
		out = strings.ReplaceAll(out, item, placeholder)
	}

	out = ipv6BracketRE.ReplaceAllString(out, placeholder)
	out = ipv4PortRE.ReplaceAllString(out, placeholder)
	return out
}
