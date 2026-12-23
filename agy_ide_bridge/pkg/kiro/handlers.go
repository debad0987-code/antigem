package kiro

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
)

var upgrader = websocket.Upgrader{
	CheckOrigin:     func(r *http.Request) bool { return true },
	ReadBufferSize:  64 << 10,
	WriteBufferSize: 64 << 10,
}

// ServeHTTP routes /api/kiro/.
//
//	GET  /api/kiro/status                  installed? version, binary, login, kiro-cli running, recent log lines
//	POST /api/kiro/start | /restart | /stop   control the kiro-cli acp process
//	POST /api/kiro/trust-all {"enabled"}  YOLO: start kiro-cli with --trust-all-tools (restarts it when changed)
//	POST /api/kiro/rpc {"method","params","timeout_ms"?}   one ACP request → {"success","result"|"error"}
//	GET  /api/kiro/requests                server→client requests waiting for an answer (approvals)
//	POST /api/kiro/requests/{key}/reply {"result"} | {"error":{"code","message"}}
//	GET  /api/kiro/ws?since=N              WebSocket: every notification and request, sequence-numbered
//	GET  /api/kiro/sessions                Kiro chats on disk, newest first
//	POST /api/kiro/sessions/{id}/{rename|delete}
//	GET  /api/kiro/auth                    cached `kiro-cli whoami` answer
//	POST /api/kiro/login | GET /api/kiro/login/job   device-code login (Builder ID) started by the bridge
//	POST /api/kiro/logout
//	GET  /api/kiro/cli/job; POST /api/kiro/cli/install   install or update Kiro CLI
//	GET  /api/kiro/mcp; POST /api/kiro/mcp   MCP servers in ~/.kiro/settings/mcp.json (save, toggle, remove)
//	GET  /api/kiro/powers; POST /api/kiro/powers   installed Kiro Powers (~/.kiro/powers), install / uninstall
//	GET  /api/kiro/permissions; POST /api/kiro/permissions   user permissions.yaml rules
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/kiro")
	switch {
	case path == "/ws":
		m.serveWS(w, r)
	case path == "/rpc" && r.Method == http.MethodPost:
		m.handleRPC(w, r)
	case path == "/requests" && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "requests": m.PendingRequests()})
	case strings.HasPrefix(path, "/requests/") && strings.HasSuffix(path, "/reply") && r.Method == http.MethodPost:
		m.handleReply(w, r, strings.TrimSuffix(strings.TrimPrefix(path, "/requests/"), "/reply"))
	case path == "/status" && r.Method == http.MethodGet:
		m.handleStatus(w, r)
	case path == "/start" && r.Method == http.MethodPost:
		if _, err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/restart" && r.Method == http.MethodPost:
		m.Stop()
		if _, err := m.Ensure(r.Context()); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/stop" && r.Method == http.MethodPost:
		m.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/trust-all" && r.Method == http.MethodPost:
		var body struct {
			Enabled bool `json:"enabled"`
		}
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": `expected {"enabled": true|false}`})
			return
		}
		m.SetTrustAll(body.Enabled)
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "enabled": body.Enabled})
	case path == "/sessions" && r.Method == http.MethodGet:
		list := m.ListSessions()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "sessions": list})
	case strings.HasPrefix(path, "/sessions/") && r.Method == http.MethodPost:
		m.handleSessionAction(w, r, strings.TrimPrefix(path, "/sessions/"))
	case path == "/auth" && r.Method == http.MethodGet:
		m.handleAuth(w, r)
	case path == "/login" && r.Method == http.MethodPost:
		m.handleLoginStart(w, r)
	case path == "/login/job" && r.Method == http.MethodGet:
		m.handleLoginJob(w, r)
	case path == "/logout" && r.Method == http.MethodPost:
		m.handleLogout(w, r)
	case path == "/cli/job" || strings.HasPrefix(path, "/cli/"):
		m.handleInstall(w, r, strings.TrimPrefix(path, "/cli/"))
	case path == "/mcp" && (r.Method == http.MethodGet || r.Method == http.MethodPost):
		m.handleMcp(w, r)
	case path == "/powers" && (r.Method == http.MethodGet || r.Method == http.MethodPost):
		m.handlePowers(w, r)
	case path == "/permissions" && (r.Method == http.MethodGet || r.Method == http.MethodPost):
		m.handlePermissions(w, r)
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown kiro endpoint"})
	}
}

func (m *Manager) handleStatus(w http.ResponseWriter, r *http.Request) {
	resp := map[string]interface{}{"success": true}
	bin, err := m.ResolveBinary()
	if err != nil {
		resp["installed"] = false
		resp["error"] = err.Error()
		resp["install_root"] = m.InstallRoot()
		m.mu.Lock()
		resp["starting"] = m.starting != nil
		if m.startErr != nil && !errors.Is(m.startErr, errNotInstalled) {
			resp["start_error"] = m.startErr.Error()
		}
		m.mu.Unlock()
		resp["running"] = false
		resp["logs"] = m.recentLogs(20)
		writeJSON(w, http.StatusOK, resp)
		return
	}
	resp["installed"] = true
	resp["binary"] = bin
	resp["version"] = m.Version(bin)
	resp["install_root"] = m.InstallRoot()
	resp["sessions_dir"] = filepath.Join(m.HomeDir, ".kiro", "sessions", "cli")

	// whoami is slow (it talks to AWS): serve what we know and refresh in the background
	auth := m.AuthInfo()
	for k, v := range auth {
		resp[k] = v
	}
	if time.Since(m.whoamiAt) > authTTL {
		m.refreshWhoamiAsync()
	}

	m.mu.Lock()
	running := m.proc != nil && m.proc.alive() && m.starting == nil
	resp["starting"] = m.starting != nil
	// "not installed" from a start before it was installed is not true any more
	if m.startErr != nil && !running && !errors.Is(m.startErr, errNotInstalled) {
		resp["start_error"] = m.startErr.Error()
	}
	if running {
		resp["uptime_seconds"] = int(time.Since(m.proc.started).Seconds())
		if len(m.initInfo) > 0 {
			resp["server"] = m.initInfo
		}
	}
	m.mu.Unlock()
	resp["running"] = running
	m.evMu.Lock()
	resp["pending_requests"] = len(m.pending)
	resp["running_sessions"] = len(m.running)
	m.evMu.Unlock()
	resp["logs"] = m.recentLogs(20)
	writeJSON(w, http.StatusOK, resp)
}

func (m *Manager) handleRPC(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Method    string          `json:"method"`
		Params    json.RawMessage `json:"params"`
		TimeoutMs int             `json:"timeout_ms"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<20)).Decode(&body); err != nil || body.Method == "" {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "expected {\"method\", \"params\"}"})
		return
	}
	if bridgeOwnedMethods[body.Method] {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": body.Method + " is handled by the bridge"})
		return
	}
	timeout := 5 * time.Minute
	if body.TimeoutMs > 0 {
		timeout = time.Duration(body.TimeoutMs) * time.Millisecond
		if timeout > 60*time.Minute {
			timeout = 60 * time.Minute
		}
	}
	ctx, cancel := context.WithTimeout(r.Context(), timeout)
	defer cancel()
	res, err := m.Call(ctx, body.Method, body.Params)
	if err != nil {
		resp := map[string]interface{}{"success": false, "error": err.Error()}
		var rpcErr *RPCError
		if errors.As(err, &rpcErr) {
			resp["error"] = rpcErr.Message
			resp["code"] = rpcErr.Code
			if len(rpcErr.Data) > 0 && string(rpcErr.Data) != "null" {
				var data interface{}
				if json.Unmarshal(rpcErr.Data, &data) == nil {
					resp["data"] = data
				}
			}
		} else if errors.Is(err, errNotInstalled) || strings.Contains(err.Error(), "kiro-cli did not start") || strings.Contains(err.Error(), "starting kiro-cli") || strings.Contains(err.Error(), "not running") || strings.Contains(err.Error(), "exited") {
			// the server could not be reached at all (not installed, did not start, exited)
			resp["kiro_unavailable"] = true
		}
		writeJSON(w, http.StatusOK, resp)
		return
	}
	if len(res) == 0 {
		res = json.RawMessage("null")
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "result": res})
}

func (m *Manager) handleReply(w http.ResponseWriter, r *http.Request, key string) {
	var body struct {
		Result json.RawMessage `json:"result"`
		Error  *RPCError       `json:"error"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16<<20)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "expected {\"result\"} or {\"error\"}"})
		return
	}
	if err := m.ReplyRequest(key, body.Result, body.Error); err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

// --- event stream ------------------------------------------------------------------------------

// subscriber is one WebSocket following the event stream.
type subscriber struct {
	conn *websocket.Conn
	ch   chan []byte
	done chan struct{}
	once sync.Once
}

func (s *subscriber) send(b []byte) {
	select {
	case <-s.done:
	case s.ch <- b:
	default:
		// client too slow: drop it, it reconnects with ?since=
		s.close()
	}
}

func (s *subscriber) close() {
	s.once.Do(func() {
		close(s.done)
		_ = s.conn.Close()
	})
}

func (s *subscriber) writeLoop() {
	ping := time.NewTicker(30 * time.Second)
	defer ping.Stop()
	for {
		select {
		case <-s.done:
			return
		case b := <-s.ch:
			if err := s.conn.WriteMessage(websocket.TextMessage, b); err != nil {
				s.close()
				return
			}
		case <-ping.C:
			if err := s.conn.WriteControl(websocket.PingMessage, nil, time.Now().Add(10*time.Second)); err != nil {
				s.close()
				return
			}
		}
	}
}

// appendLocked adds one protocol message to the buffer and sends it to every subscriber (caller holds evMu).
func (m *Manager) appendLocked(raw []byte, key string) int64 {
	seq := m.nextSeq
	m.nextSeq++
	frame, _ := json.Marshal(struct {
		Type string          `json:"type"`
		Seq  int64           `json:"seq"`
		Key  string          `json:"key,omitempty"`
		Data json.RawMessage `json:"data"`
	}{"bridge_line", seq, key, raw})
	m.events = append(m.events, event{seq: seq, frame: frame})
	m.evBytes += len(frame)
	drop := 0
	for len(m.events)-drop > maxBufferedEvents || (m.evBytes > maxBufferedBytes && len(m.events)-drop > 1) {
		m.evBytes -= len(m.events[drop].frame)
		drop++
	}
	if drop > 0 {
		m.events = append([]event(nil), m.events[drop:]...)
	}
	for sub := range m.subs {
		sub.send(frame)
	}
	return seq
}

// BridgeState is sent to the app when it attaches and whenever kiro-cli starts or exits.
type BridgeState struct {
	Running     bool              `json:"running"`
	Generation  int64             `json:"generation"`
	BufferStart int64             `json:"buffer_start"`
	NextSeq     int64             `json:"next_seq"`
	Pending     []*PendingRequest `json:"pending"`
}

func (m *Manager) stateFrame(event, errText string) []byte {
	m.mu.Lock()
	running := m.proc != nil && m.proc.alive() && m.starting == nil
	gen := m.gen
	m.mu.Unlock()
	if event == "exited" {
		running = false
	}
	m.evMu.Lock()
	st := BridgeState{Running: running, Generation: gen, NextSeq: m.nextSeq, Pending: m.pendingLocked()}
	st.BufferStart = m.nextSeq
	if len(m.events) > 0 {
		st.BufferStart = m.events[0].seq
	}
	m.evMu.Unlock()
	b, _ := json.Marshal(struct {
		Type  string      `json:"type"`
		Event string      `json:"event"`
		State BridgeState `json:"state"`
		Error string      `json:"error,omitempty"`
	}{"bridge_state", event, st, errText})
	return b
}

func (m *Manager) broadcastState(event, errText string) {
	frame := m.stateFrame(event, errText)
	m.evMu.Lock()
	for sub := range m.subs {
		sub.send(frame)
	}
	m.evMu.Unlock()
}

// serveWS streams the event buffer: first a bridge_state "attached" frame, then (with ?since=N) every buffered
// event from N on, then live events. If N is older than buffer_start the app has missed events and should reload
// what it shows (session/load or the app's saved transcript).
func (m *Manager) serveWS(w http.ResponseWriter, r *http.Request) {
	since, err := strconv.ParseInt(r.URL.Query().Get("since"), 10, 64)
	if err != nil {
		since = -1
	}
	conn, err := upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
	// The HTTP server's read/write timeouts survive the hijack; this socket lives much longer.
	_ = conn.UnderlyingConn().SetDeadline(time.Time{})
	conn.SetReadLimit(1 << 20)

	sub := &subscriber{conn: conn, ch: make(chan []byte, maxBufferedEvents+1024), done: make(chan struct{})}
	attached := m.stateFrame("attached", "")
	m.evMu.Lock()
	sub.send(attached)
	if since >= 0 {
		for _, ev := range m.events {
			if ev.seq >= since {
				sub.send(ev.frame)
			}
		}
	}
	m.subs[sub] = struct{}{}
	m.evMu.Unlock()

	go sub.writeLoop()
	defer func() {
		m.evMu.Lock()
		delete(m.subs, sub)
		m.evMu.Unlock()
		sub.close()
	}()
	// the app only listens; reading keeps pongs and the close handshake working
	for {
		if _, _, err := conn.ReadMessage(); err != nil {
			return
		}
	}
}

// --- sessions on disk --------------------------------------------------------------------------

type sessionFile struct {
	SessionID string `json:"session_id"`
	Cwd       string `json:"cwd"`
	CreatedAt string `json:"created_at"`
	UpdatedAt string `json:"updated_at"`
	Title     string `json:"title"`
	State     struct {
		AgentName string `json:"agent_name"`
		Model     struct {
			ModelID string `json:"model_id"`
		} `json:"rts_model_state"`
	} `json:"session_state"`
}

func (m *Manager) sessionsDir() string {
	return filepath.Join(m.HomeDir, ".kiro", "sessions", "cli")
}

// ListSessions reads ~/.kiro/sessions/cli/*.json, newest first.
func (m *Manager) ListSessions() []Session {
	dir := m.sessionsDir()
	entries, err := os.ReadDir(dir)
	if err != nil {
		return []Session{}
	}
	out := make([]Session, 0, len(entries))
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".json") {
			continue
		}
		b, err := os.ReadFile(filepath.Join(dir, e.Name()))
		if err != nil {
			continue
		}
		var sf sessionFile
		if json.Unmarshal(b, &sf) != nil || sf.SessionID == "" {
			continue
		}
		s := Session{
			ID:        sf.SessionID,
			Title:     sf.Title,
			Cwd:       sf.Cwd,
			CreatedAt: sf.CreatedAt,
			UpdatedAt: sf.UpdatedAt,
			CreatedMs: parseMillis(sf.CreatedAt),
			UpdatedMs: parseMillis(sf.UpdatedAt),
			Model:     sf.State.Model.ModelID,
			Mode:      sf.State.AgentName,
		}
		if s.Title == "" {
			s.Title = firstPrompt(filepath.Join(dir, strings.TrimSuffix(e.Name(), ".json")+".jsonl"))
		}
		out = append(out, s)
	}
	m.evMu.Lock()
	for i := range out {
		if m.running[out[i].ID] {
			out[i].Running = true
		}
		if st := m.sess[out[i].ID]; st != nil {
			if st.model != "" {
				out[i].Model = st.model
			}
			if st.mode != "" {
				out[i].Mode = st.mode
			}
		}
	}
	m.evMu.Unlock()
	sort.Slice(out, func(i, j int) bool {
		if out[i].UpdatedMs != out[j].UpdatedMs {
			return out[i].UpdatedMs > out[j].UpdatedMs
		}
		return out[i].ID < out[j].ID
	})
	return out
}

func parseMillis(s string) int64 {
	if s == "" {
		return 0
	}
	if t, err := time.Parse(time.RFC3339Nano, s); err == nil {
		return t.UnixMilli()
	}
	return 0
}

// firstPrompt reads the first user prompt from a session's .jsonl (a new chat's title is set only after a turn).
func firstPrompt(path string) string {
	b, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	for _, line := range strings.Split(string(b), "\n") {
		line = strings.TrimSpace(line)
		if line == "" || !strings.Contains(line, `"Prompt"`) {
			continue
		}
		var row struct {
			Kind string `json:"kind"`
			Data struct {
				Content []struct {
					Kind string `json:"kind"`
					Data string `json:"data"`
				} `json:"content"`
			} `json:"data"`
		}
		if json.Unmarshal([]byte(line), &row) != nil || row.Kind != "Prompt" {
			continue
		}
		for _, c := range row.Data.Content {
			if c.Kind == "text" && strings.TrimSpace(c.Data) != "" {
				t := strings.TrimSpace(c.Data)
				if r := []rune(t); len(r) > 80 {
					t = string(r[:80]) + "…"
				}
				return t
			}
		}
	}
	return ""
}

func validSessionID(id string) bool {
	if id == "" || len(id) > 64 {
		return false
	}
	for _, c := range id {
		if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_') {
			return false
		}
	}
	return true
}

func (m *Manager) handleSessionAction(w http.ResponseWriter, r *http.Request, rest string) {
	parts := strings.SplitN(rest, "/", 2)
	if len(parts) != 2 || !validSessionID(parts[0]) {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown kiro session action"})
		return
	}
	id, action := parts[0], parts[1]
	base := filepath.Join(m.sessionsDir(), id)
	switch action {
	case "delete":
		_ = os.Remove(base + ".json")
		_ = os.Remove(base + ".jsonl")
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case "rename":
		var body struct {
			Title string `json:"title"`
		}
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&body); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": `expected {"title"}`})
			return
		}
		b, err := os.ReadFile(base + ".json")
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "session not found"})
			return
		}
		var doc map[string]interface{}
		if err := json.Unmarshal(b, &doc); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "unreadable session file"})
			return
		}
		doc["title"] = strings.TrimSpace(body.Title)
		out, err := json.Marshal(doc)
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		tmp := base + ".json.tmp"
		if err := os.WriteFile(tmp, out, 0o600); err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		if err := os.Rename(tmp, base+".json"); err != nil {
			_ = os.Remove(tmp)
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown kiro session action"})
	}
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
