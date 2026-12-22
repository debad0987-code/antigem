package opencode

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"path"
	"strings"
	"time"

	"gemini-server/pkg/attention"
)

// What OpenCode tells the app's attention feed (package attention): permissions and questions waiting in any session,
// the step a session is on, and how its runs end. The bridge follows OpenCode's event stream (one for every session)
// only while the OpenCode server it started runs: nothing when OpenCode is not used.

// watchEvents follows the original server until it exits, even across a restart.
func (m *Manager) watchEvents(address, password string, exited <-chan struct{}) {
	defer attention.Default().AgentGone(attention.OpenCode, "")
	final := map[string]string{}
	backoff := time.Second
	for {
		connected := m.readEvents(address, password, exited, final)
		m.mu.Lock()
		if m.exited == exited {
			m.toolNames = nil
			m.commands.Disconnect(false)
		}
		m.mu.Unlock()
		if connected {
			backoff = time.Second
		}
		select {
		case <-exited:
			m.mu.Lock()
			if m.exited == exited {
				m.commands.Disconnect(true)
			}
			m.mu.Unlock()
			return
		case <-time.After(backoff):
		}
		if backoff < 15*time.Second {
			backoff *= 2
		}
	}
}

// readEvents reads the stream until it ends or the server exits; true when it got connected.
func (m *Manager) readEvents(address, password string, exited <-chan struct{}, final map[string]string) bool {
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go func() {
		select {
		case <-exited:
			cancel()
		case <-ctx.Done():
		}
	}()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, "http://"+address+"/api/event", nil)
	if err != nil {
		return false
	}
	req.SetBasicAuth("opencode", password)
	req.Header.Set("Accept", "text/event-stream")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return false
	}
	rd := bufio.NewReaderSize(resp.Body, 64<<10)
	var data bytes.Buffer
	for {
		line, err := rd.ReadBytes('\n')
		line = bytes.TrimRight(line, "\r\n")
		switch {
		case len(line) == 0:
			if data.Len() > 0 {
				m.attnEvent(data.Bytes(), final, exited)
				data.Reset()
			}
		case bytes.HasPrefix(line, []byte("data:")):
			if data.Len() > 0 {
				data.WriteByte('\n')
			}
			data.Write(bytes.TrimPrefix(bytes.TrimPrefix(line, []byte("data:")), []byte(" ")))
		}
		if err != nil {
			return true
		}
	}
}

// attnEvent reads one event. Only the few event types below are decoded past their type.
func (m *Manager) attnEvent(raw []byte, final map[string]string, exited <-chan struct{}) {
	var e struct {
		Type string          `json:"type"`
		Data json.RawMessage `json:"data"`
	}
	if json.Unmarshal(raw, &e) != nil {
		return
	}
	// Results can contain megabytes of output. Only decode their routing fields.
	switch e.Type {
	case "session.tool.success", "session.tool.failed", "session.synthetic":
		var result struct {
			Session string `json:"sessionID"`
			ID      string `json:"id"`
			Meta    struct {
				Source  string `json:"source"`
				ShellID string `json:"shellID"`
				Status  string `json:"status"`
			} `json:"metadata"`
		}
		if json.Unmarshal(e.Data, &result) == nil {
			m.mu.Lock()
			if m.exited == exited {
				m.commandResult(result.Session, e.Type, result.ID, result.Meta.Source, result.Meta.ShellID, result.Meta.Status)
			}
			m.mu.Unlock()
		}
		return
	}
	switch e.Type {
	case "session.execution.started", "session.execution.succeeded", "session.execution.failed",
		"session.execution.interrupted", "session.idle", "session.tool.input.started", "session.tool.called", "session.text.ended",
		"permission.asked", "permission.replied", "form.created", "form.replied", "form.cancelled":
	default:
		return
	}
	d := map[string]interface{}{}
	if json.Unmarshal(e.Data, &d) != nil {
		return
	}
	form, _ := d["form"].(map[string]interface{})
	sid := str(d, "sessionID")
	if sid == "" && form != nil {
		sid = str(form, "sessionID")
	}
	// Ignore late frames from a previous server after restart.
	m.mu.Lock()
	if m.exited != exited {
		m.mu.Unlock()
		return
	}
	m.commandEvent(sid, e.Type, d)
	m.mu.Unlock()
	a := attention.Default()
	switch e.Type {
	case "session.execution.started":
		delete(final, sid)
		a.TurnStarted(attention.OpenCode, sid)
	case "session.execution.succeeded", "session.idle":
		a.TurnEnded(attention.OpenCode, sid, attention.Done, final[sid], "")
		delete(final, sid)
	case "session.execution.interrupted":
		a.TurnEnded(attention.OpenCode, sid, attention.Stopped, "", "")
		delete(final, sid)
	case "session.execution.failed":
		why := ""
		if er, ok := d["error"].(map[string]interface{}); ok {
			why = str(er, "message")
		}
		a.TurnEnded(attention.OpenCode, sid, attention.Failed, "", why)
		delete(final, sid)
	case "session.tool.called":
		in, _ := d["input"].(map[string]interface{})
		if kind, text := openCodeStep(str(d, "name"), in); kind != "" {
			a.SetStep(attention.OpenCode, sid, kind, text)
		}
	case "session.text.ended":
		if t := str(d, "text"); t != "" && sid != "" {
			final[sid] = attention.Clip(t)
		}
	case "permission.asked":
		it := attention.Item{ID: str(d, "id"), Kind: attention.Approval, Tool: str(d, "action")}
		if rs, ok := d["resources"].([]interface{}); ok {
			for _, r := range rs {
				if s, ok := r.(string); ok && strings.TrimSpace(s) != "" {
					it.Text = s
					break
				}
			}
		}
		a.AddWaiting(attention.OpenCode, sid, it)
	case "permission.replied":
		a.RemoveWaiting(attention.OpenCode, sid, str(d, "requestID", "id"))
	case "form.created":
		if form == nil {
			return
		}
		it := attention.Item{ID: str(form, "id"), Kind: attention.Question}
		// the first field's prompt, read the way the chat screen reads it: a question-tool form keeps the question in
		// "description" ("title" is its short header, and the form's own title is just "Questions")
		meta, _ := form["metadata"].(map[string]interface{})
		if fs, ok := form["fields"].([]interface{}); ok && len(fs) > 0 {
			if f, ok := fs[0].(map[string]interface{}); ok {
				if str(meta, "kind") == "question" {
					it.Text = str(f, "description", "title", "key")
				} else {
					it.Text = str(f, "title", "description", "key")
				}
			}
		}
		if it.Text == "" {
			it.Text = str(form, "title")
		}
		a.AddWaiting(attention.OpenCode, sid, it)
	case "form.replied", "form.cancelled":
		id := str(d, "formID", "id")
		if id == "" && form != nil {
			id = str(form, "id")
		}
		a.RemoveWaiting(attention.OpenCode, "", id)
	}
	// a session that ended without a final text keeps none (bounded: one entry per working session)
	if len(final) > 64 {
		for k := range final {
			delete(final, k)
			break
		}
	}
}

// AnswerAttention allows (once) or rejects a permission from outside the chat (a notification, the floating pet), the
// way the chat screen does. Questions (forms) are answered in the chat.
func (m *Manager) AnswerAttention(a attention.Answer) error {
	if a.Action == "answer" {
		return errors.New("open the chat to answer this question")
	}
	if !m.Running() {
		return errors.New("OpenCode is not running")
	}
	body := map[string]string{"decision": "once"}
	if a.Action != "approve" {
		body["decision"] = "reject"
		if msg := strings.TrimSpace(a.Message); msg != "" {
			body["message"] = msg
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
	defer cancel()
	p := "/api/session/" + url.PathEscape(a.ChatID) + "/permission/" + url.PathEscape(a.ItemID) + "/reply"
	if err := m.Call(ctx, http.MethodPost, p, body, nil); err != nil {
		return err
	}
	attention.Default().RemoveWaiting(attention.OpenCode, a.ChatID, a.ItemID)
	return nil
}

// openCodeStep words a tool call as a step: its kind and the thing it works on.
func openCodeStep(name string, in map[string]interface{}) (kind, text string) {
	file := func(keys ...string) string {
		p := str(in, keys...)
		if p == "" {
			return ""
		}
		return path.Base(p)
	}
	switch strings.ToLower(name) {
	case "shell", "bash", "pty", "terminal":
		return "run", str(in, "description", "command", "cmd")
	case "read", "view":
		return "read", file("path", "filePath", "file_path")
	case "list", "ls":
		return "read", str(in, "path")
	case "edit", "write", "patch", "multiedit":
		return "edit", file("path", "filePath", "file_path")
	case "apply_patch":
		return "edit", ""
	case "glob", "find", "grep", "search", "codesearch":
		return "search", str(in, "pattern", "query", "glob")
	case "websearch", "web_search":
		return "web", str(in, "query")
	case "webfetch", "fetch":
		u := str(in, "url")
		if p, err := url.Parse(u); err == nil && p.Host != "" {
			u = p.Host
		}
		return "web", u
	case "task", "agent", "subagent":
		return "agent", str(in, "description", "prompt")
	case "todowrite":
		if todos, ok := in["todos"].([]interface{}); ok {
			for _, t := range todos {
				if tm, ok := t.(map[string]interface{}); ok && str(tm, "status") == "in_progress" {
					return "plan", str(tm, "content")
				}
			}
		}
		return "", ""
	case "question", "todoread", "":
		return "", ""
	}
	return "tool", name
}

// str is the first of [keys] that holds a non-empty text.
func str(m map[string]interface{}, keys ...string) string {
	for _, k := range keys {
		if v, ok := m[k].(string); ok && strings.TrimSpace(v) != "" {
			return strings.TrimSpace(v)
		}
	}
	return ""
}
