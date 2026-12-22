package claude

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/gorilla/websocket"

	"gemini-server/pkg/procgroup"
)

var sessionIDRe = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)

var upgrader = websocket.Upgrader{
	CheckOrigin:     func(r *http.Request) bool { return true },
	ReadBufferSize:  64 << 10,
	WriteBufferSize: 64 << 10,
}

// ServeHTTP routes everything under /api/claude/.
//
//	GET    /api/claude/status                   CLI installed? version, `claude auth status --json`
//	GET    /api/claude/info[?refresh=1]         `initialize` response (models, commands, account)
//	POST   /api/claude/auth/logout              `claude auth logout`
//	GET    /api/claude/sessions                 session list for the sidebar
//	GET    /api/claude/sessions/{id}/history    main-chain transcript entries + live state (?full=1: also the live part;
//	                                            ?live_turn=1: saved page plus a turn at state.next_seq;
//	                                            ?media=refs: pictures as files, not base64, see history_media.go)
//	POST   /api/claude/sessions/{id}/title      {"title": "..."}
//	POST   /api/claude/sessions/{id}/archive    {"archived": true|false} (kept by the bridge, see archive.go)
//	POST   /api/claude/sessions/{id}/kill       stop the process
//	POST   /api/claude/sessions/{id}/rewind     {"before": "<prompt uuid>"} edit an earlier prompt in place
//	POST   /api/claude/sessions/{id}/fork       {"new_id", "title"} copy the chat under a new id
//	DELETE /api/claude/sessions/{id}            delete transcript (and stop the process)
//	GET    /api/claude/session?id=..&since=..   WebSocket: NDJSON relay to the session's process
//	GET    /api/claude/voice?language=en        WebSocket: dictation relay (16 kHz PCM in, transcripts out)
//	POST   /api/claude/auth/login               start OAuth login {"method":"claudeai"|"console"}
//	GET    /api/claude/auth/login/{id}          login state; POST …/code {"code"}; DELETE cancels
//	GET    /api/claude/usage[?refresh=1]        plan limits & cost (`get_usage`)
//	GET|PUT /api/claude/settings                ~/.claude/settings.json
//	PATCH   /api/claude/settings                {"api_timeout_sec": seconds}, 0 clears the override
//	/api/claude/providers[/{id}[/fetch-models]] custom Anthropic-compatible providers (see providers.go)
//	GET|PUT /api/claude/memory?scope=user|project&cwd=  CLAUDE.md
//	GET|DELETE /api/claude/memory/auto?cwd=[&name=]     notes Claude saved by itself for the project
//	GET|POST|DELETE /api/claude/mcp             MCP servers (status / add / remove)
//	POST   /api/claude/mcp/device-id            update the phone tools key of a configured MCP server
//	GET    /api/claude/plugins                  installed + available plugins, marketplaces
//	POST   /api/claude/plugins/{install|uninstall|enable|disable|update|marketplace-add|marketplace-remove|marketplace-update}
//	GET    /api/claude/cli/job; POST /api/claude/cli/{install|update}
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimSuffix(strings.TrimPrefix(r.URL.Path, "/api/claude"), "/")
	switch {
	case path == "/commands" && r.Method == http.MethodGet:
		id := r.URL.Query().Get("session_id")
		if !sessionIDRe.MatchString(id) {
			http.Error(w, "invalid session id", http.StatusBadRequest)
			return
		}
		m.Session(id).commands.ServeHTTP(w, r)
	case path == "/session":
		m.serveSessionWS(w, r)
	case path == "/voice":
		m.serveVoiceWS(w, r)
	case path == "/auth/login" || strings.HasPrefix(path, "/auth/login/"):
		m.handleLogin(w, r, strings.TrimPrefix(strings.TrimPrefix(path, "/auth/login"), "/"))
	case path == "/usage" && r.Method == http.MethodGet:
		m.handleUsage(w, r)
	case path == "/settings":
		m.handleSettings(w, r)
	case path == "/providers" || strings.HasPrefix(path, "/providers/"):
		m.handleProviders(w, r, strings.TrimPrefix(strings.TrimPrefix(path, "/providers"), "/"))
	case path == "/memory":
		m.handleMemory(w, r)
	case path == "/memory/auto":
		m.handleAutoMemory(w, r)
	case path == "/mcp":
		m.handleMcp(w, r)
	case path == "/mcp/device-id" && r.Method == http.MethodPost:
		m.handleMcpDeviceID(w, r)
	case path == "/plugins" || strings.HasPrefix(path, "/plugins/"):
		m.handlePlugins(w, r, strings.TrimPrefix(strings.TrimPrefix(path, "/plugins"), "/"))
	case path == "/cli/job" || strings.HasPrefix(path, "/cli/"):
		m.handleCLIJob(w, r, strings.TrimPrefix(path, "/cli/"))
	case path == "/attachments" || strings.HasPrefix(path, "/attachments/"):
		m.handleAttachments(w, r, strings.TrimPrefix(strings.TrimPrefix(path, "/attachments"), "/"))
	case path == "/sandbox" && r.Method == http.MethodGet:
		m.handleSandbox(w, r)
	case path == "/status" && r.Method == http.MethodGet:
		m.handleStatus(w, r)
	case path == "/info" && r.Method == http.MethodGet:
		m.handleInfo(w, r)
	case path == "/auth/logout" && r.Method == http.MethodPost:
		m.handleLogout(w, r)
	case path == "/sessions" && r.Method == http.MethodGet:
		if r.URL.Query().Get("subagents") == "1" {
			// the VS Code extension's form: chats only, each with its subagent runs (subagents_by_session.go)
			writeJSON(w, http.StatusOK, map[string]interface{}{"sessions": m.ListSessionsWithSubagents()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"sessions": m.ListSessions()})
	case strings.HasPrefix(path, "/sessions/"):
		m.handleSessionREST(w, r, strings.TrimPrefix(path, "/sessions/"))
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown claude endpoint"})
	}
}

func (m *Manager) handleSessionREST(w http.ResponseWriter, r *http.Request, rest string) {
	parts := strings.Split(rest, "/")
	id := parts[0]
	action := ""
	if len(parts) > 1 {
		action = parts[1]
	}
	if subagentIDRe.MatchString(id) {
		// a subagent's transcript ("agent-<id>") can be read, renamed and deleted (it cannot be resumed)
		readIt := (action == "history" || action == "tool-result") && r.Method == http.MethodGet
		renameIt := action == "title" && r.Method == http.MethodPost
		deleteIt := action == "" && r.Method == http.MethodDelete
		if !readIt && !renameIt && !deleteIt {
			writeJSON(w, http.StatusForbidden, map[string]interface{}{"success": false, "error": "a subagent chat is read-only"})
			return
		}
	} else if !sessionIDRe.MatchString(id) {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid session id"})
		return
	}
	switch {
	case action == "restart" && r.Method == http.MethodPost:
		// stops the chat's process; the next message starts a new one with the current settings (history is kept)
		s := m.Existing(id)
		switch {
		case s == nil || !s.State().Live:
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "restarted": false})
		case s.State().Busy:
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "this chat is replying; restart it when the reply is done"})
		default:
			s.Restart()
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "restarted": true})
		}
	case action == "subagents" && r.Method == http.MethodGet && len(parts) == 2:
		// the session's subagent runs with their Agent tool calls (the VS Code extension; subagents_by_session.go),
		// + the transcript's own size / time: a client showing a chat another process writes polls this cheaply
		resp := map[string]interface{}{"success": true, "subagents": m.Subagents(id)}
		if t := m.FindTranscript(id); t != "" {
			if fi, err := os.Stat(t); err == nil {
				resp["updated_at"] = fi.ModTime().UnixMilli()
				resp["size_bytes"] = fi.Size()
			}
		}
		writeJSON(w, http.StatusOK, resp)
	case action == "subagents" && r.Method == http.MethodGet && len(parts) == 4 && parts[3] == "history":
		if budget, err := strconv.ParseInt(r.URL.Query().Get("tail_bytes"), 10, 64); err == nil && budget > 0 {
			before, err := strconv.ParseInt(r.URL.Query().Get("before_off"), 10, 64)
			if err != nil {
				before = -1
			}
			plan, err := m.subagentPage(id, parts[2], budget, before)
			if err != nil {
				writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": err.Error()})
				return
			}
			m.writeHistory(w, id, plan, SessionState{}, true, true, r.URL.Query().Get("preview") == "1")
			return
		}
		// The VS Code incremental API uses a byte offset instead of pages.
		from, _ := strconv.ParseInt(r.URL.Query().Get("from"), 10, 64)
		entries, next, err := m.SubagentHistory(id, parts[2], from)
		if err != nil {
			writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "subagent not found"})
			return
		}
		var sub *SubagentSummary
		for _, s := range m.Subagents(id) {
			if s.AgentID == parts[2] {
				s := s
				sub = &s
				break
			}
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "entries": entries, "next": next, "subagent": sub})
	case action == "tool-result" && r.Method == http.MethodGet:
		// one tool call's result line in full (a card opened whose page carried a preview, see history_preview.go)
		raw, err := m.toolResultLine(id, r.URL.Query().Get("tool_use_id"))
		if err != nil || raw == nil {
			writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "tool result not found"})
			return
		}
		if r.URL.Query().Get("media") == "refs" {
			raw = m.historyWithMediaRefs(id, raw)
		}
		w.Header().Set("Content-Type", "application/json")
		fmt.Fprintf(w, `{"success":true,"entry":%s}`, raw)
	case action == "history" && r.Method == http.MethodGet:
		// full=1: everything the transcript holds so far, also while the chat's process is live (a read without
		// attaching: export, Jarvis reading a task's reply). Legacy attaches
		// without live_turn leave the entire live process to WS replay.
		full := r.URL.Query().Get("full") == "1"
		st := SessionState{}
		var maxBytes int64
		var cut *string
		if !full && r.URL.Query().Get("live_turn") == "1" && !IsSubagentID(id) {
			// Pin the file extent, turn and first unseen sequence before the
			// potentially slow scan. No process lock is held while paging.
			st, maxBytes, cut = m.Session(id).historySnapshot()
		} else if s := m.Existing(id); s != nil {
			st = s.State()
			if st.Live && !full {
				maxBytes = st.HistoryOffset
				if maxBytes == 0 {
					maxBytes = -1 // new session: everything comes from the live buffer
				}
				cut = s.HistoryCut()
			}
		}
		if cut == nil && (full || r.URL.Query().Get("live_turn") != "1") {
			if at, ok := m.rewindPoint(id); ok {
				cut = &at
			}
		}
		// media=refs: pictures leave the entries (prompt images become files of the chat), see history_media.go
		mediaRefs := r.URL.Query().Get("media") == "refs"
		// preview=1: big tool results as previews (history_preview.go)
		previews := r.URL.Query().Get("preview") == "1"
		plan := &historyPlan{}
		if maxBytes >= 0 {
			var err error
			if plan, err = m.planHistory(id, maxBytes, cut); err != nil {
				writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
				return
			}
		}
		// Once the latest prompt is on the chain, its predecessor belongs
		// to normal pagination. Never sneak it back onto a smaller page.
		if st.Turn != nil && st.Turn.Previous != nil {
			var prompt liveHeader
			if json.Unmarshal(st.Turn.Prompt, &prompt) == nil && prompt.UUID == plan.latestPrompt {
				st.Turn.Previous = nil
			}
		}
		// tail_bytes=B[&before_off=O]: a page of the newest whole turns (up to B bytes of lines, at least one turn)
		// before the line at file offset O; the answer says has_more and first_off (the cursor for the next page)
		paged := false
		if tb, err := strconv.ParseInt(r.URL.Query().Get("tail_bytes"), 10, 64); err == nil && tb > 0 {
			before := int64(-1)
			if bo, err := strconv.ParseInt(r.URL.Query().Get("before_off"), 10, 64); err == nil && bo >= 0 {
				before = bo
			}
			plan.tail(tb, before)
			paged = true
		}
		m.writeHistory(w, id, plan, st, mediaRefs, paged, previews)
	case action == "title" && r.Method == http.MethodPost:
		var body struct {
			Title string `json:"title"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil || strings.TrimSpace(body.Title) == "" {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "title required"})
			return
		}
		if err := m.RenameSession(id, strings.TrimSpace(body.Title)); err != nil {
			writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case action == "archive" && r.Method == http.MethodPost:
		var body struct {
			Archived *bool `json:"archived"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil || body.Archived == nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "archived (true/false) required"})
			return
		}
		if *body.Archived && m.FindTranscript(id) == "" {
			writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "session not found"})
			return
		}
		if err := m.SetSessionArchived(id, *body.Archived); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case action == "rewind" && r.Method == http.MethodPost:
		var body struct {
			Before string `json:"before"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil || !sessionIDRe.MatchString(body.Before) {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "before (prompt uuid) required"})
			return
		}
		if err := m.RewindSession(id, body.Before); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case action == "fork" && r.Method == http.MethodPost:
		var body struct {
			NewID string `json:"new_id"`
			Title string `json:"title"`
		}
		if err := json.NewDecoder(r.Body).Decode(&body); err != nil || !sessionIDRe.MatchString(body.NewID) {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "new_id required"})
			return
		}
		if err := m.ForkSession(id, body.NewID, strings.TrimSpace(body.Title)); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case action == "kill" && r.Method == http.MethodPost:
		if s := m.Existing(id); s != nil {
			s.Kill()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case action == "" && r.Method == http.MethodDelete:
		if err := m.DeleteSession(id); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown session endpoint"})
	}
}

// --- WebSocket ---------------------------------------------------------------------------------

// A disconnected or slow reader must not pin arbitrarily many evicted
// frames. Charge pending writes across all subscribers, including replay.
const maxQueuedFrameBytes = 16 << 20

type subscriber struct {
	conn     *websocket.Conn
	ch       chan []byte
	budget   *atomic.Int64
	previews bool
	mu       sync.Mutex
	closed   bool
}

func (s *subscriber) send(b []byte) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.closed {
		return
	}
	if s.budget.Add(int64(len(b))) <= maxQueuedFrameBytes {
		select {
		case s.ch <- b:
			return
		default:
		}
	}
	s.budget.Add(-int64(len(b)))
	s.closeLocked()
}

func (s *subscriber) closeLocked() {
	if !s.closed {
		s.closed = true
		close(s.ch)
		_ = s.conn.Close()
	}
}

func (s *subscriber) close() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.closeLocked()
}

func (s *subscriber) writeLoop() {
	for b := range s.ch {
		err := s.conn.WriteMessage(websocket.TextMessage, b)
		s.budget.Add(-int64(len(b)))
		if err != nil {
			s.close()
			for remaining := range s.ch {
				s.budget.Add(-int64(len(remaining)))
			}
			return
		}
	}
}

func (m *Manager) serveSessionWS(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	id := q.Get("id")
	if !sessionIDRe.MatchString(id) {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "invalid session id"})
		return
	}
	since, err := strconv.ParseInt(q.Get("since"), 10, 64)
	if err != nil {
		since = -1
	}
	conn, err := upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	// The HTTP server's read/write timeouts survive the hijack; a chat socket lives much longer.
	_ = conn.UnderlyingConn().SetDeadline(time.Time{})
	conn.SetReadLimit(256 << 20)

	sess := m.Session(id)
	sess.Configure(SpawnOptions{
		Cwd:             q.Get("cwd"),
		Model:           q.Get("model"),
		PermissionMode:  q.Get("permission_mode"),
		Effort:          q.Get("effort"),
		ForkFrom:        q.Get("fork_from"),
		ResumeSessionAt: q.Get("resume_session_at"),
		Thinking:        q.Get("thinking"),
	})

	sub := &subscriber{conn: conn, ch: make(chan []byte, maxReplayLines+128),
		budget: &m.cache.queued, previews: q.Get("preview") == "1"}
	sess.mu.Lock()
	m.cache.mu.Lock()
	st := sess.stateWithCacheLocked()
	var replay [][]byte
	if w := m.cache.replay[sess.processID]; w != nil && since >= 0 && since < st.NextSeq {
		replay = append(replay, w.frames[max(0, since-st.BufferStart):]...)
	}
	m.cache.mu.Unlock()
	sub.send(stateMessage(st, "attached", nil, ""))
	for _, frame := range replay {
		sub.send(frame)
	}
	sess.subs[sub] = struct{}{}
	sess.lastActivity = time.Now()
	sess.mu.Unlock()

	go sub.writeLoop()
	defer func() {
		sess.mu.Lock()
		delete(sess.subs, sub)
		sess.lastActivity = time.Now()
		sess.mu.Unlock()
		sub.close()
	}()

	for {
		_, msg, err := conn.ReadMessage()
		if err != nil {
			return
		}
		var head struct {
			Type string `json:"type"`
		}
		if json.Unmarshal(msg, &head) != nil {
			sub.send(errorMessage("invalid JSON frame"))
			continue
		}
		switch head.Type {
		case "bridge_config":
			var o SpawnOptions
			_ = json.Unmarshal(msg, &o)
			sess.Configure(o)
			// a Teams member whose setup changed: its next prompt starts a process on the new one
			sess.RestartForCrew()
		case "bridge_restart":
			// options of the new process (another provider), applied by the next prompt
			var o SpawnOptions
			_ = json.Unmarshal(msg, &o)
			sess.Configure(o)
			sess.Restart()
		case "bridge_kill":
			sess.Kill()
		default:
			if head.Type == "user" {
				// the setup changed while a turn ran: restart now that it is over
				sess.RestartForCrew()
			}
			if err := sess.Write(msg); err != nil {
				sub.send(errorMessage(err.Error()))
			}
		}
	}
}

// --- CLI status / info / logout ----------------------------------------------------------------

func (m *Manager) runCLI(timeout time.Duration, args ...string) ([]byte, error) {
	bin, err := m.ResolveBinary()
	if err != nil {
		return nil, err
	}
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, args...)
	cmd.Dir = m.HomeDir
	procgroup.HideConsole(cmd)
	return cmd.Output()
}

func (m *Manager) handleStatus(w http.ResponseWriter, r *http.Request) {
	bin, err := m.ResolveBinary()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "installed": false, "error": err.Error()})
		return
	}
	resp := map[string]interface{}{"success": true, "installed": true, "bin_path": bin}
	// both start a node process; on a phone that takes seconds, so run them side by side
	version := make(chan string, 1)
	go func() {
		out, err := m.runCLI(15*time.Second, "--version")
		if err != nil {
			version <- ""
			return
		}
		version <- strings.TrimSpace(string(out))
	}()
	out, err := m.runCLI(20*time.Second, "auth", "status", "--json")
	if v := <-version; v != "" {
		resp["version"] = v
	} else if runtime.GOOS == "android" && !m.hasNativeVersion() {
		// the app's wrapper is always there; Claude itself is not installed yet
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "installed": false, "error": "Claude Code is not installed"})
		return
	}
	var auth map[string]interface{}
	if len(out) > 0 && json.Unmarshal(out, &auth) == nil {
		resp["auth"] = auth
	} else if err != nil {
		resp["auth_error"] = err.Error()
	}
	writeJSON(w, http.StatusOK, resp)
}

func (m *Manager) handleLogout(w http.ResponseWriter, r *http.Request) {
	if _, err := m.runCLI(30*time.Second, "auth", "logout"); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	m.invalidateCaches()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

func (m *Manager) handleInfo(w http.ResponseWriter, r *http.Request) {
	info, err := m.Info(r.URL.Query().Get("refresh") == "1", r.URL.Query().Get("cwd"))
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	// the mode new chats start in (read fresh: settings.json may have changed since the cached initialize)
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "info": info, "default_mode": m.defaultPermissionMode()})
}

// writeHistory streams a /history answer: the same JSON object as before ({entries, state, model_ref, success}), but
// written one entry at a time, so a long chat is never built in memory as a whole. A read error midway ends the
// entries and reports success false with the error.
func (m *Manager) writeHistory(w http.ResponseWriter, id string, plan *historyPlan, st SessionState, mediaRefs, paged, previews bool) {
	state, err := json.Marshal(st)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	modelRef, _ := json.Marshal(m.SessionModelRef(id))
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(http.StatusOK)
	bw := bufio.NewWriterSize(w, 64<<10)
	defer bw.Flush()
	bw.WriteString(`{"state":`)
	bw.Write(state)
	bw.WriteString(`,"model_ref":`)
	bw.Write(modelRef)
	bw.WriteString(`,"entries":[`)
	first := true
	err = plan.each(func(raw []byte) error {
		if mediaRefs {
			raw = m.historyWithMediaRefs(id, raw)
		}
		if previews {
			raw = previewToolResults(raw)
		}
		if !json.Valid(raw) {
			return nil // a damaged line is left out, as the old full read did (it could not be returned as JSON)
		}
		if !first {
			bw.WriteByte(',')
		}
		first = false
		_, werr := bw.Write(raw)
		return werr
	})
	if err != nil {
		msg, _ := json.Marshal(err.Error())
		bw.WriteString(`],"success":false,"error":`)
		bw.Write(msg)
		bw.WriteString("}")
		return
	}
	bw.WriteString(`],"success":true`)
	if paged {
		// page_bytes + prev_turn_bytes: what a request for one more page asks for (a turn bigger than a page budget
		// never fitted a budget grown by a fixed step: a 12 MB reply kept the turn before it out for good)
		fmt.Fprintf(bw, `,"has_more":%t,"first_off":%d,"page_bytes":%d,"prev_turn_bytes":%d`, plan.hasMore, plan.firstOff(), plan.pageBytes, plan.prevTurnBytes)
	}
	if t := m.FindTranscript(id); t != "" {
		if fi, err := os.Stat(t); err == nil {
			fmt.Fprintf(bw, `,"updated_at":%d,"size_bytes":%d`, fi.ModTime().UnixMilli(), fi.Size())
		}
	}
	bw.WriteString("}")
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
