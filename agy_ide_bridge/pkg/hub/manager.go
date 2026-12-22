package hub

import (
	"bufio"
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"gemini-server/pkg/config"
	"gemini-server/pkg/procgroup"
	"gemini-server/pkg/security"
)

var (
	loginURLRegex   = regexp.MustCompile(`https://accounts\.google\.com/[^\s"'<>]+`)
	csrfJSONPattern = regexp.MustCompile(`"csrfToken":\s*"([^"]+)"`)
	csrfHTMLPattern = regexp.MustCompile(`(?i)(?:csrf[_-]?token|csrfToken)["']?\s*[:=]\s*["']([^"']+)["']`)
)

const (
	HubStatusIdle     = "idle"
	HubStatusStarting = "starting"
	HubStatusOnline   = "online"
	HubStatusError    = "error"
	HubStatusStopped  = "stopped"
)

// While agy is not installed (HubManager.agyMissing) the monitor looks for agy every agyMissingCheckInterval and, every
// agyMissingProbeEvery checks, at the hub port too (a hub someone started by hand). A new agy is started only once its
// files were not written for agyInstallSettle, so an install still writing them is not started half-done.
const (
	agyMissingCheckInterval = 5 * time.Second
	agyMissingProbeEvery    = 3
	agyInstallSettle        = 5 * time.Second
)

// Require consecutive failures before withdrawing readiness. A busy host can miss a probe.
const hubOfflineProbes = 3

// HubManager supervises the background `agy --hub` process on port 1235.
type HubManager struct {
	// Headless owns only its child, with no interactive output or implicit extra roots.
	Headless bool
	// NoPatch (--no-agy-patch): leave the agy binary untouched (desktop / VS Code). The hub then keeps agy's standard
	// x-codeium-csrf-token header, and the bridge's own calls to it use that header too.
	NoPatch bool
	// BlockTelemetry (--no-telemetry) blocks Clearcut uploads from hubs launched by this manager.
	BlockTelemetry bool

	// Only configured by the phone's private socket. Never part of the bridge environment or status.
	geminiKey       string
	providerPending bool

	HubPort        string
	WorkspaceDir   string
	AppDataDir     string
	AgyBinPath     string
	SecurityToken  string
	OnLoginURL     func(url string)
	OnStatusChange func(status string, csrfToken string, errorMsg string, logs []string)
	// Disabled: Antigravity is turned off in the app (--no-hub). The hub port is never probed and the hub never
	// started; set before the manager is used and not changed afterwards.
	Disabled bool

	cmd         *exec.Cmd
	stdinPipe   io.WriteCloser
	cancel      context.CancelFunc
	status      string
	csrfToken   string
	lastError   string
	isRunning   bool
	isExternal  bool
	processDone chan struct{}
	monitorStop chan struct{}
	recentLogs  []string
	// agyMissing: the last Start found no agy to run (not installed yet). The monitor then watches for agy to appear
	// instead of probing the hub port every second, and starts the hub once it is there.
	agyMissing bool
	// stopping: Stop is ending the hub this manager started, so its exit ("signal: killed") is a stop, not an error
	stopping bool
	// for the app's diagnostics after a failed call: when this hub process started, how the last one ended, and
	// what a crash printed (kept apart from recentLogs, whose 50 lines a long goroutine dump would fill)
	startedAt    time.Time
	lastExitAt   time.Time
	lastExitErr  string
	crashLines   []string
	crashCapture int
	restartMu    sync.Mutex
	mu           sync.Mutex
	// agyBinShadow mirrors AgyBinPath so the status endpoints never wait for mu
	agyBinShadow atomic.Value
}

// FindAllAgyBinaries discovers all existing AGY binaries in candidate paths and PATH.
func FindAllAgyBinaries() []string {
	home, _ := os.UserHomeDir()
	var rawCandidates []string
	if home != "" {
		rawCandidates = append(rawCandidates,
			filepath.Join(home, ".local", "bin", agyFileName()),
			filepath.Join(home, ".gemini", "bin", agyFileName()),
			filepath.Join(home, ".antigravity", "bin", agyFileName()),
			filepath.Join(home, "usr", "bin", agyFileName()),
			filepath.Join(home, "..", "usr", "bin", agyFileName()),
		)
	}
	if prefix := os.Getenv("PREFIX"); prefix != "" {
		rawCandidates = append(rawCandidates, filepath.Join(prefix, "bin", agyFileName()))
	}
	if p := config.SafeLookPath("agy"); p != "" {
		rawCandidates = append(rawCandidates, p)
	}

	seen := make(map[string]bool)
	var results []string

	for _, c := range rawCandidates {
		if c == "" {
			continue
		}
		absPath, err := filepath.Abs(c)
		if err != nil {
			absPath = c
		}
		absPath = filepath.Clean(absPath)
		if seen[absPath] {
			continue
		}
		if fi, err := os.Stat(absPath); err == nil && !fi.IsDir() {
			seen[absPath] = true
			results = append(results, absPath)
		}
	}
	return results
}

// ResolveAgyBinaryInteractive resolves the AGY binary path. If customPath is provided, it validates existence.
// If multiple binaries are found, it prompts interactively (or defaults to top priority if forceAuto).
func ResolveAgyBinaryInteractive(customPath string, forceAuto bool) (string, error) {
	if customPath != "" {
		expanded := config.ExpandHome(customPath)
		cleanPath, err := filepath.Abs(expanded)
		if err != nil {
			cleanPath = expanded
		}
		cleanPath = filepath.Clean(cleanPath)
		if fi, err := os.Stat(cleanPath); err != nil || fi.IsDir() {
			return "", fmt.Errorf("specified AGY binary not found at '%s' (resolved: '%s')", customPath, cleanPath)
		}
		return cleanPath, nil
	}

	bins := FindAllAgyBinaries()
	if len(bins) == 0 {
		return "", errors.New("no AGY binary found in ~/.local/bin, ~/.gemini/bin, ~/.antigravity/bin, ~/usr/bin, ~/../usr/bin, or PATH")
	}

	if len(bins) == 1 || forceAuto {
		return bins[0], nil
	}

	// Interactive selection
	fmt.Println("\n \033[1;33m⚡ Multiple AGY binaries detected:\033[0m")
	for idx, b := range bins {
		fmt.Printf("   \033[1m[%d]\033[0m %s\n", idx+1, b)
	}
	fmt.Printf(" \033[1;36m? Select AGY binary to run [1-%d] (default: 1): \033[0m", len(bins))

	reader := bufio.NewReader(os.Stdin)
	input, err := reader.ReadString('\n')
	if err != nil {
		return bins[0], nil
	}
	trimmed := strings.TrimSpace(input)
	if trimmed == "" {
		return bins[0], nil
	}
	choice, err := strconv.Atoi(trimmed)
	if err != nil || choice < 1 || choice > len(bins) {
		fmt.Printf(" \033[33mℹ Invalid selection '%s'. Defaulting to [1] %s\033[0m\n", trimmed, bins[0])
		return bins[0], nil
	}
	return bins[choice-1], nil
}

// ExpandAgyPath turns a configured agy path (`~/...`, relative) into the absolute path the hub uses, whether or not
// the file exists yet.
func ExpandAgyPath(p string) string {
	expanded := config.ExpandHome(strings.TrimSpace(p))
	if abs, err := filepath.Abs(expanded); err == nil {
		expanded = abs
	}
	return filepath.Clean(expanded)
}

// InstallerAgyPath is where Google's installer (antigravity.google/cli/install.sh) puts agy: ~/.local/bin/agy.
func InstallerAgyPath() string {
	home, _ := os.UserHomeDir()
	return filepath.Join(home, ".local", "bin", agyFileName())
}

// DataDirName is the hub's app data folder name under ~/.gemini: antigravity-cli (the app's), or the one --agy-data-dir
// chose (the VS Code extension: antigravity-ide or antigravity, the folders of Google's own editors).
func (m *HubManager) DataDirName() string {
	if m.AppDataDir == "" {
		return "antigravity-cli"
	}
	return filepath.Base(m.AppDataDir)
}

// OnlyOwnHub (desktop, --no-agy-patch): a hub that ignores SIGTERM is ended through its own process group only, never
// by matching every `agy --hub` on the machine (the user's own agy, or a phone's server-mode bridge, may run one).
var OnlyOwnHub bool

// agyFileName is agy's file name on this OS (agy.exe on Windows).
func agyFileName() string {
	if runtime.GOOS == "windows" {
		return "agy.exe"
	}
	return "agy"
}

// ResolveAgyBinary is the default non-interactive fallback.
func ResolveAgyBinary() string {
	bins := FindAllAgyBinaries()
	if len(bins) > 0 {
		return bins[0]
	}
	return "agy"
}

// ResolvePatchTarget determines the target binary for CSRF header patching.
// If the selected binary is < 10 MB (wrapper script), it checks for agy.va39 in the same directory.
func ResolvePatchTarget(binPath string) string {
	if binPath == "" {
		return ""
	}
	fi, err := os.Stat(binPath)
	if err == nil && fi.Size() >= 10*1024*1024 {
		return binPath
	}

	// If < 10 MB, search in same directory for agy.va39
	dir := filepath.Dir(binPath)
	companion := filepath.Join(dir, "agy.va39")
	if fi2, err2 := os.Stat(companion); err2 == nil && !fi2.IsDir() && fi2.Size() >= 10*1024*1024 {
		return companion
	}

	return binPath
}

// NewHubManager initializes a supervisor for AGY Hub.
func NewHubManager(hubPort, workspaceDir, appDataDir, securityToken, agyBinPath string) *HubManager {
	if hubPort == "" {
		hubPort = "1235"
	}
	m := &HubManager{
		HubPort:       hubPort,
		WorkspaceDir:  workspaceDir,
		AppDataDir:    appDataDir,
		SecurityToken: securityToken,
		AgyBinPath:    agyBinPath,
		status:        HubStatusIdle,
		recentLogs:    make([]string, 0, 50),
		monitorStop:   make(chan struct{}),
	}
	m.agyBinShadow.Store(agyBinPath)
	return m
}

// isHubReady probes if port 1235 is active and accepting connections, logging probe details for debugging
func (m *HubManager) isHubReady() bool {
	if m.Disabled {
		return false
	}
	start := time.Now()
	conn, err := net.DialTimeout("tcp", "127.0.0.1:"+m.HubPort, 400*time.Millisecond)
	elapsed := time.Since(start)

	if err != nil {
		log.Printf("\033[90m[Hub Probe] 127.0.0.1:%s -> Not connected (%v in %v) | Assumed state: offline\033[0m", m.HubPort, err, elapsed)
		return false
	}
	_ = conn.Close()

	log.Printf("\033[32m[Hub Probe] 127.0.0.1:%s -> TCP Connected OK in %v | Assumed state: ONLINE\033[0m", m.HubPort, elapsed)
	return true
}

// hubPortOpen is isHubReady without the log line, for the occasional check while agy is not installed.
func (m *HubManager) hubPortOpen() bool {
	if m.Disabled {
		return false
	}
	conn, err := net.DialTimeout("tcp", "127.0.0.1:"+m.HubPort, 400*time.Millisecond)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}

// agyFilesSettled reports whether agy at path (on Android x86_64 also the Linux build behind its launcher, like Start
// checks) is there and was not written for agyInstallSettle.
func agyFilesSettled(path string) bool {
	files := []string{path}
	if UsesAgyLinuxBuild() {
		files = append(files, AgyLinuxBinary(path))
	}
	for _, f := range files {
		fi, err := os.Stat(f)
		if err != nil || fi.IsDir() || fi.Size() == 0 || time.Since(fi.ModTime()) < agyInstallSettle {
			return false
		}
	}
	return true
}

// startIfAgyInstalled starts the hub when agy, missing at the last Start, is there now: installed from a terminal or
// copied by hand (the app's Install starts the hub itself; Start skips a hub that is already starting). Reports whether
// it started it.
func (m *HubManager) startIfAgyInstalled() bool {
	m.mu.Lock()
	path := m.AgyBinPath
	m.mu.Unlock()
	if path == "" {
		// a bridge started by hand that found no agy at all: look where agy gets installed
		bins := FindAllAgyBinaries()
		if len(bins) == 0 {
			return false
		}
		path = bins[0]
	}
	if !agyFilesSettled(path) {
		return false
	}
	if path != m.GetAgyBin() {
		m.SetAgyBin(path)
	}
	m.mu.Lock()
	m.agyMissing = false
	m.mu.Unlock()
	log.Printf("\033[1;32m[Hub Monitor]\033[0m agy is installed now (%s): starting the AGY Hub", path)
	go func() {
		if err := m.Start(); err != nil {
			log.Printf("\033[1;31m[Hub Monitor]\033[0m Could not start the AGY Hub: %v", err)
		}
	}()
	return true
}

// FetchCsrfToken attempts to retrieve the active CSRF token directly from the Hub root endpoint.
func (m *HubManager) FetchCsrfToken() string {
	url := fmt.Sprintf("http://127.0.0.1:%s/", m.HubPort)
	client := &http.Client{
		Timeout: 1 * time.Second,
	}
	req, err := http.NewRequest(http.MethodGet, url, nil)
	if err != nil {
		log.Printf("[FetchCsrfToken] NewRequest error: %v", err)
		return ""
	}
	req.Header.Set("User-Agent", "antiGem-Go-Supervisor")

	resp, err := client.Do(req)
	if err != nil {
		log.Printf("[FetchCsrfToken] GET %s error: %v", url, err)
		return ""
	}
	defer resp.Body.Close()

	if headerToken := strings.TrimSpace(resp.Header.Get("x-codeium-csrf-token")); headerToken != "" {
		log.Printf("[FetchCsrfToken] Found token in header: %s", security.MaskSecret(headerToken))
		return headerToken
	}

	bodyBytes, err := io.ReadAll(io.LimitReader(resp.Body, 128*1024))
	if err != nil {
		log.Printf("[FetchCsrfToken] Read body error: %v", err)
		return ""
	}
	bodyStr := string(bodyBytes)

	if match := csrfJSONPattern.FindStringSubmatch(bodyStr); len(match) > 1 {
		token := strings.TrimSpace(match[1])
		if token != "" {
			log.Printf("[FetchCsrfToken] Extracted token via JSON pattern: %s", security.MaskSecret(token))
			return token
		}
	}

	if match := csrfHTMLPattern.FindStringSubmatch(bodyStr); len(match) > 1 {
		token := strings.TrimSpace(match[1])
		if token != "" {
			log.Printf("[FetchCsrfToken] Extracted token via HTML pattern: %s", security.MaskSecret(token))
			return token
		}
	}

	log.Printf("[FetchCsrfToken] No CSRF token matched in body (%d bytes)", len(bodyStr))
	return ""
}

// Running reports availability without copying credentials, logs or errors.
func (m *HubManager) Running() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.status == HubStatusOnline
}

// GetStatusInfo returns the current status, csrf token, last error, and captured logs.
func (m *HubManager) GetStatusInfo() (string, string, string, []string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	logsCopy := make([]string, len(m.recentLogs))
	copy(logsCopy, m.recentLogs)
	return m.status, m.csrfToken, m.lastError, logsCopy
}

// SetStopped reports the hub as stopped (used when Antigravity is turned off).
func (m *HubManager) SetStopped() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.status = HubStatusStopped
}

func (m *HubManager) setStatus(status string, errorMsg string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.setStatusLocked(status, errorMsg)
}

func (m *HubManager) setStatusLocked(status string, errorMsg string) {
	oldStatus := m.status
	m.status = status
	m.lastError = errorMsg
	if status == HubStatusStopped || status == HubStatusError || status == HubStatusIdle {
		m.csrfToken = ""
	}
	csrfToken := m.csrfToken
	cb := m.OnStatusChange
	logsCopy := make([]string, len(m.recentLogs))
	copy(logsCopy, m.recentLogs)

	log.Printf("\033[1;36m[Hub State Update]\033[0m Transition: '%s' -> '%s' (csrf: %t, err: '%s')", oldStatus, status, csrfToken != "", errorMsg)

	if cb != nil {
		go cb(status, csrfToken, errorMsg, logsCopy)
	}
}

// ownHubAliveLocked reports whether the agy --hub this manager started is still running (its exit is reported by
// Start's supervisor goroutine). Call with mu held.
func (m *HubManager) ownHubAliveLocked() bool {
	if m.cmd == nil || m.isExternal || m.processDone == nil {
		return false
	}
	select {
	case <-m.processDone:
		return false
	default:
		return true
	}
}

// A failed readiness probe says nothing about whether our child exited. Keep
// polling for readiness while the supervisor waits for the actual exit.
func (m *HubManager) markUnreachableLocked(ownAlive bool) {
	m.isRunning = ownAlive
	m.csrfToken = ""
	if ownAlive {
		m.setStatusLocked(HubStatusStarting, "")
	} else {
		m.setStatusLocked(HubStatusStopped, "")
	}
	log.Printf("[Hub Monitor] AGY Hub port %s unreachable (status: %s)", m.HubPort, m.status)
}

// StartContinuousMonitor actively checks AGY Hub state in the background and broadcasts updates.
// When online and CSRF token is present, it checks every 10 seconds; when offline, starting, or missing CSRF token, it checks every 1 second.
// While agy is not installed it looks for agy every 5 seconds instead (and starts the hub when it appears), checking the
// hub port only every 15 seconds and without a log line.
// The hub this manager is starting is not reported stopped while its port is still closed (agy takes a few seconds to
// open it), and an online hub only after hubOfflineProbes refused checks in a row.
func (m *HubManager) StartContinuousMonitor() {
	go func() {
		missingTicks := 0
		failedProbes := 0
		for {
			interval := 1 * time.Second
			m.mu.Lock()
			missing := m.agyMissing
			if m.status == HubStatusOnline && m.csrfToken != "" && failedProbes == 0 {
				interval = 10 * time.Second
			} else if missing {
				interval = agyMissingCheckInterval
			}
			m.mu.Unlock()

			select {
			case <-m.monitorStop:
				return
			case <-time.After(interval):
				var active bool
				if missing {
					missingTicks++
					if m.startIfAgyInstalled() {
						missingTicks = 0
						continue
					}
					// a hub started by hand (another agy) is still picked up, now and then
					if missingTicks%agyMissingProbeEvery != 0 {
						continue
					}
					active = m.hubPortOpen()
				} else {
					missingTicks = 0
					active = m.isHubReady()
				}
				m.mu.Lock()
				currentStatus := m.status
				if active {
					failedProbes = 0
					m.agyMissing = false
					tokenAcquired := false
					if m.csrfToken == "" {
						m.mu.Unlock()
						tok := m.FetchCsrfToken()
						m.mu.Lock()
						if tok != "" {
							m.csrfToken = tok
							tokenAcquired = true
						}
					}
					if currentStatus != HubStatusOnline || tokenAcquired {
						m.isRunning = true
						m.setStatusLocked(HubStatusOnline, "")
						log.Printf("\033[1;32m[Hub Monitor]\033[0m ✅ AGY Hub detected ONLINE on http://127.0.0.1:%s (CSRF token present: %t)", m.HubPort, m.csrfToken != "")
					}
				} else {
					ownAlive := m.ownHubAliveLocked()
					switch {
					case currentStatus == HubStatusStarting && ownAlive:
						// our agy is still starting: its port opens when it is ready (an exit is reported right away)
						failedProbes = 0
					case currentStatus == HubStatusOnline && failedProbes+1 < hubOfflineProbes:
						failedProbes++
					case currentStatus == HubStatusOnline || currentStatus == HubStatusStarting:
						failedProbes = 0
						m.markUnreachableLocked(ownAlive)
					default:
						failedProbes = 0
					}
				}
				m.mu.Unlock()
			}
		}
	}()
}

// GetAgyBin returns the agy binary the hub uses ("" if none was found yet).
func (m *HubManager) GetAgyBin() string {
	if v, ok := m.agyBinShadow.Load().(string); ok {
		return v
	}
	return ""
}

// SetAgyBin sets the agy binary to use (for example right after it was installed).
func (m *HubManager) SetAgyBin(path string) {
	m.agyBinShadow.Store(path)
	m.mu.Lock()
	m.AgyBinPath = path
	m.mu.Unlock()
}

// IsPortActive checks if the hub port is currently listening.
func (m *HubManager) IsPortActive() bool {
	return m.isHubReady()
}

// IsRunning reports whether the hub process is active.
func (m *HubManager) IsRunning() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.isRunning || (!m.Headless && m.isHubReady())
}

// Start launches agy --hub with interactive feedback, a spinner, and non-blocking update bypass.
func (m *HubManager) Start() error {
	return m.start(false)
}

// RecoverExited retries only an unexpected exit of our own child. The app may have
// observed an old status, so recheck under the same lock that launches the process.
func (m *HubManager) RecoverExited() error {
	return m.start(true)
}

func (m *HubManager) canRecoverLocked() bool {
	return (m.status == HubStatusError || m.status == HubStatusStopped) &&
		!m.stopping && !m.providerPending && !m.agyMissing && !m.isExternal && !m.isRunning &&
		m.cmd != nil && m.processDone != nil && !m.ownHubAliveLocked()
}

func (m *HubManager) start(recoverExited bool) error {
	if m.Disabled {
		return fmt.Errorf("Antigravity is turned off in the app")
	}
	m.mu.Lock()
	select {
	case <-m.monitorStop:
		m.mu.Unlock()
		return context.Canceled
	default:
	}
	if recoverExited && !m.canRecoverLocked() {
		m.mu.Unlock()
		return nil
	}
	if m.providerPending {
		m.mu.Unlock()
		return errors.New("waiting for the local Antigravity provider")
	}
	m.agyMissing = false
	// our own agy --hub is already starting or running: the app's Install and the monitor (agy appeared) can both start
	// it. The second one must not launch another, nor take ours for an outside hub below (Stop would then leave it running)
	if m.isRunning && !m.isExternal && m.cmd != nil {
		m.mu.Unlock()
		return nil
	}
	// 1. Check if already active and responding to RPC requests
	if m.isHubReady() {
		if recoverExited {
			m.mu.Unlock()
			return nil
		}
		if m.Headless || m.geminiKey != "" {
			m.setStatusLocked(HubStatusError, "hub port occupied")
			m.mu.Unlock()
			return errors.New("hub port occupied")
		}
		m.isRunning = true
		m.isExternal = true
		m.mu.Unlock()
		tok := m.FetchCsrfToken()
		m.mu.Lock()
		if tok != "" {
			m.csrfToken = tok
		}
		m.setStatusLocked(HubStatusOnline, "")
		m.mu.Unlock()
		if m.BlockTelemetry {
			log.Print("[Hub] Clearcut blocking applies to managed hubs. The hub already running on port " + m.HubPort + " uses its own proxy settings.")
		}
		fmt.Printf(" \033[32m[✓]\033[0m AGY Hub is already active and listening on http://127.0.0.1:%s\n", m.HubPort)
		return nil
	}

	m.setStatusLocked(HubStatusStarting, "")

	if m.AgyBinPath == "" {
		err := fmt.Errorf("AGY executable binary not specified or found")
		m.agyMissing = true
		m.setStatusLocked(HubStatusError, err.Error())
		m.mu.Unlock()
		return err
	}
	// Android x86_64: agy is the Linux build behind a launcher (agy_linux_build.go); keep the launcher current
	notInstalled := false
	if UsesAgyLinuxBuild() {
		if fi, err := os.Stat(AgyLinuxBinary(m.AgyBinPath)); err != nil || fi.IsDir() {
			notInstalled = true
		} else if err := EnsureAgyLauncher(m.AgyBinPath); err != nil {
			log.Printf("[Hub] agy launcher: %v", err)
		}
	}
	// the app names the agy to use even before it is installed (Settings → Antigravity CLI → Install)
	if fi, statErr := os.Stat(m.AgyBinPath); notInstalled || statErr != nil || fi.IsDir() {
		err := fmt.Errorf("agy is not installed at %s (install it in the app: Settings → Antigravity → Account & CLI)", m.AgyBinPath)
		m.agyMissing = true
		m.setStatusLocked(HubStatusError, err.Error())
		m.mu.Unlock()
		return err
	}

	// In-place patch AGY binary with 20-byte framed security header (Strict Fail-Closed Security)
	if m.SecurityToken != "" && !m.NoPatch {
		patchTarget := ResolvePatchTarget(m.AgyBinPath)
		if patchTarget == "" {
			err := fmt.Errorf("AGY executable binary not found for security header patching")
			m.setStatusLocked(HubStatusError, err.Error())
			m.mu.Unlock()
			return err
		}
		patchedHeader, elapsed, err := security.PatchAgyHeader(patchTarget, m.SecurityToken)
		if err != nil {
			errMsg := fmt.Sprintf("Security Error: Failed to patch AGY binary (%s): %v", patchTarget, err)
			log.Printf("\033[1;31m[Security Fatal]\033[0m %s", errMsg)
			m.setStatusLocked(HubStatusError, errMsg)
			m.mu.Unlock()
			return errors.New(errMsg)
		}
		log.Printf("\033[1;32m[Security]\033[0m In-place patched AGY binary (%s) in %v -> Active Header: %s", patchTarget, elapsed, security.MaskSecret(patchedHeader))
	}

	args := []string{
		"--hub",
		"--hub-port=" + m.HubPort,
		"--app_data_dir=" + m.DataDirName(),
	}

	key := m.geminiKey
	if key != "" {
		// Apply the persisted phone choice on every launch without changing standalone terminal logins.
		args = append(args, `--settings={"modelProvider":"gemini"}`)
	}
	wsDir := m.WorkspaceDir
	if wsDir == "" {
		if wd, err := os.Getwd(); err == nil {
			wsDir = wd
		}
	}
	if wsDir != "" {
		if fi, err := os.Stat(wsDir); err == nil && fi.IsDir() {
			args = append(args, "--add-dir="+wsDir)
		}
	}
	// files the app copied from the phone for its chats: readable even when outside-workspace access asks first
	if home, err := os.UserHomeDir(); !m.Headless && err == nil && home != "" {
		if uploads := filepath.Join(home, ".antigem", "uploads"); os.MkdirAll(uploads, 0o700) == nil {
			args = append(args, "--add-dir="+uploads)
		}
		// Agent memory: memory files and past chats the agent reads when the app tells it about them
		if mem := filepath.Join(home, ".antigem", "memory"); os.MkdirAll(mem, 0o700) == nil {
			args = append(args, "--add-dir="+mem)
		}
	}

	ctx, cancel := context.WithCancel(context.Background())
	m.cancel = cancel

	var cmd *exec.Cmd
	if m.Headless || runtime.GOOS == "windows" {
		// no sh on Windows: agy is started directly
		cmd = exec.CommandContext(ctx, m.AgyBinPath, args...)
	} else {
		shArgs := append([]string{"-c", `exec "$0" "$@"`, m.AgyBinPath}, args...)
		cmd = exec.CommandContext(ctx, "sh", shArgs...)
	}
	if m.Headless {
		cmd.Dir = wsDir
	}
	procgroup.Setup(cmd)

	// Set required environment variables for agy hub mode dynamically across all platforms
	home, _ := os.UserHomeDir()
	geminiBin := filepath.Join(home, ".gemini", "bin")
	localBin := filepath.Join(home, ".local", "bin")
	usrBin := filepath.Join(home, "..", "usr", "bin")
	if prefix := os.Getenv("PREFIX"); prefix != "" {
		usrBin = filepath.Join(prefix, "bin")
	}
	// On the phone (Termux, the android build) /bin is a link to /system/bin, but termux-exec rewrites /bin/X to
	// $PREFIX/bin/X, so a system-only command (which, toybox, wm) found through /bin fails to run. Leave the Linux
	// dirs out there; desktops and the chroot (linux builds) keep them.
	sysDirs := "/usr/local/bin:/usr/bin:/bin:/system/bin:/system/xbin"
	if runtime.GOOS == "android" {
		sysDirs = "/system/bin:/system/xbin"
	}

	pathEnv := "PATH=" + geminiBin + ":" + localBin + ":" + usrBin + ":" + sysDirs + ":" + os.Getenv("PATH")
	if runtime.GOOS == "windows" {
		// ';' between folders and none of the Unix ones; exec matches env keys case-insensitively there, so this
		// replaces the inherited `Path`
		pathEnv = "PATH=" + strings.Join([]string{geminiBin, localBin, os.Getenv("PATH")}, string(os.PathListSeparator))
	}

	cmd.Env = append(os.Environ(),
		"HOME="+home,
		"USERPROFILE="+home,
		pathEnv,
		"AGY_ENABLE_HUB=1",
		"ANTIGRAVITY_VSCODE_HOST=1",
		"ANTIGRAVITY_AUTH_SUCCESS_APP=vscode",
		"CI=1",
		"AGY_NO_UPDATE_PROMPT=1",
		"DEBIAN_FRONTEND=noninteractive",
	)
	handleLine := m.handleHubLine
	if m.BlockTelemetry {
		proxyEnv, redact, err := startClearcutProxy(ctx, cancel)
		if err != nil {
			cancel()
			err = fmt.Errorf("could not start AGY Clearcut proxy: %w", err)
			m.setStatusLocked(HubStatusError, err.Error())
			m.mu.Unlock()
			return err
		}
		cmd.Env = append(cmd.Env, proxyEnv...)
		handleLine = func(line string) { m.handleHubLine(redact(line)) }
	}

	if key != "" {
		// Do not forward a personal key to an inherited custom gateway.
		env := cmd.Env[:0]
		for _, item := range cmd.Env {
			if !strings.HasPrefix(item, "GOOGLE_GEMINI_BASE_URL=") && !strings.HasPrefix(item, "GEMINI_API_KEY=") {
				env = append(env, item)
			}
		}
		cmd.Env = append(env, "GEMINI_API_KEY="+key)
		next := handleLine
		handleLine = func(line string) { next(strings.ReplaceAll(line, key, "[redacted]")) }
	}

	var stdoutPipe, stderrPipe io.ReadCloser
	if !m.Headless {
		stdoutPipe, _ = cmd.StdoutPipe()
		stderrPipe, _ = cmd.StderrPipe()
	}

	if err := cmd.Start(); err != nil {
		cancel()
		m.setStatusLocked(HubStatusError, err.Error())
		m.mu.Unlock()
		return fmt.Errorf("failed to start agy hub via sh: %w", err)
	}

	m.cmd = cmd
	m.isRunning = true
	m.isExternal = false
	m.stopping = false
	m.startedAt = time.Now()
	m.processDone = make(chan struct{})
	doneChan := m.processDone
	m.mu.Unlock()
	if m.BlockTelemetry {
		log.Print("[Hub] AGY Clearcut upload blocking is on")
	}

	processExited := make(chan error, 1)
	var streamWg sync.WaitGroup

	// Stream stdout & stderr cleanly with [agy-hub] prefix and extract auth URLs
	for _, pipe := range []io.ReadCloser{stdoutPipe, stderrPipe} {
		if pipe == nil {
			continue
		}
		streamWg.Add(1)
		go func(r io.Reader) {
			defer streamWg.Done()
			drainHubLog(r, handleLine)
		}(pipe)
	}

	// Supervise process exit in background
	go func() {
		err := cmd.Wait()
		// Android can kill just agy. End any helpers still in its dedicated
		// process group before advertising the exit to the phone.
		if runtime.GOOS == "android" && os.Getenv("ANTIGEM_SERVER_RUN") != "" {
			procgroup.Terminate(cmd.Process.Pid, true)
		}
		cancel()
		streamWg.Wait() // Ensure all remaining output is drained and processed
		m.mu.Lock()
		m.isRunning = false
		m.lastExitAt = time.Now()
		if err != nil {
			m.lastExitErr = err.Error()
		} else {
			m.lastExitErr = "exited normally"
		}
		// killed by Stop: stopped, not an error (the app showed "Error" during every restart)
		if err != nil && !m.stopping {
			m.setStatusLocked(HubStatusError, err.Error())
		} else {
			m.setStatusLocked(HubStatusStopped, "")
		}
		close(doneChan)
		m.mu.Unlock()
		processExited <- err
	}()

	// Loading animation while waiting for port and RPC server readiness
	spinner := []string{"⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"}
	spinIdx := 0
	ready := false
	startTime := time.Now()
	timeout := 5 * time.Minute

	for time.Since(startTime) < timeout {
		if !m.IsRunning() {
			return nil
		}

		select {
		case err := <-processExited:
			m.mu.Lock()
			stopping := m.stopping || m.cmd != cmd
			m.mu.Unlock()
			if stopping {
				return nil
			}
			fmt.Printf("\r\033[K \033[31m[✗]\033[0m AGY Hub process terminated: %v\n", err)
			m.dumpRecentLogs()
			// The supervisor already published this exit. A foreground recovery
			// may have started another child while we printed the logs.
			return fmt.Errorf("agy hub process exited unexpectedly: %w", err)
		default:
		}

		if m.isHubReady() {
			ready = true
			break
		}
		fmt.Printf("\r\033[K \033[36m[%s]\033[0m Starting AGY Hub on port %s...", spinner[spinIdx%len(spinner)], m.HubPort)
		spinIdx++
		time.Sleep(1 * time.Second)
	}

	if ready {
		tok := m.FetchCsrfToken()
		m.mu.Lock()
		if m.cmd != cmd || !m.isRunning {
			m.mu.Unlock()
			return context.Canceled
		}
		if tok != "" {
			m.csrfToken = tok
		}
		m.setStatusLocked(HubStatusOnline, "")
		m.mu.Unlock()
		fmt.Printf("\r\033[K \033[32m[✓]\033[0m AGY Hub is online and listening on http://127.0.0.1:%s\n", m.HubPort)
	} else if m.IsRunning() {
		fmt.Printf("\r\033[K \033[33m[!]\033[0m AGY Hub started (PID %d), waiting for initialization on port %s...\n", cmd.Process.Pid, m.HubPort)
	}

	return nil
}

// Stop gracefully shuts down the agy --hub child process, its process group, and the continuous monitor.
func (m *HubManager) Stop() {
	m.mu.Lock()
	cmd := m.cmd
	cancel := m.cancel
	isRunning := m.isRunning
	isExternal := m.isExternal
	doneChan := m.processDone
	m.isRunning = false
	if isRunning && !isExternal {
		m.stopping = true
	}
	select {
	case <-m.monitorStop:
	default:
		close(m.monitorStop)
	}
	m.mu.Unlock()

	if !isRunning || isExternal {
		m.setStatus(HubStatusStopped, "")
		return
	}

	terminateHubProcess(cmd, cancel, doneChan)
	m.setStatus(HubStatusStopped, "")
}

// StopForUninstall ends a managed agy --hub process while keeping the continuous monitor alive (switched to the
// agyMissing watch state) so a later in-app reinstall starts the hub again without restarting the bridge.
func (m *HubManager) StopForUninstall() error {
	m.restartMu.Lock()
	defer m.restartMu.Unlock()

	m.mu.Lock()
	if m.isExternal && m.isHubReady() {
		m.mu.Unlock()
		return errors.New("an external agy hub is running on port " + m.HubPort + "; stop it before uninstalling agy")
	}
	cmd := m.cmd
	cancel := m.cancel
	doneChan := m.processDone
	hasManaged := !m.isExternal && (m.isRunning || m.ownHubAliveLocked())
	m.isRunning = false
	m.isExternal = false
	m.csrfToken = ""
	m.agyMissing = true
	if hasManaged {
		m.stopping = true
	}
	m.setStatusLocked(HubStatusStopped, "")
	m.mu.Unlock()

	if hasManaged {
		terminateHubProcess(cmd, cancel, doneChan)
		if doneChan != nil {
			select {
			case <-doneChan:
			case <-time.After(1500 * time.Millisecond):
			}
		}
		m.mu.Lock()
		if m.cmd == cmd {
			m.cmd = nil
			m.processDone = nil
		}
		m.agyMissing = true
		m.setStatusLocked(HubStatusStopped, "")
		m.mu.Unlock()
	}
	return nil
}

// RestartWith stops a managed agy --hub process (leaving the background monitor alive), runs beforeStart while no old
// hub process is running (so token swaps or config changes cannot be overwritten by the outgoing hub), and starts a
// fresh hub so agy runs full post-auth feature initialization. External, disabled, or stopped hubs run beforeStart in
// place without forcing a hub launch.
func (m *HubManager) RestartWith(beforeStart func() error) error {
	return m.restartWith(beforeStart, false)
}

func (m *HubManager) restartWith(beforeStart func() error, providerChange bool) error {
	m.restartMu.Lock()
	defer m.restartMu.Unlock()

	m.mu.Lock()
	disabled := m.Disabled
	isExternal := m.isExternal
	cmd := m.cmd
	cancel := m.cancel
	doneChan := m.processDone
	if providerChange && (disabled || isExternal || (m.isRunning && cmd == nil)) {
		m.mu.Unlock()
		return errors.New("provider requires a managed hub")
	}
	if providerChange {
		select {
		case <-m.monitorStop:
			m.mu.Unlock()
			return context.Canceled
		default:
		}
		// The monitor and installer can also call Start. Keep them out until the old process has exited.
		m.providerPending = true
	}
	shouldRestart := !disabled && !isExternal && (m.isRunning || m.ownHubAliveLocked())
	if shouldRestart {
		m.isRunning = false
		m.stopping = true
		m.csrfToken = ""
		m.setStatusLocked(HubStatusStopped, "")
	}
	m.mu.Unlock()

	if !shouldRestart && !providerChange {
		if beforeStart != nil {
			return beforeStart()
		}
		return nil
	}

	if shouldRestart {
		terminateHubProcess(cmd, cancel, doneChan)
	}
	// a force-killed hub: give its exit a moment to be reported before the next start
	if doneChan != nil {
		select {
		case <-doneChan:
		case <-time.After(1500 * time.Millisecond):
			if providerChange {
				return errors.New("previous Antigravity hub has not exited")
			}
		}
	}

	m.mu.Lock()
	if m.cmd == cmd {
		m.cmd = nil
		m.processDone = nil
	}
	m.mu.Unlock()

	var beforeErr error
	if beforeStart != nil {
		beforeErr = beforeStart()
	}

	errCh := make(chan error, 1)
	go func() {
		errCh <- m.Start()
	}()
	var startErr error
	select {
	case startErr = <-errCh:
	case <-time.After(20 * time.Second):
		// Slow startup continues in background; StartContinuousMonitor reports online when ready.
	}
	if beforeErr != nil {
		return beforeErr
	}
	return startErr
}

// terminateHubProcess sends SIGTERM to the hub process group, waits up to a second for it to exit, then SIGKILLs it
// (Stop's way of ending the hub, shared with RestartWith).
func terminateHubProcess(cmd *exec.Cmd, cancel context.CancelFunc, doneChan <-chan struct{}) {
	if cancel != nil {
		if runtime.GOOS == "windows" {
			// cancel kills agy alone, after which taskkill /T no longer finds its children: the tree goes first
			defer cancel()
		} else {
			cancel()
		}
	}
	if cmd == nil || cmd.Process == nil {
		return
	}

	pid := cmd.Process.Pid
	fmt.Printf("🛑 Stopping AGY Hub process tree (PID %d)...\n", pid)

	pgid := askHubTreeToStop(cmd, pid)

	waitDone := func(d time.Duration) bool {
		if doneChan == nil {
			return false
		}
		select {
		case <-doneChan:
			return true
		case <-time.After(d):
			return false
		}
	}

	if waitDone(1000 * time.Millisecond) {
		fmt.Println("✅ AGY Hub stopped cleanly.")
		return
	}

	killHubTree(cmd, pid, pgid)
	fmt.Println("⚠️  AGY Hub force terminated.")
	// agy keeps the app's header after the hub stops (`--unpatch` restores agy's standard one by hand). Restoring
	// it here broke the next start: the app often kills the bridge during shutdown, and a rewrite cut off half-way
	// left agy with both headers, so the next hub accepted only agy's standard one ("missing CSRF token").
}

// Scanner stops reading permanently on a long line. The next writes can fill the
// pipe and block the shared hub. Drain oversized records without retaining them
// or passing partial credentials to the line-based redactors.
func drainHubLog(r io.Reader, handleLine func(string)) {
	reader := bufio.NewReaderSize(r, bufio.MaxScanTokenSize)
	for {
		line, more, err := reader.ReadLine()
		if err != nil {
			return
		}
		if !more {
			handleLine(string(line))
			continue
		}
		handleLine("[oversized AGY log line omitted]")
		for more {
			_, more, err = reader.ReadLine()
			if err != nil {
				return
			}
		}
	}
}

func (m *HubManager) handleHubLine(line string) {
	trimmed := strings.TrimSpace(line)
	if trimmed == "" {
		return
	}

	m.mu.Lock()
	if len(m.recentLogs) >= 50 {
		m.recentLogs = m.recentLogs[1:]
	}
	m.recentLogs = append(m.recentLogs, line)
	// a Go crash: its first lines say what happened (the goroutine dump after them can be thousands of lines)
	if strings.HasPrefix(trimmed, "panic:") || strings.HasPrefix(trimmed, "fatal error:") ||
		strings.HasPrefix(trimmed, "SIGSEGV") || strings.HasPrefix(trimmed, "SIGBUS") || strings.HasPrefix(trimmed, "SIGABRT") {
		m.crashCapture = 30
		m.crashLines = append(m.crashLines, "--- "+time.Now().Format("2006-01-02 15:04:05"))
	}
	if m.crashCapture > 0 {
		m.crashCapture--
		m.crashLines = append(m.crashLines, line)
		if len(m.crashLines) > 120 {
			m.crashLines = m.crashLines[len(m.crashLines)-120:]
		}
	}
	m.mu.Unlock()

	fmt.Printf("\r\033[K\033[90m[agy-hub]\033[0m %s\n", line)

	if m.OnLoginURL != nil && strings.Contains(trimmed, "accounts.google.com") {
		matches := loginURLRegex.FindAllString(trimmed, -1)
		for _, u := range matches {
			if strings.HasPrefix(u, "https://accounts.google.com") {
				fmt.Printf(" \033[1;32m[auth-url detected]\033[0m %s\n", u)
				m.OnLoginURL(u)
			}
		}
	}
}

// Diagnostics is the hub process's state for the app's diagnostics (a failed voice call shows it): whether it runs,
// when it started, how the previous process ended, what a crash printed and its last output lines.
type Diagnostics struct {
	Running      bool     `json:"running"`
	External     bool     `json:"external"`
	Status       string   `json:"status"`
	LastError    string   `json:"last_error"`
	StartedAtMs  int64    `json:"started_at_ms"`
	LastExitAtMs int64    `json:"last_exit_at_ms"`
	LastExitErr  string   `json:"last_exit_error"`
	CrashLines   []string `json:"crash_lines"`
	RecentOutput []string `json:"recent_output"`
}

func (m *HubManager) Diagnostics() Diagnostics {
	m.mu.Lock()
	d := Diagnostics{
		Running:      m.isRunning,
		External:     m.isExternal,
		Status:       m.status,
		LastError:    m.lastError,
		LastExitErr:  m.lastExitErr,
		CrashLines:   append([]string(nil), m.crashLines...),
		RecentOutput: append([]string(nil), m.recentLogs...),
	}
	if !m.startedAt.IsZero() {
		d.StartedAtMs = m.startedAt.UnixMilli()
	}
	if !m.lastExitAt.IsZero() {
		d.LastExitAtMs = m.lastExitAt.UnixMilli()
	}
	m.mu.Unlock()
	if !d.Running {
		d.Running = m.isHubReady()
	}
	return d
}

// DebugInfo is the supervisor's state for the app's Troubleshoot page: Diagnostics plus who runs the hub (this bridge
// or one it found already listening), the agy file it patches and whether it holds the hub's CSRF value (not the value).
type DebugInfo struct {
	Diagnostics
	Port        string `json:"port"`
	Disabled    bool   `json:"disabled"`
	OwnPid      int    `json:"own_pid"`
	CsrfPresent bool   `json:"csrf_present"`
	AgyBin      string `json:"agy_bin"`
	PatchTarget string `json:"patch_target"`
	PatchingOn  bool   `json:"patching_on"`
}

func (m *HubManager) DebugInfo() DebugInfo {
	d := DebugInfo{Diagnostics: m.Diagnostics(), Port: m.HubPort, Disabled: m.Disabled}
	m.mu.Lock()
	if m.cmd != nil && m.cmd.Process != nil && !m.isExternal && m.ownHubAliveLocked() {
		d.OwnPid = m.cmd.Process.Pid
	}
	d.CsrfPresent = m.csrfToken != ""
	d.AgyBin = m.AgyBinPath
	d.PatchingOn = m.SecurityToken != ""
	m.mu.Unlock()
	d.PatchTarget = ResolvePatchTarget(d.AgyBin)
	return d
}

// CurrentCsrf is the hub's CSRF value this bridge holds ("" when it has none), for the Troubleshoot page's test request.
func (m *HubManager) CurrentCsrf() string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.csrfToken
}

func (m *HubManager) dumpRecentLogs() {
	m.mu.Lock()
	defer m.mu.Unlock()
	if len(m.recentLogs) == 0 {
		fmt.Printf(" \033[33mℹ No output was captured from AGY binary.\033[0m Path: %s\n", m.AgyBinPath)
		return
	}
	fmt.Println(" \033[1;31m--- AGY Hub Output / Error Logs ---\033[0m")
	for _, l := range m.recentLogs {
		fmt.Printf("   \033[90m%s\033[0m\n", l)
	}
	fmt.Println(" \033[1;31m------------------------------------\033[0m")
}
