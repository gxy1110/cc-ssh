package sftp

import (
	"archive/zip"
	"bytes"
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"io"
	"mime"
	"net/http"
	"os"
	"path"
	"sort"
	"strings"

	"github.com/gxy1110/cc-ssh/core/internal/sshmgr"
	pkgsftp "github.com/pkg/sftp"
)

// FileEntry describes a remote file or directory returned over SFTP.
type FileEntry struct {
	Name      string `json:"name"`
	Path      string `json:"path"`
	IsDir     bool   `json:"is_dir"`
	IsSymlink bool   `json:"is_symlink"`
	Size      int64  `json:"size"`
	Mode      string `json:"mode"`
	PermOctal string `json:"perm_octal"`
	ModTime   int64  `json:"mod_time"`
}

// Service provides SFTP file operations over the pooled SSH manager.
type Service struct {
	mgr *sshmgr.Manager
}

func NewService(mgr *sshmgr.Manager) *Service {
	return &Service{mgr: mgr}
}

func (s *Service) withClient(ctx context.Context, hostID string, fn func(c *pkgsftp.Client) error) error {
	sshClient, err := s.mgr.GetClient(ctx, hostID)
	if err != nil {
		return err
	}
	c, err := pkgsftp.NewClient(sshClient)
	if err != nil {
		// Reconnect once if pooled SSH client dropped.
		s.mgr.CloseHost(hostID)
		sshClient, err = s.mgr.GetClient(ctx, hostID)
		if err != nil {
			return err
		}
		c, err = pkgsftp.NewClient(sshClient)
		if err != nil {
			return fmt.Errorf("open sftp subsystem: %w", err)
		}
	}
	defer c.Close()
	return fn(c)
}

func normalizeRemotePath(c *pkgsftp.Client, p string) (string, error) {
	p = strings.TrimSpace(p)
	if p == "" || p == "~" {
		wd, err := c.Getwd()
		if err != nil {
			return "/", nil
		}
		return wd, nil
	}
	if strings.HasPrefix(p, "~/") {
		wd, err := c.Getwd()
		if err == nil {
			return path.Clean(path.Join(wd, p[2:])), nil
		}
	}
	return path.Clean(p), nil
}

func toFileEntry(fullPath string, info os.FileInfo) FileEntry {
	return FileEntry{
		Name:      info.Name(),
		Path:      fullPath,
		IsDir:     info.IsDir(),
		IsSymlink: info.Mode()&os.ModeSymlink != 0,
		Size:      info.Size(),
		Mode:      info.Mode().String(),
		PermOctal: fmt.Sprintf("%04o", info.Mode().Perm()),
		ModTime:   info.ModTime().Unix(),
	}
}

// List lists all files and subdirectories under dirPath.
func (s *Service) List(ctx context.Context, hostID, dirPath string) (string, []FileEntry, error) {
	var (
		resolved string
		entries  []FileEntry
	)
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		var err error
		resolved, err = normalizeRemotePath(c, dirPath)
		if err != nil {
			return err
		}
		infos, err := c.ReadDir(resolved)
		if err != nil {
			return err
		}
		entries = make([]FileEntry, 0, len(infos))
		for _, info := range infos {
			full := path.Join(resolved, info.Name())
			entries = append(entries, toFileEntry(full, info))
		}
		sort.Slice(entries, func(i, j int) bool {
			if entries[i].IsDir != entries[j].IsDir {
				return entries[i].IsDir
			}
			return strings.ToLower(entries[i].Name) < strings.ToLower(entries[j].Name)
		})
		return nil
	})
	return resolved, entries, err
}

// Stat returns metadata for a single remote path.
func (s *Service) Stat(ctx context.Context, hostID, remotePath string) (*FileEntry, error) {
	var entry FileEntry
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		info, err := c.Stat(resolved)
		if err != nil {
			return err
		}
		entry = toFileEntry(resolved, info)
		return nil
	})
	if err != nil {
		return nil, err
	}
	return &entry, nil
}

// ReadFile reads up to maxBytes starting from offset, returning content, total file size, and truncated flag.
func (s *Service) ReadFile(ctx context.Context, hostID, remotePath string, offset int64, maxBytes int64) ([]byte, int64, bool, error) {
	if maxBytes <= 0 {
		maxBytes = 512 * 1024
	}
	if offset < 0 {
		offset = 0
	}
	var (
		data      []byte
		totalSize int64
		truncated bool
	)
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		f, err := c.Open(resolved)
		if err != nil {
			return err
		}
		defer f.Close()

		info, err := f.Stat()
		if err != nil {
			return err
		}
		totalSize = info.Size()
		if offset > 0 {
			if _, err := f.Seek(offset, io.SeekStart); err != nil {
				return err
			}
		}
		lr := io.LimitReader(f, maxBytes+1)
		buf, err := io.ReadAll(lr)
		if err != nil {
			return err
		}
		if int64(len(buf)) > maxBytes {
			truncated = true
			buf = buf[:maxBytes]
		}
		data = buf
		return nil
	})
	return data, totalSize, truncated, err
}

const EditorLimit = 2 << 20

// SaveEditorFile never overwrites a preview, a symlink, or a non-regular file.
// MCP's write API also supports creating files and has separate semantics.
func (s *Service) SaveEditorFile(ctx context.Context, hostID, remotePath string, data []byte, backup bool) error {
	if len(data) > EditorLimit {
		return fmt.Errorf("文件超过 2 MiB 编辑限制")
	}
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		dst, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		return saveEditorFile(c, dst, data, backup)
	})
}

func saveEditorFile(c *pkgsftp.Client, dst string, data []byte, backup bool) error {
	info, err := c.Lstat(dst)
	if err != nil {
		return err
	}
	if info.Mode()&os.ModeSymlink != 0 {
		return fmt.Errorf("不支持直接覆盖保存符号链接，请打开其目标文件后再编辑")
	}
	if !info.Mode().IsRegular() || info.Size() > EditorLimit {
		return fmt.Errorf("仅允许保存不超过 2 MiB 的普通文件")
	}
	if _, ok := c.HasExtension("posix-rename@openssh.com"); !ok {
		return fmt.Errorf("此 SFTP 服务不支持原子替换，请先下载后编辑")
	}
	stage := func(target string, src io.Reader, size int64) error {
		var id [12]byte
		if _, err := rand.Read(id[:]); err != nil {
			return err
		}
		temp := path.Join(path.Dir(dst), fmt.Sprintf(".ccssh-%x.tmp", id))
		f, err := c.OpenFile(temp, os.O_WRONLY|os.O_CREATE|os.O_EXCL)
		if err != nil {
			return err
		}
		defer c.Remove(temp)
		// Restrict access before copying any contents.
		if err = f.Chmod(0600); err != nil {
			f.Close()
			return err
		}
		n, err := io.Copy(f, io.LimitReader(src, size+1))
		closeErr := f.Close()
		if err != nil {
			return err
		}
		if closeErr != nil {
			return closeErr
		}
		if n != size {
			return fmt.Errorf("文件大小发生变化，请重新打开")
		}
		st, err := c.Stat(temp)
		if err != nil {
			return err
		}
		if st.Size() != size {
			return fmt.Errorf("临时文件大小校验失败")
		}
		if target == dst {
			original, ok1 := info.Sys().(*pkgsftp.FileStat)
			created, ok2 := st.Sys().(*pkgsftp.FileStat)
			if ok1 && ok2 && (original.UID != created.UID || original.GID != created.GID) {
				if err = c.Chown(temp, int(original.UID), int(original.GID)); err != nil {
					// Non-root users cannot change file UID on POSIX; preserve group best-effort when allowed.
					if created.UID == 0 || !errors.Is(err, os.ErrPermission) {
						return err
					}
					if original.GID != created.GID {
						_ = c.Chown(temp, int(created.UID), int(original.GID))
					}
				}
			}
			if err = c.Chmod(temp, info.Mode().Perm()); err != nil {
				return err
			}
			now, err := c.Lstat(dst)
			if err != nil {
				return err
			}
			if now.Mode() != info.Mode() || now.Size() != info.Size() || !now.ModTime().Equal(info.ModTime()) {
				return fmt.Errorf("远端文件已变更，请重新打开")
			}
		}
		return c.PosixRename(temp, target)
	}
	if backup {
		src, err := c.Open(dst)
		if err != nil {
			return err
		}
		err = stage(dst+".bak", src, info.Size())
		src.Close()
		if err != nil {
			return fmt.Errorf("备份失败: %w", err)
		}
	}
	return stage(dst, bytes.NewReader(data), int64(len(data)))
}

// WriteFile writes content to remotePath, optionally backing up an existing file to <path>.bak first.
func (s *Service) WriteFile(ctx context.Context, hostID, remotePath string, data []byte, backup bool) error {
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		if backup {
			if src, err := c.Open(resolved); err == nil {
				if bak, bErr := c.Create(resolved + ".bak"); bErr == nil {
					_, _ = io.Copy(bak, src)
					_ = bak.Close()
				}
				_ = src.Close()
			}
		}
		f, err := c.OpenFile(resolved, os.O_WRONLY|os.O_CREATE|os.O_TRUNC)
		if err != nil {
			return err
		}
		defer f.Close()
		_, err = f.Write(data)
		return err
	})
}

// Mkdir creates a remote directory (including parent directories).
func (s *Service) Mkdir(ctx context.Context, hostID, remotePath string) error {
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		return c.MkdirAll(resolved)
	})
}

// Rename renames or moves a remote file or directory.
func (s *Service) Rename(ctx context.Context, hostID, oldPath, newPath string) error {
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		src, err := normalizeRemotePath(c, oldPath)
		if err != nil {
			return err
		}
		dst, err := normalizeRemotePath(c, newPath)
		if err != nil {
			return err
		}
		return c.Rename(src, dst)
	})
}

// Chmod updates POSIX permissions on remotePath.
func (s *Service) Chmod(ctx context.Context, hostID, remotePath string, mode os.FileMode) error {
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		return c.Chmod(resolved, mode)
	})
}

// Remove deletes a remote file or directory recursively.
func (s *Service) Remove(ctx context.Context, hostID, remotePath string) error {
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		if resolved == "/" {
			return fmt.Errorf("refusing to remove root directory /")
		}
		return removeRecursive(c, resolved)
	})
}

func removeRecursive(c *pkgsftp.Client, p string) error {
	info, err := c.Lstat(p)
	if err != nil {
		return err
	}
	if !info.IsDir() {
		return c.Remove(p)
	}
	entries, err := c.ReadDir(p)
	if err != nil {
		return err
	}
	for _, e := range entries {
		if err := removeRecursive(c, path.Join(p, e.Name())); err != nil {
			return err
		}
	}
	return c.RemoveDirectory(p)
}

// DownloadStream streams a remote file directly into w.
func (s *Service) DownloadStream(ctx context.Context, hostID, remotePath string, w io.Writer) (int64, string, error) {
	var (
		written  int64
		filename string
	)
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		filename = path.Base(resolved)
		f, err := c.Open(resolved)
		if err != nil {
			return err
		}
		defer f.Close()
		n, err := io.Copy(w, f)
		written = n
		return err
	})
	return written, filename, err
}

// UploadStream streams r into a remote file at remotePath.
func (s *Service) UploadStream(ctx context.Context, hostID, remotePath string, r io.Reader) (int64, error) {
	var written int64
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		f, err := c.OpenFile(resolved, os.O_WRONLY|os.O_CREATE|os.O_TRUNC)
		if err != nil {
			return err
		}
		defer f.Close()
		n, err := io.Copy(f, r)
		written = n
		return err
	})
	return written, err
}

// ReadPreview reads up to maxBytes of a remote file and determines its MIME content type for inline preview.
func (s *Service) ReadPreview(ctx context.Context, hostID, remotePath string, maxBytes int64) ([]byte, string, string, error) {
	if maxBytes <= 0 {
		maxBytes = 25 * 1024 * 1024 // 25 MiB cap for inline image/media preview
	}
	var (
		data        []byte
		contentType string
		filename    string
	)
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		resolved, err := normalizeRemotePath(c, remotePath)
		if err != nil {
			return err
		}
		filename = path.Base(resolved)
		info, err := c.Stat(resolved)
		if err != nil {
			return err
		}
		if info.IsDir() {
			return fmt.Errorf("cannot preview a directory")
		}
		if info.Size() > maxBytes {
			return fmt.Errorf("file too large for inline preview (%d bytes, max %d bytes)", info.Size(), maxBytes)
		}
		f, err := c.Open(resolved)
		if err != nil {
			return err
		}
		defer f.Close()
		buf, err := io.ReadAll(io.LimitReader(f, maxBytes))
		if err != nil {
			return err
		}
		data = buf
		contentType = detectContentType(filename, buf)
		return nil
	})
	return data, contentType, filename, err
}

// BatchRemove deletes multiple remote files or directories over a single SFTP session.
func (s *Service) BatchRemove(ctx context.Context, hostID string, paths []string) (int, error) {
	deleted := 0
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		for _, raw := range paths {
			resolved, err := normalizeRemotePath(c, raw)
			if err != nil {
				return err
			}
			if resolved == "/" {
				return fmt.Errorf("refusing to remove root directory /")
			}
			if err := removeRecursive(c, resolved); err != nil {
				return fmt.Errorf("remove %s: %w", resolved, err)
			}
			deleted++
		}
		return nil
	})
	return deleted, err
}

// BatchChmod updates permissions on multiple remote paths over a single SFTP session.
func (s *Service) BatchChmod(ctx context.Context, hostID string, paths []string, mode os.FileMode) (int, error) {
	updated := 0
	err := s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		for _, raw := range paths {
			resolved, err := normalizeRemotePath(c, raw)
			if err != nil {
				return err
			}
			if err := c.Chmod(resolved, mode); err != nil {
				return fmt.Errorf("chmod %s: %w", resolved, err)
			}
			updated++
		}
		return nil
	})
	return updated, err
}

// DownloadZipStream archives multiple remote files/directories into a ZIP stream written to w.
func (s *Service) DownloadZipStream(ctx context.Context, hostID string, paths []string, w io.Writer) error {
	return s.withClient(ctx, hostID, func(c *pkgsftp.Client) error {
		zw := zip.NewWriter(w)

		usedNames := make(map[string]int)
		uniqueName := func(base string) string {
			base = strings.TrimLeft(path.Clean("/"+base), "/")
			if base == "" {
				base = "file"
			}
			n := usedNames[base]
			usedNames[base] = n + 1
			if n == 0 {
				return base
			}
			ext := path.Ext(base)
			stem := strings.TrimSuffix(base, ext)
			return fmt.Sprintf("%s_%d%s", stem, n, ext)
		}

		var addNode func(remotePath, arcPrefix string) error
		addNode = func(remotePath, arcPrefix string) error {
			info, err := c.Lstat(remotePath)
			if err != nil {
				return err
			}
			if info.IsDir() {
				entries, err := c.ReadDir(remotePath)
				if err != nil {
					return err
				}
				if len(entries) == 0 {
					_, err := zw.Create(strings.TrimSuffix(arcPrefix, "/") + "/")
					return err
				}
				for _, e := range entries {
					if err := addNode(path.Join(remotePath, e.Name()), path.Join(arcPrefix, e.Name())); err != nil {
						return err
					}
				}
				return nil
			}
			if !info.Mode().IsRegular() {
				return fmt.Errorf("无法打包符号链接或特殊文件：%s", remotePath)
			}
			hdr, err := zip.FileInfoHeader(info)
			if err != nil {
				return err
			}
			hdr.Name = arcPrefix
			hdr.Method = zip.Deflate
			fw, err := zw.CreateHeader(hdr)
			if err != nil {
				return err
			}
			src, err := c.Open(remotePath)
			if err != nil {
				return err
			}
			_, copyErr := io.Copy(fw, src)
			_ = src.Close()
			return copyErr
		}

		for _, raw := range paths {
			resolved, err := normalizeRemotePath(c, raw)
			if err != nil {
				return err
			}
			topName := uniqueName(path.Base(resolved))
			if err := addNode(resolved, topName); err != nil {
				return err
			}
		}
		return zw.Close()
	})
}

func detectContentType(filename string, data []byte) string {
	ext := strings.ToLower(path.Ext(filename))
	switch ext {
	case ".png":
		return "image/png"
	case ".jpg", ".jpeg":
		return "image/jpeg"
	case ".gif":
		return "image/gif"
	case ".webp":
		return "image/webp"
	case ".svg":
		return "image/svg+xml"
	case ".bmp":
		return "image/bmp"
	case ".ico":
		return "image/x-icon"
	case ".avif":
		return "image/avif"
	case ".pdf":
		return "application/pdf"
	}
	if ct := mime.TypeByExtension(ext); ct != "" && ct != "application/octet-stream" {
		return ct
	}
	if len(data) > 0 {
		return http.DetectContentType(data)
	}
	return "application/octet-stream"
}
