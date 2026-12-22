package claude

import "testing"

func TestOnlyBashTasksSurviveToolResult(t *testing.T) {
	s := &Session{ID: "claude-test"}
	emit := func(typ, line string) { s.commandLine(liveHeader{Type: typ}, []byte(line)) }
	emit("assistant", `{"message":{"content":[{"type":"tool_use","name":"Bash","id":"c","input":{"command":"sleep 30"}},{"type":"tool_use","name":"Agent","id":"a"}]}}`)
	emit("system", `{"subtype":"task_started","task_id":"subagent","tool_use_id":"a"}`)
	emit("system", `{"subtype":"task_started","task_id":"job","tool_use_id":"c"}`)
	emit("user", `{"message":{"content":[{"type":"tool_result","tool_use_id":"c"}]}}`)
	if rows := s.commands.Snapshot(s.ID); len(rows) != 1 || rows[0].Task != "job" {
		t.Fatal(rows)
	}
	emit("user", `{"message":{"content":"<task-notification><task-id>job</task-id><status>completed</status></task-notification>"}}`)
	if rows := s.commands.Snapshot(s.ID); len(rows) != 0 {
		t.Fatal(rows)
	}
}
