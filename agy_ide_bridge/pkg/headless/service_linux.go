//go:build linux && !android

package headless

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"time"

	"gemini-server/pkg/claude"
	"gemini-server/pkg/codex"
	"gemini-server/pkg/config"
	"gemini-server/pkg/devicelink"
	"gemini-server/pkg/dsh"
	"gemini-server/pkg/hub"
	"gemini-server/pkg/kiro"
	"gemini-server/pkg/opencode"
	"gemini-server/pkg/security"
)

type manager interface {
	http.Handler
	Running() bool
	StopAll()
}

type service struct {
	link     *devicelink.Runtime
	opts     devicelink.Options
	bins     map[string]string
	hub      *hub.HubManager
	managers []manager
}

type report struct {
	devicelink.Status
	Health   string            `json:"health"`
	Protocol string            `json:"protocol"`
	Agents   map[string]string `json:"agents,omitempty"`
}

func executable(path string) bool {
	if !filepath.IsAbs(path) {
		return false
	}
	info, err := os.Stat(path)
	if err != nil || !info.Mode().IsRegular() {
		return false
	}
	_, err = exec.LookPath(path)
	return err == nil
}

func (s *service) status() report {
	r := report{Status: s.link.Status(), Health: "healthy", Protocol: "1.0-1.1", Agents: map[string]string{}}
	if !r.Ready || !r.PeerReady {
		r.Health = "degraded"
	}
	for name, bin := range s.bins {
		state := "available"
		if !executable(bin) {
			state = "missing"
			r.Health = "agent_missing"
		} else if name == "agy" {
			state, _, _, _ = s.hub.GetStatusInfo()
			if state != hub.HubStatusOnline && r.Health == "healthy" {
				r.Health = "degraded"
			}
		}
		r.Agents[name] = state
	}
	return r
}

// Private operator inspection is separate from both service logs and the
// token-protected loopback API. No tokens, account info or agent logs.
func (s *service) inspect(w io.Writer) {
	_ = json.NewEncoder(w).Encode(s.status())
	v := s.opts.Server
	fmt.Fprintf(w, "Profile %s, bridge %s, configured Link %s, TCP %t, operator policy default deny\n",
		s.opts.Profile, net.JoinHostPort(v.Bind, v.Port), s.opts.Bind, s.opts.Fallback)
	if s.hub != nil {
		fmt.Fprintln(w, "Hub loopback port", v.HubPort)
	}
	for _, root := range v.Roots {
		fmt.Fprintf(w, "Root %q writable %t\n", root.Path, root.Write)
	}
}

func (s *service) routes(cfg *config.Config, token string) http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /api/health", func(w http.ResponseWriter, r *http.Request) {
		if !s.link.Status().Ready {
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		_, _ = io.WriteString(w, `{"success":true}`)
	})
	mux.HandleFunc("GET /api/status", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(s.status())
	})
	agents := map[devicelink.Agent]func() bool{}
	for name := range s.opts.Agents {
		binName := name
		if name == "kiro" {
			binName = "kiro-cli"
		}
		bin := s.opts.Server.Binaries[name]
		if bin == "" {
			bin, _ = exec.LookPath(binName)
			if bin == "" {
				bin = filepath.Join(cfg.HomeDir, ".local", "bin", binName)
			}
		}
		if !executable(bin) {
			s.bins[name] = "" // require restart before enabling a newly installed CLI
			continue
		}
		s.bins[name] = bin
		var m manager
		var id devicelink.Agent
		switch name {
		case "agy":
			s.hub = hub.NewHubManager(s.opts.Server.HubPort, cfg.WorkspaceDir, cfg.AppDataDir, token, bin)
			agents[devicelink.Antigravity] = s.hub.Running
			s.hub.NoPatch, s.hub.Headless = true, true
			s.hub.BlockTelemetry = s.opts.Server.NoTelemetry
			continue
		case "codex":
			id = devicelink.Codex
			m = codex.NewManager(cfg.HomeDir, cfg.WorkspaceDir, bin)
		case "claude":
			id = devicelink.Claude
			m = claude.NewManager(cfg.HomeDir, cfg.WorkspaceDir, bin)
		case "opencode":
			id = devicelink.OpenCode
			m = opencode.NewManager(cfg.HomeDir, cfg.WorkspaceDir, bin)
		case "dsh":
			id = devicelink.DeepSeek
			m = dsh.NewManager(cfg.HomeDir, cfg.WorkspaceDir, bin)
		case "kiro":
			id = devicelink.Kiro
			m = kiro.NewManager(cfg.HomeDir, cfg.WorkspaceDir, bin)
		default:
			continue
		}
		agents[id] = m.Running
		s.managers = append(s.managers, m)
		mux.HandleFunc("/api/"+name+"/", func(w http.ResponseWriter, r *http.Request) {
			if !executable(bin) {
				http.Error(w, "agent_missing", http.StatusServiceUnavailable)
				return
			}
			m.ServeHTTP(w, r)
		})
	}
	if s.link != nil {
		s.link.RegisterServices(nil, agents)
	}
	// No term, shutdown, debug, web proxy, tools or general file mux.
	return security.GuardResponse(token, security.AuthMiddleware(token, mux))
}

// Run owns a standalone process. Legacy managers can print child output and
// diagnostics directly. Keep only the explicit service report and safe errors.
func Run(ctx context.Context, o devicelink.Options) int {
	out, diag := os.Stdout, os.Stderr
	null, err := os.OpenFile(os.DevNull, os.O_RDWR, 0)
	if err != nil {
		return 2
	}
	os.Stdin, os.Stdout, os.Stderr = null, null, null
	log.SetOutput(io.Discard)
	security.TrustProxyHeaders = false
	hub.OnlyOwnHub = true

	version := devicelink.Report(o.Mode)
	if o.Server.Version != "" && o.Server.Version != version.Version {
		_ = json.NewEncoder(out).Encode(report{Status: version, Health: "incompatible", Protocol: "1.0-1.1"})
		return 2
	}
	cfg, err := settings(o)
	if err != nil {
		fmt.Fprintln(diag, err)
		return 2
	}
	zone, err := location(o.Server)
	if err != nil {
		fmt.Fprintln(diag, err)
		return 2
	}
	time.Local = zone
	token, err := security.ServiceToken()
	if err != nil {
		fmt.Fprintln(diag, err)
		return 2
	}
	listener, err := net.Listen("tcp", net.JoinHostPort(cfg.Bind, cfg.Port))
	if err != nil {
		fmt.Fprintln(diag, "private bridge listener unavailable")
		return 1
	}
	defer listener.Close()
	link, err := devicelink.Start(ctx, o)
	if err != nil {
		fmt.Fprintln(diag, "Link unavailable. Check private storage, holds, identity, leases and configured ports.")
		return 1
	}
	defer link.Close()
	s := &service{link: link, opts: o, bins: make(map[string]string)}
	server := &http.Server{Handler: s.routes(cfg, token), ReadHeaderTimeout: 10 * time.Second, IdleTimeout: 60 * time.Second,
		BaseContext: func(net.Listener) context.Context { return link.Context() }, ErrorLog: log.New(io.Discard, "", 0)}
	var hubDone chan struct{}
	defer func() {
		link.Drain()
		shutdown, cancel := context.WithTimeout(context.Background(), time.Second)
		defer cancel()
		_ = server.Shutdown(shutdown)
		_ = server.Close()
		for _, m := range s.managers {
			m.StopAll()
		}
		if hubDone != nil {
			s.hub.Stop()
			<-hubDone
		}
	}()
	if o.Identity != "" {
		if err := link.ServeAdmin(s.inspect); err != nil {
			fmt.Fprintln(diag, "private operator socket unavailable")
			return 1
		}
	}
	if s.hub != nil {
		hubDone = make(chan struct{})
		go func() { defer close(hubDone); _ = s.hub.Start() }()
	}
	done := make(chan error, 1)
	go func() { done <- server.Serve(listener) }()
	link.BridgeReady()
	status := s.status()
	status.Address = ""
	if !status.Ready || o.Identity != "" && !status.PeerReady || json.NewEncoder(out).Encode(status) != nil {
		fmt.Fprintln(diag, "service readiness failed")
		return 1
	}
	select {
	case <-link.Done():
		if ctx.Err() == nil {
			fmt.Fprintln(diag, "Link listener or credential renewal failed")
			return 1
		}
		return 0
	case <-done:
		fmt.Fprintln(diag, "private bridge listener failed")
		return 1
	}
}
