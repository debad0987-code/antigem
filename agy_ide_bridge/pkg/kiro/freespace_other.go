//go:build !unix

package kiro

func freeBytes(string) uint64 { return 0 }
