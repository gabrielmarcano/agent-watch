package agents

import (
	"context"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
	"unicode/utf8"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

// Known-answer vectors, computed outside Go with the formulas in
// contracts.md §1.3 / §1.4 (Python hashlib.sha256, first 16 hex characters).
// The golden test compares against model.Fingerprint itself, so it cannot
// catch a change in the hash; these can.
func TestFingerprintKnownAnswers(t *testing.T) {
	cases := []struct {
		name                string
		kind                model.PromptKind
		title, detail, want string
		labels              []string
	}{
		{
			// The example PendingPrompt in contracts.md §1.2. The document
			// prints this value since 2026-09-25 (it used to show a made-up one).
			name: "contracts.md example", kind: model.PromptPermission,
			title: "Bash command", detail: "go test ./...",
			labels: []string{"Yes", "Yes, and don't ask again for go test commands", "No, and tell Claude what to do differently"},
			want:   "fd6ff7388739252d",
		},
		{
			name: "claude/permission-bash golden", kind: model.PromptPermission,
			title: "Bash command", detail: "touch foo.txt && ls foo.txt\nCreate empty foo.txt and confirm it exists",
			labels: []string{"Yes", "Yes, and always allow access to /tmp/aw-sandbox from this project", "Yes, and switch to auto mode · auto mode handles these prompts for you", "No"},
			want:   "76ffefa05e05e32d",
		},
		{name: "unknown prompt", kind: model.PromptUnknown, want: "2da1cc5cae72ed96"},
	}
	for _, c := range cases {
		if got := model.Fingerprint(c.kind, c.title, c.detail, c.labels); got != c.want {
			t.Errorf("%s: Fingerprint = %s, want %s", c.name, got, c.want)
		}
	}

	// End to end: parsing the real screens yields those exact values.
	screens := []struct{ agent, file, want string }{
		{"claude", "permission-bash.txt", "76ffefa05e05e32d"},
		{"opencode", "permission-bash.txt", "bd367534b30e30ea"},
	}
	reg := NewRegistry(Config{})
	for _, s := range screens {
		b, err := os.ReadFile(filepath.Join("testdata", s.agent, s.file))
		if err != nil {
			t.Fatal(err)
		}
		p, ok := reg.For(s.agent).ParsePrompt(string(b))
		if !ok || p.Public.Fingerprint != s.want {
			t.Errorf("%s/%s: fingerprint %q (ok=%v), want %s", s.agent, s.file, p.Public.Fingerprint, ok, s.want)
		}
	}
	if got := UnknownPrompt("anything").Public.Fingerprint; got != "2da1cc5cae72ed96" {
		t.Errorf("UnknownPrompt fingerprint = %s", got)
	}
}

func TestHistoryIDKnownAnswers(t *testing.T) {
	if got := model.HistoryID("w5:pAE", "2fa2e4dc-97a2-4ab3-999a-f55d96097be1", "also say hi", "Hi"); got != "cd3262f295c67d25" {
		t.Errorf("HistoryID = %s, want cd3262f295c67d25", got)
	}
	if got := model.HistoryID("w5:pAE", "", "", "screen text"); got != "089930590c827b99" {
		t.Errorf("HistoryID (no session, no query) = %s, want 089930590c827b99", got)
	}
}

func writeFile(t *testing.T, name, content string) string {
	t.Helper()
	p := filepath.Join(t.TempDir(), name)
	if err := os.WriteFile(p, []byte(content), 0o644); err != nil {
		t.Fatal(err)
	}
	return p
}

// Unparseable lines are skipped; a file with nothing usable is ErrNoTranscript,
// never a panic.
func TestTranscriptBadJSON(t *testing.T) {
	ctx := context.Background()
	claude := newClaudeAdapter(Config{})
	agy := newAgyAdapter(Config{})

	mixed := `not json at all
{"type":"user","message":{"content":"real question"},"isSidechain":false}
{"type":"assistant","message":{"content":[{"type":"text","text":"real answer"}]}
{"type":"assistant","message":"not an object","isSidechain":false}
{"type":"assistant","message":{"content":"a string, not blocks"},"isSidechain":false}
{"type":"assistant","message":{"content":[{"type":"text","text":"real answer"}]},"isSidechain":false}
{"type":"user","message":{"content":42},"isSidechain":false}
`
	item, err := claude.LastTurn(ctx, SessionRef{Kind: "path", Value: writeFile(t, "mixed.jsonl", mixed)})
	if err != nil {
		t.Fatalf("claude mixed: %v", err)
	}
	if item.Query != "real question" || item.Response != "real answer" {
		t.Errorf("claude mixed: got %q / %q", item.Query, item.Response)
	}

	garbage := "{\n}}}\n\x00\x01\n[1,2,3]\n\"string\"\n"
	if _, err := claude.LastTurn(ctx, SessionRef{Kind: "path", Value: writeFile(t, "g.jsonl", garbage)}); !errors.Is(err, ErrNoTranscript) {
		t.Errorf("claude garbage: err = %v, want ErrNoTranscript", err)
	}

	agyMixed := `{"type":"USER_INPUT","content":"<USER_REQUEST>\nq\n</USER_REQUEST>"}
{broken
{"type":"PLANNER_RESPONSE","content":"a","tool_calls":[]}
{"type":"PLANNER_RESPONSE","content":42}
`
	item, err = agy.LastTurn(ctx, SessionRef{Kind: "path", Value: writeFile(t, "agy.jsonl", agyMixed)})
	if err != nil || item.Query != "q" || item.Response != "a" {
		t.Errorf("agy mixed: item %+v, err %v", item, err)
	}
	if _, err := agy.LastTurn(ctx, SessionRef{Kind: "path", Value: writeFile(t, "agyg.jsonl", garbage)}); !errors.Is(err, ErrNoTranscript) {
		t.Errorf("agy garbage: err = %v, want ErrNoTranscript", err)
	}

	// OpenCode: rows whose JSON does not parse are skipped.
	dump := loadOpenCodeDump(t, "session-multistep.json")
	for i := range dump.Messages {
		if i == 0 {
			dump.Messages[i].Data = json.RawMessage(`{"role":`) // truncated JSON
		}
	}
	dump.Parts = append(dump.Parts, dump.Parts[len(dump.Parts)-1])
	dump.Parts[len(dump.Parts)-1].ID = "prt_zzzzbroken"
	dump.Parts[len(dump.Parts)-1].Data = json.RawMessage(`not json`)
	oc := newOpenCodeAdapter(Config{OpenCodeDBPath: writeOpenCodeDB(t, dump)})
	item, err = oc.LastTurn(ctx, SessionRef{Kind: "id", Value: dump.SessionID})
	if err != nil || item.Response != "The file note.txt has 1 line." {
		t.Errorf("opencode with broken rows: item %+v, err %v", item, err)
	}
}

// LastTurn fills Query, Response, Source and the transcript's times. The
// bridge fills ID (the contracts.md §1.4 hash, with SessionRef.Value as
// session_value), PaneID, Agent and Label, and CompletedAt when the
// transcript has no time.
func TestLastTurnLeavesIDToCaller(t *testing.T) {
	ctx := context.Background()
	dump := loadOpenCodeDump(t, "session-multistep.json")
	agyPath := filepath.Join(t.TempDir(), "brain", "conv-1", ".system_generated", "logs", "transcript_full.jsonl")
	if err := os.MkdirAll(filepath.Dir(agyPath), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(agyPath, []byte(`{"type":"USER_INPUT","content":"q"}`+"\n"+`{"type":"PLANNER_RESPONSE","content":"a"}`+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	cases := []struct {
		name string
		ad   Adapter
		ref  SessionRef
	}{
		{"claude", newClaudeAdapter(Config{}), SessionRef{Kind: "path", Value: filepath.Join("testdata", "claude", "transcript.jsonl")}},
		{"agy path", newAgyAdapter(Config{}), SessionRef{Kind: "path", Value: agyPath}},
		{"agy id", newAgyAdapter(Config{AgyBrainDir: filepath.Join(filepath.Dir(agyPath), "..", "..", "..")}), SessionRef{Kind: "id", Value: "conv-1"}},
		{"opencode", newOpenCodeAdapter(Config{OpenCodeDBPath: writeOpenCodeDB(t, dump)}), SessionRef{Kind: "id", Value: dump.SessionID}},
	}
	for _, c := range cases {
		item, err := c.ad.LastTurn(ctx, c.ref)
		if err != nil {
			t.Fatalf("%s: %v", c.name, err)
		}
		if item.ID != "" || item.PaneID != "" || item.Agent != "" || item.Label != "" {
			t.Errorf("%s: adapter filled caller fields: %+v", c.name, *item)
		}
		if item.Source != "transcript" || item.Response == "" {
			t.Errorf("%s: Source=%q Response=%q", c.name, item.Source, item.Response)
		}
	}
}

// An answer over model.MaxResponseBytes is cut on a rune boundary, plus the marker.
func TestTranscriptTruncation20KB(t *testing.T) {
	ctx := context.Background()
	size := model.MaxResponseBytes + 4096
	answer := strings.Repeat("añ€ ", 9500) // 1+2+3+1 bytes: 66 500 bytes, the cut lands mid-rune
	answer += strings.Repeat("x", size-len(answer))
	if len(answer) != size {
		t.Fatalf("setup: %d bytes", len(answer))
	}
	const marker = "\n\n…[truncated]"

	check := func(name string, item *model.HistoryItem, err error) {
		t.Helper()
		if err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		if !strings.HasSuffix(item.Response, marker) {
			t.Errorf("%s: no truncation marker", name)
		}
		body := strings.TrimSuffix(item.Response, marker)
		if len(body) > model.MaxResponseBytes || len(body) < model.MaxResponseBytes-3 {
			t.Errorf("%s: body is %d bytes, want %d..%d", name, len(body), model.MaxResponseBytes-3, model.MaxResponseBytes)
		}
		if !utf8.ValidString(item.Response) || !strings.HasPrefix(answer, body) {
			t.Errorf("%s: response is not a clean UTF-8 prefix of the answer", name)
		}
	}

	claudeLine, _ := json.Marshal(map[string]any{"type": "assistant", "isSidechain": false,
		"message": map[string]any{"content": []map[string]string{{"type": "text", "text": answer}}}})
	claudeFile := `{"type":"user","message":{"content":"long?"},"isSidechain":false}` + "\n" + string(claudeLine) + "\n"
	item, err := newClaudeAdapter(Config{}).LastTurn(ctx, SessionRef{Kind: "path", Value: writeFile(t, "c.jsonl", claudeFile)})
	check("claude", item, err)

	agyLine, _ := json.Marshal(map[string]any{"type": "PLANNER_RESPONSE", "content": answer})
	agyFile := `{"type":"USER_INPUT","content":"long?"}` + "\n" + string(agyLine) + "\n"
	item, err = newAgyAdapter(Config{}).LastTurn(ctx, SessionRef{Kind: "path", Value: writeFile(t, "a.jsonl", agyFile)})
	check("agy", item, err)

	dump := loadOpenCodeDump(t, "session-multistep.json")
	for i := range dump.Parts {
		var d map[string]any
		_ = json.Unmarshal(dump.Parts[i].Data, &d)
		if d["type"] == "text" && d["text"] == "The file note.txt has 1 line." {
			d["text"] = answer
			dump.Parts[i].Data, _ = json.Marshal(d)
		}
	}
	item, err = newOpenCodeAdapter(Config{OpenCodeDBPath: writeOpenCodeDB(t, dump)}).LastTurn(ctx, SessionRef{Kind: "id", Value: dump.SessionID})
	check("opencode", item, err)
}

// The reasoning parts in the captured sessions are all empty, so "reasoning
// is skipped" was vacuous. Give the final step's reasoning part real text.
func TestOpenCodeLastTurn_SkipsReasoningText(t *testing.T) {
	ctx := context.Background()
	dump := loadOpenCodeDump(t, "session-multistep.json")

	final := dump.Messages[len(dump.Messages)-1].ID
	found := false
	for i, p := range dump.Parts {
		var d map[string]any
		_ = json.Unmarshal(p.Data, &d)
		if p.MessageID == final && d["type"] == "reasoning" {
			d["text"] = "PRIVATE REASONING: count the lines first"
			dump.Parts[i].Data, _ = json.Marshal(d)
			found = true
		}
	}
	if !found {
		t.Fatal("fixture has no reasoning part on the final message")
	}

	item, err := newOpenCodeAdapter(Config{OpenCodeDBPath: writeOpenCodeDB(t, dump)}).LastTurn(ctx, SessionRef{Kind: "id", Value: dump.SessionID})
	if err != nil {
		t.Fatal(err)
	}
	if strings.Contains(item.Response, "PRIVATE REASONING") {
		t.Errorf("reasoning text leaked into the response: %q", item.Response)
	}
	if item.Response != "The file note.txt has 1 line." {
		t.Errorf("response = %q", item.Response)
	}
}

// A real turn with four tool calls: the user's message lies ~20 KB before the
// end. LastTurn grows its read until it reaches the message; if even the
// largest window misses it, the item keeps the answer without the query.
func TestClaudeLastTurn_LongTurnGrowsTheRead(t *testing.T) {
	path := filepath.Join("testdata", "claude", "transcript-long-turn.jsonl")
	b, err := os.ReadFile(filepath.Join("testdata", "claude", "transcript-long-turn.expected.json"))
	if err != nil {
		t.Fatal(err)
	}
	var want expectedTranscript
	if err := json.Unmarshal(b, &want); err != nil {
		t.Fatal(err)
	}
	ref := SessionRef{Agent: "claude", Kind: "path", Value: path}

	c := newClaudeAdapter(Config{})
	c.tailWindows = []int64{4 << 10, 64 << 10}
	item, err := c.LastTurn(context.Background(), ref)
	if err != nil {
		t.Fatalf("LastTurn: %v", err)
	}
	if item.Query != want.Query || item.Response != want.Response {
		t.Errorf("got query %q, response %q", item.Query, item.Response)
	}

	c.tailWindows = []int64{4 << 10}
	item, err = c.LastTurn(context.Background(), ref)
	if err != nil {
		t.Fatalf("LastTurn, one small window: %v", err)
	}
	if item.Query != "" || item.Response != want.Response {
		t.Errorf("one small window: got query %q, response %q", item.Query, item.Response)
	}
}

// Claude Code can continue a conversation in a new session and leave a
// `continued-in` pointer as the old file's last line, while herdr keeps
// reporting the old session id. The reader follows the pointer to the file
// that is still written; a loop, a bad id or a missing file stops the walk.
func TestClaudeResolvePath_FollowsContinuation(t *testing.T) {
	home := t.TempDir()
	dir := filepath.Join(home, ".claude", "projects", "-tmp-aw-sandbox")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	turn := func(q, a string) string {
		return `{"type":"user","message":{"role":"user","content":"` + q + `"}}` + "\n" +
			`{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"` + a + `"}]}}` + "\n"
	}
	cont := func(from, to string) string {
		return `{"type":"continued-in","sessionId":"` + from + `","continuedInSessionId":"` + to + `","timestamp":"2026-09-30T23:33:16.000Z"}` + "\n"
	}
	write := func(id, content string) string {
		t.Helper()
		path := filepath.Join(dir, id+".jsonl")
		if err := os.WriteFile(path, []byte(content), 0o644); err != nil {
			t.Fatal(err)
		}
		return path
	}
	c := newClaudeAdapter(Config{Home: home})
	ref := func(id string) SessionRef {
		return SessionRef{Agent: "claude", Kind: "id", Value: id, CWD: "/tmp/aw-sandbox"}
	}

	// Two hops: a → b → c.
	write("a", turn("old question", "old answer")+cont("a", "b"))
	write("b", turn("middle question", "middle answer")+cont("b", "c"))
	live := write("c", turn("new question", "new answer"))
	if got := c.resolvePath(ref("a")); got != live {
		t.Errorf("chain: got %q, want %q", got, live)
	}
	item, err := c.LastTurn(context.Background(), ref("a"))
	if err != nil || item == nil || item.Query != "new question" || item.Response != "new answer" {
		t.Errorf("LastTurn through the chain = %+v, %v; want the new turn", item, err)
	}

	// A loop stops at the last file not yet visited.
	loopStart := write("l1", turn("q1", "a1")+cont("l1", "l2"))
	write("l2", turn("q2", "a2")+cont("l2", "l1"))
	if got := c.resolvePath(ref("l1")); got != filepath.Join(dir, "l2.jsonl") {
		t.Errorf("loop: got %q, want l2 (started at %q)", got, loopStart)
	}

	// A pointer to an id that could leave projects/, or to a missing file: stay.
	for _, bad := range []string{"../escape", "*", "missing"} {
		stay := write("x", turn("q", "a")+cont("x", bad))
		if got := c.resolvePath(ref("x")); got != stay {
			t.Errorf("pointer %q: got %q, want %q", bad, got, stay)
		}
	}
}

// Claude profiles are found without configuration: ~/.claude and every
// ~/.claude-* with a projects dir, read on each lookup. The newest copy of a
// session wins over one in a backup profile; ids that could leave projects/
// or act as a glob are refused.
func TestClaudeResolvePath_DiscoversProfiles(t *testing.T) {
	home := t.TempDir()
	write := func(path string, age time.Duration) {
		t.Helper()
		if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte("{}\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		when := time.Now().Add(-age)
		if err := os.Chtimes(path, when, when); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.WriteFile(filepath.Join(home, ".claude.json"), []byte("{}"), 0o644); err != nil {
		t.Fatal(err)
	}
	c := newClaudeAdapter(Config{Home: home})
	ref := func(id string) SessionRef {
		return SessionRef{Agent: "claude", Kind: "id", Value: id, CWD: "/tmp/aw-sandbox"}
	}

	// A profile made after the adapter: found on the next lookup.
	live := filepath.Join(home, ".claude-work-2", "projects", "-tmp-aw-sandbox", "s1.jsonl")
	write(live, 0)
	if got := c.resolvePath(ref("s1")); got != live {
		t.Errorf("new profile: got %q, want %q", got, live)
	}

	// An older copy in a backup profile does not shadow it.
	write(filepath.Join(home, ".claude-work-2.bak", "projects", "-tmp-aw-sandbox", "s1.jsonl"), time.Hour)
	if got := c.resolvePath(ref("s1")); got != live {
		t.Errorf("with a backup copy: got %q, want %q", got, live)
	}

	// The session's cwd moved: any project of any profile.
	moved := filepath.Join(home, ".claude", "projects", "-old-cwd", "s2.jsonl")
	write(moved, 0)
	if got := c.resolvePath(ref("s2")); got != moved {
		t.Errorf("moved cwd: got %q, want %q", got, moved)
	}

	// A configured profile outside the ~/.claude* pattern.
	other := t.TempDir()
	extra := filepath.Join(other, "projects", "-tmp-aw-sandbox", "s3.jsonl")
	write(extra, 0)
	if got := newClaudeAdapter(Config{Home: home, ClaudeConfigDirs: []string{other}}).resolvePath(ref("s3")); got != extra {
		t.Errorf("configured dir: got %q, want %q", got, extra)
	}

	for _, id := range []string{"*", "s?", "../s1", "..", `a\b`, "[s]1"} {
		if got := c.resolvePath(ref(id)); got != "" {
			t.Errorf("id %q resolved to %q", id, got)
		}
	}

	// End to end: a real transcript in a discovered profile, read by id.
	data, err := os.ReadFile(filepath.Join("testdata", "claude", "transcript-long-turn.jsonl"))
	if err != nil {
		t.Fatal(err)
	}
	profiled := filepath.Join(home, ".claude-work-3", "projects", "-tmp-aw-sandbox", "s4.jsonl")
	write(profiled, 0)
	if err := os.WriteFile(profiled, data, 0o644); err != nil {
		t.Fatal(err)
	}
	item, err := c.LastTurn(context.Background(), ref("s4"))
	if err != nil || !strings.HasPrefix(item.Response, "| Paso | Resultado |") {
		t.Errorf("LastTurn by id in a discovered profile: %v, %+v", err, item)
	}
}

func TestAgyResolvePath_PIDOpenFilesIsolateSameWorkspacePanes(t *testing.T) {
	root := t.TempDir()
	brainDir := filepath.Join(root, "brain")
	convA := "c1b80a83-a15f-4b10-8eae-c9ca1dab100d"
	convB := "e06e6805-629d-493a-987f-7a55525d72f8"

	writeTranscript := func(id, query, reply string) {
		t.Helper()
		dir := filepath.Join(brainDir, id, ".system_generated", "logs")
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
		body := `{"type":"USER_INPUT","content":"<USER_REQUEST>\n` + query + `\n</USER_REQUEST>"}` + "\n" +
			`{"type":"PLANNER_RESPONSE","content":"` + reply + `"}` + "\n"
		if err := os.WriteFile(filepath.Join(dir, "transcript_full.jsonl"), []byte(body), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	writeTranscript(convA, "chat A question", "chat A answer")
	writeTranscript(convB, "chat B question", "chat B answer")

	// Even if last_conversations.json points at convA for /tmp/project-a,
	// each PID must resolve strictly to its own open conversation — never cross-bleeding.
	cacheDir := filepath.Join(root, "cache")
	if err := os.MkdirAll(cacheDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(cacheDir, "last_conversations.json"), []byte(`{"/tmp/project-a":"`+convA+`"}`), 0o644); err != nil {
		t.Fatal(err)
	}

	a := newAgyAdapter(Config{AgyBrainDir: brainDir})
	a.pidOpenFiles = func(_ context.Context, pid int) ([]string, error) {
		switch pid {
		case 1001:
			return []string{
				filepath.Join(root, "presence", convA+".lock"),
				filepath.Join(root, "brain", convA),
			}, nil
		case 1002:
			return []string{
				filepath.Join(root, "presence", convB+".lock"),
				filepath.Join(root, "conversations", convB+".db"),
				filepath.Join(root, "brain", convB),
			}, nil
		case 1003:
			// Brand-new agy pane in the same workspace before its first turn: no lock/db/brain open.
			return []string{
				filepath.Join(root, "log", "cli.log"),
				filepath.Join(root, "conversation_summaries.db"),
			}, nil
		case 1004:
			// Ambiguous: two presence locks open on the same PID.
			return []string{
				filepath.Join(root, "presence", convA+".lock"),
				filepath.Join(root, "presence", convB+".lock"),
			}, nil
		default:
			return nil, nil
		}
	}

	// Pane 1001 -> convA
	itemA, err := a.LastTurn(context.Background(), SessionRef{Agent: "agy", PID: 1001, CWD: "/tmp/project-a"})
	if err != nil {
		t.Fatalf("pane 1001 LastTurn: %v", err)
	}
	if itemA.Query != "chat A question" || itemA.Response != "chat A answer" {
		t.Errorf("pane 1001 got %+v", itemA)
	}

	// Pane 1002 -> convB (even though last_conversations.json says convA)
	itemB, err := a.LastTurn(context.Background(), SessionRef{Agent: "agy", PID: 1002, CWD: "/tmp/project-a"})
	if err != nil {
		t.Fatalf("pane 1002 LastTurn: %v", err)
	}
	if itemB.Query != "chat B question" || itemB.Response != "chat B answer" {
		t.Errorf("pane 1002 got %+v", itemB)
	}

	// Pane 1003 (brand-new pane, no conversation yet) -> ErrNoTranscript, NEVER convA!
	if _, err := a.RecentTurns(context.Background(), SessionRef{Agent: "agy", PID: 1003, CWD: "/tmp/project-a"}, 20); !errors.Is(err, ErrNoTranscript) {
		t.Errorf("brand-new pane 1003 RecentTurns = %v, want ErrNoTranscript", err)
	}
	if _, err := a.LastTurn(context.Background(), SessionRef{Agent: "agy", PID: 1003, CWD: "/tmp/project-a"}); !errors.Is(err, ErrNoTranscript) {
		t.Errorf("brand-new pane 1003 LastTurn = %v, want ErrNoTranscript", err)
	}

	// Pane 1004 (ambiguous) -> ErrNoTranscript
	if _, err := a.LastTurn(context.Background(), SessionRef{Agent: "agy", PID: 1004, CWD: "/tmp/project-a"}); !errors.Is(err, ErrNoTranscript) {
		t.Errorf("ambiguous pane 1004 LastTurn = %v, want ErrNoTranscript", err)
	}

	// No PID at all -> ErrNoTranscript (never guess by CWD)
	if _, err := a.LastTurn(context.Background(), SessionRef{Agent: "agy", CWD: "/tmp/project-a"}); !errors.Is(err, ErrNoTranscript) {
		t.Errorf("no-PID LastTurn = %v, want ErrNoTranscript", err)
	}
}

func TestAgyLastTurn_LongTurnGrowsTheRead(t *testing.T) {
	var b strings.Builder
	b.WriteString(`{"type":"USER_INPUT","content":"<USER_REQUEST>\ncheck the long output\n</USER_REQUEST>","created_at":"2026-11-23T22:00:00Z"}` + "\n")
	toolOut := strings.Repeat("x", 2048)
	for i := 0; i < 6; i++ {
		b.WriteString(`{"type":"GENERIC","content":"` + toolOut + `","created_at":"2026-11-23T22:00:01Z"}` + "\n")
	}
	b.WriteString(`{"type":"PLANNER_RESPONSE","content":"done after many tools","created_at":"2026-11-23T22:00:05Z"}` + "\n")

	path := writeFile(t, "agy-long.jsonl", b.String())
	ref := SessionRef{Agent: "agy", Kind: "path", Value: path}

	a := newAgyAdapter(Config{})
	a.tailWindows = []int64{4 << 10, 64 << 10}
	item, err := a.LastTurn(context.Background(), ref)
	if err != nil {
		t.Fatalf("LastTurn: %v", err)
	}
	if item.Query != "check the long output" || item.Response != "done after many tools" {
		t.Errorf("got query=%q response=%q", item.Query, item.Response)
	}

	a.tailWindows = []int64{4 << 10}
	item, err = a.LastTurn(context.Background(), ref)
	if err != nil {
		t.Fatalf("LastTurn, one small window: %v", err)
	}
	if item.Query != "" || item.Response != "done after many tools" {
		t.Errorf("one small window: got query=%q response=%q", item.Query, item.Response)
	}
}

func TestAgyAPIErrorResponseKind(t *testing.T) {
	ctx := context.Background()
	a := newAgyAdapter(Config{})

	user := `{"type":"USER_INPUT","content":"<USER_REQUEST>\ndeploy it\n</USER_REQUEST>","created_at":"2026-12-07T10:00:00Z"}` + "\n"
	errStep := `{"source":"SYSTEM","type":"ERROR_MESSAGE","status":"DONE","error":"API error (attempt 1): stream reading error: unexpected EOF","created_at":"2026-12-07T10:00:03Z"}` + "\n"
	okStep := `{"source":"MODEL","type":"PLANNER_RESPONSE","status":"DONE","content":"Deployed cleanly.","created_at":"2026-12-07T10:00:08Z"}` + "\n"

	// Unrecovered error turn carries ResponseKind = "error".
	errPath := writeFile(t, "agy-err.jsonl", user+errStep)
	ref := SessionRef{Agent: "agy", Kind: "path", Value: errPath}
	item, err := a.LastTurn(ctx, ref)
	if err != nil {
		t.Fatalf("LastTurn: %v", err)
	}
	if item.Query != "deploy it" || item.Response != "API error (attempt 1): stream reading error: unexpected EOF" || item.ResponseKind != "error" {
		t.Errorf("LastTurn = %+v, want ResponseKind=error", item)
	}
	recent, err := a.RecentTurns(ctx, ref, 2)
	if err != nil || len(recent) != 1 || recent[0].ResponseKind != "error" {
		t.Errorf("RecentTurns = %+v, %v; want 1 error turn", recent, err)
	}

	// Successful PLANNER_RESPONSE after an earlier retry error clears ResponseKind.
	recPath := writeFile(t, "agy-rec.jsonl", user+errStep+okStep)
	rec, err := a.LastTurn(ctx, SessionRef{Agent: "agy", Kind: "path", Value: recPath})
	if err != nil {
		t.Fatalf("recovered LastTurn: %v", err)
	}
	if rec.Response != "Deployed cleanly." || rec.ResponseKind != "" {
		t.Errorf("recovered = %+v, want normal reply", rec)
	}
}

func TestAgyLastTurn_InterruptedReturnsErrNoReply(t *testing.T) {
	ctx := context.Background()
	a := newAgyAdapter(Config{})

	// Turn with USER_INPUT + tool-call PLANNER_RESPONSE only (e.g. interrupted
	// mid-turn before any final reply) must return ErrNoReply, not
	// ErrNoTranscript, so the bridge never falls back to a raw screen capture.
	content := strings.Join([]string{
		`{"type":"USER_INPUT","content":"<USER_REQUEST>\nsearch subtitles\n</USER_REQUEST>","created_at":"2026-12-07T10:00:00Z"}`,
		`{"type":"PLANNER_RESPONSE","status":"DONE","content":"","tool_calls":[{"name":"run_command","args":{"CommandLine":"ls"}}],"created_at":"2026-12-07T10:00:02Z"}`,
	}, "\n") + "\n"
	path := writeFile(t, "agy-interrupted.jsonl", content)
	item, err := a.LastTurn(ctx, SessionRef{Agent: "agy", Kind: "path", Value: path})
	if !errors.Is(err, ErrNoReply) {
		t.Fatalf("LastTurn = (%+v, %v); want ErrNoReply", item, err)
	}
}

func TestClaudeCompactSummaryFiltered(t *testing.T) {
	ctx := context.Background()
	c := newClaudeAdapter(Config{})

	content := strings.Join([]string{
		`{"type":"user","message":{"role":"user","content":"real question"},"timestamp":"2026-12-07T10:00:00Z"}`,
		`{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"real answer"}]},"timestamp":"2026-12-07T10:00:02Z"}`,
		`{"type":"system","subtype":"turn_duration","timestamp":"2026-12-07T10:00:03Z"}`,
		// Compaction summary with explicit isCompactSummary flag
		`{"type":"user","isCompactSummary":true,"message":{"role":"user","content":"This session is being continued from a previous conversation that ran out of context.\nSummary: ..."},"timestamp":"2026-12-07T10:01:00Z"}`,
		// Compaction summary without boolean flag, prefixed with artifact-content-authored-by-others
		`{"type":"user","message":{"role":"user","content":"<artifact-content-authored-by-others/>\nThe summarized conversation included Artifact content written by people other than you.\nThis session is being continued from a previous conversation that ran out of context."},"timestamp":"2026-12-07T10:01:01Z"}`,
		`{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"continuing cleanly"}]},"timestamp":"2026-12-07T10:01:05Z"}`,
		`{"type":"system","subtype":"turn_duration","timestamp":"2026-12-07T10:01:06Z"}`,
	}, "\n") + "\n"
	path := writeFile(t, "claude-compact.jsonl", content)
	ref := SessionRef{Agent: "claude", Kind: "path", Value: path}

	item, err := c.LastTurn(ctx, ref)
	if err != nil {
		t.Fatalf("LastTurn: %v", err)
	}
	if strings.Contains(item.Query, "artifact-content-authored-by-others") || strings.Contains(item.Query, "continued from a previous conversation") {
		t.Errorf("compaction summary leaked into Query: %q", item.Query)
	}
	if item.Query != "" || item.Response != "continuing cleanly" {
		t.Errorf("LastTurn = {Query:%q Response:%q}, want {Query:\"\" Response:%q}", item.Query, item.Response, "continuing cleanly")
	}

	recent, err := c.RecentTurns(ctx, ref, 5)
	if err != nil {
		t.Fatalf("RecentTurns: %v", err)
	}
	for _, r := range recent {
		if strings.Contains(r.Query, "artifact-content-authored-by-others") || strings.Contains(r.Query, "continued from a previous conversation") {
			t.Errorf("compaction summary leaked into RecentTurns: %+v", r)
		}
	}
}

func TestAgyObserveWorkingTurn_Steps(t *testing.T) {
	ctx := context.Background()
	a := newAgyAdapter(Config{})

	turn1 := strings.Join([]string{
		`{"type":"USER_INPUT","content":"<USER_REQUEST>\nold task\n</USER_REQUEST>"}`,
		`{"type":"PLANNER_RESPONSE","tool_calls":[{"name":"update_steps","args":{"steps":[{"title":"Old step","status":"done"}]}}]}`,
		`{"type":"PLANNER_RESPONSE","content":"Finished old task"}`,
		`{"type":"USER_INPUT","content":"<USER_REQUEST>\nburn subtitles\n</USER_REQUEST>"}`,
		`{"type":"PLANNER_RESPONSE","tool_calls":[{"name":"update_steps","args":{"steps":[{"title":"Search Spanish subtitles","status":"in_progress"},{"title":"Verify sync","status":"pending"}]}}]}`,
		`{"type":"PLANNER_RESPONSE","tool_calls":[{"name":"run_command","args":{"CommandLine":"ls"}}]}`,
		`{"type":"PLANNER_RESPONSE","tool_calls":[{"name":"update_steps","args":{"steps":[{"title":"Search Spanish subtitles","status":"done"},{"title":"Verify sync","status":"in_progress"},{"title":"Burn subtitles","status":"pending"}]}}]}`,
	}, "\n") + "\n"
	path := writeFile(t, "agy-steps.jsonl", turn1)
	ref := SessionRef{Agent: "agy", Kind: "path", Value: path}

	end, _, ok, err := a.ObserveWorkingTurn(ctx, ref)
	if err != nil || !ok {
		t.Fatalf("ObserveWorkingTurn = (%+v, ok=%v, err=%v)", end, ok, err)
	}
	if len(end.Steps) != 3 {
		t.Fatalf("got %d steps, want 3: %+v", len(end.Steps), end.Steps)
	}
	if end.Steps[0] != (model.AgentStep{Title: "Search Spanish subtitles", Status: model.StepDone}) ||
		end.Steps[1] != (model.AgentStep{Title: "Verify sync", Status: model.StepInProgress}) ||
		end.Steps[2] != (model.AgentStep{Title: "Burn subtitles", Status: model.StepPending}) {
		t.Errorf("unexpected steps: %+v", end.Steps)
	}

	// Second call with unchanged file hits the stat cache and returns the same steps.
	endCached, _, ok, err := a.ObserveWorkingTurn(ctx, ref)
	if err != nil || !ok || len(endCached.Steps) != 3 {
		t.Fatalf("cached ObserveWorkingTurn = (%+v, ok=%v, err=%v)", endCached, ok, err)
	}

	// A new USER_INPUT without update_steps clears steps for the new turn.
	turn2 := turn1 + `{"type":"USER_INPUT","content":"<USER_REQUEST>\nquick question\n</USER_REQUEST>"}` + "\n"
	if err := os.WriteFile(path, []byte(turn2), 0644); err != nil {
		t.Fatalf("rewrite: %v", err)
	}
	endNext, _, ok, err := a.ObserveWorkingTurn(ctx, ref)
	if err != nil || !ok {
		t.Fatalf("ObserveWorkingTurn after new USER_INPUT = (%+v, ok=%v, err=%v)", endNext, ok, err)
	}
	if len(endNext.Steps) != 0 {
		t.Errorf("expected 0 steps after new USER_INPUT, got %+v", endNext.Steps)
	}
}

func TestClaudeInterruptedMarkerFiltered(t *testing.T) {
	ctx := context.Background()
	c := newClaudeAdapter(Config{})

	content := strings.Join([]string{
		`{"type":"user","message":{"role":"user","content":"run tests"},"timestamp":"2026-12-07T10:00:00Z"}`,
		`{"type":"user","message":{"role":"user","content":"[Request interrupted by user for tool use]"},"timestamp":"2026-12-07T10:00:02Z"}`,
		`{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"Stopped as requested."}]},"timestamp":"2026-12-07T10:00:03Z"}`,
	}, "\n") + "\n"
	path := writeFile(t, "claude-interrupted.jsonl", content)
	item, err := c.LastTurn(ctx, SessionRef{Agent: "claude", Kind: "path", Value: path})
	if err != nil {
		t.Fatalf("LastTurn: %v", err)
	}
	if item.Query != "run tests" || item.Response != "Stopped as requested." {
		t.Errorf("got {Query:%q Response:%q}, want {Query:\"run tests\" Response:\"Stopped as requested.\"}", item.Query, item.Response)
	}
}
