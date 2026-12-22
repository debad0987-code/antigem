// Package commands keeps active shell calls for agents without a jobs API.
// Only metadata lives here. Saved messages remain the source of finished output.
package commands

import (
	"encoding/json"
	"net/http"
	"sort"
	"sync"
	"time"
)

// Command is keyed by its original call even after it acquires a background ID.
type Command struct {
	Call       string `json:"call"`
	Label      string `json:"label"`
	Started    int64  `json:"started"`
	Task       string `json:"task,omitempty"`
	Uncertain  bool   `json:"uncertain,omitempty"`
	permission string
}

type Tracker struct {
	mu       sync.Mutex
	active   map[string]map[string]Command
	watchers map[string]map[chan struct{}]bool
}

// No command, terminal output or chat history is retained for idle sessions.
func (t *Tracker) edit(chat string, change func(map[string]Command)) {
	if chat == "" {
		return
	}
	t.mu.Lock()
	defer t.mu.Unlock()
	rows := t.active[chat]
	if rows == nil {
		rows = make(map[string]Command)
	}
	change(rows)
	if len(rows) == 0 {
		delete(t.active, chat)
	} else {
		if t.active == nil {
			t.active = make(map[string]map[string]Command)
		}
		t.active[chat] = rows
	}
	t.notify(chat)
}

func (t *Tracker) notify(chat string) {
	for ch := range t.watchers[chat] {
		select {
		case ch <- struct{}{}:
		default: // the reader always takes a fresh snapshot
		}
	}
}

func (t *Tracker) Start(chat, call, label string) {
	if call == "" || label == "" {
		return
	}
	t.edit(chat, func(rows map[string]Command) {
		if _, ok := rows[call]; !ok {
			if len(label) > 4096 {
				label = label[:4096] + "…"
			}
			rows[call] = Command{Call: call, Label: label, Started: time.Now().UnixMilli()}
		}
	})
}

func (t *Tracker) Wait(chat, call, request string) {
	t.edit(chat, func(rows map[string]Command) {
		if c, ok := rows[call]; ok && c.Task == "" {
			c.permission = request
			rows[call] = c
		}
	})
}

func (t *Tracker) Reply(chat, request string, allowed bool) {
	if request == "" {
		return
	}
	t.edit(chat, func(rows map[string]Command) {
		for id, c := range rows {
			if c.permission != request {
				continue
			}
			if !allowed {
				delete(rows, id)
				continue
			}
			c.Started, c.permission = time.Now().UnixMilli(), ""
			rows[id] = c
		}
	})
}

// Detach only a known shell. Other task types, including subagents, have similar events.
func (t *Tracker) Detach(chat, call, task string) {
	if task == "" {
		return
	}
	t.edit(chat, func(rows map[string]Command) {
		if c, ok := rows[call]; ok {
			c.Task, c.permission, c.Uncertain = task, "", false
			rows[call] = c
		}
	})
}

// A tool result can finish the foreground call while the shell keeps running.
func (t *Tracker) Result(chat, call string) {
	t.edit(chat, func(rows map[string]Command) {
		if rows[call].Task == "" {
			delete(rows, call)
		}
	})
}

func (t *Tracker) Finish(chat, call, task string) {
	t.edit(chat, func(rows map[string]Command) {
		for id, c := range rows {
			if (task != "" && c.Task == task) || (call != "" && call == id && (task == "" || c.Task == "")) {
				delete(rows, id)
			}
		}
	})
}

func (t *Tracker) EndTurn(chat string) {
	t.edit(chat, func(rows map[string]Command) {
		for id, c := range rows {
			if c.Task == "" {
				delete(rows, id)
			}
		}
	})
}

func (t *Tracker) Clear(chat string) {
	t.edit(chat, func(rows map[string]Command) { clear(rows) })
}

// An upstream stream gap can hide an exit. Only new evidence can confirm a survivor.
func (t *Tracker) Disconnect(exited bool) {
	t.mu.Lock()
	defer t.mu.Unlock()
	for chat, rows := range t.active {
		if exited {
			delete(t.active, chat)
		} else {
			for id, c := range rows {
				c.Uncertain = true
				rows[id] = c
			}
		}
		t.notify(chat)
	}
}

func (t *Tracker) Snapshot(chat string) []Command {
	t.mu.Lock()
	defer t.mu.Unlock()
	out := make([]Command, 0, len(t.active[chat]))
	for _, c := range t.active[chat] {
		if c.permission == "" {
			out = append(out, c)
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Started == out[j].Started {
			return out[i].Call < out[j].Call
		}
		return out[i].Started < out[j].Started
	})
	return out
}

// ServeHTTP sends one snapshot, then changes. Registration precedes the first read so
// no transition can fall between the snapshot and subscription. Never block an agent on a slow reader.
func (t *Tracker) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	chat := r.URL.Query().Get("session_id")
	flush, ok := w.(http.Flusher)
	if chat == "" || !ok {
		http.Error(w, "missing session or streaming unavailable", http.StatusBadRequest)
		return
	}
	ch := make(chan struct{}, 1)
	t.mu.Lock()
	if t.watchers == nil {
		t.watchers = make(map[string]map[chan struct{}]bool)
	}
	if t.watchers[chat] == nil {
		t.watchers[chat] = make(map[chan struct{}]bool)
	}
	t.watchers[chat][ch] = true
	ch <- struct{}{}
	t.mu.Unlock()
	defer func() {
		t.mu.Lock()
		defer t.mu.Unlock()
		delete(t.watchers[chat], ch)
		if len(t.watchers[chat]) == 0 {
			delete(t.watchers, chat)
		}
	}()
	w.Header().Set("Content-Type", "application/x-ndjson")
	w.Header().Set("Cache-Control", "no-store")
	enc := json.NewEncoder(w)
	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-ch:
			if enc.Encode(t.Snapshot(chat)) != nil {
				return
			}
		case <-heartbeat.C:
			if _, err := w.Write([]byte("\n")); err != nil {
				return
			}
		}
		flush.Flush()
	}
}
