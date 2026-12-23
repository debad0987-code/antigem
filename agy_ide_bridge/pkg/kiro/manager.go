// Package kiro runs Kiro CLI (https://kiro.dev/cli, `kiro-cli acp`) for the app.
//
// One `kiro-cli acp --agent-engine=v2` process serves every Kiro chat (session), started with `--trust-all-tools`
// when YOLO is on. It speaks the Agent Client Protocol
// (JSON-RPC 2.0 on stdin/stdout) and never opens a port, so nothing but the bridge can talk to it:
//
//   - the app calls protocol methods through POST /api/kiro/rpc (session/new, session/load, session/prompt,
//     session/set_model, session/set_mode, session/cancel, …); the bridge forwards them and returns the result;
//   - every notification (session/update, _kiro.dev/*) and server→client request (session/request_permission) goes
//     into one sequence-numbered buffer that the app follows over the /api/kiro/ws WebSocket and replays with ?since=
//     after a reconnect;
//   - approvals wait in the bridge until a client answers them (POST /api/kiro/requests/{key}/reply).
//
// Kiro keeps its chats in ~/.kiro/sessions/cli/<id>.json; the bridge lists them (GET /api/kiro/sessions), renames and
// deletes them. Opening an old chat loads it again with session/load, which replays its transcript as session/update
// notifications on the same event stream.
package kiro

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"gemini-server/pkg/attention"
	"gemini-server/pkg/procgroup"
)

const (
	// startTimeout: how long a cold Kiro process may take to answer `initialize` on a phone.
	startTimeout = 90 * time.Second
	// buffer limits for the event replay (whichever is hit first drops the oldest events)
	maxBufferedEvents = 20000
	maxBufferedBytes  = 48 << 20
)

// clientVersion is reported to kiro-cli in `initialize`.
var clientVersion = "3.0.0"

// methods the bridge owns; the app may not send them.
var bridgeOwnedMethods = map[string]bool{
	"initialize": true,
}

// RPCError is a JSON-RPC error answered by kiro-cli.
type RPCError struct {
	Code    int             `json:"code"`
	Message string          `json:"message"`
	Data    json.RawMessage `json:"data,omitempty"`
}

func (e *RPCError) Error() string { return fmt.Sprintf("kiro: %s (code %d)", e.Message, e.Code) }

type rpcResult struct {
	result json.RawMessage
	err    error
}

// wireMessage is any JSON-RPC message on kiro-cli's stdout.
type wireMessage struct {
	ID     json.RawMessage `json:"id,omitempty"`
	Method string          `json:"method,omitempty"`
	Params json.RawMessage `json:"params,omitempty"`
	Result json.RawMessage `json:"result,omitempty"`
	Error  *RPCError       `json:"error,omitempty"`
}

// PendingRequest is a server→client request (an approval) waiting for an answer.
type PendingRequest struct {
	Key       string          `json:"key"`
	Method    string          `json:"method"`
	Params    json.RawMessage `json:"params"`
	SessionID string          `json:"session_id,omitempty"`
	Seq       int64           `json:"seq"`
	Received  time.Time       `json:"received"`
	rawID     json.RawMessage
	gen       int64
}

type event struct {
	seq   int64
	frame []byte
}

// process is one running kiro-cli acp.
type process struct {
	gen     int64
	cmd     *exec.Cmd
	stdin   io.WriteCloser
	writeMu sync.Mutex
	exited  chan struct{}

	mu      sync.Mutex
	nextID  int64
	calls   map[int64]chan rpcResult
	started time.Time
}

// Session is one Kiro chat known to the bridge (its live model/mode once it ran in this process).
type Session struct {
	ID        string `json:"id"`
	Title     string `json:"title"`
	Cwd       string `json:"cwd"`
	CreatedAt string `json:"created_at,omitempty"`
	UpdatedAt string `json:"updated_at,omitempty"`
	CreatedMs int64  `json:"created_ms,omitempty"`
	UpdatedMs int64  `json:"updated_ms,omitempty"`
	Model     string `json:"model,omitempty"`
	Mode      string `json:"mode,omitempty"`
	Running   bool   `json:"running,omitempty"`
}

type sessionState struct {
	model string
	mode  string
	cwd   string
}

// Manager owns the kiro-cli acp process and serves /api/kiro/.
type Manager struct {
	HomeDir      string
	WorkspaceDir string
	// BinPath is the --kiro-bin flag ("" = look it up).
	BinPath string

	mu       sync.Mutex
	proc     *process
	gen      int64
	starting chan struct{} // closed when the current start attempt is over
	startErr error
	initInfo json.RawMessage
	logs     []string
	trustAll bool // YOLO: start kiro-cli acp with --trust-all-tools (v2 engine)

	// event buffer + subscribers (evMu)
	evMu       sync.Mutex
	events     []event
	evBytes    int
	nextSeq    int64
	subs       map[*subscriber]struct{}
	pending    map[string]*PendingRequest // key → request
	pendingIDs map[string]string          // gen:rawID → key
	reqCounter int64
	running    map[string]bool // session id → a prompt is in flight
	sess       map[string]*sessionState
	// attnFinal: each working chat's answer so far, for the attention feed (attention.go)
	attnFinal map[string]string

	verMu      sync.Mutex
	verBin     string
	verModTime time.Time
	version    string

	jobMu sync.Mutex
	job   *installJob

	loginMu  sync.Mutex
	loginJob *LoginJob

	whoamiMu   sync.Mutex
	whoamiAt   time.Time
	whoamiText string
	whoamiOK   bool
	whoamiBusy bool
}

func NewManager(homeDir, workspaceDir, binPath string) *Manager {
	binPath = strings.TrimSpace(binPath)
	// the app passes paths like "~/.local/bin/kiro-cli" quoted, so the shell does not expand the tilde
	if binPath == "~" || strings.HasPrefix(binPath, "~/") {
		binPath = filepath.Join(homeDir, strings.TrimPrefix(binPath, "~"))
	}
	trustAll := false
	if b, err := os.ReadFile(filepath.Join(homeDir, ".kiro", "settings", "antigem-trust-all")); err == nil {
		trustAll = strings.TrimSpace(string(b)) == "1"
	}
	return &Manager{
		HomeDir:      homeDir,
		WorkspaceDir: workspaceDir,
		BinPath:      binPath,
		trustAll:     trustAll,
		subs:         make(map[*subscriber]struct{}),
		pending:      make(map[string]*PendingRequest),
		pendingIDs:   make(map[string]string),
		running:      make(map[string]bool),
		sess:         make(map[string]*sessionState),
	}
}

// TrustAll reports whether kiro-cli starts with --trust-all-tools (the app's YOLO mode).
func (m *Manager) TrustAll() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.trustAll
}

// SetTrustAll turns YOLO on or off and remembers it across bridge restarts. A running kiro-cli is stopped, because the
// v2 engine only takes --trust-all-tools on the command line: the next start (the app starts it again on use) has it.
func (m *Manager) SetTrustAll(on bool) {
	m.mu.Lock()
	if m.trustAll == on {
		m.mu.Unlock()
		return
	}
	m.trustAll = on
	p := m.proc
	m.mu.Unlock()
	dir := filepath.Join(m.HomeDir, ".kiro", "settings")
	_ = os.MkdirAll(dir, 0o700)
	val := "0\n"
	if on {
		val = "1\n"
	}
	tmp := filepath.Join(dir, "antigem-trust-all.tmp")
	if os.WriteFile(tmp, []byte(val), 0o600) == nil {
		_ = os.Rename(tmp, filepath.Join(dir, "antigem-trust-all"))
	}
	if p != nil {
		m.stopProcess(p)
	}
}

// --- binary ------------------------------------------------------------------------------------

// termuxPrefix is Termux's $PREFIX (…/files/usr), or "" when not on Android.
func (m *Manager) termuxPrefix() string {
	if runtime.GOOS != "android" {
		return ""
	}
	if p := os.Getenv("PREFIX"); p != "" {
		return p
	}
	return filepath.Join(filepath.Dir(m.HomeDir), "usr")
}

// ResolveBinary finds the kiro-cli executable: the flag, $KIRO_BIN, PATH, then the usual install folders.
func (m *Manager) ResolveBinary() (string, error) {
	candidates := []string{}
	if m.BinPath != "" {
		candidates = append(candidates, m.BinPath)
	}
	if env := os.Getenv("KIRO_BIN"); env != "" {
		candidates = append(candidates, env)
	}
	if p, err := exec.LookPath("kiro-cli"); err == nil {
		candidates = append(candidates, p)
	}
	if prefix := m.termuxPrefix(); prefix != "" {
		candidates = append(candidates, filepath.Join(prefix, "bin", "kiro-cli"))
	}
	candidates = append(candidates,
		filepath.Join(m.HomeDir, ".local", "bin", "kiro-cli"),
		filepath.Join(m.HomeDir, ".local", "share", "kiro", "bin", "kiro-cli"),
		"/usr/local/bin/kiro-cli",
		"/usr/bin/kiro-cli",
	)
	for _, c := range candidates {
		if !strings.Contains(c, "/") {
			if p, err := exec.LookPath(c); err == nil {
				return p, nil
			}
			continue
		}
		if fi, err := os.Stat(c); err == nil && !fi.IsDir() {
			return c, nil
		}
	}
	return "", fmt.Errorf("%w (install it from the app, or pass --kiro-bin)", errNotInstalled)
}

// errNotInstalled: ResolveBinary found no kiro-cli. A start that failed with it is stale once kiro-cli is installed.
var errNotInstalled = errors.New("Kiro CLI is not installed")

// InstallRoot is where the bridge installs Kiro CLI (~/.local/share/kiro).
func (m *Manager) InstallRoot() string {
	return filepath.Join(m.HomeDir, ".local", "share", "kiro")
}

// command builds the exec.Cmd for bin.
func (m *Manager) command(ctx context.Context, bin string, args ...string) *exec.Cmd {
	cmd := exec.CommandContext(ctx, bin, args...)
	procgroup.HideConsole(cmd)
	env := make([]string, 0, len(os.Environ())+2)
	hasTmp := false
	for _, e := range os.Environ() {
		if strings.HasPrefix(e, "HOME=") {
			continue
		}
		if strings.HasPrefix(e, "TMPDIR=") && len(e) > len("TMPDIR=") {
			hasTmp = true
		}
		// The app's shell preloads Termux's bionic termux-exec (which links Android's libc.so): glibc's loader
		// must not inherit LD_PRELOAD/LD_LIBRARY_PATH/LD_AUDIT, or kiro-cli fails to start (libc.so not found).
		if strings.HasPrefix(e, "LD_PRELOAD=") || strings.HasPrefix(e, "LD_LIBRARY_PATH=") || strings.HasPrefix(e, "LD_AUDIT=") {
			continue
		}
		env = append(env, e)
	}
	// kiro-cli keeps its credentials and chats under $HOME; the bridge's home is the app's home
	env = append(env, "HOME="+m.HomeDir)
	// Android has no /tmp
	if prefix := m.termuxPrefix(); !hasTmp && prefix != "" {
		env = append(env, "TMPDIR="+filepath.Join(prefix, "tmp"))
	}
	cmd.Env = env
	return cmd
}

// Version runs `kiro-cli --version` (cached until the binary changes).
func (m *Manager) Version(bin string) string {
	fi, err := os.Stat(bin)
	if err != nil {
		return ""
	}
	m.verMu.Lock()
	defer m.verMu.Unlock()
	if m.verBin == bin && m.verModTime.Equal(fi.ModTime()) && m.version != "" {
		return m.version
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	out, err := m.command(ctx, bin, "--version").Output()
	if err != nil {
		return ""
	}
	v := strings.TrimSpace(string(out))
	if i := strings.IndexByte(v, '\n'); i >= 0 {
		v = strings.TrimSpace(v[:i])
	}
	v = strings.TrimSpace(strings.TrimPrefix(v, "kiro-cli"))
	m.verBin, m.verModTime, m.version = bin, fi.ModTime(), v
	return m.version
}

// --- process lifecycle -------------------------------------------------------------------------

func (p *process) alive() bool {
	select {
	case <-p.exited:
		return false
	default:
		return true
	}
}

func (m *Manager) liveProc() *process {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.proc != nil && m.proc.alive() && m.starting == nil {
		return m.proc
	}
	return nil
}

// Running reports whether kiro-cli is up and initialized.
func (m *Manager) Running() bool { return m.liveProc() != nil }

func (m *Manager) addLog(line string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.logs = append(m.logs, line)
	if len(m.logs) > 200 {
		m.logs = m.logs[len(m.logs)-200:]
	}
}

func (m *Manager) recentLogs(n int) []string {
	m.mu.Lock()
	defer m.mu.Unlock()
	if len(m.logs) <= n {
		return append([]string(nil), m.logs...)
	}
	return append([]string(nil), m.logs[len(m.logs)-n:]...)
}

// Ensure starts kiro-cli acp when it is not running and waits until it is initialized.
func (m *Manager) Ensure(ctx context.Context) (*process, error) {
	for {
		m.mu.Lock()
		if m.starting != nil {
			wait := m.starting
			m.mu.Unlock()
			select {
			case <-wait:
			case <-ctx.Done():
				return nil, ctx.Err()
			}
			m.mu.Lock()
			err, p := m.startErr, m.proc
			m.mu.Unlock()
			if p != nil && p.alive() {
				return p, nil
			}
			if err != nil && !errors.Is(err, errNotInstalled) {
				return nil, err
			}
			continue
		}
		if m.proc != nil && m.proc.alive() {
			p := m.proc
			m.mu.Unlock()
			return p, nil
		}
		done := make(chan struct{})
		m.starting = done
		m.mu.Unlock()

		p, err := m.start()

		m.mu.Lock()
		m.startErr = err
		m.starting = nil
		m.mu.Unlock()
		close(done)
		if err != nil {
			return nil, err
		}
		m.broadcastState("spawned", "")
		return p, nil
	}
}

func (m *Manager) start() (*process, error) {
	bin, err := m.ResolveBinary()
	if err != nil {
		return nil, err
	}
	args := []string{"acp", "--agent-engine=v2"}
	if m.TrustAll() {
		args = append(args, "--trust-all-tools")
	}
	cmd := m.command(context.Background(), bin, args...)
	dir := m.WorkspaceDir
	if fi, err := os.Stat(dir); dir == "" || err != nil || !fi.IsDir() {
		dir = m.HomeDir
	}
	cmd.Dir = dir
	procgroup.Setup(cmd)
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	stderr, err := cmd.StderrPipe()
	if err != nil {
		return nil, err
	}
	if err := cmd.Start(); err != nil {
		return nil, fmt.Errorf("starting kiro-cli: %w", err)
	}

	m.mu.Lock()
	m.gen++
	p := &process{gen: m.gen, cmd: cmd, stdin: stdin, exited: make(chan struct{}), calls: make(map[int64]chan rpcResult), started: time.Now()}
	m.proc = p
	m.mu.Unlock()

	go func() {
		sc := bufio.NewScanner(stderr)
		sc.Buffer(make([]byte, 64<<10), 1<<20)
		for sc.Scan() {
			m.addLog(sc.Text())
		}
	}()
	readerDone := make(chan struct{})
	go func() {
		defer close(readerDone)
		m.readLoop(p, stdout)
	}()
	go func() {
		// Wait closes the pipes, so it may only run once everything on stdout has been read
		<-readerDone
		_ = cmd.Wait()
		close(p.exited)
		m.onExit(p)
	}()

	ctx, cancel := context.WithTimeout(context.Background(), startTimeout)
	defer cancel()
	info, err := m.call(ctx, p, "initialize", map[string]interface{}{
		"protocolVersion": 1,
		"clientCapabilities": map[string]interface{}{
			"fs":       map[string]interface{}{"readTextFile": false, "writeTextFile": false},
			"terminal": false,
		},
		"clientInfo": map[string]interface{}{"name": "antigem", "title": "AntiGem", "version": clientVersion},
	})
	if err != nil {
		m.stopProcess(p)
		if logs := m.recentLogs(6); len(logs) > 0 {
			return nil, fmt.Errorf("kiro-cli did not start: %v (%s)", err, strings.Join(logs, " | "))
		}
		return nil, fmt.Errorf("kiro-cli did not start: %w", err)
	}
	m.mu.Lock()
	m.initInfo = info
	m.mu.Unlock()
	return p, nil
}

// onExit fails the calls in flight and drops what belonged to the dead process.
func (m *Manager) onExit(p *process) {
	p.mu.Lock()
	calls := p.calls
	p.calls = map[int64]chan rpcResult{}
	p.mu.Unlock()
	for _, ch := range calls {
		ch <- rpcResult{err: errors.New("kiro-cli exited")}
	}
	m.evMu.Lock()
	for k, r := range m.pending {
		if r.gen == p.gen {
			delete(m.pending, k)
		}
	}
	for k := range m.pendingIDs {
		if strings.HasPrefix(k, fmt.Sprintf("%d:", p.gen)) {
			delete(m.pendingIDs, k)
		}
	}
	m.running = make(map[string]bool)
	m.attnFinal = nil
	m.evMu.Unlock()

	errText := ""
	if code := p.cmd.ProcessState; code != nil && !code.Success() {
		errText = code.String()
		if logs := m.recentLogs(4); len(logs) > 0 {
			errText += ": " + strings.Join(logs, " | ")
		}
	}
	m.broadcastState("exited", errText)
	attention.Default().AgentGone(attention.Kiro, errText)
}

func (m *Manager) stopProcess(p *process) {
	if p == nil || p.cmd.Process == nil {
		return
	}
	_ = p.stdin.Close()
	select {
	case <-p.exited:
		return
	case <-time.After(1500 * time.Millisecond):
	}
	pgid := p.cmd.Process.Pid
	procgroup.Terminate(pgid, false)
	select {
	case <-p.exited:
	case <-time.After(3 * time.Second):
		procgroup.Terminate(pgid, true)
		<-p.exited
	}
}

// Stop ends kiro-cli and everything it started. Running turns end with it.
func (m *Manager) Stop() {
	m.mu.Lock()
	p := m.proc
	m.mu.Unlock()
	m.stopProcess(p)
}

// StopAll is called when the bridge shuts down.
func (m *Manager) StopAll() { m.Stop() }

// --- JSON-RPC ----------------------------------------------------------------------------------

func (m *Manager) write(p *process, v interface{}) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	p.writeMu.Lock()
	defer p.writeMu.Unlock()
	if !p.alive() {
		return errors.New("kiro-cli is not running")
	}
	_, err = p.stdin.Write(append(b, '\n'))
	return err
}

func (m *Manager) notify(p *process, method string, params interface{}) error {
	msg := map[string]interface{}{"jsonrpc": "2.0", "method": method}
	if params != nil {
		msg["params"] = params
	}
	return m.write(p, msg)
}

// startCall sends one request to p and returns its id and the channel its answer will arrive on.
func (m *Manager) startCall(p *process, method string, params interface{}) (int64, chan rpcResult, error) {
	ch := make(chan rpcResult, 1)
	p.mu.Lock()
	p.nextID++
	id := p.nextID
	p.calls[id] = ch
	p.mu.Unlock()
	msg := map[string]interface{}{"jsonrpc": "2.0", "id": id, "method": method}
	if params != nil {
		if raw, ok := params.(json.RawMessage); ok {
			if len(raw) == 0 || string(raw) == "null" {
				raw = json.RawMessage("{}")
			}
			msg["params"] = raw
		} else {
			msg["params"] = params
		}
	} else {
		msg["params"] = map[string]interface{}{}
	}
	if err := m.write(p, msg); err != nil {
		p.mu.Lock()
		delete(p.calls, id)
		p.mu.Unlock()
		return 0, nil, err
	}
	return id, ch, nil
}

func (m *Manager) forgetCall(p *process, id int64) {
	p.mu.Lock()
	delete(p.calls, id)
	p.mu.Unlock()
}

// call sends one request to p and waits for its answer.
func (m *Manager) call(ctx context.Context, p *process, method string, params interface{}) (json.RawMessage, error) {
	id, ch, err := m.startCall(p, method, params)
	if err != nil {
		return nil, err
	}
	defer m.forgetCall(p, id)
	select {
	case r := <-ch:
		return r.result, r.err
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

// Call makes one ACP request, starting kiro-cli if needed.
func (m *Manager) Call(ctx context.Context, method string, params json.RawMessage) (json.RawMessage, error) {
	p, err := m.Ensure(ctx)
	if err != nil {
		return nil, err
	}
	if method == "session/cancel" {
		var head struct {
			SessionID string `json:"sessionId"`
		}
		_ = json.Unmarshal(params, &head)
		if err := m.notify(p, "session/cancel", params); err != nil {
			return nil, err
		}
		return json.RawMessage("{}"), nil
	}
	if method == "session/prompt" {
		var head struct {
			SessionID string `json:"sessionId"`
		}
		_ = json.Unmarshal(params, &head)
		sid := head.SessionID
		m.promptStarted(sid)
		id, ch, err := m.startCall(p, method, params)
		if err != nil {
			m.promptEnded(sid, nil, err)
			return nil, err
		}
		select {
		case r := <-ch:
			m.forgetCall(p, id)
			m.promptEnded(sid, r.result, r.err)
			return r.result, r.err
		case <-ctx.Done():
			// The HTTP caller gave up or timed out, but Kiro still runs the turn: keep the call registered so
			// the answer ends the turn in the attention feed when it arrives.
			go func() {
				r := <-ch
				m.forgetCall(p, id)
				m.promptEnded(sid, r.result, r.err)
			}()
			return nil, ctx.Err()
		}
	}
	res, err := m.call(ctx, p, method, params)
	if err == nil {
		m.trackResult(method, params, res)
	}
	return res, err
}

func (m *Manager) readLoop(p *process, r io.Reader) {
	rd := bufio.NewReaderSize(r, 1<<20)
	for {
		line, err := rd.ReadBytes('\n')
		if len(line) > 0 {
			m.handleLine(p, line)
		}
		if err != nil {
			return
		}
	}
}

func (m *Manager) handleLine(p *process, line []byte) {
	line = []byte(strings.TrimSpace(string(line)))
	if len(line) == 0 {
		return
	}
	var msg wireMessage
	if err := json.Unmarshal(line, &msg); err != nil {
		m.addLog("non-JSON output: " + truncate(string(line), 300))
		return
	}
	hasID := len(msg.ID) > 0 && string(msg.ID) != "null"
	switch {
	case msg.Method != "" && hasID:
		m.onServerRequest(p, msg, line)
	case msg.Method != "":
		m.onNotification(p, msg, line)
	case hasID:
		var id int64
		if json.Unmarshal(msg.ID, &id) != nil {
			return
		}
		p.mu.Lock()
		ch := p.calls[id]
		p.mu.Unlock()
		if ch == nil {
			return
		}
		if msg.Error != nil {
			ch <- rpcResult{err: msg.Error}
		} else {
			ch <- rpcResult{result: msg.Result}
		}
	}
}

func (m *Manager) onServerRequest(p *process, msg wireMessage, line []byte) {
	if msg.Method != "session/request_permission" {
		_ = m.write(p, map[string]interface{}{"jsonrpc": "2.0", "id": msg.ID, "error": map[string]interface{}{"code": -32601, "message": "not supported by AntiGem: " + msg.Method}})
		return
	}
	var head struct {
		SessionID string `json:"sessionId"`
	}
	_ = json.Unmarshal(msg.Params, &head)
	sid := head.SessionID
	m.evMu.Lock()
	m.reqCounter++
	key := fmt.Sprintf("r%d", m.reqCounter)
	req := &PendingRequest{Key: key, Method: msg.Method, Params: msg.Params, SessionID: sid, Received: time.Now(), rawID: msg.ID, gen: p.gen}
	m.pending[key] = req
	m.pendingIDs[fmt.Sprintf("%d:%s", p.gen, string(msg.ID))] = key
	req.Seq = m.appendLocked(line, key)
	m.attnRequestLocked(req)
	m.evMu.Unlock()
}

func (m *Manager) onNotification(p *process, msg wireMessage, line []byte) {
	m.evMu.Lock()
	defer m.evMu.Unlock()
	m.attnNotificationLocked(msg.Method, msg.Params)
	m.trackNotificationLocked(msg.Method, msg.Params)
	m.appendLocked(line, "")
}

// trackNotificationLocked keeps a session's model/mode in step with Kiro's own switches. evMu is held.
func (m *Manager) trackNotificationLocked(method string, params json.RawMessage) {
	if method != "_kiro.dev/agent/switched" {
		return
	}
	var p struct {
		SessionID string `json:"sessionId"`
		AgentName string `json:"agentName"`
		Model     string `json:"model"`
	}
	if json.Unmarshal(params, &p) != nil || p.SessionID == "" {
		return
	}
	st := m.sess[p.SessionID]
	if st == nil {
		st = &sessionState{}
		m.sess[p.SessionID] = st
	}
	if p.AgentName != "" {
		st.mode = p.AgentName
	}
	if p.Model != "" {
		st.model = p.Model
	}
}

// trackResult remembers what a session response said (its model, mode and cwd).
func (m *Manager) trackResult(method string, params, result json.RawMessage) {
	var req struct {
		SessionID string `json:"sessionId"`
		Cwd       string `json:"cwd"`
		ModelID   string `json:"modelId"`
		ModeID    string `json:"modeId"`
	}
	_ = json.Unmarshal(params, &req)
	var res struct {
		SessionID string `json:"sessionId"`
		Models    *struct {
			CurrentModelID string `json:"currentModelId"`
		} `json:"models"`
		Modes *struct {
			CurrentModeID string `json:"currentModeId"`
		} `json:"modes"`
	}
	if len(result) > 0 && json.Unmarshal(result, &res) != nil {
		return
	}
	sid := res.SessionID
	if sid == "" {
		sid = req.SessionID
	}
	if sid == "" {
		return
	}
	m.evMu.Lock()
	defer m.evMu.Unlock()
	st := m.sess[sid]
	if st == nil {
		st = &sessionState{}
		m.sess[sid] = st
	}
	if req.Cwd != "" {
		st.cwd = req.Cwd
	}
	if res.Models != nil && res.Models.CurrentModelID != "" {
		st.model = res.Models.CurrentModelID
	}
	if res.Modes != nil && res.Modes.CurrentModeID != "" {
		st.mode = res.Modes.CurrentModeID
	}
	switch method {
	case "session/set_model":
		if req.ModelID != "" {
			st.model = req.ModelID
		}
	case "session/set_mode":
		if req.ModeID != "" {
			st.mode = req.ModeID
		}
	}
}

// ReplyRequest answers a pending server→client request (exactly one of result / rpcErr).
func (m *Manager) ReplyRequest(key string, result json.RawMessage, rpcErr *RPCError) error {
	m.evMu.Lock()
	req, ok := m.pending[key]
	if ok {
		delete(m.pending, key)
		delete(m.pendingIDs, fmt.Sprintf("%d:%s", req.gen, string(req.rawID)))
	}
	m.evMu.Unlock()
	if !ok {
		return errors.New("this request was already answered or has expired")
	}
	attention.Default().RemoveWaiting(attention.Kiro, "", key)
	m.mu.Lock()
	p := m.proc
	m.mu.Unlock()
	if p == nil || p.gen != req.gen || !p.alive() {
		return errors.New("kiro-cli restarted; the request is gone")
	}
	msg := map[string]interface{}{"jsonrpc": "2.0", "id": req.rawID}
	if rpcErr != nil {
		msg["error"] = rpcErr
	} else {
		if len(result) == 0 {
			result = json.RawMessage("{}")
		}
		msg["result"] = result
	}
	return m.write(p, msg)
}

// PendingRequests lists the server→client requests still waiting for an answer, oldest first.
func (m *Manager) PendingRequests() []*PendingRequest {
	m.evMu.Lock()
	defer m.evMu.Unlock()
	return m.pendingLocked()
}

func (m *Manager) pendingLocked() []*PendingRequest {
	out := make([]*PendingRequest, 0, len(m.pending))
	for _, r := range m.pending {
		out = append(out, r)
	}
	for i := 1; i < len(out); i++ {
		for j := i; j > 0 && out[j].Seq < out[j-1].Seq; j-- {
			out[j], out[j-1] = out[j-1], out[j]
		}
	}
	return out
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "…"
}
