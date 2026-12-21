package sftp

import (
	"bytes"
	pkgsftp "github.com/pkg/sftp"
	"net"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestDetectContentType(t *testing.T) {
	cases := []struct {
		name string
		data []byte
		want string
	}{
		{"photo.png", nil, "image/png"},
		{"avatar.JPG", nil, "image/jpeg"},
		{"anim.webp", nil, "image/webp"},
		{"logo.svg", nil, "image/svg+xml"},
		{"doc.pdf", nil, "application/pdf"},
		{"unknown.bin", []byte("\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"), "image/png"},
	}
	for _, tc := range cases {
		got := detectContentType(tc.name, tc.data)
		if got != tc.want {
			t.Errorf("detectContentType(%q) = %q, want %q", tc.name, got, tc.want)
		}
	}
}

func TestEditorNeverTruncatesPreview(t *testing.T) {
	dir := t.TempDir()
	conn, peer := net.Pipe()
	server, err := pkgsftp.NewServer(peer, pkgsftp.WithServerWorkingDirectory(dir))
	if err != nil {
		t.Fatal(err)
	}
	go func() { defer server.Close(); _ = server.Serve() }()
	client, err := pkgsftp.NewClientPipe(conn, conn)
	if err != nil {
		t.Fatal(err)
	}
	defer client.Close()
	file := filepath.Join(dir, "file")
	put := func(content []byte) {
		if err := os.WriteFile(file, content, 0600); err != nil {
			t.Fatal(err)
		}
	}
	check := func(name string, want []byte) {
		got, err := os.ReadFile(name)
		if err != nil || !bytes.Equal(got, want) {
			t.Fatalf("unexpected contents for %s: %v", name, err)
		}
	}
	large := make([]byte, EditorLimit+1)
	put(large)
	if err := saveEditorFile(client, "file", []byte("partial"), true); err == nil {
		t.Fatal("accepted a preview")
	}
	check(file, large)
	put([]byte("original"))
	if err := saveEditorFile(client, "file", []byte("updated"), true); err != nil {
		t.Fatal(err)
	}
	check(file, []byte("updated"))
	check(file+".bak", []byte("original"))

	link := filepath.Join(dir, "link")
	if err := os.Symlink(file, link); err == nil {
		if err := saveEditorFile(client, "link", []byte("overwritten"), false); err == nil || !strings.Contains(err.Error(), "符号链接") {
			t.Fatalf("expected symlink rejection error, got %v", err)
		}
		check(file, []byte("updated"))
	}
}
