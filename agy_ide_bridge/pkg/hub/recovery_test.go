package hub

import (
	"bufio"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
)

func TestHubLogContinuesAfterOversizedRecords(t *testing.T) {
	huge := strings.Repeat("x", 3*bufio.MaxScanTokenSize)
	input := "start\r\n" + huge + "secret\n" + huge + "\nready\nexit"
	var lines []string
	drainHubLog(strings.NewReader(input), func(line string) {
		lines = append(lines, line)
	})
	const skipped = "[oversized AGY log line omitted]"
	if len(lines) != 5 || lines[0] != "start" || lines[1] != skipped ||
		lines[2] != skipped || lines[3] != "ready" || lines[4] != "exit" {
		t.Fatal("expected two omitted lines and all subsequent output")
	}
}

func TestForegroundRecoveryAfterKilledChild(t *testing.T) {
	if runtime.GOOS == "windows" || runtime.GOOS == "android" {
		t.Skip("uses a host /bin/sh helper")
	}
	home := t.TempDir()
	t.Setenv("HOME", home)
	bin := filepath.Join(home, "agy")
	// Simulate Android killing the child twice. Each explicit request must
	// spawn exactly one process, even when the replacement also dies.
	if err := os.WriteFile(bin, []byte("#!/bin/sh\necho launch >> \"$HOME/starts\"\nkill -KILL $$\n"), 0o700); err != nil {
		t.Fatal(err)
	}
	m := NewHubManager("0", home, home, "", bin)
	_ = m.Start()
	_ = m.RecoverExited()
	m.Stop()
	_ = m.RecoverExited()
	starts, err := os.ReadFile(filepath.Join(home, "starts"))
	if err != nil || string(starts) != "launch\nlaunch\n" {
		t.Fatalf("expected initial launch and one retry, got %q (err %v)", starts, err)
	}
}

func TestForegroundRecoveryRequiresExitedManagedChild(t *testing.T) {
	m := NewHubManager("1235", "", "", "", "")
	m.status = HubStatusError
	if m.canRecoverLocked() {
		t.Fatal("startup error without a child")
	}
	m.cmd = &exec.Cmd{}
	m.processDone = make(chan struct{})
	if m.canRecoverLocked() {
		t.Fatal("child still running")
	}
	close(m.processDone)
	for _, status := range []string{HubStatusStopped, HubStatusError} {
		m.status = status
		if !m.canRecoverLocked() {
			t.Fatalf("unexpected exit with status %q should be recoverable", status)
		}
	}
	for name, flag := range map[string]*bool{
		"stopping": &m.stopping, "external": &m.isExternal, "missing": &m.agyMissing,
		"provider pending": &m.providerPending, "running": &m.isRunning,
	} {
		*flag = true
		if m.canRecoverLocked() {
			t.Errorf("should leave %s hub alone", name)
		}
		*flag = false
	}
	for _, status := range []string{HubStatusStarting, HubStatusOnline, HubStatusIdle} {
		m.status = status
		if m.canRecoverLocked() {
			t.Errorf("stale request should leave %s hub alone", status)
		}
	}
}

func TestUnreachableManagedHubWaitsForExit(t *testing.T) {
	m := NewHubManager("1235", "", "", "", "")
	m.cmd = &exec.Cmd{}
	m.processDone = make(chan struct{})
	m.status = HubStatusOnline
	m.mu.Lock()
	defer m.mu.Unlock()
	m.markUnreachableLocked(m.ownHubAliveLocked())
	if !m.isRunning || m.status != HubStatusStarting {
		t.Fatalf("live but unreachable hub: running=%v status=%s", m.isRunning, m.status)
	}
	close(m.processDone)
	m.markUnreachableLocked(m.ownHubAliveLocked())
	if m.isRunning || m.status != HubStatusStopped {
		t.Fatalf("exited hub: running=%v status=%s", m.isRunning, m.status)
	}
}
