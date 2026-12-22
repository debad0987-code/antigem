package opencode

import "testing"

func TestForegroundShellWithNameOnInputStart(t *testing.T) {
	var m Manager
	final := map[string]string{}
	emit := func(typ, fields string) {
		m.attnEvent([]byte(`{"type":"`+typ+`","data":{"sessionID":"sleep-test","assistantMessageID":"msg1","id":"c",`+fields+`}}`), final, nil)
	}
	emit("session.tool.input.started", `"name":"shell"`)
	emit("session.tool.input.ended", `"text":"{\"command\":\"sleep 20\"}"`)
	if rows := m.commands.Snapshot("sleep-test"); len(rows) != 0 {
		t.Fatalf("argument streaming started an execution timer: %+v", rows)
	}
	emit("session.tool.called", `"input":{"command":"sleep 20"},"executed":false`)
	rows := m.commands.Snapshot("sleep-test")
	if len(rows) != 1 || rows[0].Label != "sleep 20" || rows[0].Task != "" || rows[0].Started <= 0 {
		t.Fatalf("missing foreground command: %+v", rows)
	}
	emit("session.tool.success", `"metadata":{"exit":0}`)
	if rows := m.commands.Snapshot("sleep-test"); len(rows) != 0 {
		t.Fatalf("finished shell still visible: %+v", rows)
	}
}

func TestToolNameBelongsToOneMessageAndSession(t *testing.T) {
	var m Manager
	start := map[string]interface{}{"assistantMessageID": "m", "id": "c", "name": "bash"}
	call := func(chat, message string) {
		m.commandEvent(chat, "session.tool.called", map[string]interface{}{
			"assistantMessageID": message, "id": "c", "input": map[string]interface{}{"command": "sleep 20"},
		})
	}
	m.commandEvent("a", "session.tool.input.started", start)
	call("b", "m")
	call("a", "other")
	if len(m.commands.Snapshot("a")) != 0 || len(m.commands.Snapshot("b")) != 0 {
		t.Fatal("an unrelated call inherited the shell name")
	}
	m.commandEvent("a", "session.execution.interrupted", nil)
	call("a", "m")
	if len(m.commands.Snapshot("a")) != 0 {
		t.Fatal("interrupted input leaked into the next turn")
	}
}

func TestShellOutlivesToolAndTurn(t *testing.T) {
	var m Manager
	emit := func(typ, data string) {
		m.attnEvent([]byte(`{"type":"`+typ+`","data":{"sessionID":"op-test",`+data+`}}`), map[string]string{}, nil)
	}
	emit("session.tool.called", `"name":"shell","id":"c","input":{"command":"sleep 30"}`)
	emit("session.tool.success", `"id":"c","metadata":{"shellID":"sh_7","status":"running"}`)
	emit("session.idle", `"id":"idle"`)
	if rows := m.commands.Snapshot("op-test"); len(rows) != 1 || rows[0].Task != "sh_7" || rows[0].Label != "sleep 30" {
		t.Fatal(rows)
	}
	emit("session.synthetic", `"metadata":{"source":"shell","shellID":"sh_7","state":"completed"}`)
	if rows := m.commands.Snapshot("op-test"); len(rows) != 0 {
		t.Fatal(rows)
	}
}
