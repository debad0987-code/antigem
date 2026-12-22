// Package claude runs Claude Code CLI sessions for the app.
//
// Each conversation gets one long-lived `claude` process speaking the stream-json protocol over stdin/stdout
// (see CLAUDE_CLI_PROTOCOL.md). Clients attach over a WebSocket and can resume a paged
// transcript from a bounded snapshot of the current turn (live.go).
package claude

import (
	"bufio"
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"gemini-server/pkg/commands"
	"gemini-server/pkg/procgroup"
)

const (
	idleReapAfter   = 15 * time.Minute
	stderrTailBytes = 4096
)

// baseArgs are the flags the VS Code extension uses (minus IDE-only ones), plus readable thinking summaries.
var baseArgs = []string{
	"--output-format", "stream-json",
	"--verbose",
	"--input-format", "stream-json",
	"--permission-prompt-tool", "stdio",
	"--include-partial-messages",
	"--replay-user-messages",
	"--setting-sources=user,project,local",
	"--thinking-display", "summarized",
}

// SpawnOptions are applied the next time the session's process is started.
type SpawnOptions struct {
	Cwd            string `json:"cwd,omitempty"`
	Model          string `json:"model,omitempty"`
	PermissionMode string `json:"permission_mode,omitempty"`
	Effort         string `json:"effort,omitempty"`
	ForkFrom       string `json:"fork_from,omitempty"`
	// ResumeSessionAt (with ForkFrom) cuts the forked history after this message uuid (edit / regenerate).
	ResumeSessionAt string `json:"resume_session_at,omitempty"`
	// Thinking is "on" or "off".
	Thinking string `json:"thinking,omitempty"`
	// Crew: a Teams member's / Crew bot's persona, own MCP servers and tool limits (crew.go); an empty key removes it.
	Crew *CrewSpawn `json:"crew,omitempty"`
}

// Manager owns all Claude sessions of this bridge.
type Manager struct {
	HomeDir    string
	DefaultCwd string
	BinPath    string

	mu       sync.Mutex
	sessions map[string]*Session
	cache    liveCache
	mcpMu    sync.Mutex // serializes edits of Claude's MCP config files

	infoMu     sync.Mutex
	infoCache  map[string]cachedValue // `initialize` by the folder it ran in (its project's skills and commands)
	usageCache cachedValue

	logins loginRegistry

	// provMu guards agy_providers.json (custom providers and which chat runs on one)
	provMu sync.Mutex

	jobMu sync.Mutex
	job   *cliJob

	// subagentParents: subagent chat id → the session that ran it (see subagentParent)
	subagentParents sync.Map
}

func NewManager(homeDir, defaultCwd, customBin string) *Manager {
	// the app passes paths like "~/../usr/bin/claude" quoted, so the shell does not expand the tilde
	if customBin == "~" || strings.HasPrefix(customBin, "~/") {
		customBin = filepath.Join(homeDir, strings.TrimPrefix(customBin, "~"))
	}
	m := &Manager{
		HomeDir:    homeDir,
		DefaultCwd: defaultCwd,
		BinPath:    customBin,
		sessions:   make(map[string]*Session),
	}
	go m.reapLoop()
	go m.trimInlineMedia()
	return m
}

// ResolveBinary finds the `claude` executable.
func (m *Manager) ResolveBinary() (string, error) {
	candidates := []string{}
	if m.BinPath != "" {
		candidates = append(candidates, m.BinPath)
	}
	if env := os.Getenv("CLAUDE_BIN"); env != "" {
		candidates = append(candidates, env)
	}
	if p, err := exec.LookPath("claude"); err == nil {
		candidates = append(candidates, p)
	}
	candidates = append(candidates,
		filepath.Join(m.HomeDir, ".local", "bin", "claude"),
		filepath.Join(m.HomeDir, ".claude", "local", "claude"),
		"/usr/local/bin/claude",
		"/usr/bin/claude",
	)
	if runtime.GOOS == "windows" {
		// the native installer's claude.exe (PATH may not have it yet)
		candidates = append(candidates, filepath.Join(m.HomeDir, ".local", "bin", "claude.exe"))
	}
	if runtime.GOOS == "darwin" {
		// Homebrew on Apple silicon; an editor started from the Dock often has it missing from PATH
		candidates = append(candidates, "/opt/homebrew/bin/claude")
	}
	for _, c := range candidates {
		if fi, err := os.Stat(c); err == nil && !fi.IsDir() {
			return c, nil
		}
	}
	return "", errors.New("claude CLI not found (install Claude Code or set CLAUDE_BIN)")
}

// ProjectsDir is ~/.claude/projects.
func (m *Manager) ProjectsDir() string {
	return filepath.Join(m.HomeDir, ".claude", "projects")
}

// Session returns the session for id, creating an idle (not spawned) one if needed.
func (m *Manager) Session(id string) *Session {
	m.mu.Lock()
	defer m.mu.Unlock()
	s, ok := m.sessions[id]
	if !ok {
		if m.sessions == nil {
			m.sessions = make(map[string]*Session)
		}
		s = &Session{ID: id, mgr: m, processID: uuid.NewString(), subs: make(map[*subscriber]struct{}), lastActivity: time.Now()}
		m.sessions[id] = s
	}
	return s
}

// Existing returns the session for id only if it already exists.
func (m *Manager) Existing(id string) *Session {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.sessions[id]
}

// Remove kills and forgets a session.
func (m *Manager) Remove(id string) {
	m.mu.Lock()
	s := m.sessions[id]
	delete(m.sessions, id)
	m.mu.Unlock()
	if s != nil {
		s.Kill()
	}
}

// StopAll kills every running process (bridge shutdown).
func (m *Manager) StopAll() {
	m.mu.Lock()
	all := make([]*Session, 0, len(m.sessions))
	for _, s := range m.sessions {
		all = append(all, s)
	}
	m.mu.Unlock()
	for _, s := range all {
		s.Kill()
	}
}

// Snapshot reports live state per session id (used by the session list).
func (m *Manager) Snapshot() map[string]SessionState {
	m.mu.Lock()
	all := make([]*Session, 0, len(m.sessions))
	for _, s := range m.sessions {
		all = append(all, s)
	}
	m.mu.Unlock()
	out := make(map[string]SessionState, len(all))
	for _, s := range all {
		out[s.ID] = s.State()
	}
	return out
}

func (m *Manager) reapLoop() {
	t := time.NewTicker(time.Minute)
	defer t.Stop()
	for range t.C {
		m.mu.Lock()
		var idle []*Session
		for _, s := range m.sessions {
			s.mu.Lock()
			if s.cmd != nil && len(s.subs) == 0 && s.pendingTurns == 0 && time.Since(s.lastActivity) > idleReapAfter {
				idle = append(idle, s)
			}
			s.mu.Unlock()
		}
		m.mu.Unlock()
		for _, s := range idle {
			log.Printf("[claude] reaping idle session %s", s.ID)
			s.Kill()
		}
	}
}

// SessionState is what the app needs to know about a session's process.
type SessionState struct {
	ProcessID    string    `json:"process_id,omitempty"`
	Turn         *liveTurn `json:"turn,omitempty"` // opt-in history only
	Live         bool      `json:"live"`
	Busy         bool      `json:"busy"`
	PendingTurns int       `json:"pending_turns"`
	BufferStart  int64     `json:"buffer_start_seq"`
	NextSeq      int64     `json:"next_seq"`
	// Legacy clients replay from the transcript size at process start.
	HistoryOffset int64 `json:"history_offset"`
}

// Session is one conversation and (when spawned) its claude process.
type Session struct {
	commands commands.Tracker
	ID  string
	mgr *Manager

	mu            sync.Mutex
	cmd           *exec.Cmd
	stdin         io.WriteCloser
	opts          SpawnOptions
	processID     string
	nextSeq       int64
	historyOffset int64
	// pendingTurns is the number of prompts written and not finished yet: len(openCommands) + anonTurns.
	pendingTurns int
	// openCommands are the prompts (by uuid) the CLI has not finished. It reports each one with command_lifecycle
	// (queued → started → completed / cancelled). Counting `result` lines is wrong: a prompt sent while Claude
	// replies is injected into that turn at the next tool boundary, so two prompts can end with one result.
	openCommands map[string]struct{}
	// anonTurns are prompts written without a uuid, finished by a `result`.
	anonTurns int
	// sawLifecycle: this process reports command_lifecycle (older CLIs do not; then `result` finishes prompts)
	sawLifecycle bool
	stderrTail   []byte
	subs         map[*subscriber]struct{}
	lastActivity time.Time
	generation   int
	// historyCut is the rewind point the live process was started at: its transcript still ends with the old
	// branch until the first new prompt is written, so history is cut there while the process runs.
	historyCut *string
	// rewindPending: the rewind is cleared once this process gets its first prompt
	rewindPending bool
	// crewKey: the crew setup the live process was started with ("" = none)
	crewKey string
	// quietExit: the process is being stopped to restart on other settings (another provider), not an exit
	quietExit bool
	// attn: what this session tells the app's attention feed (attention.go)
	attn attnState
}

// HistoryCut is the rewind point of the live process, if it was started at one.
func (s *Session) HistoryCut() *string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.historyCut
}

func (s *Session) State() SessionState {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.stateLocked()
}

// Configure merges spawn options (used for the next spawn only).
func (s *Session) Configure(o SpawnOptions) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if o.Cwd != "" {
		s.opts.Cwd = o.Cwd
	}
	// "default" clears a value chosen before (the CLI then uses settings.json / its own default)
	if o.Model == "default" {
		s.opts.Model = ""
	} else if o.Model != "" {
		s.opts.Model = o.Model
	}
	if o.Model != "" {
		s.mgr.rememberSessionModel(s.ID, o.Model)
	}
	if o.PermissionMode != "" {
		s.opts.PermissionMode = o.PermissionMode
	}
	if o.Effort == "default" {
		s.opts.Effort = ""
	} else if o.Effort != "" {
		s.opts.Effort = o.Effort
	}
	if o.ForkFrom != "" {
		s.opts.ForkFrom = o.ForkFrom
	}
	if o.ResumeSessionAt != "" {
		s.opts.ResumeSessionAt = o.ResumeSessionAt
	}
	if o.Thinking != "" {
		s.opts.Thinking = o.Thinking
	}
	if o.Crew != nil {
		if o.Crew.Key == "" {
			s.opts.Crew = nil
		} else {
			s.opts.Crew = o.Crew
		}
	}
}

// Write sends one NDJSON line to the process, spawning it first if needed.
func (s *Session) Write(line []byte) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.cmd == nil {
		if err := s.spawnLocked(); err != nil {
			return err
		}
	}
	var head struct {
		Type string `json:"type"`
		UUID string `json:"uuid"`
	}
	payload := make([]byte, len(line)+1)
	copy(payload, line)
	payload[len(line)] = '\n'
	if n, err := s.stdin.Write(payload); err != nil || n != len(payload) {
		if err == nil {
			err = io.ErrShortWrite
		}
		return fmt.Errorf("write to claude: %w", err)
	}
	if json.Unmarshal(line, &head) == nil && head.Type == "user" {
		s.promptLocked(head.UUID, line)
		if head.UUID != "" {
			if s.openCommands == nil {
				s.openCommands = map[string]struct{}{}
			}
			s.openCommands[head.UUID] = struct{}{}
		} else {
			s.anonTurns++
		}
		s.recountTurnsLocked()
		if s.rewindPending {
			// the new prompt starts the new branch: from now on the transcript itself ends there
			s.rewindPending = false
			s.mgr.clearRewind(s.ID)
		}
	}
	if head.Type == "control_response" || head.Type == "control_request" {
		s.attnInputLocked(head.Type, line)
	}
	s.lastActivity = time.Now()
	if head.Type == "control_response" {
		var answer struct {
			Response struct {
				ID string `json:"request_id"`
			}
		}
		if json.Unmarshal(line, &answer) == nil && answer.Response.ID != "" {
			// All views, including one between history and attach, must drop the request.
			cancel, _ := json.Marshal(map[string]string{"type": "control_cancel_request", "request_id": answer.Response.ID})
			s.appendLocked(cancel, cancel)
		}
	}
	return nil
}

func (s *Session) spawnLocked() error {
	// a subagent's transcript is read-only: Claude cannot resume it
	if IsSubagentID(s.ID) {
		return errors.New("a subagent chat is read-only")
	}
	bin, err := s.mgr.ResolveBinary()
	if err != nil {
		return err
	}
	args := append([]string{}, baseArgs...)
	customProvider, thinkingBudget := false, 31999
	if providerID, model, custom := ParseModelRef(s.opts.Model); custom {
		p, ok := s.mgr.provider(providerID)
		if !ok {
			return fmt.Errorf("custom provider %q was removed; choose another model", providerID)
		}
		settings, err := s.mgr.providerSettingsFile(p, model)
		if err != nil {
			return fmt.Errorf("custom provider settings: %w", err)
		}
		customProvider, thinkingBudget = true, p.Limits(model).ThinkingBudget
		args = append(args, "--model", model, "--settings", settings)
	} else if s.opts.Model != "" {
		args = append(args, "--model", s.opts.Model)
	}
	// Bypass (skip every permission check) is never used: the app runs Claude in Auto unless the user chose a
	// default mode in settings.json (Auto falls back to Manual on models without it)
	mode := s.opts.PermissionMode
	if mode == "" {
		mode = s.mgr.defaultPermissionMode()
	}
	if mode == "bypassPermissions" {
		mode = "auto"
	}
	args = append(args, "--permission-mode", mode)
	if s.opts.Effort != "" {
		args = append(args, "--effort", s.opts.Effort)
	}
	switch s.opts.Thinking {
	case "off":
		args = append(args, "--thinking", "disabled")
	case "on":
		// a provider gets a thinking budget only when the user set one: many reject or ignore it
		if !customProvider || thinkingBudget > 0 {
			args = append(args, "--max-thinking-tokens", strconv.Itoa(thinkingBudget))
		}
	}
	// attachments of every chat live under one folder Claude may read without asking
	if root := s.mgr.attachmentsRoot(); os.MkdirAll(root, 0o700) == nil {
		args = append(args, "--add-dir", root)
	}
	// files the app copied from the phone for its chats (~/.antigem/uploads, where the Files screen's "~" points)
	if home, err := os.UserHomeDir(); err == nil && home != "" {
		if uploads := filepath.Join(home, ".antigem", "uploads"); os.MkdirAll(uploads, 0o700) == nil {
			args = append(args, "--add-dir", uploads)
		}
		// Agent memory: memory files and past chats Claude reads when the app tells it about them
		if mem := filepath.Join(home, ".antigem", "memory"); os.MkdirAll(mem, 0o700) == nil {
			args = append(args, "--add-dir", mem)
		}
	}
	if s.opts.Crew != nil {
		crew, err := s.mgr.crewArgs(s.ID, s.opts.Crew)
		if err != nil {
			return fmt.Errorf("crew setup: %w", err)
		}
		args = append(args, crew...)
	}

	transcript := s.mgr.FindTranscript(s.ID)
	rewindAt, rewinding := s.mgr.rewindPoint(s.ID)
	if rewinding && rewindAt == "" && transcript != "" {
		// the first prompt was edited: nothing is kept, the chat starts over under the same id
		_ = os.RemoveAll(strings.TrimSuffix(transcript, ".jsonl"))
		_ = os.Remove(transcript)
		transcript = ""
	}
	s.historyOffset = 0
	switch {
	case transcript != "":
		args = append(args, "--resume="+s.ID)
		if rewinding {
			args = append(args, "--resume-session-at="+rewindAt)
		}
		if fi, err := os.Stat(transcript); err == nil {
			s.historyOffset = fi.Size()
		}
	case s.opts.ForkFrom != "" && s.mgr.FindTranscript(s.opts.ForkFrom) != "":
		args = append(args, "--resume="+s.opts.ForkFrom, "--fork-session", "--session-id="+s.ID)
		if s.opts.ResumeSessionAt != "" {
			args = append(args, "--resume-session-at="+s.opts.ResumeSessionAt)
		}
	default:
		args = append(args, "--session-id="+s.ID)
	}

	cwd := s.opts.Cwd
	if cwd == "" && transcript != "" {
		cwd = transcriptCwd(transcript)
	}
	if fi, err := os.Stat(cwd); cwd == "" || err != nil || !fi.IsDir() {
		cwd = s.mgr.DefaultCwd
	}

	cmd := exec.Command(bin, args...)
	procgroup.HideConsole(cmd)
	cmd.Dir = cwd
	cmd.Env = os.Environ()
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	// Output goes through io.Pipes, not StdoutPipe/StderrPipe: then cmd.Wait returns only after the output is copied,
	// and wait() can let the readers finish before it reads stderrTail (StdoutPipe's read end is closed by Wait, which
	// can drop the last stderr and the final result line). WaitDelay keeps a child that holds the output open from
	// holding Wait up.
	stdoutR, stdoutW := io.Pipe()
	stderrR, stderrW := io.Pipe()
	cmd.Stdout = stdoutW
	cmd.Stderr = stderrW
	cmd.WaitDelay = 2 * time.Second
	if err := cmd.Start(); err != nil {
		_ = stdin.Close()
		_ = stdoutW.Close()
		_ = stderrW.Close()
		return fmt.Errorf("start claude: %w", err)
	}
	log.Printf("[claude] spawned session %s (pid %d) in %s: %s", s.ID, cmd.Process.Pid, cwd, strings.Join(args, " "))

	s.cmd = cmd
	s.stdin = stdin
	s.crewKey = crewKeyOf(s.opts.Crew)
	s.generation++
	oldID := s.processID
	s.processID = uuid.NewString()
	c := &s.mgr.cache
	c.mu.Lock()
	delete(c.replay, oldID)
	if old := c.turns[oldID]; old != nil && old.idle() && !rewinding {
		c.turns[s.processID] = old
	}
	delete(c.turns, oldID)
	c.mu.Unlock()
	s.resetTurnsLocked()
	s.stderrTail = nil
	s.historyCut = nil
	s.quietExit = false
	s.rewindPending = rewinding
	if rewinding {
		s.historyCut = &rewindAt
	}
	gen := s.generation

	readers := &sync.WaitGroup{}
	readers.Add(2)
	go func() { defer readers.Done(); s.readStderr(stderrR) }()
	go func() { defer readers.Done(); s.readStdout(stdoutR, gen) }()
	go s.wait(cmd, gen, func() {
		_ = stdoutW.Close()
		_ = stderrW.Close()
		readers.Wait()
	})

	s.broadcastLocked(stateMessage(s.stateLocked(), "spawned", nil, ""))
	return nil
}

func (s *Session) readStdout(r io.Reader, gen int) {
	br := bufio.NewReaderSize(r, 1<<20)
	for {
		line, err := br.ReadBytes('\n')
		if len(line) > 0 {
			line = bytes.TrimRight(line, "\r\n")
			if len(line) > 0 && json.Valid(line) {
				s.appendLine(line, gen)
			}
		}
		if err != nil {
			return
		}
	}
}

func (s *Session) appendLine(line []byte, gen int) {
	small := previewToolResults(s.mgr.historyWithMediaRefs(s.ID, line))
	s.mu.Lock()
	defer s.mu.Unlock()
	if gen == s.generation {
		s.appendLocked(line, small)
	}
}

func (s *Session) appendLocked(line, small []byte) {
	head := s.trackTurnLocked(line)
	if prompt := s.updateLiveLocked(head, small); prompt != nil {
		s.publishPromptLocked(prompt)
	}
	s.publishLocked(line, small)
}

func (s *Session) publishLocked(line, small []byte) {
	seq := s.nextSeq
	s.nextSeq++
	frame := lineMessage(seq, small)
	s.mgr.cache.remember(s.processID, frame)
	s.lastActivity = time.Now()
	var full []byte
	for sub := range s.subs {
		if sub.previews || bytes.Equal(line, small) {
			sub.send(frame)
		} else {
			if full == nil {
				full = lineMessage(seq, line)
			}
			sub.send(full)
		}
	}
}

// command_lifecycle completed / cancelled ends that prompt. A result ends
// an anonymous prompt, or one prompt on CLIs without lifecycle events.
func (s *Session) trackTurnLocked(line []byte) (head liveHeader) {
	if json.Unmarshal(line, &head) != nil {
		return
	}
	if head.Parent == "" && !head.Sidechain {
		s.commandLine(head, line)
	}
	s.attnLineLocked(head.Type, head.State, line)
	switch head.Type {
	case "command_lifecycle":
		s.sawLifecycle = true
		if head.State == "completed" || head.State == "cancelled" {
			delete(s.openCommands, head.CommandUUID)
		}
	case "result":
		if s.anonTurns > 0 {
			s.anonTurns--
		} else if !s.sawLifecycle {
			for id := range s.openCommands {
				delete(s.openCommands, id)
				break
			}
		}
	default:
		return
	}
	s.recountTurnsLocked()
	return
}

func (s *Session) recountTurnsLocked() {
	was := s.pendingTurns > 0
	s.pendingTurns = len(s.openCommands) + s.anonTurns
	if busy := s.pendingTurns > 0; busy != was {
		if !busy {
			s.commands.EndTurn(s.ID)
		}
		s.attnTurnEdgeLocked(busy)
	}
}

// resetTurnsLocked forgets all prompts (a new process, or the process is gone).
func (s *Session) resetTurnsLocked() {
	s.commands.Clear(s.ID)
	s.openCommands = nil
	s.anonTurns = 0
	s.sawLifecycle = false
	s.pendingTurns = 0
}

func (s *Session) readStderr(r io.Reader) {
	buf := make([]byte, 4096)
	for {
		n, err := r.Read(buf)
		if n > 0 {
			s.mu.Lock()
			s.stderrTail = append(s.stderrTail, buf[:n]...)
			if len(s.stderrTail) > stderrTailBytes {
				s.stderrTail = s.stderrTail[len(s.stderrTail)-stderrTailBytes:]
			}
			s.mu.Unlock()
		}
		if err != nil {
			return
		}
	}
}

// wait reports the process's exit. drain closes the output pipes and waits until the readers have handled all of it.
func (s *Session) wait(cmd *exec.Cmd, gen int, drain func()) {
	err := cmd.Wait()
	if errors.Is(err, exec.ErrWaitDelay) {
		err = nil // the process exited cleanly; only a child kept the output open
	}
	drain()
	s.mu.Lock()
	defer s.mu.Unlock()
	if gen != s.generation {
		return
	}
	code := 0
	if cmd.ProcessState != nil {
		code = cmd.ProcessState.ExitCode()
	}
	errText := strings.TrimSpace(string(s.stderrTail))
	if err != nil && errText == "" {
		errText = err.Error()
	}
	log.Printf("[claude] session %s exited (code %d)", s.ID, code)
	event, exitCode := "exited", &code
	if s.quietExit {
		// stopped by Restart: the next prompt starts the new process, nothing failed
		s.quietExit = false
		event, exitCode, errText = "restarted", nil, ""
	}
	s.cmd = nil
	s.stdin = nil
	s.attnExitLocked(event == "restarted", code, errText)
	s.resetTurnsLocked()
	// A result can precede the transcript flush. Keep its bounded fallback
	// after exit, but do not replay a dead process on top of history.
	c := &s.mgr.cache
	c.mu.Lock()
	delete(c.replay, s.processID)
	if t := c.turns[s.processID]; t != nil {
		t.finish()
		t.Queued = nil
	}
	c.mu.Unlock()
	s.historyOffset = 0
	s.historyCut = nil
	s.rewindPending = false
	s.broadcastLocked(stateMessage(s.stateLocked(), event, exitCode, errText))
}

// Restart stops the process so the next prompt starts a new one with the current options (the chat resumes from its
// transcript). Used when a chat moves to another provider, whose endpoint is fixed when the process starts.
func (s *Session) Restart() {
	s.mu.Lock()
	live := s.cmd != nil
	s.quietExit = live
	s.mu.Unlock()
	if live {
		s.KillAndWait(6 * time.Second)
	}
}

// Kill terminates the process (if any).
func (s *Session) Kill() {
	s.mu.Lock()
	cmd, stdin := s.cmd, s.stdin
	s.mu.Unlock()
	if stdin != nil {
		_ = stdin.Close()
	}
	if cmd != nil && cmd.Process != nil {
		if runtime.GOOS == "windows" {
			// no Interrupt there, and when claude is npm's claude.cmd only cmd.exe would die: kill the whole tree
			procgroup.Terminate(cmd.Process.Pid, true)
			return
		}
		_ = cmd.Process.Signal(os.Interrupt)
		go func() {
			time.Sleep(3 * time.Second)
			_ = cmd.Process.Kill()
		}()
	}
}

// KillAndWait terminates the process and waits (up to timeout) until it has exited, so it can no longer write
// to its transcript.
func (s *Session) KillAndWait(timeout time.Duration) {
	s.Kill()
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		s.mu.Lock()
		live := s.cmd != nil
		s.mu.Unlock()
		if !live {
			return
		}
		time.Sleep(100 * time.Millisecond)
	}
}

func (s *Session) stateLocked() SessionState {
	c := &s.mgr.cache
	c.mu.Lock()
	defer c.mu.Unlock()
	return s.stateWithCacheLocked()
}

func (s *Session) stateWithCacheLocked() SessionState {
	start := s.nextSeq
	if w := s.mgr.cache.replay[s.processID]; w != nil {
		start -= int64(len(w.frames))
	}
	return SessionState{
		Live:          s.cmd != nil,
		Busy:          s.pendingTurns > 0,
		PendingTurns:  s.pendingTurns,
		ProcessID:     s.processID,
		BufferStart:   start,
		NextSeq:       s.nextSeq,
		HistoryOffset: s.historyOffset,
	}
}

func (s *Session) broadcastLocked(msg []byte) {
	for sub := range s.subs {
		sub.send(msg)
	}
}

// --- bridge → app frames ---------------------------------------------------------------------

func lineMessage(seq int64, line []byte) []byte {
	b, _ := json.Marshal(struct {
		Type string          `json:"type"`
		Seq  int64           `json:"seq"`
		Data json.RawMessage `json:"data"`
	}{"bridge_line", seq, line})
	return b
}

func stateMessage(st SessionState, event string, exitCode *int, errText string) []byte {
	b, _ := json.Marshal(struct {
		Type     string       `json:"type"`
		Event    string       `json:"event"`
		State    SessionState `json:"state"`
		ExitCode *int         `json:"exit_code,omitempty"`
		Error    string       `json:"error,omitempty"`
	}{"bridge_state", event, st, exitCode, errText})
	return b
}

func errorMessage(text string) []byte {
	b, _ := json.Marshal(struct {
		Type  string `json:"type"`
		Error string `json:"error"`
	}{"bridge_error", text})
	return b
}

// Running exposes only aggregate process state for an authorized status read.
func (m *Manager) Running() bool {
	for _, state := range m.Snapshot() {
		if state.Live {
			return true
		}
	}
	return false
}
