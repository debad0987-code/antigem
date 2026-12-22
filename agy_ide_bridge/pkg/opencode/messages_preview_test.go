package opencode

import (
	"encoding/json"
	"strings"
	"testing"
)

func TestPreviewMessages(t *testing.T) {
	big := strings.Repeat("file line\n", 3000)
	body, _ := json.Marshal(map[string]interface{}{"cursor": map[string]interface{}{"next": "n1"}, "data": []interface{}{
		map[string]interface{}{"id": "m1", "type": "assistant", "content": []interface{}{
			map[string]interface{}{"type": "text", "text": big},
			map[string]interface{}{"type": "tool", "id": "call1", "name": "read", "state": map[string]interface{}{
				"status": "completed", "input": map[string]interface{}{"filePath": "/x/y.go"},
				"content": []interface{}{map[string]interface{}{"type": "text", "text": big}}}},
		}}}})
	out := previewMessages(body)
	var got struct {
		Cursor struct {
			Next string `json:"next"`
		} `json:"cursor"`
		Data []struct {
			Content []map[string]interface{} `json:"content"`
		} `json:"data"`
	}
	if err := json.Unmarshal(out, &got); err != nil {
		t.Fatal(err)
	}
	if got.Data[0].Content[0]["text"] != big {
		t.Fatal("reply text must never be cut")
	}
	tool := got.Data[0].Content[1]
	state := tool["state"].(map[string]interface{})
	text := state["content"].([]interface{})[0].(map[string]interface{})["text"].(string)
	if !strings.Contains(text, " more ⋯") || tool["antigem_full_size"] == nil || state["input"].(map[string]interface{})["filePath"] != "/x/y.go" || state["status"] != "completed" {
		t.Fatal("tool part not cut as expected")
	}
	if got.Cursor.Next != "n1" {
		t.Fatal("cursor lost")
	}
	if !messageListPath.MatchString("/session/ses_1/message") || messageListPath.MatchString("/session/ses_1/message/msg_1") {
		t.Fatal("path match")
	}
}

func TestPreviewMessagesStripsLargeToolDataUri(t *testing.T) {
	bigImg := "data:image/jpeg;base64," + strings.Repeat("A", 8000)
	bigNoMime := "data:image/png;base64," + strings.Repeat("B", 8000)
	smallImg := "data:image/png;base64,iVBORw0KGgo="
	body, _ := json.Marshal(map[string]interface{}{"data": []interface{}{
		map[string]interface{}{"id": "m1", "type": "assistant", "content": []interface{}{
			map[string]interface{}{"type": "tool", "id": "call_big", "name": "execute", "state": map[string]interface{}{
				"status": "completed",
				"content": []interface{}{
					map[string]interface{}{"type": "text", "text": "ok"},
					map[string]interface{}{"type": "file", "mime": "image/jpeg", "name": "shot.jpg", "uri": bigImg},
					map[string]interface{}{"type": "file", "uri": bigNoMime},
				}}},
			map[string]interface{}{"type": "tool", "id": "call_small", "name": "execute", "state": map[string]interface{}{
				"status": "completed",
				"content": []interface{}{
					map[string]interface{}{"type": "file", "mime": "image/png", "uri": smallImg},
				}}},
		}}}})
	out := previewMessages(body)
	var got struct {
		Data []struct {
			Content []map[string]interface{} `json:"content"`
		} `json:"data"`
	}
	if err := json.Unmarshal(out, &got); err != nil {
		t.Fatal(err)
	}
	bigTool := got.Data[0].Content[0]
	if bigTool["antigem_full_size"] == nil {
		t.Fatal("expected antigem_full_size on tool with stripped data URI")
	}
	items := bigTool["state"].(map[string]interface{})["content"].([]interface{})
	f1 := items[1].(map[string]interface{})
	if f1["uri"] != "" || f1["mime"] != "image/jpeg" || f1["name"] != "shot.jpg" {
		t.Fatalf("large image file part not stripped cleanly: %#v", f1)
	}
	f2 := items[2].(map[string]interface{})
	if f2["uri"] != "" || f2["mime"] != "image/png" {
		t.Fatalf("mime not preserved when stripping data URI: %#v", f2)
	}
	smallTool := got.Data[0].Content[1]
	if smallTool["antigem_full_size"] != nil {
		t.Fatal("small image tool should not be marked preview-cut")
	}
	sf := smallTool["state"].(map[string]interface{})["content"].([]interface{})[0].(map[string]interface{})
	if sf["uri"] != smallImg {
		t.Fatalf("small image URI should remain intact: %#v", sf)
	}
}
