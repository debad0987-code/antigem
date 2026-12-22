package kiro

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/creack/pty"
)

const (
	// authTTL: how long a `kiro-cli whoami` answer stays fresh in /api/kiro/status.
	authTTL = 60 * time.Second
	// loginTimeout: how long a device-code login may wait for the browser.
	loginTimeout = 15 * time.Minute
)

var (
	ansiRe      = regexp.MustCompile(`\x1b\[[0-9;?]*[A-Za-z]|\x1b\][^\x07]*\x07`)
	codeRe      = regexp.MustCompile(`(?i)code:\s*([A-Z0-9]{4}-[A-Z0-9]{4})`)
	codeParamRe = regexp.MustCompile(`[?&]user_code=([A-Z0-9]{4}-[A-Z0-9]{4})`)
	urlRe       = regexp.MustCompile(`(https?://[^\s]+)`)
)

// LoginJob is the device-code login the bridge runs for the app.
type LoginJob struct {
	mu       sync.Mutex
	Running  bool
	Provider string
	Code     string
	URL      string
	Error    string
	Log      strings.Builder
	ExitCode *int
	Started  time.Time
}

func (j *LoginJob) logText(s string) {
	j.mu.Lock()
	defer j.mu.Unlock()
	j.Log.WriteString(s)
	if j.Log.Len() > 32<<10 {
		v := j.Log.String()
		j.Log.Reset()
		j.Log.WriteString(v[len(v)-16<<10:])
	}
}

func (j *LoginJob) snapshot() map[string]interface{} {
	j.mu.Lock()
	defer j.mu.Unlock()
	return map[string]interface{}{
		"running":   j.Running,
		"provider":  j.Provider,
		"code":      j.Code,
		"url":       j.URL,
		"error":     j.Error,
		"log":       j.Log.String(),
		"exit_code": j.ExitCode,
		"started":   j.Started,
	}
}

// AuthInfo is the cached `kiro-cli whoami` answer.
func (m *Manager) AuthInfo() map[string]interface{} {
	m.whoamiMu.Lock()
	defer m.whoamiMu.Unlock()
	return map[string]interface{}{
		"logged_in":    m.whoamiOK,
		"account":      m.whoamiText,
		"auth_checked": !m.whoamiAt.IsZero(),
		"auth_at":      m.whoamiAt,
	}
}

// applyWhoami parses `kiro-cli whoami` output.
func (m *Manager) applyWhoami(out string, ok bool) {
	lines := make([]string, 0, 4)
	for _, l := range strings.Split(strings.ReplaceAll(out, "\r", "\n"), "\n") {
		l = strings.TrimSpace(l)
		if l != "" {
			lines = append(lines, l)
		}
	}
	text := strings.Join(lines, " · ")
	if r := []rune(text); len(r) > 400 {
		text = string(r[:400]) + "…"
	}
	lower := strings.ToLower(out)
	logged := ok && strings.TrimSpace(out) != "" && !strings.Contains(lower, "not logged in") && !strings.Contains(lower, "failed to")
	m.whoamiMu.Lock()
	m.whoamiAt = time.Now()
	m.whoamiText = text
	m.whoamiOK = logged
	m.whoamiMu.Unlock()
}

// refreshWhoamiAsync runs `kiro-cli whoami` once in the background; callers get the cached answer.
func (m *Manager) refreshWhoamiAsync() {
	m.whoamiMu.Lock()
	if m.whoamiBusy {
		m.whoamiMu.Unlock()
		return
	}
	m.whoamiBusy = true
	m.whoamiMu.Unlock()
	go func() {
		defer func() {
			m.whoamiMu.Lock()
			m.whoamiBusy = false
			m.whoamiMu.Unlock()
		}()
		bin, err := m.ResolveBinary()
		if err != nil {
			return
		}
		ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
		defer cancel()
		out, err := m.command(ctx, bin, "whoami").CombinedOutput()
		if ctx.Err() != nil && len(out) == 0 {
			// slow network: keep what we knew, try again after the TTL
			m.whoamiMu.Lock()
			m.whoamiAt = time.Now()
			m.whoamiMu.Unlock()
			return
		}
		m.applyWhoami(string(out), err == nil)
	}()
}

func (m *Manager) handleAuth(w http.ResponseWriter, r *http.Request) {
	if _, err := m.ResolveBinary(); err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error(), "logged_in": false, "auth_checked": false})
		return
	}
	info := m.AuthInfo()
	info["success"] = true
	if !info["auth_checked"].(bool) {
		m.refreshWhoamiAsync()
	}
	writeJSON(w, http.StatusOK, info)
}

// loginProvider normalizes the account type: "google"/"github" use that social login, anything else is the free
// Builder ID plan.
func loginProvider(provider string) string {
	switch strings.ToLower(strings.TrimSpace(provider)) {
	case "google":
		return "google"
	case "github":
		return "github"
	default:
		return "builder"
	}
}

// startLogin begins a device-code login (if one is not already running) and returns its job. The provider picks the
// Kiro account: a social login (the one a paid subscription usually uses) or the free Builder ID.
func (m *Manager) startLogin(provider string) (map[string]interface{}, error) {
	bin, err := m.ResolveBinary()
	if err != nil {
		return nil, err
	}
	provider = loginProvider(provider)
	m.loginMu.Lock()
	defer m.loginMu.Unlock()
	if m.loginJob != nil {
		m.loginJob.mu.Lock()
		running := m.loginJob.Running
		m.loginJob.mu.Unlock()
		if running {
			return m.loginJob.snapshot(), nil
		}
	}
	job := &LoginJob{Running: true, Provider: provider, Started: time.Now()}
	m.loginJob = job
	go m.runLogin(bin, provider, job)
	return job.snapshot(), nil
}

// readableLoginChunk strips terminal control sequences and spinner frames from one pty read.
func readableLoginChunk(raw []byte) string {
	cleaned := ansiRe.ReplaceAllString(string(raw), "")
	parts := strings.FieldsFunc(cleaned, func(r rune) bool { return r == '\r' || r == '\n' })
	keep := make([]string, 0, len(parts))
	for _, p := range parts {
		p = strings.TrimSpace(p)
		if p == "" || strings.Contains(p, "Logging in") {
			continue
		}
		// braille spinner frames (⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏) and progress bars
		if strings.Trim(p, "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏█▀▄▁▂▃▅▆▇ ") == "" {
			continue
		}
		keep = append(keep, p)
	}
	if len(keep) == 0 {
		return ""
	}
	return strings.Join(keep, "\n") + "\n"
}

func (m *Manager) runLogin(bin, provider string, job *LoginJob) {
	ctx, cancel := context.WithTimeout(context.Background(), loginTimeout)
	defer cancel()
	args := []string{"login", "--use-device-flow", "--license", "free"}
	if provider == "google" || provider == "github" {
		args = []string{"login", "--use-device-flow", "--social", provider}
	}
	cmd := m.command(ctx, bin, args...)
	cmd.Dir = m.HomeDir
	ptmx, err := pty.Start(cmd)
	if err != nil {
		job.mu.Lock()
		job.Running = false
		job.Error = "starting kiro-cli login: " + err.Error()
		code := 1
		job.ExitCode = &code
		job.mu.Unlock()
		return
	}
	waitDone := make(chan error, 1)
	go func() { waitDone <- cmd.Wait() }()
	readDone := make(chan struct{})
	menuSent := false
	go func() {
		defer close(readDone)
		buf := make([]byte, 4096)
		var acc []byte
		for {
			n, rerr := ptmx.Read(buf)
			if n > 0 {
				acc = append(acc, buf[:n]...)
				if len(acc) > 128<<10 {
					acc = acc[len(acc)-64<<10:]
				}
				cleaned := ansiRe.ReplaceAllString(string(acc), "")
				job.mu.Lock()
				if job.Code == "" {
					if mm := codeRe.FindStringSubmatch(cleaned); mm != nil {
						job.Code = mm[1]
					}
				}
				if job.URL == "" {
					if mm := urlRe.FindStringSubmatch(cleaned); mm != nil {
						job.URL = strings.TrimRight(mm[1], ".,;)")
						if job.Code == "" {
							if cm := codeParamRe.FindStringSubmatch(job.URL); cm != nil {
								job.Code = cm[1]
							}
						}
					}
				}
				job.mu.Unlock()
				// Google / GitHub logins first show an arrow-key menu (Builder ID is preselected): pick the provider.
				if (provider == "google" || provider == "github") && !menuSent && strings.Contains(cleaned, "Select login method") {
					menuSent = true
					keys := "\x1b[B\r"
					if provider == "github" {
						keys = "\x1b[B\x1b[B\r"
					}
					_, _ = ptmx.Write([]byte(keys))
				}
				if text := readableLoginChunk(buf[:n]); text != "" {
					job.logText(text)
				}
			}
			if rerr != nil {
				return
			}
		}
	}()
	var werr error
	select {
	case werr = <-waitDone:
	case <-ctx.Done():
		_ = cmd.Process.Kill()
		werr = <-waitDone
	}
	_ = ptmx.Close()
	<-readDone

	job.mu.Lock()
	job.Running = false
	code := 0
	if werr != nil || ctx.Err() != nil {
		code = 1
	}
	job.ExitCode = &code
	if code != 0 {
		if ctx.Err() == context.DeadlineExceeded {
			job.Error = "the login code expired: start again"
		} else if msg := strings.TrimSpace(job.Log.String()); msg != "" {
			if lines := strings.Split(msg, "\n"); len(lines) > 0 {
				last := strings.TrimSpace(lines[len(lines)-1])
				if last != "" {
					msg = last
				}
			}
			job.Error = msg
		} else if werr != nil {
			job.Error = "kiro-cli login: " + strings.TrimSpace(ansiRe.ReplaceAllString(werr.Error(), ""))
		}
	}
	job.mu.Unlock()

	if code == 0 {
		// a running acp process still has the old credentials: stop it so the next chat starts logged in
		m.Stop()
		m.whoamiMu.Lock()
		m.whoamiOK = true
		m.whoamiText = "Logged in"
		m.whoamiAt = time.Now()
		m.whoamiMu.Unlock()
		m.refreshWhoamiAsync()
		m.broadcastState("login", "")
	}
}

func (m *Manager) handleLoginStart(w http.ResponseWriter, r *http.Request) {
	provider := r.URL.Query().Get("provider")
	if r.Body != nil {
		var body struct {
			Provider string `json:"provider"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 4<<10)).Decode(&body); err == nil && body.Provider != "" {
			provider = body.Provider
		}
	}
	snap, err := m.startLogin(provider)
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": snap})
}

func (m *Manager) handleLoginJob(w http.ResponseWriter, r *http.Request) {
	m.loginMu.Lock()
	job := m.loginJob
	m.loginMu.Unlock()
	var snap interface{}
	if job != nil {
		snap = job.snapshot()
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": snap})
}

func (m *Manager) handleLogout(w http.ResponseWriter, r *http.Request) {
	bin, err := m.ResolveBinary()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	m.Stop()
	ctx, cancel := context.WithTimeout(context.Background(), 40*time.Second)
	defer cancel()
	out, lerr := m.command(ctx, bin, "logout").CombinedOutput()
	text := strings.TrimSpace(ansiRe.ReplaceAllString(string(out), ""))
	m.whoamiMu.Lock()
	m.whoamiOK = false
	m.whoamiText = ""
	m.whoamiAt = time.Now()
	m.whoamiMu.Unlock()
	if lerr != nil && strings.Contains(strings.ToLower(text), "not logged in") {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "message": text})
		return
	}
	if lerr != nil {
		msg := text
		if msg == "" {
			msg = lerr.Error()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": msg})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "message": text})
}
