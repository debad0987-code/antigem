// Package devicelink owns the optional Link lifetime within the existing bridge.
package devicelink

import (
	"errors"
	"net/netip"
	"path/filepath"
	"strconv"
	"strings"

	"github.com/google/uuid"
)

type Mode string

const (
	Full     Mode = "full"
	LinkOnly Mode = "link-only"
	Headless Mode = "headless"
)

// ServerOptions contains only explicit operator choices. No ambient workspace,
// agent credentials or network authority comes from an app profile.
type ServerOptions struct {
	Bind, Port, HubPort, Zone, Version string
	Offset                             string
	NoTelemetry                        bool
	Binaries                           map[string]string
	Roots                              []WorkspaceRoot
}

type WorkspaceRoot struct {
	Path  string
	Write bool
}

type Options struct {
	Server   ServerOptions
	Mode     Mode
	Identity string
	Fallback bool
	Managed  bool
	IPC      bool
	Report   bool
	State    string
	Profile  string
	Bind     netip.AddrPort
	Agents   map[string]bool
}

var errOptions = errors.New("invalid Device Link options; see --help")

func (o Options) valid() bool {
	id, err := uuid.Parse(o.Profile)
	addr := o.Bind.Addr().Unmap()
	return (o.Identity == "" && !o.Fallback || o.Mode == Headless && filepath.IsAbs(o.Identity)) && !o.Bind.Addr().Is4In6() && o.Managed && (!o.IPC || o.Mode == LinkOnly) && (o.Mode == Full || o.Mode == LinkOnly || o.Mode == Headless) &&
		(o.Mode == Headless) == (o.Agents != nil) && err == nil && id != uuid.Nil && id.String() == o.Profile &&
		filepath.IsAbs(o.State) && filepath.Dir(o.State) != o.State && filepath.Clean(o.State) == o.State &&
		o.Bind.Port() != 0 && (addr.IsLoopback() || addr.IsGlobalUnicast() || addr.IsLinkLocalUnicast())
}

// Parse runs before config discovery or writing state. Legacy launches retain their original parser.
// Linked launches accept only known bridge flags and literal loopback agent endpoints.
func Parse(args []string, bind, port string) (Options, []string, error) {
	o := Options{Mode: Full}
	var legacy []string
	seen := map[string]bool{}
	for i := 0; i < len(args); i++ {
		arg := args[i]
		name, value, equals := strings.Cut(arg, "=")
		switch name {
		case "--link-tcp":
			if equals || seen[name] {
				return o, nil, errOptions
			}
			o.Fallback = true
		case "--link-ipc":
			if equals || seen[name] {
				return o, nil, errOptions
			}
			o.IPC = true
		case "--link-only", "--headless", "--link-managed", "--mode-json":
			if equals || seen[name] {
				return o, nil, errOptions
			}
			if name == "--mode-json" {
				o.Report = true
			} else {
				if o.Managed {
					return o, nil, errOptions
				}
				o.Managed = true
				if name == "--link-only" {
					o.Mode = LinkOnly
				}
				if name == "--headless" {
					o.Mode = Headless
				}
			}
		case "--headless-root", "--headless-version", "--link-profile", "--link-state", "--link-bind", "--headless-agents", "--link-identity":
			if !equals {
				i++
				if i >= len(args) {
					return o, nil, errOptions
				}
				value = args[i]
			}
			if (seen[name] && name != "--headless-root") || value == "" || strings.HasPrefix(value, "-") {
				return o, nil, errOptions
			}
			switch name {
			case "--headless-version":
				o.Server.Version = value
			case "--headless-root":
				mode, path, ok := strings.Cut(value, ":")
				if !ok || (mode != "ro" && mode != "rw") || !filepath.IsAbs(path) || len(o.Server.Roots) >= 16 {
					return o, nil, errOptions
				}
				o.Server.Roots = append(o.Server.Roots, WorkspaceRoot{path, mode == "rw"})
			case "--link-identity":
				o.Identity = value
			case "--link-profile":
				o.Profile = value
			case "--link-state":
				o.State = filepath.Clean(value)
			case "--link-bind":
				addr, err := netip.ParseAddrPort(value)
				if err != nil {
					return o, nil, errOptions
				}
				o.Bind = addr
			case "--headless-agents":
				o.Agents = map[string]bool{}
				if value != "none" {
					for _, agent := range strings.Split(value, ",") {
						switch agent {
						case "agy", "claude", "codex", "opencode", "dsh", "kiro":
						default:
							return o, nil, errOptions
						}
						if o.Agents[agent] {
							return o, nil, errOptions
						}
						o.Agents[agent] = true
					}
				}
			}
		default:
			if strings.HasPrefix(name, "--link-") || strings.HasPrefix(name, "--headless") {
				return o, nil, errOptions
			}
			legacy = append(legacy, arg)
			continue
		}
		seen[name] = true
	}
	if !o.Managed {
		if len(seen) > 0 && (!o.Report || len(seen) != 1 || len(legacy) != 0) {
			return o, nil, errOptions
		}
		return o, legacy, nil
	}
	if !o.valid() || o.Mode != Headless && (seen["--headless-root"] || seen["--headless-version"]) {
		return o, nil, errOptions
	}
	if o.Mode == LinkOnly {
		if len(legacy) > 0 {
			return o, nil, errOptions
		}
		return o, nil, nil
	}
	if bind == "" {
		bind = "127.0.0.1"
	}
	if port == "" {
		port = "1234"
	}
	hubPort := "1235"
	if o.Mode == Headless {
		o.Server.Binaries = make(map[string]string)
	}
	for i := 0; i < len(legacy); i++ {
		flag, v, inline := strings.Cut(legacy[i], "=")
		if o.Mode == Headless {
			if seen[flag] {
				return o, nil, errOptions
			}
			seen[flag] = true
			if flag == "--no-telemetry" {
				o.Server.NoTelemetry = true
			}
		}
		switch flag {
		case "--no-telemetry", "--no-proxy-headers", "--no-agy-patch", "--force", "-f":
			if inline {
				return o, nil, errOptions
			}
			continue
		case "--no-hub", "--no-claude", "--no-codex", "--no-opencode", "--no-dsh", "--no-kiro":
			if inline || o.Mode == Headless {
				return o, nil, errOptions
			}
			continue
		case "--bind", "--port", "--hub-port", "--dir", "--bin", "--claude-bin", "--codex-bin", "--opencode-bin", "--dsh-bin", "--kiro-bin", "--tz", "--tz-offset":
		default:
			return o, nil, errOptions
		}
		if !inline {
			i++
			if i >= len(legacy) {
				return o, nil, errOptions
			}
			v = legacy[i]
		}
		if v == "" || strings.HasPrefix(v, "--") {
			return o, nil, errOptions
		}
		if o.Mode == Headless {
			switch flag {
			case "--dir":
				if len(o.Server.Roots) != 0 || !filepath.IsAbs(v) {
					return o, nil, errOptions
				}
				o.Server.Roots = []WorkspaceRoot{{v, true}}
			case "--tz":
				o.Server.Zone = v
			case "--tz-offset":
				o.Server.Offset = v
			case "--bin", "--claude-bin", "--codex-bin", "--opencode-bin", "--dsh-bin", "--kiro-bin":
				agent := strings.TrimSuffix(strings.TrimPrefix(flag, "--"), "-bin")
				if flag == "--bin" {
					agent = "agy"
				}
				if !o.Agents[agent] || !filepath.IsAbs(v) || filepath.Clean(v) != v || strings.TrimSpace(v) != v {
					return o, nil, errOptions
				}
				o.Server.Binaries[agent] = v
			}
		}
		switch flag {
		case "--bind":
			bind = v
		case "--port":
			port = v
		case "--hub-port":
			hubPort = v
		case "--tz-offset":
			if _, err := strconv.Atoi(v); err != nil {
				return o, nil, errOptions
			}
		}
	}
	ip, err := netip.ParseAddr(bind)
	if err != nil || !ip.IsLoopback() || ip.Zone() != "" {
		return o, nil, errors.New("linked bridge requires a loopback --bind")
	}
	p, err := strconv.ParseUint(port, 10, 16)
	h, herr := strconv.ParseUint(hubPort, 10, 16)
	if err != nil || herr != nil || p == 0 || h == 0 || p == h {
		return o, nil, errOptions
	}
	if o.Mode == Headless {
		addr := o.Bind.Addr()
		if p == uint64(o.Bind.Port()) || h == uint64(o.Bind.Port()) || seen["--tz"] && seen["--tz-offset"] ||
			(addr.Zone() != "") != (addr.Is6() && addr.IsLinkLocalUnicast()) {
			return o, nil, errOptions
		}
		o.Server.Bind, o.Server.Port, o.Server.HubPort = bind, port, hubPort
	}
	return o, legacy, nil
}
