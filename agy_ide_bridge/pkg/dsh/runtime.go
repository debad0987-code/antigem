package dsh

import (
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
)

// termuxPrefix is Termux's $PREFIX (…/files/usr), or "" when not on Android.
func (m *Manager) termuxPrefix() string {
	if runtime.GOOS != "android" {
		return ""
	}
	if p := os.Getenv("PREFIX"); p != "" {
		return p
	}
	return filepath.Join(filepath.Dir(m.HomeDir), "usr")
}

// android: dsh runs on Termux's Node.js and needs the Android fixes. (The Ubuntu chroot runs a linux bridge.)
func (m *Manager) android() bool { return m.termuxPrefix() != "" }

// env is the environment dsh, Node and npm run with: the bridge's own, without NODE_OPTIONS (it would change how
// dsh starts), with a TMPDIR (Android has no /tmp).
func (m *Manager) env() []string {
	env := make([]string, 0, len(os.Environ())+1)
	hasTmp := false
	for _, e := range os.Environ() {
		if strings.HasPrefix(e, "NODE_OPTIONS=") {
			continue
		}
		if strings.HasPrefix(e, "TMPDIR=") && len(e) > len("TMPDIR=") {
			hasTmp = true
		}
		env = append(env, e)
	}
	if p := m.termuxPrefix(); p != "" && !hasTmp {
		env = append(env, "TMPDIR="+filepath.Join(p, "tmp"))
	}
	return env
}

// nodeBin is the Node.js dsh runs on: Termux's package on Android, else `node` on PATH ("" when there is none).
func (m *Manager) nodeBin() string {
	if p := m.termuxPrefix(); p != "" {
		bin := filepath.Join(p, "bin", "node")
		if fi, err := os.Stat(bin); err == nil && !fi.IsDir() {
			return bin
		}
		return ""
	}
	bin, err := exec.LookPath("node")
	if err != nil {
		return ""
	}
	return bin
}

// ripgrepBin is Termux's ripgrep, which dsh's grep and glob tools use on Android ("" when it is missing).
func (m *Manager) ripgrepBin() string {
	p := m.termuxPrefix()
	if p == "" {
		return ""
	}
	bin := filepath.Join(p, "bin", "rg")
	if _, err := os.Stat(bin); err != nil {
		return ""
	}
	return bin
}

// pnpmBin is the pnpm that installs dsh: Termux's package on Android (installed with nodejs), else `pnpm` on PATH
// ("" when there is none). dsh's own plugin manager needs pnpm too.
func (m *Manager) pnpmBin() string {
	if p := m.termuxPrefix(); p != "" {
		bin := filepath.Join(p, "bin", "pnpm")
		if fi, err := os.Stat(bin); err == nil && !fi.IsDir() {
			return bin
		}
		return ""
	}
	bin, err := exec.LookPath("pnpm")
	if err != nil {
		return ""
	}
	return bin
}

// dshArgs is how Node starts dsh: internals exposed (the Android replacement of node-addon-require-builtin needs
// them) and the preload with the Android fixes, which only acts on errors Android raises.
func (m *Manager) dshArgs(versionDir string, args ...string) []string {
	return append([]string{"--expose-internals", "--require", m.l.preload(), binJS(versionDir)}, args...)
}

// writeRuntimeFiles (re)writes what the bridge generates for dsh; unchanged files are left alone.
func (m *Manager) writeRuntimeFiles() error {
	files := map[string]string{
		m.l.preload():     preloadJS,
		m.l.checkScript(): checkJS,
		m.l.pluginFile():  controlPluginJS,
		m.l.patchFile():   m.profilePatch(m.cfg.load()),
	}
	for path, content := range files {
		if cur, err := os.ReadFile(path); err == nil && string(cur) == content {
			continue
		}
		if err := writeFileAtomic(path, []byte(content), 0o644); err != nil {
			return err
		}
	}
	return nil
}

// dshCommand is the `dsh --profile sdk` the bridge talks to: the app's install, or the --dsh-bin executable.
func (m *Manager) dshCommand() (*exec.Cmd, error) {
	args := []string{"--profile", profileName, "--patch", m.l.patchFile()}
	if m.BinPath != "" {
		cmd := exec.Command(m.BinPath, args...)
		cmd.Env = m.env()
		return cmd, nil
	}
	if m.l.installedVersion() == "" {
		return nil, errNotInstalled
	}
	node := m.nodeBin()
	if node == "" {
		return nil, fmt.Errorf("Node.js was not found: DeepSeek Harness needs Node.js %s or newer", minNodeVersion)
	}
	cmd := exec.Command(node, m.dshArgs(m.l.current(), args...)...)
	cmd.Env = m.env()
	return cmd, nil
}

// piAiRoutes are the pi-ai provider routes dsh is told about: every built-in provider with a key, the selected one,
// and every custom provider. A route exists in dsh only when the profile declares it ("no adapter registered for
// provider" otherwise); deepseek-official is dsh's own adapter and needs no declaration.
func piAiRoutes(cfg Config) map[string]interface{} {
	out := map[string]interface{}{}
	ms := cfg.ResponseTimeoutSec * 1000
	for _, p := range Providers {
		if p.ID == "deepseek-official" {
			continue
		}
		if cfg.hasKey(p.ID) || p.ID == cfg.Provider {
			route := map[string]interface{}{"apiKeyEnv": p.Env}
			if ms > 0 {
				route["streamIdleTimeoutMs"] = ms
				if ms > 300_000 {
					route["timeoutMs"] = ms
				}
			}
			out[p.ID] = route
		}
	}
	for _, p := range cfg.CustomProviders {
		route := p.piAiRoute()
		if ms > 0 {
			if p.IdleTimeoutSec == 0 {
				route["streamIdleTimeoutMs"] = ms
			}
			if p.TimeoutSec == 0 && ms > 300_000 {
				route["timeoutMs"] = ms
			}
		}
		out[p.ID] = route
	}
	return out
}

// profilePatch is the --patch layer over dsh's sdk profile (YAML; the values are JSON, which YAML reads as is).
func (m *Manager) profilePatch(cfg Config) string {
	var b strings.Builder
	b.WriteString("# Written by AntiGem's bridge on every dsh start (edits are overwritten).\n\n")
	if cfg.modelTitles() {
		// the sdk profile turns model-written titles off (the SDK shows none); the app shows them
		b.WriteString("- id: session-title-llm\n  disabled: false\n\n")
	}
	if routes := piAiRoutes(cfg); len(routes) > 0 {
		fmt.Fprintf(&b, "- id: llm-pi-ai\n  config:\n    providers: %s\n\n", jsonText(routes))
	}
	if m.android() {
		// Android has no sandbox backend (no bubblewrap, no Landlock): Termux itself is the sandbox. What dsh flags
		// on its own still asks the app.
		b.WriteString("- id: sandbox-policy\n  config:\n    mode: danger-full-access\n    workspaceRoot: !!js process.cwd()\n\n")
		b.WriteString("- id: approval\n  config:\n    policy: ask\n\n")
		b.WriteString("- id: permission\n  config:\n    presets:\n      full: {sandbox: danger-full-access, approval: ask}\n\n")
	}
	if cfg.Web && cfg.WebPort > 0 {
		// browser access: dsh's web UI in this same process, on loopback, behind dsh's own login link; nothing is
		// printed on stdout (it carries JSON-RPC) and no browser is opened on the device
		fmt.Fprintf(&b, "- id: webserver\n  config:\n    host: 127.0.0.1\n    port: %d\n    compression: gzip\n    compressionLevel: 1\n    compressionThresholdBytes: 1024\n\n", cfg.WebPort)
		b.WriteString("- id: web-runtime\n  config:\n    openBrowser: false\n    printUrl: false\n    surfaceContext: true\n\n")
	}
	b.WriteString("- insert:\n    - id: antigem-dsh-control\n      name: './antigem-dsh-control.mjs'\n")
	if cfg.Web && cfg.WebPort > 0 {
		b.WriteString(webLinkRow())
	}
	for _, s := range cfg.Mcp {
		if s.Disabled {
			continue
		}
		fmt.Fprintf(&b, "    - id: %s\n      name: '@deepseek-ai/dsh-mcp-client'\n      config: %s\n", jsonText("antigem-mcp-"+s.Name), jsonText(s.mcpClientConfig()))
	}
	return b.String()
}

func jsonText(v interface{}) string {
	b, _ := json.Marshal(v)
	return string(b)
}

// launcherMarker is in every `dsh` launcher the bridge writes: a ~/.local/bin/dsh without it belongs to the user.
const launcherMarker = "# DeepSeek Harness launcher written by AntiGem's bridge"

func (m *Manager) launcherPath() string { return filepath.Join(m.HomeDir, ".local", "bin", "dsh") }

// ownLauncher reports whether ~/.local/bin/dsh is missing or one the bridge wrote.
func (m *Manager) ownLauncher() bool {
	b, err := os.ReadFile(m.launcherPath())
	if os.IsNotExist(err) {
		return true
	}
	return err == nil && strings.Contains(string(b), launcherMarker)
}

// launcherScript is ~/.local/bin/dsh: the installed dsh with the same Node flags and preload the app uses.
func (m *Manager) launcherScript(node string) string {
	sh := "/bin/sh"
	if p := m.termuxPrefix(); p != "" {
		sh = filepath.Join(p, "bin", "sh")
	}
	quoted := []string{shellQuote(node)}
	for _, a := range m.dshArgs(m.l.current()) {
		quoted = append(quoted, shellQuote(a))
	}
	return fmt.Sprintf("#!%s\n%s (install, update and remove it from the app).\nexec %s \"$@\"\n",
		sh, launcherMarker, strings.Join(quoted, " "))
}

func shellQuote(s string) string {
	return "'" + strings.ReplaceAll(s, "'", `'\''`) + "'"
}

// versionAtLeast compares dotted versions ("v26.13.1" vs "24.9.0"); a pre-release suffix is ignored.
func versionAtLeast(have, want string) bool {
	parse := func(v string) [3]int {
		v = strings.TrimPrefix(strings.TrimSpace(v), "v")
		if i := strings.IndexAny(v, "-+ "); i >= 0 {
			v = v[:i]
		}
		var out [3]int
		for i, part := range strings.SplitN(v, ".", 3) {
			n, _ := strconv.Atoi(part)
			out[i] = n
		}
		return out
	}
	h, w := parse(have), parse(want)
	for i := 0; i < 3; i++ {
		if h[i] != w[i] {
			return h[i] > w[i]
		}
	}
	return true
}

// --- generated files -----------------------------------------------------------------------------

// preloadJS is loaded into every dsh (and the install check) with `node --require`. It wraps Node itself, so it
// works for any dsh version, and it only acts on errors Android's app storage raises (elsewhere it does nothing).
const preloadJS = `// Written by AntiGem's bridge (rewritten on every start): Android fixes loaded into dsh with node --require.
"use strict";
const fs = require("fs");
const { syncBuiltinESMExports } = require("module");
const { COPYFILE_EXCL, O_CREAT } = fs.constants;
const refused = (e) => !!e && (e.code === "EACCES" || e.code === "EPERM");

// 1. SELinux refuses hard links in app storage. dsh publishes files with link(tmp, final), which fails when final
//    exists; a copy that also fails when the target exists keeps that rule.
const link = fs.link, linkSync = fs.linkSync, linkPromise = fs.promises.link;
fs.linkSync = function linkSyncOrCopy(existingPath, newPath) {
  try { return linkSync(existingPath, newPath); } catch (e) {
    if (!refused(e)) throw e;
    fs.copyFileSync(existingPath, newPath, COPYFILE_EXCL);
  }
};
fs.link = function linkOrCopy(existingPath, newPath, callback) {
  if (typeof callback !== "function") return link(existingPath, newPath, callback);
  link(existingPath, newPath, (e) => {
    if (!refused(e)) return callback(e);
    fs.copyFile(existingPath, newPath, COPYFILE_EXCL, callback);
  });
};
fs.promises.link = async function linkOrCopy(existingPath, newPath) {
  try { return await linkPromise(existingPath, newPath); } catch (e) {
    if (!refused(e)) throw e;
    await fs.promises.copyFile(existingPath, newPath, COPYFILE_EXCL);
  }
};

// 2. dsh syncs every parent folder of a new file up to "/" (open read-only, sync, close), and the app may not open
//    /data or /data/user/0. A read-only open of such a folder gets a handle whose sync and close do nothing.
const open = fs.promises.open;
const readOnly = (flags) => flags === undefined || flags === null || flags === "r" || flags === "rs" || flags === "sr" ||
  (typeof flags === "number" && (flags & 3) === 0 && (flags & O_CREAT) === 0);
const nothing = async () => {};
fs.promises.open = async function openOrSkipFolder(path, flags, mode) {
  try { return await open(path, flags, mode); } catch (e) {
    if (!refused(e) || !readOnly(flags)) throw e;
    let st;
    try { st = await fs.promises.stat(path); } catch { throw e; }
    if (!st.isDirectory()) throw e;
    const handle = { fd: -1, sync: nothing, datasync: nothing, close: nothing, stat: () => fs.promises.stat(path) };
    if (Symbol.asyncDispose) handle[Symbol.asyncDispose] = nothing;
    return handle;
  }
};

// ES module imports of node:fs and node:fs/promises see the wrapped functions too
syncBuiltinESMExports();
`

// checkJS checks an installed dsh version on this device before it is used: the parts the Android fixes replace and
// the ones with no Android build. One JSON line per check: {"name","ok","detail"}.
const checkJS = `// Written by AntiGem's bridge: checks a DeepSeek Harness install on this device before it is used.
// usage: node --expose-internals --require preload.cjs antigem-check.cjs <version folder>
"use strict";
const fs = require("fs"), path = require("path");
const { createRequire } = require("module");
const { pathToFileURL } = require("url");
const { execFileSync } = require("child_process");
const dir = path.resolve(process.argv[2]);
// resolve from dsh's real folder, as dsh does: pnpm links only dsh at the top of node_modules (the rest sits in
// node_modules/.pnpm), npm puts everything there
const req = createRequire(fs.realpathSync(path.join(dir, "node_modules", "@deepseek-ai", "dsh", "lib", "bin.js")));
const tmp = fs.mkdtempSync(path.join(dir, ".antigem-check-"));
const say = (name, ok, detail) => process.stdout.write(JSON.stringify({ name, ok, detail: String(detail == null ? "" : detail).slice(0, 600) }) + "\n");
async function check(name, fn) {
  try { say(name, true, await fn()); } catch (e) { say(name, false, (e && (e.message || String(e))) || "failed"); }
}
(async () => {
  await check("node-internals", () => {
    req("node-addon-require-builtin").requireBuiltin("internal/modules/esm/loader");
    return "Node " + process.version;
  });
  await check("file-lock", async () => {
    const { tryLockExclusive } = await import(pathToFileURL(req.resolve("@deepseek-ai/node-addon-system/flock")).href);
    const fd = fs.openSync(path.join(tmp, "lock"), "w");
    try { await tryLockExclusive(fd); } finally { fs.closeSync(fd); }
    return "ok";
  });
  await check("hard-links", async () => {
    const a = path.join(tmp, "a"), b = path.join(tmp, "b"), c = path.join(tmp, "c");
    fs.writeFileSync(a, "x");
    await fs.promises.link(a, b);
    const { link } = await import("node:fs/promises");
    await link(a, c);
    let err = null;
    try { await link(a, b); } catch (e) { err = e; }
    if (!err) throw new Error("a link over an existing file did not fail");
    if (err.code !== "EEXIST") throw err;
    return "ok";
  });
  await check("folder-sync", async () => {
    for (let p = tmp; ; p = path.dirname(p)) {
      const h = await fs.promises.open(p, "r");
      try { await h.sync(); } catch {}
      await h.close();
      if (path.dirname(p) === p) break;
    }
    return "ok";
  });
  await check("ripgrep", async () => {
    const { rgPath } = await import(pathToFileURL(req.resolve("@vscode/ripgrep")).href);
    return execFileSync(rgPath, ["--version"], { encoding: "utf8", timeout: 20000 }).split("\n")[0];
  });
  await check("images", async () => {
    const sharp = req("sharp");
    const out = await sharp({ create: { width: 4, height: 4, channels: 4, background: { r: 255, g: 0, b: 0, alpha: 1 } } }).webp().toBuffer();
    return "webp, " + out.length + " bytes";
  });
  fs.rmSync(tmp, { recursive: true, force: true });
})();
`

// controlPluginJS is the companion plugin the profile patch loads into dsh. The SDK protocol cannot stop a turn,
// switch a chat's model, list models or stream text as it is written; the plugin offers those on a Unix socket only
// the bridge uses (one JSON object per line: {"id","method","params"} → {"id","result"|"error"}). It uses dsh
// internals (the agents, llm and jobs services, the agent/assistant-stream event), so every method is checked again
// when the pinned dsh version changes.
//
// A connection that sends "subscribe" gets live typing, batched per ~80 ms as {"stream":[item…]} lines; item =
// {sessionId, type: start|text|reasoning|block|tool|end, text?, blockType?, callId?, name?, argsSoFar?}. "tool" is a
// tool call while the model writes it (arguments so far, first 2 KB), so the app can show the tool and its file early.
// Plugin installs and updates report there too: {type: "plugin", event: install-state|install-log|update-state,
// requestId, phase?, step?, stream?, output?}.
//
// The plugins.* methods are dsh's own plugin manager (pnpm installs into the profile, bundle and plugin switches);
// webUrl is the browser UI's login link (dsh's own one-time-per-start token, which sets its signed cookie).
//
// Two hooks need no call: "agent/created" gives a chat the SDK opens the agent preset the web UI would (with browser
// access on, dsh's tools and commands live in presets), and "tools/pre-execute" asks before what the chat's approval
// mode does not let run (approvals.go).
const controlPluginJS = `// Written by AntiGem's bridge (rewritten on every start): what the SDK protocol lacks, on a socket for the bridge.
import net from "node:net";
import fs from "node:fs";
export const name = "antigem-dsh-control";
export const inject = ["agents"];
export function apply(ctx, config) {
  const sockPath = (config && config.socket) || process.env.ANTIGEM_DSH_CONTROL;
  if (!sockPath) return;
  const service = (n) => { try { return ctx.get(n); } catch { return undefined; } };
  const message = (e) => String((e && e.message) || e);
  const agentOf = (sessionId) => {
    const agent = ctx.agents.get(sessionId);
    if (!agent) throw new Error("this chat is not loaded in dsh");
    return agent;
  };
  // the chat a subagent's chat belongs to (its own id for a chat that is no subagent's)
  const rootOf = (agent) => {
    let id = agent.id, header = agent.session && agent.session.header;
    for (let i = 0; i < 16 && header && header.parentSession; i++) {
      id = header.parentSession;
      const parent = ctx.agents.get(id);
      header = parent && parent.session && parent.session.header;
    }
    return id;
  };

  // --- live typing and tool calls ----------------------------------------------------------------
  const subs = new Set();
  let batch = [];
  let timer = null;
  const flush = () => {
    timer = null;
    if (!batch.length) return;
    const line = JSON.stringify({ stream: batch }) + "\n";
    batch = [];
    for (const s of subs) { try { s.write(line); } catch {} }
  };
  const push = (item, now) => {
    if (!subs.size) return;
    const last = batch[batch.length - 1];
    if (last && last.sessionId === item.sessionId && last.type === item.type && item.text !== undefined) last.text += item.text;
    else if (last && last.sessionId === item.sessionId && item.type === "tool" && last.type === "tool" && last.callId === item.callId) Object.assign(last, item);
    else batch.push(item);
    if (now) { if (timer) clearTimeout(timer); flush(); }
    else if (!timer) timer = setTimeout(flush, 80);
  };
  const ARGS_CAP = 2048;
  const toolCalls = new Map(); // sessionId → Map(callId → {name, args})
  ctx.on("agent/assistant-stream", ({ agent, frame }) => {
    try {
      const sessionId = agent && agent.id;
      if (!sessionId || !frame) return;
      if (frame.type === "start" || frame.type === "end") {
        toolCalls.delete(sessionId);
        return push({ sessionId, type: frame.type }, true);
      }
      const c = frame.chunk;
      if (!c) return;
      if (c.type === "text-delta" && c.text) push({ sessionId, type: "text", text: c.text });
      else if (c.type === "reasoning-delta" && c.text) push({ sessionId, type: "reasoning", text: c.text });
      else if (c.type === "block-start") push({ sessionId, type: "block", blockType: c.blockType });
      else if (c.type === "tool-call-delta" && c.id) {
        let calls = toolCalls.get(sessionId);
        if (!calls) toolCalls.set(sessionId, (calls = new Map()));
        let call = calls.get(c.id);
        if (!call) calls.set(c.id, (call = { name: "", args: "" }));
        if (c.name) call.name = c.name;
        const grew = call.args.length < ARGS_CAP && !!c.argumentsDelta;
        if (grew) call.args += c.argumentsDelta.slice(0, ARGS_CAP - call.args.length);
        if (grew || c.name) push({ sessionId, type: "tool", callId: c.id, name: call.name, argsSoFar: call.args });
      }
    } catch {}
  });

  // --- shell jobs --------------------------------------------------------------------------------
  // A shell command is a job the chat owns from its start; a cancelled turn does not end it by itself.
  const runningJobs = (sessionId) => {
    const jobs = service("jobs");
    if (!jobs) return [];
    return jobs.list(sessionId).filter((j) => j.owner === sessionId && (j.status === "running" || j.status === "stopping"));
  };
  const killJobs = (sessionId, ids) => {
    const jobs = service("jobs");
    const killed = [];
    for (const job of runningJobs(sessionId)) {
      if (ids && !ids.includes(job.id)) continue;
      try { jobs.kill(job.id, sessionId, "stopped from AntiGem"); killed.push(job.id); } catch {}
    }
    return killed;
  };

  // --- browser access: the same tools and commands in the app's chats --------------------------------
  // With the web bundle loaded, dsh moves the tools, the commands (/compact, /plan, /goal), plan mode, compaction,
  // skills and subagents from the host into agent presets, which its web UI mounts on each chat it opens. The SDK
  // server mounts none, so a chat the app opens would have none of them: it gets the preset the chat recorded (one
  // started in the browser), else dsh's default, before its first step. (Without the web bundle there is no preset
  // registry and nothing to do; a subagent's chat joins its parent's preset by itself.)
  const appChats = new Set(); // chats the SDK server opened (the app's), by id
  ctx.on("agent/created", async ({ agent }) => {
    const presets = service("agentPresets");
    if (!presets || !agent || !agent.ctx) return;
    try {
      if (presets.composedPreset(agent.ctx) !== undefined) return;
      appChats.add(agent.id);
      const header = (agent.session && agent.session.header) || {};
      const id = presets.presetForSession(agent.session) || header.agentPreset || (await presets.resolve()).id;
      await presets.recompose(agent.ctx, id);
    } catch (e) { process.stderr.write("antigem-dsh-control: preset for " + agent.id + ": " + message(e) + "\n"); }
  });
  ctx.on("agent/disposed", ({ agent }) => { if (agent) appChats.delete(agent.id); });
  // The web bundle also hands approval and question requests to its browser pages before dsh's SDK server sees them
  // (they wait there, even with no page open). For the app's chats (and their subagents) the request is sent once
  // more without its chat's scope, which that hand-over lets through, so the SDK server takes it to the bridge.
  const resent = new WeakSet();
  for (const ev of ["approval/request", "user-questions/request"]) {
    ctx.on(ev, (request, next) => {
      if (!appChats.size || !request || !request.agent || resent.has(request) || !appChats.has(rootOf(request.agent))) return next();
      resent.add(request);
      return ctx.waterfall(ev, request, () => next());
    }, true);
  }

  // --- approvals: what a chat may do before it asks (the bridge's approvals.json) ----------------------
  // dsh has no sandbox on Android, so its own policy almost never asks; this gate answers "ask" for the tools the
  // chat's mode does not let run, and dsh's approval request takes the question to the app. The file is read again
  // whenever it changed: a switch applies to the next tool call. A subagent's chat follows its root chat.
  const approvalsPath = process.env.ANTIGEM_DSH_APPROVALS || "";
  let approvals = { stamp: "", data: {} };
  const readApprovals = () => {
    if (!approvalsPath) return { default: "full" };
    try {
      const st = fs.statSync(approvalsPath);
      const stamp = st.ino + ":" + st.size + ":" + st.mtimeMs;
      if (stamp !== approvals.stamp) approvals = { stamp, data: JSON.parse(fs.readFileSync(approvalsPath, "utf8")) || {} };
    } catch { approvals = { stamp: "", data: {} }; }
    return approvals.data;
  };
  // tools that only read, search, plan, track or talk never ask; file changes also run in "edits" mode
  const NEVER_ASK = new Set(["read", "read_image", "glob", "grep", "ask_user_question", "exit_plan_mode", "present",
    "todo_write", "job_list", "job_output", "subagent", "list_agents", "list_subagent_models", "wait_agent",
    "send_message", "interrupt_agent", "get_goal", "create_goal", "update_goal", "skill", "session_event_read",
    "session_event_search", "session_event_trace", "session_search", "session_trace", "cordis_inspect_list",
    "cordis_inspect_query", "schedule_list", "schedule_view", "team_task_get", "team_task_list", "team_task_create",
    "team_task_update", "terminal_list", "terminal_read", "working_directory"]);
  const EDITS = new Set(["write", "edit", "apply_patch", "str_replace_editor"]);
  ctx.on("tools/pre-execute", async (exec, next) => {
    const decision = await next();
    if (!decision || decision.kind !== "allow") return decision;
    try {
      const name = String(exec.name || "");
      if (!exec.agent || NEVER_ASK.has(name)) return decision;
      const cfg = readApprovals();
      const root = rootOf(exec.agent);
      const mode = (cfg.sessions && cfg.sessions[root]) || cfg.default || "ask";
      if (mode === "full" || (mode === "edits" && EDITS.has(name))) return decision;
      const allowed = cfg.allow && cfg.allow[root];
      if (Array.isArray(allowed) && allowed.includes(name)) return decision;
      // dsh pins a subagent's approval policy to "never": it cannot ask, and its request would read to the model as
      // the user's "no". Say why, so it hands the step back to the main agent, which can ask.
      if (root !== exec.agent.id) return { kind: "deny", reason: "A subagent cannot ask the user for approval (the chat's approval mode is " +
        (mode === "edits" ? "auto-accept edits" : "ask first") + "), so \"" + name + "\" was not run. Report back what you need run; the main agent can ask the user." };
      return { kind: "ask", reason: mode === "edits" ? "Auto-accept edits: other actions ask first" : "Ask first" };
    } catch { return decision; }
  });

  // --- plugins (dsh's own plugin manager) and the browser UI ----------------------------------------
  const pm = () => {
    const s = service("pluginManager");
    if (!s) throw new Error("dsh's plugin manager is not loaded");
    return s;
  };
  for (const ev of ["install-state", "install-log", "update-state"]) {
    ctx.on("plugin-manager/" + ev, (p) => {
      try {
        if (!p || typeof p !== "object") return;
        const { text, ...rest } = p;
        push({ ...rest, type: "plugin", event: ev, ...(text === undefined ? {} : { output: String(text) }) }, ev !== "install-log");
      } catch {}
    });
  }

  const withTimeout = (p, ms) => Promise.race([p, new Promise((resolve) => setTimeout(() => resolve(undefined), ms))]);
  const methods = {
    ping: () => ({ ok: true, pid: process.pid }),
    live: () => ctx.agents.list().map((a) => a.id),
    cancelTurn: ({ sessionId }) => {
      const agent = ctx.agents.get(sessionId);
      if (!agent) throw new Error("No active agent for this session");
      agent.cancel({ kind: "user" });
      return { cancelled: true };
    },
    cancel: ({ sessionId }) => {
      const agent = ctx.agents.get(sessionId);
      if (agent) agent.cancel({ kind: "user" });
      const killed = killJobs(sessionId);
      // the same jobs once more after the turn unwound (never jobs started after this stop)
      if (killed.length) setTimeout(() => { try { killJobs(sessionId, killed); } catch {} }, 1500);
      return { cancelled: !!agent, killedJobs: killed };
    },
    jobs: ({ sessionId }) => runningJobs(sessionId).map((j) => ({
      id: j.id, label: j.label, status: j.status, startedAt: j.startedAt,
      callId: j.toolCall?.callId ?? j.callId,
    })),
    killJob: ({ sessionId, jobId }) => {
      const jobs = service("jobs");
      if (!jobs) throw new Error("dsh has no jobs service");
      jobs.kill(jobId, sessionId, "stopped from AntiGem");
      return { ok: true };
    },
    setModel: ({ sessionId, provider, model, reasoningEffort }) => {
      const sel = { provider, model };
      if (reasoningEffort) sel.reasoningEffort = reasoningEffort;
      agentOf(sessionId).model.select(sel);
      return { ok: true };
    },
    currentModel: ({ sessionId }) => agentOf(sessionId).model.current() ?? null,
    webUrl: () => {
      const app = service("webApp"), conn = service("connection");
      if (!app || !conn || typeof conn.authenticatedUrl !== "function") throw new Error("browser access is off");
      const origin = app.getAdvertisedUrl();
      return { url: conn.authenticatedUrl(origin), origin };
    },
    "plugins.list": async () => ({ bundles: await pm().listBundles(), plugins: await pm().listPlugins() }),
    "plugins.inspect": ({ spec, registry }) => pm().inspect(spec, registry ? { registry } : undefined),
    "plugins.install": ({ spec, requestId, registry, approvedBuilds }) => pm().installBundle(spec, {
      ...(requestId ? { requestId } : {}), ...(registry ? { registry } : {}), ...(approvedBuilds ? { approvedBuilds } : {}) }),
    "plugins.cancel": ({ requestId }) => pm().cancelInstall(requestId),
    "plugins.setBundle": ({ name, enabled }) => pm().setBundleEnabled(name, !!enabled),
    "plugins.setPlugin": ({ id, enabled }) => pm().setPluginEnabled(id, !!enabled),
    "plugins.update": ({ name, version, spec, requestId }) => pm().updateBundle(name, version, {
      ...(spec ? { spec } : {}), ...(requestId ? { requestId } : {}) }),
    "plugins.remove": ({ name }) => pm().removeBundle(name),
    "plugins.versions": ({ name }) => pm().listVersions(name),
    models: async () => {
      const llm = service("llm");
      if (!llm) return [];
      const out = [];
      for (const p of llm.listProviders()) {
        let list;
        try { list = await llm.listModels(p.id); } catch (e) { out.push({ provider: p.id, providerName: p.name, error: message(e) }); continue; }
        const infos = await Promise.all(list.map((m) => withTimeout(llm.resolveModelInfo(p.id, m.id).catch(() => undefined), 5000)));
        list.forEach((m, i) => {
          const info = infos[i] || {};
          const reasoning = info.reasoning;
          out.push({
            provider: p.id, providerName: p.name, id: m.id, name: m.name, description: m.description, badge: m.badge,
            input: m.inputModalities || info.inputModalities,
            contextWindow: info.context && info.context.contextWindow,
            maxTokens: info.defaultMaxTokens,
            efforts: reasoning ? reasoning.efforts.map((e) => e.id) : undefined,
            defaultEffort: reasoning ? reasoning.defaultEffort : undefined,
          });
        });
      }
      return out;
    },
  };

  ctx.effect(() => {
    try { fs.rmSync(sockPath, { force: true }); } catch {}
    const server = net.createServer((sock) => {
      let buf = "";
      sock.setEncoding("utf8");
      sock.on("data", async (chunk) => {
        buf += chunk;
        let i;
        while ((i = buf.indexOf("\n")) >= 0) {
          const line = buf.slice(0, i); buf = buf.slice(i + 1);
          let msg; try { msg = JSON.parse(line); } catch { continue; }
          if (msg.method === "subscribe") {
            subs.add(sock);
            sock.on("close", () => subs.delete(sock));
            sock.write(JSON.stringify({ id: msg.id, result: { ok: true } }) + "\n");
            continue;
          }
          let reply;
          try {
            const fn = methods[msg.method];
            if (!fn) throw new Error("unknown method " + msg.method);
            reply = { id: msg.id, result: (await fn(msg.params || {})) ?? null };
          } catch (e) { reply = { id: msg.id, error: { message: message(e) } }; }
          try { sock.write(JSON.stringify(reply) + "\n"); } catch {}
        }
      });
      sock.on("error", () => {});
    });
    server.on("error", (e) => process.stderr.write("antigem-dsh-control: " + e.message + "\n"));
    server.listen(sockPath);
    return () => {
      for (const s of subs) { try { s.destroy(); } catch {} }
      subs.clear();
      if (timer) clearTimeout(timer);
      server.close();
      try { fs.rmSync(sockPath, { force: true }); } catch {}
    };
  }, "antigem-dsh-control");
}
`
