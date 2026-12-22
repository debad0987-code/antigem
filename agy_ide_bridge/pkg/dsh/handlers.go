package dsh

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"

	"gemini-server/pkg/cliutil"
)

var upgrader = websocket.Upgrader{
	CheckOrigin:     func(r *http.Request) bool { return true },
	ReadBufferSize:  64 << 10,
	WriteBufferSize: 64 << 10,
}

// ServeHTTP routes /api/dsh/.
//
//	GET  /api/dsh/status                     install, versions, Node/ripgrep, running, recent log, pending, statuses
//	POST /api/dsh/start | /restart | /stop   control the dsh process (running turns end on restart/stop)
//	POST /api/dsh/rpc {"method","params","timeout_ms"?}   one SDK call → {"success","result"|"error"}
//	GET  /api/dsh/requests                   approvals / questions waiting for an answer
//	POST /api/dsh/requests/{key}/reply {"result"} | {"error":{"code","message"}}
//	GET  /api/dsh/ws?since=N                 WebSocket: every notification and request, sequence-numbered, plus
//	                                         live-only "bridge_live" frames (typing, tool calls; never replayed)
//	GET  /api/dsh/cli/job; POST /api/dsh/cli/{install|update|remove}
//	GET  /api/dsh/config; POST /api/dsh/config {provider?, model?, reasoning_effort?, max_tokens?, keys?,
//	                                            custom_providers?, mcp?, model_titles?, idle_stop_minutes?, web?}
//	POST /api/dsh/providers/fetch-models {provider fields, "api_key"?}   an endpoint's models and what they can do
//	POST /api/dsh/providers/test {provider fields, "api_key"?, "model"?}   one short message through the provider
//	GET  /api/dsh/models[?start=1]           every provider's models with efforts and context (needs dsh running)
//	POST /api/dsh/cancel {"session_id"}      stop the chat's turn and its shell jobs
//	POST /api/dsh/cancel-turn {"session_id"} stop only the chat's turn before a replacement prompt
//	GET  /api/dsh/jobs?session_id=ID         live jobs for one chat, independent of transcript pages
//	POST /api/dsh/kill-job {"session_id","job_id"}   stop one shell job
//	POST /api/dsh/model {"session_id","provider","model","reasoning_effort"?}   switch one chat's model
//	GET  /api/dsh/sessions                   chats on disk, newest first (works while dsh is stopped)
//	GET  /api/dsh/transcript?session=ID[&tail=N[&max_bytes=B][&before_seq=S]|&after_seq=S]   a chat's events, or a
//	                                         page of them (the last N turns, fewer when bigger than B bytes)
//	GET  /api/dsh/event?session=ID&seq=S       one event of a chat's log, whole (an opened card whose page had a preview)
//	GET  /api/dsh/attachment?sha256=HEX      a picture sent in a chat
//	POST /api/dsh/sessions/{id}/rename {"title"} | /archive {"archived"?} | /delete
//	/api/dsh/plugins[/…], GET /api/dsh/web[?session=ID]   plugins and browser access (plugins.go)
//	GET|POST /api/dsh/approvals          what each chat may do before it asks (approvals.go)
func (m *Manager) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimPrefix(r.URL.Path, "/api/dsh")
	switch {
	case path == "/ws":
		m.serveWS(w, r)
	case path == "/status" && r.Method == http.MethodGet:
		m.handleStatus(w, r)
	case strings.HasPrefix(path, "/cli/"):
		m.handleInstall(w, r, strings.TrimPrefix(path, "/cli/"))
	case path == "/rpc" && r.Method == http.MethodPost:
		m.handleRPC(w, r)
	case path == "/requests" && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "requests": m.PendingRequests()})
	case strings.HasPrefix(path, "/requests/") && strings.HasSuffix(path, "/reply") && r.Method == http.MethodPost:
		m.handleReply(w, r, strings.TrimSuffix(strings.TrimPrefix(path, "/requests/"), "/reply"))
	case path == "/start" && r.Method == http.MethodPost:
		m.respondStart(w, r)
	case path == "/restart" && r.Method == http.MethodPost:
		m.Stop()
		m.respondStart(w, r)
	case path == "/stop" && r.Method == http.MethodPost:
		m.Stop()
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	case path == "/config":
		m.handleConfig(w, r)
	case path == "/providers/fetch-models" && r.Method == http.MethodPost:
		m.handleFetchModels(w, r)
	case path == "/providers/test" && r.Method == http.MethodPost:
		m.handleTestProvider(w, r)
	case path == "/models" && r.Method == http.MethodGet:
		m.handleModels(w, r)
	case (path == "/cancel" || path == "/cancel-turn") && r.Method == http.MethodPost:
		m.handleCancel(w, r, path == "/cancel-turn")
	case path == "/jobs" && r.Method == http.MethodGet:
		id := r.URL.Query().Get("session_id")
		if id == "" {
			badRequest(w, "session_id is required")
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
		defer cancel()
		jobs, err := m.control(ctx, "jobs", map[string]string{"sessionId": id})
		if err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "jobs": jobs})
	case path == "/kill-job" && r.Method == http.MethodPost:
		m.handleKillJob(w, r)
	case path == "/model" && r.Method == http.MethodPost:
		m.handleSetModel(w, r)
	case path == "/sessions" && r.Method == http.MethodGet:
		list, err := m.ListSessions()
		if err != nil {
			fail(w, err)
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "sessions": list})
	case path == "/event" && r.Method == http.MethodGet:
		m.handleEvent(w, r)
	case path == "/transcript" && r.Method == http.MethodGet:
		m.handleTranscript(w, r)
	case path == "/attachment" && r.Method == http.MethodGet:
		m.handleAttachment(w, r)
	case strings.HasPrefix(path, "/sessions/") && r.Method == http.MethodPost:
		m.handleSessionAction(w, r, strings.TrimPrefix(path, "/sessions/"))
	case path == "/plugins" || strings.HasPrefix(path, "/plugins/"):
		m.handlePlugins(w, r, strings.TrimPrefix(strings.TrimPrefix(path, "/plugins"), "/"))
	case path == "/web" && r.Method == http.MethodGet:
		m.handleWeb(w, r)
	case path == "/approvals":
		m.handleApprovals(w, r)
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown dsh endpoint"})
	}
}

func fail(w http.ResponseWriter, err error) {
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
}

func badRequest(w http.ResponseWriter, msg string) {
	writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": msg})
}

func (m *Manager) respondStart(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), startTimeout)
	defer cancel()
	if _, err := m.Ensure(ctx); err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

func (m *Manager) handleStatus(w http.ResponseWriter, r *http.Request) {
	cfg := m.cfg.load()
	version := m.Version()
	resp := map[string]interface{}{
		"success":              true,
		"platform":             runtime.GOOS + "/" + runtime.GOARCH,
		"android":              m.android(),
		"installed":            m.Installed(),
		"version":              version,
		"pinned_version":       pinnedDshVersion,
		"update_available":     m.BinPath == "" && version != "" && version != pinnedDshVersion,
		// installed with npm (before 2026-12-05): the app asks the user to reinstall; the install job (Check & repair)
		// installs it again with pnpm
		"reinstall_needed":     m.BinPath == "" && version != "" && !pnpmInstalled(m.l.versionDir(version)),
		"custom_bin":           m.BinPath,
		"min_node_version":     minNodeVersion,
		"install_size_bytes":   installedSize,
		"install_needed_bytes": installSpaceNeeded,
		"free_bytes":           freeBytes(m.l.root),
		"provider":             cfg.Provider,
		"model":                cfg.Model,
		"has_key":              cfg.hasKey(cfg.Provider),
		"profile":              profileName,
		"web":                  cfg.Web,
		"web_port":             cfg.WebPort,
	}
	if node := m.nodeBin(); node != "" {
		v := m.toolVersion(node)
		resp["node"] = node
		resp["node_version"] = v
		resp["node_ok"] = versionAtLeast(v, minNodeVersion)
	} else {
		resp["node_ok"] = false
	}
	if m.android() {
		resp["ripgrep_ok"] = m.ripgrepBin() != ""
	}
	m.mu.Lock()
	running := m.proc != nil && m.proc.alive() && m.starting == nil
	resp["starting"] = m.starting != nil
	if m.startErr != nil && !running && !errors.Is(m.startErr, errNotInstalled) {
		resp["error"] = m.startErr.Error()
	}
	var proc *process
	if running {
		proc = m.proc
		resp["uptime_seconds"] = int(time.Since(m.proc.started).Seconds())
		resp["route"] = m.proc.route
		if len(m.initInfo) > 0 {
			resp["server"] = m.initInfo
		}
	}
	m.mu.Unlock()
	resp["running"] = running
	if proc != nil {
		// settings changed since dsh started: they apply when it restarts (on its next idle use)
		resp["restart_pending"] = m.stale(proc)
	}
	m.evMu.Lock()
	resp["pending_requests"] = len(m.pending)
	resp["running_jobs"] = len(m.jobs)
	m.evMu.Unlock()
	resp["statuses"] = m.sessionStatuses()
	resp["logs"] = m.recentLogs(30)
	m.jobMu.Lock()
	if m.job != nil {
		resp["job"] = m.job.snapshot()
	}
	m.jobMu.Unlock()
	writeJSON(w, http.StatusOK, resp)
}

func (m *Manager) handleRPC(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Method    string          `json:"method"`
		Params    json.RawMessage `json:"params"`
		TimeoutMs int             `json:"timeout_ms"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<20)).Decode(&body); err != nil || body.Method == "" {
		badRequest(w, `expected {"method", "params"}`)
		return
	}
	if bridgeOwnedMethods[body.Method] {
		badRequest(w, body.Method+" is handled by the bridge")
		return
	}
	timeout := 4 * time.Minute // includes a cold dsh start
	if body.TimeoutMs > 0 {
		timeout = time.Duration(body.TimeoutMs) * time.Millisecond
		if timeout > 30*time.Minute {
			timeout = 30 * time.Minute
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
			if len(rpcErr.Data) > 0 {
				resp["data"] = rpcErr.Data
			}
		} else {
			resp["dsh_unavailable"] = true
			if errors.Is(err, errNotInstalled) {
				resp["not_installed"] = true
			}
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
		badRequest(w, `expected {"result"} or {"error"}`)
		return
	}
	if err := m.ReplyRequest(key, body.Result, body.Error); err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

var envNameRe = regexp.MustCompile(`^[A-Z_][A-Z0-9_]{0,127}$`)

func (m *Manager) handleConfig(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodGet {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "config": publicConfig(m.cfg.load())})
		return
	}
	if r.Method != http.MethodPost && r.Method != http.MethodPut {
		writeJSON(w, http.StatusMethodNotAllowed, map[string]interface{}{"success": false, "error": "use GET or POST"})
		return
	}
	var body struct {
		Provider        *string           `json:"provider"`
		Model           *string           `json:"model"`
		ReasoningEffort *string           `json:"reasoning_effort"`
		MaxTokens       *int              `json:"max_tokens"`
		Keys            map[string]string `json:"keys"`
		CustomProviders *[]CustomProvider `json:"custom_providers"`
		Mcp             *[]McpServer      `json:"mcp"`
		ModelTitles        *bool             `json:"model_titles"`
		IdleStopMinutes    *int              `json:"idle_stop_minutes"`
		ResponseTimeoutSec *int              `json:"response_timeout_sec"`
		Web                *bool             `json:"web"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&body); err != nil {
		badRequest(w, "invalid JSON")
		return
	}
	cfg := m.cfg.load()
	if body.Provider != nil {
		cfg.Provider = strings.TrimSpace(*body.Provider)
		if body.Model == nil {
			cfg.Model = "" // the provider's default
		}
	}
	if body.Model != nil {
		cfg.Model = strings.TrimSpace(*body.Model)
	}
	if body.ReasoningEffort != nil {
		cfg.ReasoningEffort = strings.TrimSpace(*body.ReasoningEffort)
	}
	if body.MaxTokens != nil {
		cfg.MaxTokens = *body.MaxTokens
	}
	if body.ModelTitles != nil {
		v := *body.ModelTitles
		cfg.ModelTitles = &v
	}
	if body.IdleStopMinutes != nil {
		v := *body.IdleStopMinutes
		if v < 0 {
			v = 0
		}
		cfg.IdleStopMinutes = &v
	}
	if body.ResponseTimeoutSec != nil {
		v := *body.ResponseTimeoutSec
		if v < 0 {
			v = 0
		}
		cfg.ResponseTimeoutSec = v
	}
	if body.Web != nil {
		cfg.Web = *body.Web
		if cfg.Web && cfg.WebPort == 0 {
			cfg.WebPort = pickWebPort()
		}
	}
	keys := map[string]string{}
	for k, v := range cfg.Keys {
		keys[k] = v
	}
	for k, v := range body.Keys {
		k = strings.TrimSpace(k)
		if !envNameRe.MatchString(k) {
			badRequest(w, "invalid key name "+k)
			return
		}
		if v = strings.TrimSpace(v); v == "" {
			delete(keys, k)
		} else {
			keys[k] = v
		}
	}
	if body.CustomProviders != nil {
		if err := validateCustomProviders(*body.CustomProviders); err != nil {
			fail(w, err)
			return
		}
		// a removed provider's key goes with it
		kept := map[string]bool{}
		for _, p := range *body.CustomProviders {
			kept[customKeyEnv(p.ID)] = true
		}
		for _, p := range cfg.CustomProviders {
			if env := customKeyEnv(p.ID); !kept[env] {
				delete(keys, env)
			}
		}
		cfg.CustomProviders = *body.CustomProviders
	}
	cfg.Keys = keys
	if body.Mcp != nil {
		if err := validateMcp(*body.Mcp); err != nil {
			fail(w, err)
			return
		}
		cfg.Mcp = *body.Mcp
	}
	if providerByID(cfg.Provider) == nil && cfg.custom(cfg.Provider) == nil {
		fail(w, fmt.Errorf("unknown provider %q", cfg.Provider))
		return
	}
	if err := m.cfg.save(cfg); err != nil {
		fail(w, err)
		return
	}
	cfg = m.cfg.load()
	restart := false
	if p := m.liveProc(); p != nil {
		restart = m.stale(p)
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "config": publicConfig(cfg),
		// dsh reads these at its start: it restarts on its next use while no chat is running
		"restart_pending": restart})
}

func (m *Manager) handleModels(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), startTimeout)
	defer cancel()
	if r.URL.Query().Get("start") == "1" {
		if _, err := m.Ensure(ctx); err != nil {
			fail(w, err)
			return
		}
	}
	res, err := m.control(ctx, "models", nil)
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error(), "running": m.Running()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "models": res})
}

func (m *Manager) handleCancel(w http.ResponseWriter, r *http.Request, turnOnly bool) {
	var body struct {
		SessionID string `json:"session_id"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<16)).Decode(&body); err != nil || body.SessionID == "" {
		badRequest(w, `expected {"session_id"}`)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	method := "cancel"
	if turnOnly {
		method = "cancelTurn"
	}
	res, err := m.control(ctx, method, map[string]string{"sessionId": body.SessionID})
	if err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "result": res})
}

func (m *Manager) handleKillJob(w http.ResponseWriter, r *http.Request) {
	var body struct {
		SessionID string `json:"session_id"`
		JobID     string `json:"job_id"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<16)).Decode(&body); err != nil || body.SessionID == "" || body.JobID == "" {
		badRequest(w, `expected {"session_id", "job_id"}`)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	if _, err := m.control(ctx, "killJob", map[string]string{"sessionId": body.SessionID, "jobId": body.JobID}); err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

func (m *Manager) handleSetModel(w http.ResponseWriter, r *http.Request) {
	var body struct {
		SessionID       string `json:"session_id"`
		Provider        string `json:"provider"`
		Model           string `json:"model"`
		ReasoningEffort string `json:"reasoning_effort"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<16)).Decode(&body); err != nil || body.SessionID == "" || body.Provider == "" || body.Model == "" {
		badRequest(w, `expected {"session_id", "provider", "model"}`)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), startTimeout)
	defer cancel()
	p, err := m.Ensure(ctx)
	if err != nil {
		fail(w, err)
		return
	}
	if err := m.ensureLoaded(ctx, p, body.SessionID, false); err != nil {
		fail(w, err)
		return
	}
	// a new chat has no agent until dsh creates it: reading its folder creates it without a turn
	if m.sessionDir(body.SessionID) == "" {
		if _, err := m.call(ctx, p, "session/working-directory/get", map[string]string{"sessionId": body.SessionID}); err != nil {
			fail(w, err)
			return
		}
	}
	params := map[string]string{"sessionId": body.SessionID, "provider": body.Provider, "model": body.Model}
	if body.ReasoningEffort != "" {
		params["reasoningEffort"] = body.ReasoningEffort
	}
	if _, err := m.control(ctx, "setModel", params); err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

func (m *Manager) handleTranscript(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	num := func(name string, def int64) (int64, bool) {
		v := q.Get(name)
		if v == "" {
			return def, true
		}
		n, err := strconv.ParseInt(v, 10, 64)
		return n, err == nil && n >= 0
	}
	tail, ok1 := num("tail", 0)
	before, ok2 := num("before_seq", -1)
	after, ok3 := num("after_seq", -1)
	maxBytes, ok4 := num("max_bytes", 0)
	id := q.Get("session")
	if !ok1 || !ok2 || !ok3 || !ok4 || !sessionIDRe.MatchString(id) {
		badRequest(w, "expected ?session=ID[&tail=N[&before_seq=S]|&after_seq=S][&max_bytes=B]")
		return
	}
	t, err := m.readTranscript(r.Context(), id, int(tail), int(maxBytes), before, after, q.Get("memory") == "1")
	if err != nil {
		fail(w, err)
		return
	}
	// preview=1: big tool results as previews (transcript_preview.go)
	if q.Get("preview") == "1" {
		previewTranscript(t)
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "transcript": t})
}

// handleEvent answers one event of a chat's log, whole: {"success", "event"}.
func (m *Manager) handleEvent(w http.ResponseWriter, r *http.Request) {
	id := r.URL.Query().Get("session")
	seq, err := strconv.ParseInt(r.URL.Query().Get("seq"), 10, 64)
	if err != nil || seq < 0 || !sessionIDRe.MatchString(id) {
		badRequest(w, "expected ?session=ID&seq=S")
		return
	}
	ev, err := m.ReadEvent(r.Context(), id, seq)
	if err != nil {
		fail(w, err)
		return
	}
	if ev == nil {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "no such event"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "event": ev})
}

// handleAttachment serves a picture sent in a chat (content-addressed, so it is cached for good).
func (m *Manager) handleAttachment(w http.ResponseWriter, r *http.Request) {
	path := m.attachmentFile(r.URL.Query().Get("sha256"))
	if path == "" {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "no such picture"})
		return
	}
	f, err := os.Open(path)
	if err != nil {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "no such picture"})
		return
	}
	defer f.Close()
	head := make([]byte, 512)
	n, _ := io.ReadFull(f, head)
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		fail(w, err)
		return
	}
	fi, err := f.Stat()
	if err != nil {
		fail(w, err)
		return
	}
	w.Header().Set("Content-Type", http.DetectContentType(head[:n]))
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	http.ServeContent(w, r, "", fi.ModTime(), f)
}

func (m *Manager) handleSessionAction(w http.ResponseWriter, r *http.Request, rest string) {
	parts := strings.SplitN(rest, "/", 2)
	if len(parts) != 2 || !sessionIDRe.MatchString(parts[0]) {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown chat action"})
		return
	}
	id, action := parts[0], parts[1]
	var body struct {
		Title    string `json:"title"`
		Archived *bool  `json:"archived"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<16)).Decode(&body); err != nil && err != io.EOF {
		badRequest(w, "invalid JSON")
		return
	}
	var err error
	switch action {
	case "rename":
		title := strings.TrimSpace(body.Title)
		err = m.meta.update(func(c *chatMeta) {
			if title == "" {
				delete(c.Titles, id) // back to dsh's title
			} else {
				c.Titles[id] = title
			}
		})
	case "archive":
		archived := body.Archived == nil || *body.Archived
		err = m.meta.update(func(c *chatMeta) { c.Archived[id] = archived })
	case "delete":
		err = m.DeleteSession(r.Context(), id)
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown chat action " + action})
		return
	}
	if err != nil {
		fail(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
}

// --- install / update / remove jobs ------------------------------------------------------------

func (m *Manager) handleInstall(w http.ResponseWriter, r *http.Request, action string) {
	if r.Method == http.MethodGet && action == "uninstall-info" {
		info, _, _ := m.uninstallTargets()
		writeJSON(w, http.StatusOK, info)
		return
	}
	m.jobMu.Lock()
	job := m.job
	m.jobMu.Unlock()
	if r.Method == http.MethodGet && action == "job" {
		var snap interface{}
		if job != nil {
			snap = job.snapshot()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": snap})
		return
	}
	isRemove := action == "remove" || action == "uninstall"
	if r.Method != http.MethodPost || (action != "install" && action != "update" && !isRemove) {
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "unknown cli action"})
		return
	}
	if m.BinPath != "" && !isRemove {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "the bridge uses the dsh given with --dsh-bin; update that installation yourself"})
		return
	}
	var req cliutil.UninstallRequest
	if isRemove {
		var err error
		req, err = cliutil.DecodeUninstallRequest(r)
		if err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": `expected {"delete_data"?, "delete_settings"?}`})
			return
		}
		info, _, _ := m.uninstallTargets()
		if !info.Installed {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "DeepSeek Harness is not installed"})
			return
		}
		if !info.CanUninstall {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": info.Reason})
			return
		}
	}
	nj := &installJob{Kind: action, Running: true, Started: time.Now()}
	m.jobMu.Lock()
	if m.job != nil {
		m.job.mu.Lock()
		running := m.job.Running
		m.job.mu.Unlock()
		if running {
			m.jobMu.Unlock()
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "an install, update or remove is already running"})
			return
		}
	}
	m.job = nj
	m.jobMu.Unlock()
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 45*time.Minute)
		defer cancel()
		var err error
		if isRemove {
			err = m.remove(nj, req.DeleteData, req.DeleteSettings)
		} else {
			err = m.install(ctx, nj)
		}
		code := 0
		if err != nil {
			nj.logf("Error: %v", err)
			code = 1
		}
		nj.mu.Lock()
		nj.Running = false
		nj.ExitCode = &code
		nj.mu.Unlock()
		m.broadcastState("installed", "")
	}()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "job": nj.snapshot()})
}

// --- event stream ------------------------------------------------------------------------------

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
		// a reader too slow for the buffer: it reconnects with ?since= and catches up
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

// appendLocked adds one message to the buffer and sends it to every subscriber (caller holds evMu).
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

// BridgeState is sent when the app attaches and whenever dsh starts, exits or is (re)installed.
type BridgeState struct {
	Running     bool              `json:"running"`
	Starting    bool              `json:"starting"`
	Generation  int64             `json:"generation"`
	BufferStart int64             `json:"buffer_start"`
	NextSeq     int64             `json:"next_seq"`
	Pending     []*PendingRequest `json:"pending"`
	Statuses    map[string]string `json:"statuses"`
}

func (m *Manager) stateFrame(ev, errText string) []byte {
	m.mu.Lock()
	running := m.proc != nil && m.proc.alive() && m.starting == nil
	starting := m.starting != nil
	gen := m.gen
	m.mu.Unlock()
	if ev == "exited" {
		running = false
	}
	m.evMu.Lock()
	st := BridgeState{Running: running, Starting: starting, Generation: gen, NextSeq: m.nextSeq, Pending: m.pendingLocked(), Statuses: map[string]string{}}
	for k, v := range m.statuses {
		st.Statuses[k] = v
	}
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
	}{"bridge_state", ev, st, errText})
	return b
}

func (m *Manager) broadcastState(ev, errText string) {
	frame := m.stateFrame(ev, errText)
	m.evMu.Lock()
	for sub := range m.subs {
		sub.send(frame)
	}
	m.evMu.Unlock()
}

// serveWS streams the event buffer: a bridge_state "attached" frame, then (with ?since=N) every buffered event from
// N on, then live events. If N is older than buffer_start the app has missed events and reloads the chat from disk.
func (m *Manager) serveWS(w http.ResponseWriter, r *http.Request) {
	since, err := strconv.ParseInt(r.URL.Query().Get("since"), 10, 64)
	if err != nil {
		since = -1
	}
	conn, err := upgrader.Upgrade(w, r, nil)
	if err != nil {
		return
	}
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
	for {
		if _, _, err := conn.ReadMessage(); err != nil {
			return
		}
	}
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
