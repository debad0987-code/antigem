package claude

import (
	"encoding/json"
	"errors"
	"net/url"
	"path"
	"strings"

	"gemini-server/pkg/attention"
)

// What a session tells the app's attention feed (package attention): the approvals and questions waiting for the
// user, the tool step Claude is on, and how each turn ended. Only the few line types below are decoded a second time;
// the stream's many partial-message lines are not.

type attnRequest struct {
	toolUseID string
	toolName  string
	input     json.RawMessage
	// question: the one question of a simple AskUserQuestion (answered with one option)
	question string
}

type attnState struct {
	pending map[string]attnRequest // request_id → request
	final   string
	errText string
	failed  bool
	stopped bool
}

// attnLineLocked reads one output line ([typ] and, for command_lifecycle, [state] already decoded).
func (s *Session) attnLineLocked(typ, state string, line []byte) {
	if s.ID == "" {
		return
	}
	switch typ {
	case "assistant":
		var a struct {
			Message struct {
				Content []struct {
					Type  string          `json:"type"`
					Name  string          `json:"name"`
					Input json.RawMessage `json:"input"`
				} `json:"content"`
			} `json:"message"`
		}
		if json.Unmarshal(line, &a) != nil {
			return
		}
		for i := len(a.Message.Content) - 1; i >= 0; i-- {
			c := a.Message.Content[i]
			if c.Type != "tool_use" {
				continue
			}
			if kind, text := claudeStep(c.Name, c.Input); kind != "" {
				attention.Default().SetStep(attention.Claude, s.ID, kind, text)
			}
			return
		}
	case "control_request":
		var c struct {
			RequestID string `json:"request_id"`
			Request   struct {
				Subtype        string          `json:"subtype"`
				ToolName       string          `json:"tool_name"`
				Input          json.RawMessage `json:"input"`
				ToolUseID      string          `json:"tool_use_id"`
				DecisionReason string          `json:"decision_reason"`
				Description    string          `json:"description"`
			} `json:"request"`
		}
		if json.Unmarshal(line, &c) != nil || c.Request.Subtype != "can_use_tool" || c.RequestID == "" {
			return
		}
		req := attnRequest{toolUseID: c.Request.ToolUseID, toolName: c.Request.ToolName, input: c.Request.Input}
		it := attention.Item{ID: c.RequestID, Kind: attention.Approval, Tool: c.Request.ToolName}
		in := inputMap(c.Request.Input)
		switch c.Request.ToolName {
		case "AskUserQuestion":
			it.Kind = attention.Question
			qs, _ := in["questions"].([]interface{})
			if len(qs) > 0 {
				q, _ := qs[0].(map[string]interface{})
				it.Text = str(q, "question")
				multi, _ := q["multiSelect"].(bool)
				opts, _ := q["options"].([]interface{})
				if len(qs) == 1 && !multi && len(opts) >= 2 && len(opts) <= 4 {
					for _, o := range opts {
						if om, ok := o.(map[string]interface{}); ok {
							if l := str(om, "label"); l != "" {
								it.Options = append(it.Options, l)
							}
						}
					}
					if len(it.Options) == len(opts) {
						req.question = it.Text
					} else {
						it.Options = nil
					}
				}
			}
		case "ExitPlanMode":
			it.Kind = attention.Plan
			it.Text = str(in, "plan")
		default:
			_, it.Text = claudeStep(c.Request.ToolName, c.Request.Input)
			if c.Request.ToolName == "Bash" {
				// the command itself, not Claude's description of it: this is what the user approves
				it.Text = str(in, "command")
			}
			it.Detail = c.Request.DecisionReason
			if it.Detail == "" {
				it.Detail = c.Request.Description
			}
		}
		if s.attn.pending == nil {
			s.attn.pending = map[string]attnRequest{}
		}
		s.attn.pending[c.RequestID] = req
		attention.Default().AddWaiting(attention.Claude, s.ID, it)
	case "control_cancel_request":
		var c struct {
			RequestID string `json:"request_id"`
		}
		if json.Unmarshal(line, &c) == nil && c.RequestID != "" {
			s.attnAnsweredLocked(c.RequestID)
		}
	case "result":
		var r struct {
			Subtype string          `json:"subtype"`
			IsError json.RawMessage `json:"is_error"`
			Result  json.RawMessage `json:"result"`
			Errors  []string        `json:"errors"`
		}
		if json.Unmarshal(line, &r) != nil {
			return
		}
		var text string
		_ = json.Unmarshal(r.Result, &text)
		failed := string(r.IsError) == "true" || (r.Subtype != "" && r.Subtype != "success")
		s.attn.failed = failed
		if failed {
			s.attn.errText = text
			if s.attn.errText == "" && len(r.Errors) > 0 {
				s.attn.errText = r.Errors[0]
			}
			s.attn.final = ""
		} else {
			s.attn.final, s.attn.errText = text, ""
		}
	case "command_lifecycle":
		if state == "cancelled" {
			s.attn.stopped = true
		}
	}
}

// attnInputLocked reads one line the app wrote to the process: an answer to a request, or a stop.
func (s *Session) attnInputLocked(typ string, line []byte) {
	if s.ID == "" {
		return
	}
	switch typ {
	case "control_response":
		var c struct {
			Response struct {
				RequestID string `json:"request_id"`
				Answer    struct {
					Behavior string `json:"behavior"`
				} `json:"response"`
			} `json:"response"`
		}
		if json.Unmarshal(line, &c) == nil && c.Response.RequestID != "" {
			s.commands.Reply(s.ID, c.Response.RequestID, c.Response.Answer.Behavior == "allow")
			s.attnAnsweredLocked(c.Response.RequestID)
		}
	case "control_request":
		var c struct {
			Request struct {
				Subtype string `json:"subtype"`
			} `json:"request"`
		}
		if json.Unmarshal(line, &c) == nil && c.Request.Subtype == "interrupt" {
			s.attn.stopped = true
		}
	}
}

func (s *Session) attnAnsweredLocked(requestID string) {
	if _, ok := s.attn.pending[requestID]; !ok {
		return
	}
	delete(s.attn.pending, requestID)
	attention.Default().RemoveWaiting(attention.Claude, s.ID, requestID)
}

// attnTurnEdgeLocked: the session started working ([busy]) or finished its prompts.
func (s *Session) attnTurnEdgeLocked(busy bool) {
	if s.ID == "" {
		return
	}
	if busy {
		s.attn.final, s.attn.errText, s.attn.failed, s.attn.stopped = "", "", false, false
		attention.Default().TurnStarted(attention.Claude, s.ID)
		return
	}
	state := attention.Done
	switch {
	case s.attn.stopped:
		state = attention.Stopped
	case s.attn.failed:
		state = attention.Failed
	}
	attention.Default().TurnEnded(attention.Claude, s.ID, state, s.attn.final, s.attn.errText)
	s.attn.pending = nil
}

// attnExitLocked: the process ended while it worked or waited ([quiet]: stopped on purpose, to restart).
func (s *Session) attnExitLocked(quiet bool, code int, errText string) {
	if s.ID == "" || (s.pendingTurns == 0 && len(s.attn.pending) == 0) {
		s.attn = attnState{}
		return
	}
	state, why := attention.Stopped, ""
	if !quiet && !s.attn.stopped && code != 0 {
		state, why = attention.Failed, lastLine(errText)
	}
	attention.Default().TurnEnded(attention.Claude, s.ID, state, "", why)
	s.attn = attnState{}
}

// AnswerAttention delivers an answer given outside the chat (a notification, the floating pet). It writes the same
// control_response the chat screen writes, then tells the chat's open views the request is over (a
// control_cancel_request, read the way the app reads Claude's own) so their buttons go away.
func (m *Manager) AnswerAttention(a attention.Answer) error {
	s := m.Existing(a.ChatID)
	if s == nil {
		return errors.New("this chat is not running any more")
	}
	s.mu.Lock()
	req, ok := s.attn.pending[a.ItemID]
	live := s.cmd != nil
	s.mu.Unlock()
	if !ok || !live {
		return errors.New("this request was already answered")
	}
	var result map[string]interface{}
	switch a.Action {
	case "approve":
		result = map[string]interface{}{"behavior": "allow", "updatedInput": req.input, "toolUseID": req.toolUseID}
	case "answer":
		if req.question == "" || a.Answer == "" {
			return errors.New("open the chat to answer this question")
		}
		in := inputMap(req.input)
		in["answers"] = map[string]string{req.question: a.Answer}
		result = map[string]interface{}{"behavior": "allow", "updatedInput": in, "toolUseID": req.toolUseID}
	default:
		msg := strings.TrimSpace(a.Message)
		if msg == "" {
			msg = "User rejected this tool call."
			if req.toolName == "AskUserQuestion" {
				msg = "The user skipped the question. Continue with your best judgement."
			}
		}
		result = map[string]interface{}{"behavior": "deny", "message": msg, "toolUseID": req.toolUseID}
	}
	line, err := json.Marshal(map[string]interface{}{
		"type":     "control_response",
		"response": map[string]interface{}{"subtype": "success", "request_id": a.ItemID, "response": result},
	})
	if err != nil {
		return err
	}
	return s.Write(line)
}

// claudeStep words a tool call as a step: its kind and the thing it works on.
func claudeStep(name string, input json.RawMessage) (kind, text string) {
	in := inputMap(input)
	switch name {
	case "Bash":
		text = str(in, "description")
		if text == "" {
			text = str(in, "command")
		}
		return "run", text
	case "Read", "NotebookRead":
		return "read", base(str(in, "file_path", "notebook_path"))
	case "LS":
		return "read", base(str(in, "path"))
	case "Edit", "MultiEdit", "Write", "NotebookEdit":
		return "edit", base(str(in, "file_path", "notebook_path"))
	case "Grep", "Glob":
		return "search", str(in, "pattern")
	case "WebFetch":
		u := str(in, "url")
		if p, err := url.Parse(u); err == nil && p.Host != "" {
			u = p.Host
		}
		return "web", u
	case "WebSearch":
		return "web", str(in, "query")
	case "Task", "Agent":
		return "agent", str(in, "description")
	case "TodoWrite":
		// the item it works on now, as Claude words it ("Running the tests")
		todos, _ := in["todos"].([]interface{})
		for _, t := range todos {
			if tm, ok := t.(map[string]interface{}); ok && str(tm, "status") == "in_progress" {
				return "plan", str(tm, "activeForm", "content")
			}
		}
		return "", ""
	case "AskUserQuestion", "ExitPlanMode", "EnterPlanMode", "BashOutput", "KillShell", "KillBash", "ToolSearch":
		return "", ""
	}
	if strings.HasPrefix(name, "mcp__") {
		parts := strings.SplitN(strings.TrimPrefix(name, "mcp__"), "__", 2)
		if len(parts) == 2 {
			return "tool", parts[0] + " · " + parts[1]
		}
	}
	return "tool", name
}

func inputMap(raw json.RawMessage) map[string]interface{} {
	in := map[string]interface{}{}
	if len(raw) > 0 {
		_ = json.Unmarshal(raw, &in)
	}
	return in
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

func base(p string) string {
	if p == "" {
		return ""
	}
	return path.Base(p)
}

func lastLine(s string) string {
	lines := strings.Split(strings.TrimSpace(s), "\n")
	for i := len(lines) - 1; i >= 0; i-- {
		if l := strings.TrimSpace(lines[i]); l != "" {
			return l
		}
	}
	return ""
}
