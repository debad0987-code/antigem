package opencode

import "strings"

type toolInputKey struct {
	message string
	call    string
}

// Called under m.mu on the global event stream, including while no chat is open.
func (m *Manager) commandEvent(chat, typ string, d map[string]interface{}) {
	if chat == "" {
		return
	}
	call := str(d, "id")
	switch typ {
	case "session.tool.input.started":
		// OpenCode sends the name before streaming arguments. Execution hasn't begun.
		name := str(d, "name")
		if call == "" || name == "" {
			return
		}
		if m.toolNames == nil {
			m.toolNames = make(map[string]map[toolInputKey]string)
		}
		if m.toolNames[chat] == nil {
			m.toolNames[chat] = make(map[toolInputKey]string)
		}
		m.toolNames[chat][toolInputKey{str(d, "assistantMessageID"), call}] = name
	case "session.tool.called":
		// The call carries the parsed input and may omit the name. Resolve it
		// here so both the process count and the attention feed see the same tool.
		names := m.toolNames[chat]
		key := toolInputKey{str(d, "assistantMessageID"), call}
		if str(d, "name") == "" && names[key] != "" {
			d["name"] = names[key]
		}
		delete(names, key)
		if len(names) == 0 {
			delete(m.toolNames, chat)
		}
		switch strings.ToLower(str(d, "name")) {
		case "shell", "bash", "pty", "terminal":
			input, _ := d["input"].(map[string]interface{})
			m.commands.Start(chat, call, str(input, "command", "cmd"))
		}
	case "permission.asked":
		src, _ := d["source"].(map[string]interface{})
		m.commands.Wait(chat, str(src, "id"), call)
	case "permission.replied":
		m.commands.Reply(chat, str(d, "requestID", "id"), str(d, "reply") != "reject")
	case "session.execution.succeeded", "session.execution.failed", "session.execution.interrupted", "session.idle":
		delete(m.toolNames, chat)
		m.commands.EndTurn(chat)
	}
}

func (m *Manager) commandResult(chat, typ, call, source, shell, status string) {
	if typ == "session.synthetic" {
		if source == "shell" {
			m.commands.Finish(chat, "", shell)
		}
		return
	}
	if typ == "session.tool.success" && shell != "" && status == "running" {
		// The watcher can connect after the tool was called.
		m.commands.Start(chat, call, shell)
		m.commands.Detach(chat, call, shell)
	} else {
		m.commands.Result(chat, call)
	}
}
