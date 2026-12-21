package devicelink

import (
	"context"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"slices"
	"strings"
	"sync/atomic"
	"unicode"
	"unicode/utf8"

	"gemini-server/pkg/buildinfo"
)

// The composition root supplies read-only adapters. No HTTP handlers, clients,
// credentials or network destinations enter the registry.
type Agent byte

const (
	Antigravity Agent = iota + 1
	Claude
	Codex
	OpenCode
	DeepSeek
	Kiro
)

var agentNames = [...]string{"", "antigravity", "claude", "codex", "opencode", "dsh", "kiro"}

type method byte

const (
	metadata method = iota + 1
	agentState
	projects
	subscribeProjects
	nextProjects
	unsubscribeProjects
)

type serviceKey struct {
	Method method
	Slot   byte
}

type service struct {
	binding
	key   serviceKey
	label string // local review only
	read  func(context.Context) ([]byte, error)
}

type services struct {
	table map[serviceKey]*service
}

type serviceRegistry struct{ atomic.Pointer[services] }

func (r *serviceRegistry) lookup(k serviceKey) *service {
	if k.Method == nextProjects || k.Method == unsubscribeProjects {
		k.Method = subscribeProjects
	}
	if current := r.Load(); current != nil {
		return current.table[k]
	}
	return nil
}

// Install once after manager construction, including in-place promotion.
// Old bindings fail closed if the composition root replaces a table.
func (r *Runtime) RegisterServices(roots []WorkspaceRoot, running map[Agent]func() bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.status.Mode == LinkOnly || r.ctx.Err() != nil {
		return
	}
	if r.status.Mode == Headless {
		roots = r.opts.Server.Roots
	}
	r.services.install(r.status.Mode, roots, running)
}

func (r *serviceRegistry) install(mode Mode, roots []WorkspaceRoot, running map[Agent]func() bool) {
	table := make(map[serviceKey]*service)
	add := func(k serviceKey, op operation, resource, label string, read func(context.Context) ([]byte, error)) {
		entry := &service{key: k, label: label, read: read}
		entry.binding = binding{target{op, 1, deviceActor, resource}, func() bool { return r.lookup(k) == entry }}
		table[k] = entry
	}
	add(serviceKey{metadata, 0}, deviceMetadata, nonce(), string(mode), func(context.Context) ([]byte, error) {
		return append([]byte(string(mode)+"\x00"), runtime.GOOS...), nil
	})
	for agent, live := range running {
		if agent == 0 || int(agent) >= len(agentNames) || live == nil {
			continue
		}
		add(serviceKey{agentState, byte(agent)}, agentStatus, nonce(), agentNames[agent], func(context.Context) ([]byte, error) {
			if live() {
				return []byte{1}, nil
			}
			return []byte{0}, nil
		})
	}
	for i, root := range roots {
		if i >= 16 {
			break
		}
		read := projectReader(root.Path)
		if read == nil || (mode != Headless && !safeReviewPath(root.Path)) {
			continue
		}
		id := nonce()
		add(serviceKey{projects, byte(i + 1)}, projectList, id, root.Path, read)
		add(serviceKey{subscribeProjects, byte(i + 1)}, projectWatch, id, root.Path, read)
	}
	r.Store(&services{table})
}

// Interactive permission reviews must show the complete, unambiguous root.
func safeReviewPath(path string) bool {
	return len(path) <= 512 && utf8.ValidString(path) && strings.IndexFunc(path, func(r rune) bool { return !unicode.IsPrint(r) }) < 0
}

func bridgeVersion() string { return buildinfo.Version() }

// Mirror the ordinary ProjectsHandler's immediate, non-hidden directory
// discovery only. No saved paths, workspace fallback, traversal or file reads.
// Compare the opened directory itself with the original root before reading.
func projectReader(path string) func(context.Context) ([]byte, error) {
	canonical, err := filepath.EvalSymlinks(path)
	if err != nil || canonical != path || !filepath.IsAbs(path) || filepath.Dir(path) == path {
		return nil
	}
	original, err := os.Lstat(path)
	if err != nil || !original.IsDir() {
		return nil
	}
	secret := make([]byte, 32)
	rand.Read(secret)
	current := func() bool {
		real, err := filepath.EvalSymlinks(path)
		info, e := os.Lstat(path)
		return err == nil && e == nil && real == path && os.SameFile(info, original)
	}
	return func(ctx context.Context) ([]byte, error) {
		if ctx.Err() != nil || !current() {
			return nil, errDenied
		}
		root, err := os.OpenRoot(path)
		if err != nil {
			return nil, errDenied
		}
		defer root.Close()
		dir, err := root.Open(".")
		if err != nil {
			return nil, errDenied
		}
		defer dir.Close()
		info, err := dir.Stat()
		if err != nil || !os.SameFile(info, original) {
			return nil, errDenied
		}
		entries, err := dir.ReadDir(513)
		if err != nil && err != io.EOF {
			return nil, errDenied
		}
		if len(entries) > 512 {
			return nil, errBusy
		}
		names := make([]string, 0, 64)
		for _, entry := range entries {
			name := entry.Name()
			if !entry.IsDir() || entry.Type()&os.ModeSymlink != 0 || strings.HasPrefix(name, ".") || strings.ContainsAny(name, "/\\:") || !validLabel(name) {
				continue
			}
			if len(names) == 64 {
				return nil, errBusy
			}
			names = append(names, name)
		}
		slices.Sort(names)
		out := []byte{byte(len(names))}
		for _, name := range names {
			mac := hmac.New(sha256.New, secret)
			mac.Write([]byte(name))
			out = mac.Sum(out)
			out = append(out, byte(len(name)))
			out = append(out, name...)
		}
		if ctx.Err() != nil || !current() {
			return nil, errDenied
		}
		return out, nil
	}
}

// Only the trusted local review surface receives resource labels and handles.
type serviceOption struct {
	serviceKey
	Operation       operation
	Resource, Label string
}

func (r *serviceRegistry) options() []serviceOption {
	var out []serviceOption
	if list := r.Load(); list != nil {
		for k, v := range list.table {
			out = append(out, serviceOption{k, v.Operation, v.Resource, v.label})
		}
	}
	slices.SortFunc(out, func(a, b serviceOption) int {
		if a.Method != b.Method {
			return int(a.Method) - int(b.Method)
		}
		return int(a.Slot) - int(b.Slot)
	})
	return out
}

// Live operator changes are deliberately session only. They cannot be loaded
// from a policy file or revived by reconnecting under the same peer name.
func (n *network) operatorService(peer string, op operation, slot byte, allow bool) error {
	p := n.policy
	p.mu.Lock()
	defer p.mu.Unlock()
	s := n.lookup(peer)
	if !p.operator || !p.connected(s) || s.minor < 1 || s.peer.Guest != 0 {
		return errDenied
	}
	for _, option := range n.services.options() {
		if option.Operation != op || option.Slot != slot {
			continue
		}
		entry := n.services.lookup(option.serviceKey)
		if entry == nil || entry.Resource != option.Resource {
			return errDenied
		}
		if allow {
			return p.issueLocked(&review{session: s, binding: entry.binding, permission: permission{
				Peer: peer, Revision: s.peer.Revision, target: entry.target, Until: s.expires.Unix(),
			}}, "session", 0)
		}
		for _, g := range p.grants {
			if g.session == s && g.target == entry.target {
				p.remove(g, "revoked")
				return nil
			}
		}
	}
	return errDenied
}
