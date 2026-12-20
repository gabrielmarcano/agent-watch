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

	// Cursor starts on row 0 (a regular checkbox row): toggle changed digits
	// FIRST while focused on a regular row (Claude ignores digits on Next/Submit
	// and types them as text on "Type something."), then Down x4 onto Next, then Enter.
	got, err := p.MultiSelectKeys([]string{"opt-1", "opt-3"})
	if err != nil {
		t.Fatalf("MultiSelectKeys error: %v", err)
	}
	want := []string{"1", "2", "3", "Down", "Down", "Down", "Down", "Enter"}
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

	// Focused on Next/Submit row: 0 Ups/Downs needed when selection is unchanged,
	// and Up to row 0 -> toggle -> Down back to Next -> Enter when toggling.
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
	got2Toggle, err := p2.MultiSelectKeys([]string{"opt-1", "opt-2"})
	if err != nil {
		t.Fatalf("MultiSelectKeys(focused Next + toggle) error: %v", err)
	}
	want2Toggle := []string{"Up", "Up", "Up", "1", "Down", "Down", "Down", "Enter"}
	if len(got2Toggle) != len(want2Toggle) {
		t.Fatalf("keys when on Next with toggle = %v, want %v", got2Toggle, want2Toggle)
	}
	for i := range want2Toggle {
		if got2Toggle[i] != want2Toggle[i] {
			t.Errorf("keys[%d] = %q, want %q (all=%v)", i, got2Toggle[i], want2Toggle[i], got2Toggle)
		}
	}
}

func TestClaudeV2AskUserQuestionWizardAndBack(t *testing.T) {
	// Step 1 of a v2.1.353 multi-question wizard: Ask header parsed into Steps,
	// wrapped question joined into Title, "Type something else" dropped, CanGoBack=false on tab 1.
	const tab1 = `────────────────────────────────────────────────────────────────────────────────
  Ask  Qué cubre   Alquiler nuevo   Avisos   Submit

  ¿Qué cubre una fianza del cliente
  cuando hay varias giras?
  ❯ 1. Una gira con fechas
       Tiene fecha de fin opcional
    2. Todo mientras no se devuelva
       Cubre todos los encargos activos
    3. Type something else

  ↑/↓ to navigate · ←/→ to switch · enter to select · esc to cancel
`
	p1, ok := newClaudeAdapter(Config{}).ParsePrompt(tab1)
	if !ok {
		t.Fatal("expected tab1 to parse")
	}
	if want := "¿Qué cubre una fianza del cliente cuando hay varias giras?"; p1.Public.Title != want {
		t.Errorf("Title = %q, want %q", p1.Public.Title, want)
	}
	if p1.Public.Detail != "" {
		t.Errorf("Detail = %q, want empty", p1.Public.Detail)
	}
	if p1.Public.Step != "1 of 3" {
		t.Errorf("Step = %q, want 1 of 3", p1.Public.Step)
	}
	if p1.Public.CanGoBack {
		t.Error("CanGoBack should be false on tab 1 when no prior tab is answered")
	}
	if len(p1.Public.Options) != 2 {
		t.Fatalf("expected 2 options (Type something else stripped), got %+v", p1.Public.Options)
	}

	// Single-question multi-select confirmation screen with "← to go back".
	const singleReview = `────────────────────────────────────────────────────────────────────────────────
  Ask · Alerts

  Alerts:  Not answered

  ❯ 1. Submit answers
    2. Cancel

  ↑/↓ to navigate · ← to go back · enter to select · esc to cancel
`
	pRev, ok := newClaudeAdapter(Config{}).ParsePrompt(singleReview)
	if !ok {
		t.Fatal("expected single-question review screen to parse")
	}
	if pRev.Public.Title != "Review · Alerts" {
		t.Errorf("Title = %q, want Review · Alerts", pRev.Public.Title)
	}
	if pRev.Public.Detail != "Alerts:  Not answered" {
		t.Errorf("Detail = %q, want Alerts:  Not answered", pRev.Public.Detail)
	}
	if !pRev.Public.CanGoBack || len(pRev.BackKeys) != 1 || pRev.BackKeys[0] != "Left" {
		t.Errorf("CanGoBack=%v BackKeys=%v, want true [Left]", pRev.Public.CanGoBack, pRev.BackKeys)
	}

	// Stepping back to a previously answered single-select tab strips " ✔" into Selected=true.
	const revisited = `────────────────────────────────────────────────────────────────────────────────
  Ask  Stack ✔   Features ✔   Deploy ✔   Submit

  Which language?
  ❯ 1. Go ✔
       Simple, fast compile
    2. Rust
       Memory safety
    3. Type something else

  ↑/↓ to navigate · ←/→ to switch · enter to select · esc to cancel
`
	pBack, ok := newClaudeAdapter(Config{}).ParsePrompt(revisited)
	if !ok {
		t.Fatal("expected revisited tab to parse")
	}
	if pBack.Public.Options[0].Label != "Go" || !pBack.Public.Options[0].Selected {
		t.Errorf("option[0] = %+v, want Label=Go Selected=true", pBack.Public.Options[0])
	}
	if pBack.Public.Options[1].Selected {
		t.Errorf("option[1] should not be selected: %+v", pBack.Public.Options[1])
	}
}

func TestClaudeNumberedListAboveNBSPInputBoxIsNotAPrompt(t *testing.T) {
	// Claude Code 2.1.353 prints a non-breaking space (U+00A0) after "❯" on
	// both empty ("❯\u00a0") and placeholder ("❯\u00a0Try …") input lines.
	// A numbered list at the end of a normal reply must NOT parse as an open
	// dialog (which caused false-positive agent_blocked on prompt submission).
	for _, tc := range []struct {
		name      string
		inputLine string
	}{
		{"empty nbsp prompt", "❯\u00a0"},
		{"placeholder nbsp prompt", "❯\u00a0Try \"fix typecheck errors\""},
	} {
		t.Run(tc.name, func(t *testing.T) {
			screen := "## Necesito de ti: tres detalles\n\n" +
				"1. Primera pregunta\n" +
				"   - Detalle uno.\n" +
				"2. Segunda pregunta\n" +
				"   - Detalle dos.\n" +
				"3. Tercera pregunta\n\n" +
				"✻ Worked for 12s · done 1:12 AM\n" +
				"────────────────────────────────────────────────────────────────────────\n" +
				tc.inputLine + "\n" +
				"────────────────────────────────────────────────────────────────────────\n\n" +
				"  ⏵⏵ auto mode on (shift+tab to cycle)\n"
			if p, ok := newClaudeAdapter(Config{}).ParsePrompt(screen); ok {
				t.Fatalf("expected ok=false for numbered list above %q, got %+v", tc.inputLine, p.Public)
			}
		})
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
