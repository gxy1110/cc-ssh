package webembed

import (
	"embed"
	"io/fs"
)

//go:embed all:dist
var rawFS embed.FS

// FS returns the embedded WebUI static asset filesystem rooted at dist/.
func FS() (fs.FS, error) {
	return fs.Sub(rawFS, "dist")
}
