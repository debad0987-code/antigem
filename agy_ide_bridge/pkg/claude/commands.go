package claude

import (
	"encoding/json"
	"encoding/xml"
	"strings"
)

// Only Bash calls enter the registry. A task_started for an Agent tool is not a shell.
func (s *Session) commandLine(h liveHeader, line []byte) {
	switch h.Type {
	case "assistant":
		var a struct {
			Message struct {
				Content []struct {
					Type, Name, ID string
					Input          struct{ Command string }
				}
			}
		}
		if json.Unmarshal(line, &a) == nil {
			for _, block := range a.Message.Content {
				if block.Type == "tool_use" && block.Name == "Bash" {
					s.commands.Start(s.ID, block.ID, block.Input.Command)
				}
			}
		}
	case "control_request":
		var c struct {
			Request struct {
				Subtype string
				Name    string `json:"tool_name"`
				Call    string `json:"tool_use_id"`
				Input   struct{ Command string }
			}
		}
		if json.Unmarshal(line, &c) == nil && c.Request.Subtype == "can_use_tool" && c.Request.Name == "Bash" {
			s.commands.Start(s.ID, c.Request.Call, c.Request.Input.Command)
			s.commands.Wait(s.ID, c.Request.Call, h.RequestID)
		}
	case "control_cancel_request":
		s.commands.Reply(s.ID, h.RequestID, false)
	case "system":
		var event struct {
			Subtype string
			Call    string `json:"tool_use_id"`
			Task    string `json:"task_id"`
		}
		if json.Unmarshal(line, &event) != nil {
			return
		}
		switch event.Subtype {
		case "task_started", "task_progress":
			s.commands.Detach(s.ID, event.Call, event.Task)
		case "task_notification":
			s.commands.Finish(s.ID, event.Call, event.Task)
		}
	case "user":
		var msg struct {
			Message struct{ Content json.RawMessage }
			Result  struct {
				Background string `json:"backgroundTaskId"`
			} `json:"tool_use_result"`
		}
		if json.Unmarshal(line, &msg) != nil {
			return
		}
		var blocks []struct {
			Type, Text string
			Call       string `json:"tool_use_id"`
		}
		if json.Unmarshal(msg.Message.Content, &blocks) != nil {
			var text string
			if json.Unmarshal(msg.Message.Content, &text) == nil {
				s.taskNotice(text)
			}
			return
		}
		for _, block := range blocks {
			switch block.Type {
			case "tool_result":
				if msg.Result.Background != "" {
					s.commands.Detach(s.ID, block.Call, msg.Result.Background)
				}
				s.commands.Result(s.ID, block.Call)
			case "text":
				s.taskNotice(block.Text)
			}
		}
	}
}

func (s *Session) taskNotice(text string) {
	text = strings.TrimSpace(text)
	if !strings.HasPrefix(text, "<task-notification>") {
		return
	}
	var notice struct {
		Task string `xml:"task-id"`
		Call string `xml:"tool-use-id"`
	}
	if xml.Unmarshal([]byte(text), &notice) == nil {
		s.commands.Finish(s.ID, notice.Call, notice.Task)
	}
}
