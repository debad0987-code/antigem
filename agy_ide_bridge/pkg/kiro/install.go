package kiro

import (
	"archive/zip"
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

// libgccS is Ubuntu's libgcc_s.so.1 for aarch64: kiro-cli's GNU build links against libgcc_s, which Android's
// glibc runtime does not ship.
//
//go:embed assets/libgcc_s.so.1
var libgccS []byte

const (
	kiroManifestURL  = "https://prod.download.cli.kiro.dev/stable/latest/manifest.json"
	kiroDownloadBase = "https://prod.download.cli.kiro.dev/stable/"

	// installSpaceNeeded: the zip (138 MB) while unpacking + the binary (208 MB) + the old copy during an update.
	installSpaceNeeded = 800 << 20
	// installedSize is what stays on disk (kiro-cli 208 MB + libgcc_s).
	installedSize   = 340 << 20
	maxKiroZipBytes = 512 << 20
)

// installJob is the one install / update that can run at a time; the app polls it.
type installJob struct {
	mu       sync.Mutex
	Kind     string
	Running  bool
	ExitCode *int
	Log      strings.Builder
	Started  time.Time
}

func (j *installJob) logf(format string, a ...interface{}) {
	j.mu.Lock()
	defer j.mu.Unlock()
	fmt.Fprintf(&j.Log, format+"\n", a...)
	if j.Log.Len() > 128<<10 {
		s := j.Log.String()
		j.Log.Reset()
		j.Log.WriteString("…\n" + s[len(s)-64<<10:])
	}
}

func (j *installJob) snapshot() map[string]interface{} {
	j.mu.Lock()
	defer j.mu.Unlock()
	return map[string]interface{}{"kind": j.Kind, "running": j.Running, "exit_code": j.ExitCode, "log": j.Log.String(), "started": j.Started}
}

type manifestPackage struct {
	TargetTriple string `json:"targetTriple"`
	OS           string `json:"os"`
	FileType     string `json:"fileType"`
	Architecture string `json:"architecture"`
	Variant      string `json:"variant"`
	Download     string `json:"download"`
	SHA256       string `json:"sha256"`
	Size         int64  `json:"size"`
}

type kiroManifest struct {
	Version  string            `json:"version"`
	Packages []manifestPackage `json:"packages"`
}

func (m *Manager) glibcDir() string {
	if prefix := m.termuxPrefix(); prefix != "" {
		return filepath.Join(prefix, "glibc")
	}
	return ""
}

// wrapperScript is ~/.local/bin/kiro-cli: it starts the GNU build through the app's glibc loader, with
// libgcc_s.so.1 and the libutil → libc symlink from install root's lib3/.
func (m *Manager) wrapperScript() string {
	glibc := m.glibcDir()
	var fallback string
	if glibc != "" {
		fallback = fmt.Sprintf("G=%q", filepath.Join(glibc, "lib"))
	} else {
		fallback = `G="${PREFIX:-$(dirname "$HOME")/usr}/glibc/lib"`
	}
	return `#!/bin/sh
# AntiGem: starts Kiro CLI's GNU build through the app's glibc loader.
SELF="$0"
while [ -L "$SELF" ]; do
  LINK=$(readlink "$SELF")
  case "$LINK" in /*) SELF="$LINK" ;; *) SELF="$(dirname "$SELF")/$LINK" ;; esac
done
ROOT=$(cd "$(dirname "$SELF")/../share/kiro" 2>/dev/null && pwd)
[ -n "$ROOT" ] || ROOT="$HOME/.local/share/kiro"
if [ -n "$ANTIGEM_GLIBC_DIR" ]; then
  G="$ANTIGEM_GLIBC_DIR/lib"
else
  ` + fallback + `
  if [ ! -x "$G/ld-linux-aarch64.so.1" ]; then
    G="${PREFIX:-$(dirname "$HOME")/usr}/glibc/lib"
  fi
fi
# termux-exec is a bionic library (it needs Android's libc.so): it must not be preloaded into the glibc process.
unset LD_PRELOAD
unset LD_LIBRARY_PATH
exec "$G/ld-linux-aarch64.so.1" --library-path "$ROOT/lib3:$G" "$ROOT/kirocli/bin/kiro-cli" "$@"
`
}

// writeAuxFiles writes lib3/ (libgcc_s + libutil symlink) and the ~/.local/bin/kiro-cli wrapper.
func (m *Manager) writeAuxFiles(j *installJob) error {
	root := m.InstallRoot()
	lib3 := filepath.Join(root, "lib3")
	if err := os.MkdirAll(lib3, 0o755); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(lib3, "libgcc_s.so.1"), libgccS, 0o755); err != nil {
		return err
	}
	// glibc 2.34+ merged libutil into libc; kiro-cli still asks for libutil.so.1
	libc := "libc.so.6"
	if g := m.glibcDir(); g != "" {
		libc = filepath.Join(g, "lib", "libc.so.6")
	}
	link := filepath.Join(lib3, "libutil.so.1")
	_ = os.Remove(link)
	if err := os.Symlink(libc, link); err != nil {
		j.logf("warning: could not link libutil.so.1: %v", err)
	}
	binDir := filepath.Join(m.HomeDir, ".local", "bin")
	if err := os.MkdirAll(binDir, 0o755); err != nil {
		return err
	}
	wrapper := filepath.Join(binDir, "kiro-cli")
	tmp := wrapper + ".tmp"
	if err := os.WriteFile(tmp, []byte(m.wrapperScript()), 0o755); err != nil {
		return err
	}
	if err := os.Rename(tmp, wrapper); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// latestGlibcZip picks the GNU (not musl) aarch64 zip from the manifest.
func latestGlibcZip(mf *kiroManifest) (*manifestPackage, error) {
	arch := "aarch64"
	if runtime.GOARCH == "amd64" {
		arch = "x86_64"
	}
	for i := range mf.Packages {
		p := &mf.Packages[i]
		if p.OS != "linux" || p.FileType != "zip" || p.Architecture != arch {
			continue
		}
		if strings.Contains(p.TargetTriple, "musl") || strings.Contains(p.Download, "musl") {
			continue
		}
		if p.Download == "" || p.SHA256 == "" {
			continue
		}
		return p, nil
	}
	return nil, fmt.Errorf("no GNU Linux %s package in the Kiro manifest (version %s)", arch, mf.Version)
}

// install downloads the latest official GNU build of Kiro CLI and sets up the wrapper. An existing installation
// stays in place until the new binary is complete.
func (m *Manager) install(ctx context.Context, j *installJob) error {
	if m.android() && runtime.GOARCH != "arm64" {
		return fmt.Errorf("Kiro CLI is not supported on Android %s yet (only arm64 phones)", runtime.GOARCH)
	}
	if m.android() && m.glibcDir() == "" {
		return errors.New("the app's glibc runtime is missing: reopen the app to restore it")
	}
	if free := freeBytes(m.InstallRoot()); free > 0 && free < installSpaceNeeded {
		return fmt.Errorf("installing Kiro CLI needs about %.1f GB of free space; %.1f GB are free", float64(installSpaceNeeded)/(1<<30), float64(free)/(1<<30))
	}
	// No overall Client.Timeout: the 131 MB download easily outlasts a fixed deadline on a phone connection. The
	// transport only bounds connection setup / response headers, and the install context bounds the whole job.
	client := &http.Client{Transport: &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		DialContext:           (&net.Dialer{Timeout: 20 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
		TLSHandshakeTimeout:   20 * time.Second,
		ResponseHeaderTimeout: 30 * time.Second,
		IdleConnTimeout:       90 * time.Second,
	}}
	j.logf("Reading the Kiro release manifest…")
	mctx, mcancel := context.WithTimeout(ctx, 60*time.Second)
	req, err := http.NewRequestWithContext(mctx, http.MethodGet, kiroManifestURL, nil)
	if err != nil {
		mcancel()
		return err
	}
	resp, err := client.Do(req)
	if err != nil {
		mcancel()
		return fmt.Errorf("could not reach kiro.dev: %w", err)
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		mcancel()
		return fmt.Errorf("kiro.dev answered %s for the release manifest", resp.Status)
	}
	var mf kiroManifest
	err = json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(&mf)
	resp.Body.Close()
	mcancel()
	if err != nil {
		return fmt.Errorf("unreadable release manifest: %w", err)
	}
	pkg, err := latestGlibcZip(&mf)
	if err != nil {
		return err
	}
	if pkg.Size > maxKiroZipBytes {
		return fmt.Errorf("the Kiro package is unexpectedly large (%d MB)", pkg.Size>>20)
	}
	j.logf("Downloading Kiro CLI %s (%d MB)…", mf.Version, pkg.Size>>20)

	root := m.InstallRoot()
	if err := os.MkdirAll(root, 0o755); err != nil {
		return err
	}
	stage := filepath.Join(root, ".stage")
	_ = os.RemoveAll(stage)
	if err := os.MkdirAll(stage, 0o755); err != nil {
		return err
	}
	defer os.RemoveAll(stage)

	zipPath := filepath.Join(stage, "kirocli.zip")
	url := kiroDownloadBase + strings.TrimPrefix(pkg.Download, "/")
	if err := downloadKiroZip(ctx, client, url, zipPath, pkg.Size, j); err != nil {
		return err
	}
	sum, err := sha256File(zipPath)
	if err != nil {
		return err
	}
	if !strings.EqualFold(sum, pkg.SHA256) {
		_ = os.Remove(zipPath)
		return errors.New("the downloaded Kiro CLI package failed its checksum check")
	}
	j.logf("Unpacking kiro-cli…")
	binDir := filepath.Join(root, "kirocli", "bin")
	if err := os.MkdirAll(binDir, 0o755); err != nil {
		return err
	}
	if err := extractKiroBinary(zipPath, binDir, stage); err != nil {
		return err
	}
	if err := m.writeAuxFiles(j); err != nil {
		return err
	}
	if err := m.cleanOldData(); err != nil {
		j.logf("warning: %v", err)
	}
	if wrapper, err := m.ResolveBinary(); err == nil {
		if v := m.Version(wrapper); v != "" {
			j.logf("Installed Kiro CLI %s (%s)", v, wrapper)
		} else {
			j.logf("Installed Kiro CLI, but `kiro-cli --version` failed")
		}
	}
	j.logf("Done.")
	return nil
}

// downloadKiroZip downloads url to path. When the connection drops, it retries with a Range request and continues
// from the bytes already on disk, so a slow or flaky phone connection can still finish a 131 MB download within the
// install job's overall deadline.
func downloadKiroZip(ctx context.Context, client *http.Client, url, path string, size int64, j *installJob) error {
	const attempts = 8
	var lastErr error
	for attempt := 1; attempt <= attempts; attempt++ {
		if attempt > 1 {
			j.logf("Connection interrupted, resuming download (%d/%d)…", attempt, attempts)
			select {
			case <-ctx.Done():
				return ctx.Err()
			case <-time.After(2 * time.Second):
			}
		}
		var have int64
		if st, err := os.Stat(path); err == nil {
			have = st.Size()
		}
		if size > 0 && have > size {
			_ = os.Remove(path)
			have = 0
		}
		if size > 0 && have == size {
			return nil
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return err
		}
		if have > 0 {
			req.Header.Set("Range", fmt.Sprintf("bytes=%d-", have))
		}
		resp, err := client.Do(req)
		if err != nil {
			lastErr = err
			continue
		}
		if resp.StatusCode == http.StatusRequestedRangeNotSatisfiable && size > 0 && have >= size {
			resp.Body.Close()
			return nil
		}
		if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusPartialContent {
			resp.Body.Close()
			return fmt.Errorf("download failed: kiro.dev answered %s", resp.Status)
		}
		flags := os.O_CREATE | os.O_WRONLY
		if resp.StatusCode == http.StatusPartialContent && have > 0 {
			flags |= os.O_APPEND
		} else {
			flags |= os.O_TRUNC
			have = 0
		}
		f, err := os.OpenFile(path, flags, 0o600)
		if err != nil {
			resp.Body.Close()
			return err
		}
		written := have
		lastLog := (written / (32 << 20)) * (32 << 20)
		buf := make([]byte, 256<<10)
		lastErr = nil
		for {
			n, rerr := resp.Body.Read(buf)
			if n > 0 {
				if _, werr := f.Write(buf[:n]); werr != nil {
					f.Close()
					resp.Body.Close()
					return werr
				}
				written += int64(n)
				if written > maxKiroZipBytes {
					f.Close()
					resp.Body.Close()
					return errors.New("download is larger than expected")
				}
				if written-lastLog >= 32<<20 {
					lastLog = written
					if size > 0 {
						j.logf("  %d / %d MB", written>>20, size>>20)
					} else {
						j.logf("  %d MB", written>>20)
					}
				}
			}
			if rerr == io.EOF {
				break
			}
			if rerr != nil {
				lastErr = rerr
				break
			}
		}
		resp.Body.Close()
		if cerr := f.Close(); cerr != nil {
			return cerr
		}
		if size > 0 && written < size {
			if lastErr == nil {
				lastErr = fmt.Errorf("download stopped after %d of %d MB", written>>20, size>>20)
			}
			continue
		}
		return nil
	}
	if lastErr == nil {
		lastErr = errors.New("download failed")
	}
	return fmt.Errorf("download failed after %d attempts: %w", attempts, lastErr)
}

func sha256File(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// extractKiroBinary copies kirocli/bin/kiro-cli out of the official zip to binDir/kiro-cli (via a temp file + rename).
func extractKiroBinary(zipPath, binDir, stage string) error {
	zr, err := zip.OpenReader(zipPath)
	if err != nil {
		return fmt.Errorf("unreadable zip: %w", err)
	}
	defer zr.Close()
	var member *zip.File
	for _, f := range zr.File {
		name := strings.TrimPrefix(filepath.ToSlash(f.Name), "./")
		if name == "kirocli/bin/kiro-cli" || strings.HasSuffix(name, "/bin/kiro-cli") {
			member = f
			break
		}
	}
	if member == nil {
		return errors.New("the Kiro package has no kirocli/bin/kiro-cli")
	}
	rc, err := member.Open()
	if err != nil {
		return err
	}
	defer rc.Close()
	tmp := filepath.Join(stage, "kiro-cli.new")
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o755)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, rc); err != nil {
		out.Close()
		return err
	}
	if err := out.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmp, filepath.Join(binDir, "kiro-cli")); err != nil {
		// stage may be on the same filesystem; fall back to copying
		if cerr := copyFile(tmp, filepath.Join(binDir, "kiro-cli"), 0o755); cerr != nil {
			return cerr
		}
	}
	return nil
}

func copyFile(src, dst string, mode os.FileMode) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := dst + ".tmp"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, mode)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		out.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return os.Rename(tmp, dst)
}

// cleanOldData removes what old Kiro CLI versions leave behind (update caches) — left as a hook for now.
func (m *Manager) cleanOldData() error { return nil }

// android reports whether the bridge runs on Android (Termux environment).
func (m *Manager) android() bool {
	return runtime.GOOS == "android" || (m.termuxPrefix() != "" && fileExists(filepath.Join(m.termuxPrefix(), "glibc", "lib", "ld-linux-aarch64.so.1")))
}

func fileExists(p string) bool {
	_, err := os.Stat(p)
	return err == nil
}

// handleInstall: GET /api/kiro/cli/job; POST /api/kiro/cli/install.
func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if r.Method == http.MethodGet {
		m.jobMu.Lock()
		job := m.job
		m.jobMu.Unlock()
		var snap interface{}
		if job != nil {
			snap = job.snapshot()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": snap})
		return
	}
	if r.Method != http.MethodPost || action != "install" {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown cli action"})
		return
	}
	if m.BinPath != "" {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "the bridge uses the kiro-cli given with --kiro-bin; update that installation yourself"})
		return
	}
	nj := &installJob{Kind: action, Running: true, Started: time.Now()}
	m.jobMu.Lock()
	if m.job != nil {
		m.job.mu.Lock()
		running := m.job.Running
		m.job.mu.Unlock()
		if running {
			m.jobMu.Unlock()
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "an install is already running"})
			return
		}
	}
	m.job = nj
	m.jobMu.Unlock()
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 45*time.Minute)
		defer cancel()
		code := 0
		if err := m.install(ctx, nj); err != nil {
			nj.logf("Error: %v", err)
			code = 1
		}
		nj.mu.Lock()
		nj.Running = false
		nj.ExitCode = &code
		nj.mu.Unlock()
		// a start that failed because kiro-cli was missing is stale now
		m.mu.Lock()
		if errors.Is(m.startErr, errNotInstalled) {
			m.startErr = nil
		}
		m.mu.Unlock()
		m.broadcastState("installed", "")
	}()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": nj.snapshot()})
}
