//go:build unix

package kiro

import (
	"path/filepath"
	"syscall"
)

// freeBytes is the free space of the file system that holds path (or its nearest existing parent); 0 when unknown.
func freeBytes(path string) uint64 {
	for {
		var st syscall.Statfs_t
		if err := syscall.Statfs(path, &st); err == nil {
			return uint64(st.Bavail) * uint64(st.Bsize)
		}
		parent := filepath.Dir(path)
		if parent == path {
			return 0
		}
		path = parent
	}
}
