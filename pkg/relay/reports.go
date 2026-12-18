package relay

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"mime"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

const (
	maxBugReportBodyBytes   = 25 << 20 // 25 MiB total multipart request
	maxBugReportNoteChars   = 4000
	maxBugReportContextSize = 256 << 10 // 256 KiB diagnostic JSON
	maxBugReportAttachments = 3
	maxBugReportsRetained   = 50
)

type bugReportAttachmentMeta struct {
	Filename    string `json:"filename"`
	ContentType string `json:"content_type"`
	Bytes       int64  `json:"bytes"`
}

type storedBugReport struct {
	ID          string                    `json:"id"`
	ReceivedAt  string                    `json:"received_at"`
	DeviceID    string                    `json:"device_id,omitempty"`
	Note        string                    `json:"note,omitempty"`
	Attachments []bugReportAttachmentMeta `json:"attachments,omitempty"`
	Context     json.RawMessage           `json:"context,omitempty"`
}

func bugReportExtensionForMIME(contentType string) (string, string, bool) {
	mediaType, _, err := mime.ParseMediaType(contentType)
	if err != nil {
		mediaType = strings.ToLower(strings.TrimSpace(contentType))
	}
	switch mediaType {
	case "image/jpeg", "image/jpg":
		return "image/jpeg", ".jpg", true
	case "image/png":
		return "image/png", ".png", true
	case "image/webp":
		return "image/webp", ".webp", true
	case "video/mp4":
		return "video/mp4", ".mp4", true
	case "video/webm":
		return "video/webm", ".webm", true
	default:
		return "", "", false
	}
}

func (s *Server) reportsDir() string {
	if s.cfg != nil && s.cfg.DataDir != "" {
		return filepath.Join(s.cfg.DataDir, "reports")
	}
	return filepath.Join(DefaultDataDir, "reports")
}

func newBugReportID() (string, error) {
	var b [4]byte
	if _, err := rand.Read(b[:]); err != nil {
		return "", err
	}
	return hex.EncodeToString(b[:]), nil
}

// submitBugReport handles POST /v1/bug-reports (contracts.md §2.1).
// Reports are stored privately under <DataDir>/reports/<timestamp>-<id>/ with
// 0700/0600 permissions and are never served over HTTP.
func (s *Server) submitBugReport(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, maxBugReportBodyBytes)

	mr, err := r.MultipartReader()
	if err != nil {
		writeError(w, model.ErrInvalidRequest, "expected multipart/form-data body")
		return
	}

	reportsRoot := s.reportsDir()
	if err := os.MkdirAll(reportsRoot, 0700); err != nil {
		slog.Error("bug report mkdir failed", "err", err)
		writeError(w, model.ErrInternal, "cannot store bug report")
		return
	}

	id, err := newBugReportID()
	if err != nil {
		writeError(w, model.ErrInternal, "cannot generate report id")
		return
	}

	now := time.Now().UTC()
	receivedAt := now.Format(time.RFC3339)
	finalName := now.Format("20060102T150405Z") + "-" + id
	tmpDir := filepath.Join(reportsRoot, ".tmp-"+finalName)
	if err := os.MkdirAll(tmpDir, 0700); err != nil {
		slog.Error("bug report tmp dir failed", "err", err)
		writeError(w, model.ErrInternal, "cannot store bug report")
		return
	}
	committed := false
	defer func() {
		if !committed {
			_ = os.RemoveAll(tmpDir)
		}
	}()

	var (
		note        string
		contextRaw  json.RawMessage
		attachments []bugReportAttachmentMeta
		totalBytes  int64
	)

	for {
		part, err := mr.NextPart()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			var maxErr *http.MaxBytesError
			if errors.As(err, &maxErr) {
				writeError(w, model.ErrInvalidRequest, "bug report exceeds 25 MiB limit")
				return
			}
			writeError(w, model.ErrInvalidRequest, "invalid multipart form")
			return
		}

		name := part.FormName()
		switch name {
		case "note":
			data, err := io.ReadAll(io.LimitReader(part, int64(maxBugReportNoteChars*4+1)))
			_ = part.Close()
			if err != nil {
				var maxErr *http.MaxBytesError
				if errors.As(err, &maxErr) {
					writeError(w, model.ErrInvalidRequest, "bug report exceeds 25 MiB limit")
					return
				}
				writeError(w, model.ErrInvalidRequest, "failed reading note")
				return
			}
			note = strings.TrimSpace(string(data))
			if utf8.RuneCountInString(note) > maxBugReportNoteChars {
				writeError(w, model.ErrInvalidRequest, fmt.Sprintf("note exceeds %d characters", maxBugReportNoteChars))
				return
			}

		case "context":
			data, err := io.ReadAll(io.LimitReader(part, maxBugReportContextSize+1))
			_ = part.Close()
			if err != nil {
				var maxErr *http.MaxBytesError
				if errors.As(err, &maxErr) {
					writeError(w, model.ErrInvalidRequest, "bug report exceeds 25 MiB limit")
					return
				}
				writeError(w, model.ErrInvalidRequest, "failed reading context")
				return
			}
			if len(data) > maxBugReportContextSize {
				writeError(w, model.ErrInvalidRequest, "context exceeds 256 KiB limit")
				return
			}
			trimmed := strings.TrimSpace(string(data))
			if trimmed != "" {
				if !json.Valid([]byte(trimmed)) {
					writeError(w, model.ErrInvalidRequest, "context must be valid JSON")
					return
				}
				contextRaw = json.RawMessage(trimmed)
			}

		case "attachment":
			if len(attachments) >= maxBugReportAttachments {
				_ = part.Close()
				writeError(w, model.ErrInvalidRequest, fmt.Sprintf("at most %d attachments allowed", maxBugReportAttachments))
				return
			}
			ct, ext, ok := bugReportExtensionForMIME(part.Header.Get("Content-Type"))
			if !ok {
				// Peek first 512 bytes for content-type sniffing when header is generic.
				head := make([]byte, 512)
				n, readErr := io.ReadFull(part, head)
				if readErr != nil && !errors.Is(readErr, io.EOF) && !errors.Is(readErr, io.ErrUnexpectedEOF) {
					_ = part.Close()
					writeError(w, model.ErrInvalidRequest, "failed reading attachment")
					return
				}
				head = head[:n]
				ct, ext, ok = bugReportExtensionForMIME(http.DetectContentType(head))
				if !ok {
					_ = part.Close()
					writeError(w, model.ErrInvalidRequest, "unsupported attachment type")
					return
				}
				filename := fmt.Sprintf("%02d-attachment%s", len(attachments)+1, ext)
				written, err := writeAttachmentFile(filepath.Join(tmpDir, filename), head, part)
				_ = part.Close()
				if err != nil {
					var maxErr *http.MaxBytesError
					if errors.As(err, &maxErr) {
						writeError(w, model.ErrInvalidRequest, "bug report exceeds 25 MiB limit")
						return
					}
					slog.Error("bug report write attachment failed", "err", err)
					writeError(w, model.ErrInternal, "cannot store attachment")
					return
				}
				if written == 0 {
					_ = os.Remove(filepath.Join(tmpDir, filename))
					continue
				}
				totalBytes += written
				attachments = append(attachments, bugReportAttachmentMeta{
					Filename:    filename,
					ContentType: ct,
					Bytes:       written,
				})
				continue
			}

			filename := fmt.Sprintf("%02d-attachment%s", len(attachments)+1, ext)
			written, err := writeAttachmentFile(filepath.Join(tmpDir, filename), nil, part)
			_ = part.Close()
			if err != nil {
				var maxErr *http.MaxBytesError
				if errors.As(err, &maxErr) {
					writeError(w, model.ErrInvalidRequest, "bug report exceeds 25 MiB limit")
					return
				}
				slog.Error("bug report write attachment failed", "err", err)
				writeError(w, model.ErrInternal, "cannot store attachment")
				return
			}
			if written == 0 {
				_ = os.Remove(filepath.Join(tmpDir, filename))
				continue
			}
			totalBytes += written
			attachments = append(attachments, bugReportAttachmentMeta{
				Filename:    filename,
				ContentType: ct,
				Bytes:       written,
			})

		default:
			_ = part.Close()
		}
	}

	if note == "" && len(attachments) == 0 {
		writeError(w, model.ErrInvalidRequest, "bug report must include a note or at least one attachment")
		return
	}

	deviceID := ""
	if entry, ok := r.Context().Value(accessLogCtxKey).(*accessLogEntry); ok && entry != nil {
		deviceID = entry.deviceID
	}

	report := storedBugReport{
		ID:          id,
		ReceivedAt:  receivedAt,
		DeviceID:    deviceID,
		Note:        note,
		Attachments: attachments,
		Context:     contextRaw,
	}
	reportJSON, err := json.MarshalIndent(report, "", "  ")
	if err != nil {
		writeError(w, model.ErrInternal, "cannot encode report")
		return
	}
	reportJSON = append(reportJSON, '\n')
	if err := os.WriteFile(filepath.Join(tmpDir, "report.json"), reportJSON, 0600); err != nil {
		slog.Error("bug report write json failed", "err", err)
		writeError(w, model.ErrInternal, "cannot store report metadata")
		return
	}

	finalDir := filepath.Join(reportsRoot, finalName)
	if err := os.Rename(tmpDir, finalDir); err != nil {
		slog.Error("bug report commit rename failed", "err", err)
		writeError(w, model.ErrInternal, "cannot commit bug report")
		return
	}
	committed = true

	pruneBugReports(reportsRoot, maxBugReportsRetained)

	slog.Info("bug report stored",
		"report_id", id,
		"device_id", deviceID,
		"attachments", len(attachments),
		"bytes", totalBytes,
	)

	writeJSON(w, http.StatusCreated, model.BugReportResponse{
		ID:          id,
		ReceivedAt:  receivedAt,
		Attachments: len(attachments),
	})
}

func writeAttachmentFile(path string, prefix []byte, r io.Reader) (int64, error) {
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0600)
	if err != nil {
		return 0, err
	}
	var total int64
	if len(prefix) > 0 {
		n, err := f.Write(prefix)
		total += int64(n)
		if err != nil {
			_ = f.Close()
			return total, err
		}
	}
	n, err := io.Copy(f, r)
	total += n
	if err != nil {
		_ = f.Close()
		return total, err
	}
	if err := f.Close(); err != nil {
		return total, err
	}
	return total, nil
}

func pruneBugReports(reportsRoot string, keep int) {
	if keep <= 0 {
		return
	}
	entries, err := os.ReadDir(reportsRoot)
	if err != nil {
		return
	}
	var dirs []string
	for _, e := range entries {
		if !e.IsDir() || strings.HasPrefix(e.Name(), ".") {
			continue
		}
		dirs = append(dirs, e.Name())
	}
	if len(dirs) <= keep {
		return
	}
	sort.Strings(dirs) // oldest UTC timestamp prefix first
	for _, name := range dirs[:len(dirs)-keep] {
		_ = os.RemoveAll(filepath.Join(reportsRoot, name))
	}
}
