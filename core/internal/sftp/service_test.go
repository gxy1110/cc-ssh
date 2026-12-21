package sftp

import "testing"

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
