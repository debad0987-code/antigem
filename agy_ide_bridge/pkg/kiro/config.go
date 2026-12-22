package kiro

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"
)

// kiroMcpServerView is one server in ~/.kiro/settings/mcp.json as the app shows it.
type kiroMcpServerView struct {
	Name     string            `json:"name"`
	Type     string            `json:"type"` // "stdio" or "http"
	Command  string            `json:"command,omitempty"`
	Args     []string          `json:"args,omitempty"`
	Env      map[string]string `json:"env,omitempty"`
	URL      string            `json:"url,omitempty"`
	Headers  map[string]string `json:"headers,omitempty"`
	Disabled bool              `json:"disabled"`
}

// kiroPowerView is one installed Kiro Power (~/.kiro/powers/<name>).
type kiroPowerView struct {
	Name        string `json:"name"`
	Title       string `json:"title"`
	Description string `json:"description"`
	Path        string `json:"path"`
}

var kiroMcpNameRe = regexp.MustCompile(`^[A-Za-z0-9_.-]{1,64}$`)

func (m *Manager) mcpConfigPath() string {
	return filepath.Join(m.HomeDir, ".kiro", "settings", "mcp.json")
}

func (m *Manager) permissionsConfigPath() string {
	return filepath.Join(m.HomeDir, ".kiro", "settings", "permissions.yaml")
}

func (m *Manager) powersDir() string {
	return filepath.Join(m.HomeDir, ".kiro", "powers")
}

func jsonStringField(raw json.RawMessage) string {
	if len(raw) == 0 {
		return ""
	}
	var s string
	if json.Unmarshal(raw, &s) == nil {
		return s
	}
	return ""
}

func jsonBoolField(raw json.RawMessage) bool {
	if len(raw) == 0 {
		return false
	}
	var b bool
	if json.Unmarshal(raw, &b) == nil {
		return b
	}
	return false
}

func jsonStringSlice(raw json.RawMessage) []string {
	if len(raw) == 0 {
		return nil
	}
	var arr []interface{}
	if json.Unmarshal(raw, &arr) != nil {
		return nil
	}
	out := make([]string, 0, len(arr))
	for _, v := range arr {
		if v == nil {
			continue
		}
		if s, ok := v.(string); ok {
			out = append(out, s)
		} else {
			out = append(out, fmt.Sprint(v))
		}
	}
	return out
}

func jsonStringMap(raw json.RawMessage) map[string]string {
	if len(raw) == 0 {
		return nil
	}
	var in map[string]interface{}
	if json.Unmarshal(raw, &in) != nil {
		return nil
	}
	out := make(map[string]string, len(in))
	for k, v := range in {
		if v == nil {
			continue
		}
		if s, ok := v.(string); ok {
			out[k] = s
		} else {
			out[k] = fmt.Sprint(v)
		}
	}
	return out
}

func mcpViewOf(name string, raw json.RawMessage) kiroMcpServerView {
	v := kiroMcpServerView{Name: name}
	var obj map[string]json.RawMessage
	_ = json.Unmarshal(raw, &obj)
	v.Disabled = jsonBoolField(obj["disabled"])
	v.URL = jsonStringField(obj["url"])
	if v.URL != "" {
		v.Type = "http"
		v.Headers = jsonStringMap(obj["headers"])
		return v
	}
	v.Type = "stdio"
	v.Command = jsonStringField(obj["command"])
	v.Args = jsonStringSlice(obj["args"])
	v.Env = jsonStringMap(obj["env"])
	return v
}

func mcpRoot(path string) (map[string]json.RawMessage, error) {
	b, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return map[string]json.RawMessage{}, nil
	}
	if err != nil {
		return nil, err
	}
	if len(strings.TrimSpace(string(b))) == 0 {
		return map[string]json.RawMessage{}, nil
	}
	var root map[string]json.RawMessage
	if err := json.Unmarshal(b, &root); err != nil {
		return nil, fmt.Errorf("mcp.json: %w", err)
	}
	if root == nil {
		root = map[string]json.RawMessage{}
	}
	return root, nil
}

func mcpServerMap(root map[string]json.RawMessage) (map[string]json.RawMessage, error) {
	raw := root["mcpServers"]
	servers := map[string]json.RawMessage{}
	if len(raw) == 0 || string(raw) == "null" {
		return servers, nil
	}
	if err := json.Unmarshal(raw, &servers); err != nil {
		return nil, fmt.Errorf("mcpServers: %w", err)
	}
	if servers == nil {
		servers = map[string]json.RawMessage{}
	}
	return servers, nil
}

func (m *Manager) listMcpServers() ([]kiroMcpServerView, error) {
	path := m.mcpConfigPath()
	root, err := mcpRoot(path)
	if err != nil {
		return nil, err
	}
	servers, err := mcpServerMap(root)
	if err != nil {
		return nil, err
	}
	names := make([]string, 0, len(servers))
	for name := range servers {
		names = append(names, name)
	}
	sort.Slice(names, func(i, j int) bool { return strings.ToLower(names[i]) < strings.ToLower(names[j]) })
	out := make([]kiroMcpServerView, 0, len(names))
	for _, name := range names {
		out = append(out, mcpViewOf(name, servers[name]))
	}
	return out, nil
}

func writeFileAtomic(path string, data []byte, perm os.FileMode) error {
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	tmp, err := os.CreateTemp(dir, ".tmp-*")
	if err != nil {
		return err
	}
	name := tmp.Name()
	ok := false
	defer func() {
		if !ok {
			_ = os.Remove(name)
		}
	}()
	if _, err := tmp.Write(data); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Chmod(perm); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	if err := os.Rename(name, path); err != nil {
		return err
	}
	ok = true
	return nil
}

func (m *Manager) writeMcpServers(root map[string]json.RawMessage, servers map[string]json.RawMessage) error {
	raw, err := json.Marshal(servers)
	if err != nil {
		return err
	}
	root["mcpServers"] = raw
	body, err := json.MarshalIndent(root, "", "  ")
	if err != nil {
		return err
	}
	return writeFileAtomic(m.mcpConfigPath(), append(body, '\n'), 0o600)
}

func mcpRawServer(v kiroMcpServerView, existing json.RawMessage) (json.RawMessage, error) {
	obj := map[string]interface{}{}
	if len(existing) > 0 {
		_ = json.Unmarshal(existing, &obj)
	}
	obj["disabled"] = v.Disabled
	if v.Type == "http" {
		delete(obj, "command")
		delete(obj, "args")
		delete(obj, "env")
		obj["url"] = v.URL
		if len(v.Headers) > 0 {
			obj["headers"] = v.Headers
		} else {
			delete(obj, "headers")
		}
	} else {
		delete(obj, "url")
		delete(obj, "headers")
		obj["command"] = v.Command
		if len(v.Args) > 0 {
			obj["args"] = v.Args
		} else {
			delete(obj, "args")
		}
		if len(v.Env) > 0 {
			obj["env"] = v.Env
		} else {
			delete(obj, "env")
		}
	}
	return json.Marshal(obj)
}

func (m *Manager) handleMcp(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodGet {
		servers, err := m.listMcpServers()
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "path": m.mcpConfigPath(), "servers": servers})
		return
	}
	var req struct {
		Action   string             `json:"action"`
		Name     string             `json:"name"`
		Disabled bool               `json:"disabled"`
		Server   *kiroMcpServerView `json:"server"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "invalid request: " + err.Error()})
		return
	}
	root, err := mcpRoot(m.mcpConfigPath())
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	servers, err := mcpServerMap(root)
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	fail := func(msg string) {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": msg})
	}
	switch req.Action {
	case "save":
		if req.Server == nil {
			fail("missing server")
			return
		}
		s := *req.Server
		s.Name = strings.TrimSpace(s.Name)
		if s.Name == "" {
			fail("Enter a server name")
			return
		}
		if !kiroMcpNameRe.MatchString(s.Name) {
			fail("Server names may only use letters, numbers, _, . and - (up to 64 characters)")
			return
		}
		if s.Type == "http" {
			s.URL = strings.TrimSpace(s.URL)
			if !strings.HasPrefix(s.URL, "http://") && !strings.HasPrefix(s.URL, "https://") {
				fail("Enter an http(s) URL")
				return
			}
		} else {
			s.Type = "stdio"
			s.Command = strings.TrimSpace(s.Command)
			if s.Command == "" {
				fail("Enter the command to run")
				return
			}
		}
		raw, err := mcpRawServer(s, servers[s.Name])
		if err != nil {
			fail(err.Error())
			return
		}
		servers[s.Name] = raw
	case "toggle":
		name := strings.TrimSpace(req.Name)
		raw, ok := servers[name]
		if !ok {
			fail("No MCP server named " + name)
			return
		}
		var obj map[string]interface{}
		if err := json.Unmarshal(raw, &obj); err != nil {
			fail(err.Error())
			return
		}
		obj["disabled"] = req.Disabled
		updated, err := json.Marshal(obj)
		if err != nil {
			fail(err.Error())
			return
		}
		servers[name] = updated
	case "remove":
		name := strings.TrimSpace(req.Name)
		if _, ok := servers[name]; !ok {
			fail("No MCP server named " + name)
			return
		}
		delete(servers, name)
	default:
		fail("unknown action")
		return
	}
	if err := m.writeMcpServers(root, servers); err != nil {
		fail(err.Error())
		return
	}
	list, _ := m.listMcpServers()
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "servers": list})
}

func parsePowerFrontMatter(text string) (displayName, description, name string) {
	text = strings.ReplaceAll(text, "\r\n", "\n")
	if !strings.HasPrefix(text, "---") {
		return
	}
	rest := strings.TrimPrefix(text, "---")
	rest = strings.TrimPrefix(rest, "\n")
	end := strings.Index(rest, "\n---")
	if end < 0 {
		return
	}
	for _, line := range strings.Split(rest[:end], "\n") {
		k, v, ok := strings.Cut(line, ":")
		if !ok {
			continue
		}
		v = strings.TrimSpace(v)
		v = strings.Trim(v, `"'`)
		switch strings.TrimSpace(k) {
		case "displayName":
			displayName = v
		case "description":
			description = v
		case "name":
			name = v
		}
	}
	return
}

func (m *Manager) listPowers() ([]kiroPowerView, error) {
	dir := m.powersDir()
	entries, err := os.ReadDir(dir)
	if errors.Is(err, os.ErrNotExist) {
		return []kiroPowerView{}, nil
	}
	if err != nil {
		return nil, err
	}
	out := make([]kiroPowerView, 0, len(entries))
	for _, e := range entries {
		if !e.IsDir() || strings.HasPrefix(e.Name(), ".") {
			continue
		}
		p := kiroPowerView{Name: e.Name(), Title: e.Name(), Path: filepath.Join(dir, e.Name())}
		if b, err := os.ReadFile(filepath.Join(p.Path, "plugin.json")); err == nil {
			var man struct {
				Name        string `json:"name"`
				Description string `json:"description"`
			}
			if json.Unmarshal(b, &man) == nil {
				if strings.TrimSpace(man.Name) != "" {
					p.Name = strings.TrimSpace(man.Name)
				}
				if strings.TrimSpace(man.Description) != "" {
					p.Description = strings.TrimSpace(man.Description)
				}
			}
		}
		if b, err := os.ReadFile(filepath.Join(p.Path, "POWER.md")); err == nil {
			title, desc, name := parsePowerFrontMatter(string(b))
			if name != "" && p.Name == e.Name() {
				p.Name = name
			}
			if title != "" {
				p.Title = title
			}
			if p.Description == "" && desc != "" {
				p.Description = desc
			}
		}
		out = append(out, p)
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name) })
	return out, nil
}

func (m *Manager) handlePowers(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodGet {
		list, err := m.listPowers()
		if err != nil {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "powers": list})
		return
	}
	var req struct {
		Action string `json:"action"`
		Source string `json:"source"`
		Name   string `json:"name"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "invalid request: " + err.Error()})
		return
	}
	var args []string
	timeout := 60 * time.Second
	switch req.Action {
	case "install":
		src := strings.TrimSpace(req.Source)
		if src == "" {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "Enter a power name, URL or folder"})
			return
		}
		args = []string{"powers", "install", src}
		timeout = 4 * time.Minute
	case "uninstall":
		name := strings.TrimSpace(req.Name)
		if name == "" {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "missing power name"})
			return
		}
		args = []string{"powers", "uninstall", name}
	default:
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "unknown action"})
		return
	}
	bin, err := m.ResolveBinary()
	if err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), timeout)
	defer cancel()
	out, err := m.command(ctx, bin, args...).CombinedOutput()
	text := strings.TrimSpace(string(out))
	if len(text) > 4000 {
		text = text[len(text)-4000:]
	}
	if err != nil {
		if text == "" {
			text = err.Error()
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": text, "output": text})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "output": text})
}

func (m *Manager) handlePermissions(w http.ResponseWriter, r *http.Request) {
	path := m.permissionsConfigPath()
	if r.Method == http.MethodGet {
		b, err := os.ReadFile(path)
		exists := err == nil
		if err != nil && !errors.Is(err, os.ErrNotExist) {
			writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
			return
		}
		writeJSON(w, http.StatusOK, map[string]interface{}{
			"success": true, "path": path, "content": string(b), "exists": exists,
		})
		return
	}
	var req struct {
		Content string `json:"content"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&req); err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": "invalid request: " + err.Error()})
		return
	}
	if err := writeFileAtomic(path, []byte(req.Content), 0o600); err != nil {
		writeJSON(w, http.StatusOK, map[string]interface{}{"success": false, "error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]interface{}{"success": true, "path": path})
}
