package kiro

import (
	"encoding/json"
	"errors"
	"path/filepath"
	"strings"

	"gemini-server/pkg/attention"
)

// What Kiro tells the app's attention feed (package attention): approvals waiting in any chat, the step a chat is
// on, and how its turns end. Read from the protocol messages the bridge already receives.

// promptStarted: a prompt for [sid] is now running.
func (m *Manager) promptStarted(sid string) {
	if sid == "" {
		return
	}
	m.evMu.Lock()
	m.running[sid] = true
	if m.attnFinal != nil {
		delete(m.attnFinal, sid)
	}
	m.evMu.Unlock()
	attention.Default().TurnStarted(attention.Kiro, sid)
}

// promptEnded: the prompt for [sid] returned (or failed).
func (m *Manager) promptEnded(sid string, res json.RawMessage, err error) {
	if sid == "" {
		return
	}
	m.evMu.Lock()
	delete(m.running, sid)
	final := m.attnFinal[sid]
	delete(m.attnFinal, sid)
	m.evMu.Unlock()
	state, why := attention.Done, ""
	if err != nil {
		state, why = attention.Failed, err.Error()
	} else {
		var r struct {
			StopReason string `json:"stopReason"`
		}
		_ = json.Unmarshal(res, &r)
		switch r.StopReason {
		case "cancelled":
			state = attention.Stopped
		case "refusal":
			state, why = attention.Failed, "Kiro declined this request"
		}
	}
	attention.Default().TurnEnded(attention.Kiro, sid, state, final, why)
}

// attnRequestLocked: an approval request now waits for the user. evMu is held.
func (m *Manager) attnRequestLocked(req *PendingRequest) {
	var p struct {
		SessionID string `json:"sessionId"`
		ToolCall  struct {
			Title      string                 `json:"title"`
			Kind       string                 `json:"kind"`
			ToolCallID string                 `json:"toolCallId"`
			RawInput   map[string]interface{} `json:"rawInput"`
		} `json:"toolCall"`
	}
	_ = json.Unmarshal(req.Params, &p)
	tc := p.ToolCall
	text := tc.Title
	if text == "" {
		text = toolText(tc.RawInput)
	}
	if text == "" {
		text = "Kiro asks for permission"
	}
	tool := tc.Kind
	if tool == "" {
		tool = str(tc.RawInput, "command")
	}
	it := attention.Item{ID: req.Key, Kind: attention.Approval, Tool: tool, Text: text}
	attention.Default().AddWaiting(attention.Kiro, p.SessionID, it)
}

// attnNotificationLocked reads one notification. evMu is held.
func (m *Manager) attnNotificationLocked(method string, params json.RawMessage) {
	if method != "session/update" {
		return
	}
	var p struct {
		SessionID string `json:"sessionId"`
		Update    struct {
			SessionUpdate string `json:"sessionUpdate"`
			Title         string `json:"title"`
			Kind          string `json:"kind"`
			Content       struct {
				Type string `json:"type"`
				Text string `json:"text"`
			} `json:"content"`
			Meta struct {
				Kiro struct {
					Replay bool `json:"replay"`
				} `json:"kiro"`
			} `json:"_meta"`
		} `json:"update"`
	}
	if json.Unmarshal(params, &p) != nil || p.SessionID == "" {
		return
	}
	u := p.Update
	// session/load replays an old chat's transcript: that is history, not a running turn
	if u.Meta.Kiro.Replay {
		return
	}
	switch u.SessionUpdate {
	case "agent_message_chunk":
		if u.Content.Type == "text" || u.Content.Type == "" {
			if m.attnFinal == nil {
				m.attnFinal = map[string]string{}
			}
			next := m.attnFinal[p.SessionID] + u.Content.Text
			if r := []rune(next); len(r) > 4000 {
				next = string(r[:4000]) + "…"
			}
			m.attnFinal[p.SessionID] = next
		}
	case "tool_call":
		kind := stepKind(u.Kind)
		text := u.Title
		if text == "" {
			text = "Kiro"
		}
		attention.Default().SetStep(attention.Kiro, p.SessionID, kind, text)
	}
}

// stepKind maps an ACP tool kind to the attention feed's step kind.
func stepKind(kind string) string {
	switch kind {
	case "edit", "delete", "move":
		return "edit"
	case "read":
		return "read"
	case "search":
		return "search"
	case "execute":
		return "run"
	case "fetch", "web":
		return "web"
	case "think":
		return "plan"
	default:
		return "tool"
	}
}

// toolText is a short text for a tool call's raw input (its command, path or first string).
func toolText(in map[string]interface{}) string {
	for _, k := range []string{"command", "path", "file_path", "url", "query", "pattern"} {
		if v := str(in, k); v != "" {
			if strings.Contains(v, "/") && k != "command" && k != "url" {
				return filepath.Base(v)
			}
			return v
		}
	}
	return ""
}

// AnswerAttention approves or declines a request from outside the chat (a notification, the floating pet), with the
// same answers the chat screen sends.
func (m *Manager) AnswerAttention(a attention.Answer) error {
	m.evMu.Lock()
	req, ok := m.pending[a.ItemID]
	m.evMu.Unlock()
	if !ok {
		return errors.New("this request was already answered or has expired")
	}
	var p struct {
		Options []struct {
			OptionID string `json:"optionId"`
			Kind     string `json:"kind"`
		} `json:"options"`
	}
	_ = json.Unmarshal(req.Params, &p)
	approve := a.Action == "approve"
	pick := ""
	if approve {
		for _, o := range p.Options {
			if o.Kind == "allow_once" {
				pick = o.OptionID
				break
			}
		}
		if pick == "" {
			for _, o := range p.Options {
				if o.Kind == "allow_always" {
					pick = o.OptionID
					break
				}
			}
		}
	} else {
		for _, o := range p.Options {
			if o.Kind == "reject_once" {
				pick = o.OptionID
				break
			}
		}
		if pick == "" {
			for _, o := range p.Options {
				if strings.HasPrefix(o.Kind, "reject") {
					pick = o.OptionID
					break
				}
			}
		}
	}
	if pick == "" && len(p.Options) > 0 && approve {
		pick = p.Options[0].OptionID
	}
	if pick == "" {
		raw, _ := json.Marshal(map[string]interface{}{"outcome": map[string]interface{}{"outcome": "cancelled"}})
		return m.ReplyRequest(a.ItemID, raw, nil)
	}
	raw, _ := json.Marshal(map[string]interface{}{
		"outcome": map[string]interface{}{"outcome": "selected", "optionId": pick},
	})
	return m.ReplyRequest(a.ItemID, raw, nil)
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
