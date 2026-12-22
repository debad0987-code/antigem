package commands

import (
	"encoding/json"
	"net/http/httptest"
	"testing"
	"time"
)

func TestApprovalDetachmentAndSessionIsolation(t *testing.T) {
	var live Tracker
	live.Start("A", "call", "npm run dev")
	live.Start("B", "call", "sleep 30")
	live.Wait("A", "call", "permission")
	if len(live.Snapshot("A")) != 0 {
		t.Fatal("pending approval counted as execution")
	}
	live.Reply("A", "permission", true)
	before := live.Snapshot("A")[0]
	live.Detach("A", "call", "job")
	live.Result("A", "call")
	live.EndTurn("A")
	if got := live.Snapshot("A"); len(got) != 1 || got[0].Task != "job" || got[0].Started != before.Started {
		t.Fatal(got)
	}
	live.Disconnect(false)
	if !live.Snapshot("A")[0].Uncertain {
		t.Fatal("missing uncertainty after a gap")
	}
	live.Finish("A", "", "job")
	if len(live.Snapshot("A")) != 0 || len(live.Snapshot("B")) != 1 {
		t.Fatal("a task exit must only affect its owner")
	}
	live.Disconnect(true)
	if len(live.Snapshot("B")) != 0 {
		t.Fatal("process exit retained commands")
	}
}

func TestFreshSubscriberGetsSnapshotAndCompletion(t *testing.T) {
	var live Tracker
	live.Start("A", "c", "sleep 30")
	server := httptest.NewServer(&live)
	defer server.Close()
	client := server.Client()
	client.Timeout = 5 * time.Second
	resp, err := client.Get(server.URL + "?session_id=A")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	decoder := json.NewDecoder(resp.Body)
	var rows []Command
	if err := decoder.Decode(&rows); err != nil || len(rows) != 1 {
		t.Fatal(rows, err)
	}
	live.Result("A", "c")
	if err := decoder.Decode(&rows); err != nil || len(rows) != 0 {
		t.Fatal(rows, err)
	}
}
