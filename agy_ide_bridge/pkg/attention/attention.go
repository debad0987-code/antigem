// Package attention keeps, for every chat the bridge runs (Claude, OpenCode, Codex, DeepSeek Harness), what the app needs to tell the
// user without opening that chat: working, waiting for them (an approval or a question), finished or failed, the step
// it is on, and what waits. The app shows it as notifications, an in-app banner and on the floating pet.
//
// The agent managers report changes as they read their agent's output (no extra reading, no polling). One goroutine
// sends the changed chats to the app over the bridge's /ws socket, a few at a time: nothing here blocks an agent, and
// nothing is sent while nothing changes.
//
//	GET  /api/attention          every known chat (the app reads it after (re)connecting)
//	POST /api/attention/answer   {"agent","chat_id","item_id","action":"approve"|"deny"|"answer","answer","message"}
package attention

import (
	"encoding/json"
	"errors"
	"net/http"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// Agents.
const (
	Claude   = "claude"
	OpenCode = "opencode"
	Codex    = "codex"
	DSH      = "dsh"
	Kiro     = "kiro"
)

// Chat states.
const (
	Working = "working"
	Done    = "done"
	Failed  = "error"
	Stopped = "stopped"
)

// Item kinds.
const (
	Approval = "approval"
	Question = "question"
	Plan     = "plan"
)

const (
	// coalesce: changes within this time go out together (a burst of tool steps is one message)
	coalesce = 400 * time.Millisecond
	// maxChats: finished chats beyond this many are forgotten, oldest first
	maxChats = 200
	maxText  = 300
	// maxFull: the whole command kept beside a clipped Text
	maxFull = 16000
)

// Item is one thing waiting for the user.
type Item struct {
	ID   string `json:"id"`
	Kind string `json:"kind"`
	Tool string `json:"tool,omitempty"`
	// Text: the command, file, address or question (one line, clipped for showing)
	Text string `json:"text"`
	// Full: the whole text when Text had to be clipped (a command of several lines or a long one). Teams' approval policy
	// judges this, not Text: "git commit -m …" on line one can end in "&& git push" further down.
	Full string `json:"full,omitempty"`
	// Detail: why the agent asks, when it says
	Detail string `json:"detail,omitempty"`
	// Options: the answers of a simple question (one question, one choice); empty means "open the chat to answer"
	Options []string `json:"options,omitempty"`
	Since   int64    `json:"since"`
}

// Step is what the chat is doing now. Kind: "run", "read", "edit", "search", "web", "agent", "plan" or "tool"; the app
// words it in the user's language.
type Step struct {
	Kind string `json:"kind"`
	Text string `json:"text,omitempty"`
}

// Chat is one chat's state.
type Chat struct {
	Agent   string `json:"agent"`
	ID      string `json:"id"`
	State   string `json:"state"`
	Step    *Step  `json:"step,omitempty"`
	Waiting []Item `json:"waiting,omitempty"`
	Started int64  `json:"started,omitempty"`
	Ended   int64  `json:"ended,omitempty"`
	// Final: the start of the last answer (finished chats)
	Final string `json:"final,omitempty"`
	Error string `json:"error,omitempty"`
	Seq   int64  `json:"seq"`
}

// Answer is the user's reply to a waiting item, from a notification or the floating pet.
type Answer struct {
	Agent  string `json:"agent"`
	ChatID string `json:"chat_id"`
	ItemID string `json:"item_id"`
	// Action: "approve", "deny" or "answer" (a question's option in Answer)
	Action  string `json:"action"`
	Answer  string `json:"answer,omitempty"`
	Message string `json:"message,omitempty"`
}

// Answerer delivers an answer to the agent that asked.
type Answerer func(a Answer) error

// Store holds every chat's state.
type Store struct {
	mu        sync.Mutex
	chats     map[string]*Chat
	seq       int64
	dirty     map[string]struct{}
	wake      chan struct{}
	sink      func(msg interface{})
	answerers map[string]Answerer
	loop      sync.Once
}

var std = &Store{
	chats:     map[string]*Chat{},
	dirty:     map[string]struct{}{},
	wake:      make(chan struct{}, 1),
	answerers: map[string]Answerer{},
}

// Default is the bridge's store.
func Default() *Store { return std }

// SetSink sets where changed chats go (the /ws broadcast).
func (s *Store) SetSink(f func(msg interface{})) {
	s.mu.Lock()
	s.sink = f
	s.mu.Unlock()
}

// Handle sets how answers for [agent]'s chats are delivered.
func (s *Store) Handle(agent string, f Answerer) {
	s.mu.Lock()
	s.answerers[agent] = f
	s.mu.Unlock()
}

func key(agent, id string) string { return agent + "\x00" + id }

func now() int64 { return time.Now().UnixMilli() }

// Clip shortens text for a notification line: one line, at most maxText characters.
func Clip(s string) string {
	s = strings.TrimSpace(s)
	if i := strings.IndexAny(s, "\r\n"); i >= 0 {
		first := strings.TrimSpace(s[:i])
		if first != "" {
			s = first + " …"
		}
	}
	if utf8.RuneCountInString(s) > maxText {
		r := []rune(s)
		s = string(r[:maxText]) + "…"
	}
	return s
}

func (s *Store) chatLocked(agent, id string) *Chat {
	k := key(agent, id)
	c := s.chats[k]
	if c == nil {
		c = &Chat{Agent: agent, ID: id}
		s.chats[k] = c
	}
	return c
}

func (s *Store) changedLocked(c *Chat) {
	s.seq++
	c.Seq = s.seq
	s.dirty[key(c.Agent, c.ID)] = struct{}{}
	if len(s.chats) > maxChats {
		s.pruneLocked()
	}
	s.loop.Do(func() { go s.flushLoop() })
	select {
	case s.wake <- struct{}{}:
	default:
	}
}

// pruneLocked forgets the oldest chats that are not working and wait for nothing.
func (s *Store) pruneLocked() {
	idle := make([]*Chat, 0, len(s.chats))
	for _, c := range s.chats {
		if c.State != Working && len(c.Waiting) == 0 {
			idle = append(idle, c)
		}
	}
	sort.Slice(idle, func(i, j int) bool { return idle[i].Seq < idle[j].Seq })
	for _, c := range idle {
		if len(s.chats) <= maxChats {
			break
		}
		delete(s.chats, key(c.Agent, c.ID))
		delete(s.dirty, key(c.Agent, c.ID))
	}
}

func (c *Chat) copy() Chat {
	out := *c
	if c.Step != nil {
		st := *c.Step
		out.Step = &st
	}
	out.Waiting = append([]Item(nil), c.Waiting...)
	return out
}

func (s *Store) flushLoop() {
	for range s.wake {
		time.Sleep(coalesce)
		s.mu.Lock()
		batch := make([]Chat, 0, len(s.dirty))
		for k := range s.dirty {
			if c := s.chats[k]; c != nil {
				batch = append(batch, c.copy())
			}
		}
		s.dirty = map[string]struct{}{}
		sink := s.sink
		s.mu.Unlock()
		if sink == nil {
			continue
		}
		sort.Slice(batch, func(i, j int) bool { return batch[i].Seq < batch[j].Seq })
		for _, c := range batch {
			sink(map[string]interface{}{"type": "attention", "chat": c})
		}
	}
}

// TurnStarted: the chat began working on a prompt.
func (s *Store) TurnStarted(agent, id string) {
	if id == "" {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.chatLocked(agent, id)
	if c.State == Working {
		return
	}
	c.State, c.Started, c.Ended, c.Final, c.Error, c.Step = Working, now(), 0, "", "", nil
	s.changedLocked(c)
}

// SetStep: the chat is doing [kind] on [text] now.
func (s *Store) SetStep(agent, id, kind, text string) {
	if id == "" || kind == "" {
		return
	}
	text = Clip(text)
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.chatLocked(agent, id)
	if c.Step != nil && c.Step.Kind == kind && c.Step.Text == text {
		return
	}
	if c.State != Working {
		c.State, c.Started, c.Ended, c.Final, c.Error = Working, now(), 0, "", ""
	}
	c.Step = &Step{Kind: kind, Text: text}
	s.changedLocked(c)
}

// AddWaiting: [it] waits for the user in the chat.
func (s *Store) AddWaiting(agent, id string, it Item) {
	if id == "" || it.ID == "" {
		return
	}
	clipped := Clip(it.Text)
	if clipped != strings.TrimSpace(it.Text) && it.Full == "" {
		it.Full = strings.TrimSpace(it.Text)
		if r := []rune(it.Full); len(r) > maxFull {
			it.Full = string(r[:maxFull]) + "…"
		}
	}
	it.Text = clipped
	it.Detail = Clip(it.Detail)
	if it.Since == 0 {
		it.Since = now()
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.chatLocked(agent, id)
	for i := range c.Waiting {
		if c.Waiting[i].ID == it.ID {
			c.Waiting[i] = it
			s.changedLocked(c)
			return
		}
	}
	c.Waiting = append(c.Waiting, it)
	if c.State != Working {
		c.State, c.Started, c.Ended, c.Final, c.Error = Working, now(), 0, "", ""
	}
	s.changedLocked(c)
}

// RemoveWaiting: the item was answered (or withdrawn). [id] "" looks in every chat of the agent.
func (s *Store) RemoveWaiting(agent, id, itemID string) {
	if itemID == "" {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, c := range s.chats {
		if c.Agent != agent || (id != "" && c.ID != id) {
			continue
		}
		for i := range c.Waiting {
			if c.Waiting[i].ID == itemID {
				c.Waiting = append(c.Waiting[:i:i], c.Waiting[i+1:]...)
				s.changedLocked(c)
				return
			}
		}
	}
}

// TurnEnded: the chat stopped working ([state] Done, Failed or Stopped).
func (s *Store) TurnEnded(agent, id, state, final, errText string) {
	if id == "" {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	c := s.chats[key(agent, id)]
	if c == nil || (c.State != Working && len(c.Waiting) == 0) {
		return
	}
	c.State, c.Ended, c.Final, c.Error, c.Step, c.Waiting = state, now(), Clip(final), Clip(errText), nil, nil
	s.changedLocked(c)
}

// AgentGone: the agent's process ended; its working chats stop and nothing waits any more.
func (s *Store) AgentGone(agent, errText string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, c := range s.chats {
		if c.Agent != agent || (c.State != Working && len(c.Waiting) == 0) {
			continue
		}
		state := Stopped
		if errText != "" {
			state = Failed
		}
		c.State, c.Ended, c.Error, c.Step, c.Waiting = state, now(), Clip(errText), nil, nil
		s.changedLocked(c)
	}
}

// Snapshot lists every known chat, oldest change first.
func (s *Store) Snapshot() []Chat {
	s.mu.Lock()
	defer s.mu.Unlock()
	out := make([]Chat, 0, len(s.chats))
	for _, c := range s.chats {
		out = append(out, c.copy())
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Seq < out[j].Seq })
	return out
}

// Deliver hands [a] to the agent that asked.
func (s *Store) Deliver(a Answer) error {
	s.mu.Lock()
	f := s.answerers[a.Agent]
	s.mu.Unlock()
	if f == nil {
		return errors.New("this agent is not running on the server")
	}
	switch a.Action {
	case "approve", "deny", "answer":
	default:
		return errors.New("action must be approve, deny or answer")
	}
	return f(a)
}

// ServeHTTP serves /api/attention.
func (s *Store) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := strings.TrimSuffix(r.URL.Path, "/")
	switch {
	case path == "/api/attention" && r.Method == http.MethodGet:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "chats": s.Snapshot()})
	case path == "/api/attention/answer" && r.Method == http.MethodPost:
		var a Answer
		if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<10)).Decode(&a); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]interface{}{"success": false, "error": "bad request: " + err.Error()})
			return
		}
		if err := s.Deliver(a); err != nil {
			writeJSON(w, http.StatusConflict, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true})
	default:
		writeJSON(w, http.StatusNotFound, map[string]interface{}{"success": false, "error": "not found"})
	}
}

func writeJSON(w http.ResponseWriter, code int, v interface{}) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
