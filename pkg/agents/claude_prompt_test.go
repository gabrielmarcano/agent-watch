package agents

import "testing"

// A multi-question AskUserQuestion dialog (Claude Code 2.1.301) heads the
// screen with a tab bar; the title is the question under it, never the bar.
// The divider under the dialog carries the conversation's name.
const questionTabsScreen = `⏺ I have what I need. I'm asking you four decisions.

────────────────────────────────────────────────────────────────────────────────
←  ☒ Nombre  ☒ Vistas rol  ☐ Estados  ☐ Lógica CRM  ✔ Submit  →

Estados dentro del Rol: ¿cómo lo hacemos para el viernes?

❯ 1. Solo cambia la pantalla (Recomendado)
     La celda Rol enseña cada rol con su estado y se edita desde ahí.
  2. Migrar el dato al Rol
     El estado pasa a guardarse dentro del valor del Rol.
  3. Type something.
────────────────────────────────────────────────────────────────────────────────
  4. Chat about this

Enter to select · Tab/Arrow keys to navigate · Esc to cancel

───────────────────────────────────────────────── rename-note-to-notes ─
`

func TestClaudeQuestionDialogTabBarIsNotTheTitle(t *testing.T) {
	p, ok := newClaudeAdapter(Config{}).ParsePrompt(questionTabsScreen)
	if !ok {
		t.Fatal("the dialog was not parsed as a prompt")
	}
	if want := "Estados dentro del Rol: ¿cómo lo hacemos para el viernes?"; p.Public.Title != want {
		t.Errorf("Title = %q, want %q", p.Public.Title, want)
	}
	if p.Public.Kind != "question" {
		t.Errorf("Kind = %q, want question", p.Public.Kind)
	}
	var labels []string
	for _, o := range p.Public.Options {
		labels = append(labels, o.Label)
	}
	// "Type something." opens a text field the watch cannot fill.
	want := []string{"Solo cambia la pantalla (Recomendado)", "Migrar el dato al Rol", "Chat about this"}
	if len(labels) != len(want) {
		t.Fatalf("options = %v, want %v", labels, want)
	}
	for i, l := range want {
		if labels[i] != l {
			t.Errorf("option[%d] = %q, want %q", i, labels[i], l)
		}
	}
	if got := p.Keys["opt-1"]; len(got) != 1 || got[0] != "1" {
		t.Errorf("opt-1 keys = %v, want [1]", got)
	}
	if p.Public.Step != "3 of 4" {
		t.Errorf("Step = %q, want %q", p.Public.Step, "3 of 4")
	}
}

func TestClaudeMultiSelectKeys(t *testing.T) {
	const screen = `────────────────────────────────────────────────────────────────────────────────
←  ☒ Stack  ☐ Features  ☐ Deploy  ✔ Submit  →

Which features should we include?

❯ 1. [ ] Structured logging
  2. [✓] Metrics endpoint
  3. [ ] OpenTelemetry tracing
  4. [ ] Type something.
    Next
────────────────────────────────────────────────────────────────────────────────
Space to toggle · Enter to select · Esc to cancel
`
	p, ok := newClaudeAdapter(Config{}).ParsePrompt(screen)
	if !ok {
		t.Fatal("expected multi-select prompt to parse")
	}
	if !p.Public.MultiSelect {
		t.Fatal("expected MultiSelect = true")
	}
	if p.MultiSelectKeys == nil {
		t.Fatal("expected MultiSelectKeys != nil")
	}

	// Cursor starts on row 0 of 4 rows (including "Type something."), so 4 Downs
	// land on Next; opt-1 (unchecked -> checked) toggles "1", opt-2 (checked ->
	// unchecked) toggles "2", opt-3 (unchecked -> checked) toggles "3", then Enter.
	got, err := p.MultiSelectKeys([]string{"opt-1", "opt-3"})
	if err != nil {
		t.Fatalf("MultiSelectKeys error: %v", err)
	}
	want := []string{"Down", "Down", "Down", "Down", "1", "2", "3", "Enter"}
	if len(got) != len(want) {
		t.Fatalf("keys = %v, want %v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Errorf("keys[%d] = %q, want %q (all=%v)", i, got[i], want[i], got)
		}
	}

	// Unknown option must be rejected.
	if _, err := p.MultiSelectKeys([]string{"opt-99"}); err == nil {
		t.Error("expected error for unknown option id")
	}

	// Focused on Next/Submit row: 0 Downs needed and dialogAtBottom must still pass.
	const focusedNext = `────────────────────────────────────────────────────────────────────────────────
Which features should we include?

  1. [ ] Structured logging
  2. [✓] Metrics endpoint
  3. [ ] Type something.
❯   Next
────────────────────────────────────────────────────────────────────────────────
Space to toggle · Enter to select · Esc to cancel
`
	p2, ok := newClaudeAdapter(Config{}).ParsePrompt(focusedNext)
	if !ok {
		t.Fatal("expected multi-select with focused Next row to parse")
	}
	got2, err := p2.MultiSelectKeys([]string{"opt-2"})
	if err != nil {
		t.Fatalf("MultiSelectKeys(focused Next) error: %v", err)
	}
	if len(got2) != 1 || got2[0] != "Enter" {
		t.Errorf("keys when already on Next with unchanged selection = %v, want [Enter]", got2)
	}
}

func TestAgyAuthCodeIgnoredWhenInputBoxIsOpen(t *testing.T) {
	// An agent reply quoting agy's OAuth instructions above the live ">" input
	// box must not false-positive as an open auth dialog (which would block dictation).
	const quoted = `Here is what agy prints during sign-in:
 Open the URL below in your browser:
 ────────────────────────────────────────
 https://accounts.google.com/o/oauth2/auth?state=example
 ────────────────────────────────────────
 After authenticating, copy the code displayed in the browser and paste it below:
 authorization code...

────────────────────────────────────────
> 
────────────────────────────────────────
`
	if p, ok := newAgyAdapter(Config{}).ParsePrompt(quoted); ok {
		t.Fatalf("expected quoted OAuth text above '>' input box not to parse, got %+v", p.Public)
	}
}
