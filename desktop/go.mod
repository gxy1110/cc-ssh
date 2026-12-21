module github.com/gxy1110/cc-ssh/desktop

go 1.24

require (
	github.com/energye/systray v1.0.2
	github.com/gxy1110/cc-ssh/core v0.0.0
	github.com/wailsapp/wails/v2 v2.10.1
	golang.org/x/sys v0.31.0
)

replace github.com/gxy1110/cc-ssh/core => ../core
