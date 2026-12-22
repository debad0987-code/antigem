package opencode

import (
	"bytes"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"

	"gemini-server/pkg/preview"
)

// Previews of big tool outputs in a session's message list (GET /session/{id}/message?antigem_preview=1, the app's
// chat screen): long strings of tool parts (a command's output, a read file, an edit's texts) are cut (package
// preview) and the part gets "antigem_full_size". An opened card reads its message whole
// (GET /session/{id}/message/{messageID}, OpenCode's own). Text and reasoning parts are never cut; neither is what a
// closed card shows (the command, the paths, the status).

var messageListPath = regexp.MustCompile(`^/session/[^/]+/message$`)

var toolPartSkip = map[string]bool{"id": true, "type": true, "status": true, "name": true, "command": true,
	"filePath": true, "path": true, "pattern": true, "url": true, "description": true, "title": true}

// stripPreviewDataUris clears large inline data: URIs on tool file parts instead of slicing their base64 in half
// (which would send ~5 KB of corrupted data per screenshot). Keeps type, mime and name so the collapsed card still
// shows its picture count, and adds the stripped bytes to *cut so the part gets antigem_full_size.
func stripPreviewDataUris(part map[string]interface{}, cut *int64) bool {
	state, _ := part["state"].(map[string]interface{})
	items, _ := state["content"].([]interface{})
	changed := false
	for _, item := range items {
		obj, _ := item.(map[string]interface{})
		if obj == nil || obj["type"] != "file" {
			continue
		}
		uri, _ := obj["uri"].(string)
		if len(uri) > preview.Min && strings.HasPrefix(uri, "data:") {
			if mime, _ := obj["mime"].(string); mime == "" {
				if semi := strings.IndexByte(uri, ';'); semi > 5 {
					obj["mime"] = uri[5:semi]
				}
			}
			*cut += int64(len(uri))
			obj["uri"] = ""
			changed = true
		}
	}
	return changed
}

// previewMessages is a message list answer with its long tool part strings cut (body itself when nothing is cut).
func previewMessages(body []byte) []byte {
	if len(body) < preview.Min {
		return body
	}
	var page map[string]interface{}
	if preview.Decode(body, &page) != nil || page == nil {
		return body
	}
	msgs, _ := page["data"].([]interface{})
	changed := false
	for _, m := range msgs {
		msg, _ := m.(map[string]interface{})
		content, _ := msg["content"].([]interface{})
		for _, c := range content {
			part, _ := c.(map[string]interface{})
			if part == nil || part["type"] != "tool" {
				continue
			}
			var cut int64
			ch := stripPreviewDataUris(part, &cut)
			if _, c := preview.Cut(part, &cut, toolPartSkip); c {
				ch = true
			}
			if ch {
				part[preview.FullSizeKey] = cut
				changed = true
			}
		}
	}
	if !changed {
		return body
	}
	out, err := preview.Encode(page)
	if err != nil {
		return body
	}
	return out
}

// previewResponse cuts a message list answer passing through the proxy (only a plain, successful JSON answer).
func previewResponse(resp *http.Response) error {
	if resp.StatusCode != http.StatusOK || resp.Header.Get("Content-Encoding") != "" {
		return nil
	}
	raw, err := io.ReadAll(resp.Body)
	resp.Body.Close()
	if err != nil {
		return err
	}
	out := previewMessages(raw)
	resp.Body = io.NopCloser(bytes.NewReader(out))
	resp.ContentLength = int64(len(out))
	resp.Header.Set("Content-Length", strconv.Itoa(len(out)))
	return nil
}
