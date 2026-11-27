package agents

import (
	"testing"

	"github.com/gabrielmarcano/agent-monitor/pkg/model"
)

func TestNormalizeQuery_HerdrPeerMessage(t *testing.T) {
	cases := []struct {
		name       string
		raw        string
		rules      []TagRule
		wantText   string
		wantSender *model.QuerySender
	}{
		{
			name:     "plain owner message",
			raw:      "Run the tests please",
			rules:    ClaudeQueryTagRules,
			wantText: "Run the tests please",
		},
		{
			name:     "hc report with pane id and label",
			raw:      `<hc from="t7 review">Two bugs in x.rs</hc>`,
			rules:    CommonQueryTagRules,
			wantText: "Two bugs in x.rs",
			wantSender: &model.QuerySender{
				Kind:   "agent",
				PaneID: "t7",
				Label:  "review",
			},
		},
		{
			name:     "hc with reach attribute and multi-word label",
			raw:      `<hc from="t1d7 frontend lead" reach="hc send t1d7 when done">Check layout</hc>`,
			rules:    CommonQueryTagRules,
			wantText: "Check layout",
			wantSender: &model.QuerySender{
				Kind:   "agent",
				PaneID: "t1d7",
				Label:  "frontend lead",
			},
		},
		{
			name:     "hc cross-machine sender",
			raw:      `<hc from="home/t3 build">Build green</hc>`,
			rules:    CommonQueryTagRules,
			wantText: "Build green",
			wantSender: &model.QuerySender{
				Kind:   "agent",
				Host:   "home",
				PaneID: "t3",
				Label:  "build",
			},
		},
		{
			name:     "hc pane id only falls back label to pane id",
			raw:      `<hc from="t12">Done</hc>`,
			rules:    CommonQueryTagRules,
			wantText: "Done",
			wantSender: &model.QuerySender{
				Kind:   "agent",
				PaneID: "t12",
				Label:  "t12",
			},
		},
		{
			name:     "claude pasted_content wrapping hc with closing attrs",
			raw:      "<pasted_content id=\"41b2\">\n<hc from=\"t1d7 maria\">\n4) Medicion frame a frame\n</hc>\n</pasted_content id=\"41b2\">",
			rules:    ClaudeQueryTagRules,
			wantText: "4) Medicion frame a frame",
			wantSender: &model.QuerySender{
				Kind:   "agent",
				PaneID: "t1d7",
				Label:  "maria",
			},
		},
		{
			name:     "claude bare pasted_content stays owner message",
			raw:      "<pasted_content id=\"99\">\nlong pasted log\n</pasted_content id=\"99\">",
			rules:    ClaudeQueryTagRules,
			wantText: "long pasted log",
		},
		{
			name:     "agy USER_REQUEST wrapping hc plus metadata stripped",
			raw:      "<USER_REQUEST>\n<hc from=\"t1cx coordinador\">Fix the bug</hc>\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\nTime: now\n</ADDITIONAL_METADATA>",
			rules:    AgyQueryTagRules,
			wantText: "Fix the bug",
			wantSender: &model.QuerySender{
				Kind:   "agent",
				PaneID: "t1cx",
				Label:  "coordinador",
			},
		},
		{
			name:     "hc system notification without pane addr",
			raw:      `<hc from="hc">Child t9 exited with code 1</hc>`,
			rules:    CommonQueryTagRules,
			wantText: "Child t9 exited with code 1",
			wantSender: &model.QuerySender{
				Kind:  "system",
				Label: "hc",
			},
		},
		{
			name:     "harness isolation: opencode does not unwrap agy USER_REQUEST",
			raw:      "<USER_REQUEST>literal</USER_REQUEST>",
			rules:    OpenCodeQueryTagRules,
			wantText: "<USER_REQUEST>literal</USER_REQUEST>",
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			gotText, gotSender := NormalizeQuery(tc.raw, tc.rules)
			if gotText != tc.wantText {
				t.Errorf("text = %q, want %q", gotText, tc.wantText)
			}
			if (gotSender == nil) != (tc.wantSender == nil) {
				t.Fatalf("sender = %+v, want %+v", gotSender, tc.wantSender)
			}
			if gotSender != nil && *gotSender != *tc.wantSender {
				t.Errorf("sender = %+v, want %+v", *gotSender, *tc.wantSender)
			}
		})
	}
}
