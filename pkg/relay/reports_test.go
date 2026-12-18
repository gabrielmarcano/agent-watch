package relay

import (
	"bytes"
	"encoding/json"
	"fmt"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"net/textproto"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

func buildMultipartReport(t *testing.T, note, ctxJSON string, files []struct {
	name        string
	contentType string
	data        []byte
}) (*bytes.Buffer, string) {
	t.Helper()
	var buf bytes.Buffer
	w := multipart.NewWriter(&buf)
	if note != "" {
		if err := w.WriteField("note", note); err != nil {
			t.Fatal(err)
		}
	}
	if ctxJSON != "" {
		if err := w.WriteField("context", ctxJSON); err != nil {
			t.Fatal(err)
		}
	}
	for _, f := range files {
		h := make(textproto.MIMEHeader)
		h.Set("Content-Disposition", fmt.Sprintf(`form-data; name="attachment"; filename="%s"`, f.name))
		if f.contentType != "" {
			h.Set("Content-Type", f.contentType)
		}
		part, err := w.CreatePart(h)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := part.Write(f.data); err != nil {
			t.Fatal(err)
		}
	}
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	return &buf, w.FormDataContentType()
}

func pairReportTestDevice(t *testing.T, s *Server) string {
	t.Helper()
	code, _, err := s.Auth().GeneratePairCode()
	if err != nil {
		t.Fatalf("GeneratePairCode: %v", err)
	}
	req := httptest.NewRequest("POST", "/v1/pair", strings.NewReader(fmt.Sprintf(`{"code":%q,"device_name":"test-phone"}`, code)))
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("pair status = %d, body = %s", rec.Code, rec.Body.String())
	}
	var pr model.PairResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &pr); err != nil {
		t.Fatalf("decode pair response: %v", err)
	}
	return pr.DeviceToken
}

func TestSubmitBugReport_StoresMetadataAndAttachments(t *testing.T) {
	s, _ := setupTestServer(t)
	deviceToken := pairReportTestDevice(t, s)

	body, ct := buildMultipartReport(t, "Prompt buttons missing on agy", `{"screen":"chat","agent":"agy"}`, []struct {
		name        string
		contentType string
		data        []byte
	}{
		{name: "shot.jpg", contentType: "image/jpeg", data: []byte("\xff\xd8\xff\xe0jpegdata")},
		{name: "clip.mp4", contentType: "video/mp4", data: []byte("fake-mp4-bytes")},
	})

	req := httptest.NewRequest("POST", "/v1/bug-reports", body)
	req.Header.Set("Authorization", "Bearer "+deviceToken)
	req.Header.Set("Content-Type", ct)
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, req)

	if rec.Code != http.StatusCreated {
		t.Fatalf("status = %d, want 201; body=%s", rec.Code, rec.Body.String())
	}
	var resp model.BugReportResponse
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode response: %v", err)
	}
	if resp.ID == "" || resp.ReceivedAt == "" || resp.Attachments != 2 {
		t.Fatalf("unexpected response: %+v", resp)
	}

	entries, err := os.ReadDir(filepath.Join(s.cfg.DataDir, "reports"))
	if err != nil || len(entries) != 1 {
		t.Fatalf("reports dir entries = %v, err = %v; want 1", entries, err)
	}
	dir := filepath.Join(s.cfg.DataDir, "reports", entries[0].Name())
	rawJSON, err := os.ReadFile(filepath.Join(dir, "report.json"))
	if err != nil {
		t.Fatalf("read report.json: %v", err)
	}
	var stored storedBugReport
	if err := json.Unmarshal(rawJSON, &stored); err != nil {
		t.Fatalf("unmarshal report.json: %v", err)
	}
	if stored.ID != resp.ID || stored.Note != "Prompt buttons missing on agy" || len(stored.Attachments) != 2 {
		t.Errorf("stored = %+v", stored)
	}
	if _, err := os.Stat(filepath.Join(dir, "01-attachment.jpg")); err != nil {
		t.Errorf("missing jpg attachment: %v", err)
	}
	if _, err := os.Stat(filepath.Join(dir, "02-attachment.mp4")); err != nil {
		t.Errorf("missing mp4 attachment: %v", err)
	}
}

func TestSubmitBugReport_ValidationAndAuth(t *testing.T) {
	s, _ := setupTestServer(t)
	deviceToken := pairReportTestDevice(t, s)

	// Unauthenticated -> 401
	req := httptest.NewRequest("POST", "/v1/bug-reports", strings.NewReader(""))
	rec := httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Errorf("unauth status = %d, want 401", rec.Code)
	}

	// Empty note and no attachments -> 400
	body, ct := buildMultipartReport(t, "", "", nil)
	req = httptest.NewRequest("POST", "/v1/bug-reports", body)
	req.Header.Set("Authorization", "Bearer "+deviceToken)
	req.Header.Set("Content-Type", ct)
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Errorf("empty report status = %d, want 400", rec.Code)
	}

	// Invalid JSON context -> 400
	body, ct = buildMultipartReport(t, "bug", "{not json", nil)
	req = httptest.NewRequest("POST", "/v1/bug-reports", body)
	req.Header.Set("Authorization", "Bearer "+deviceToken)
	req.Header.Set("Content-Type", ct)
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Errorf("bad context status = %d, want 400", rec.Code)
	}

	// More than 3 attachments -> 400
	files := make([]struct {
		name        string
		contentType string
		data        []byte
	}, 4)
	for i := range files {
		files[i] = struct {
			name        string
			contentType string
			data        []byte
		}{name: fmt.Sprintf("img%d.png", i), contentType: "image/png", data: []byte("png")}
	}
	body, ct = buildMultipartReport(t, "too many", "", files)
	req = httptest.NewRequest("POST", "/v1/bug-reports", body)
	req.Header.Set("Authorization", "Bearer "+deviceToken)
	req.Header.Set("Content-Type", ct)
	rec = httptest.NewRecorder()
	s.Handler().ServeHTTP(rec, req)
	if rec.Code != http.StatusBadRequest {
		t.Errorf("4 attachments status = %d, want 400", rec.Code)
	}
}

func TestPruneBugReports(t *testing.T) {
	dir := t.TempDir()
	for i := 1; i <= 5; i++ {
		name := fmt.Sprintf("20261218T01000%dZ-abcd000%d", i, i)
		if err := os.Mkdir(filepath.Join(dir, name), 0700); err != nil {
			t.Fatal(err)
		}
	}
	pruneBugReports(dir, 3)
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(entries) != 3 {
		t.Fatalf("got %d dirs after prune, want 3", len(entries))
	}
	if entries[0].Name() != "20261218T010003Z-abcd0003" {
		t.Errorf("oldest kept = %s, want 20261218T010003Z-abcd0003", entries[0].Name())
	}
}
