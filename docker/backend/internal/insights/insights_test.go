package insights

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"
)

func validAnalysisJSON() string {
	return `{
		"summary": "GLM 主号 5 小时配额已用 88%，按当前速度 3 小时后触顶。",
		"highlights": [
			{"tone": "warning", "title": "配额接近上限", "detail": "当前 88%，窗口峰值 92%。", "account": "GLM 主号"},
			{"tone": "mystery", "title": "未知语气", "detail": "应回退为 info。", "account": null}
		],
		"suggestions": [
			{"priority": "high", "text": "降低批处理并发。", "reason": "过去 2 小时消耗 24 个百分点。"},
			{"priority": "urgent", "text": "未知优先级", "reason": "应回退为 medium。"}
		],
		"caveats": ["窗口仅 24 小时，日均消耗为线性折算。"]
	}`
}

func TestParseAcceptsFencedJSONAndNormalizes(t *testing.T) {
	raw := "模型说明：\n```json\n" + validAnalysisJSON() + "\n```\n以上。"
	result, err := Parse(raw)
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if !strings.Contains(result.Summary, "88%") {
		t.Fatalf("summary = %q", result.Summary)
	}
	if len(result.Highlights) != 2 {
		t.Fatalf("highlights = %d", len(result.Highlights))
	}
	if result.Highlights[0].Tone != "warning" || result.Highlights[0].Account == nil {
		t.Fatalf("first highlight = %+v", result.Highlights[0])
	}
	if result.Highlights[1].Tone != "info" || result.Highlights[1].Account != nil {
		t.Fatalf("second highlight = %+v", result.Highlights[1])
	}
	if len(result.Suggestions) != 2 || result.Suggestions[0].Priority != "high" || result.Suggestions[1].Priority != "medium" {
		t.Fatalf("suggestions = %+v", result.Suggestions)
	}
	if len(result.Caveats) != 1 {
		t.Fatalf("caveats = %+v", result.Caveats)
	}
}

func TestParseCapsAndTruncates(t *testing.T) {
	var highlights []string
	for index := 0; index < 9; index++ {
		highlights = append(highlights, `{"tone":"good","title":"标题","detail":"`+strings.Repeat("详", 900)+`","account":"账户"}`)
	}
	var suggestions []string
	for index := 0; index < 9; index++ {
		suggestions = append(suggestions, `{"priority":"low","text":"`+strings.Repeat("建议", 400)+`","reason":"依据"}`)
	}
	raw := `{"summary":"` + strings.Repeat("总", 1500) + `","highlights":[` + strings.Join(highlights, ",") + `],"suggestions":[` + strings.Join(suggestions, ",") + `],"caveats":["a","b","c","d","e","f","g"]}`
	result, err := Parse(raw)
	if err != nil {
		t.Fatalf("Parse: %v", err)
	}
	if len(result.Highlights) != maxHighlights || len(result.Suggestions) != maxSuggestions || len(result.Caveats) != maxCaveats {
		t.Fatalf("caps not applied: %d/%d/%d", len(result.Highlights), len(result.Suggestions), len(result.Caveats))
	}
	if len([]rune(result.Summary)) != maxSummaryRunes {
		t.Fatalf("summary runes = %d", len([]rune(result.Summary)))
	}
	if len([]rune(result.Highlights[0].Detail)) != maxDetailRunes {
		t.Fatalf("detail runes = %d", len([]rune(result.Highlights[0].Detail)))
	}
}

func TestParseRejectsInvalidOutput(t *testing.T) {
	cases := []string{
		"",
		"not json at all",
		`{"highlights":[]}`,
		`{"summary":"   "}`,
		`{"summary":"ok","highlights":"wrong type"}`,
	}
	for _, raw := range cases {
		if _, err := Parse(raw); err == nil {
			t.Fatalf("Parse(%q) should fail", raw)
		}
	}
}

type fakeCompleter struct {
	replies []string
	calls   int
	err     error
}

func (f *fakeCompleter) Complete(_ context.Context, _, _ string) (string, error) {
	f.calls++
	if f.err != nil {
		return "", f.err
	}
	if len(f.replies) == 0 {
		return "", errors.New("no reply")
	}
	reply := f.replies[0]
	if len(f.replies) > 1 {
		f.replies = f.replies[1:]
	}
	return reply, nil
}

func TestAnalyzeRetriesOnceOnInvalidJSON(t *testing.T) {
	client := &fakeCompleter{replies: []string{"not json", validAnalysisJSON()}}
	service, err := NewService(Options{Client: client, Provider: "deepseek", Model: "deepseek-chat"})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	result, cached, _, err := service.Analyze(context.Background(), "key", map[string]string{"a": "b"}, true)
	if err != nil {
		t.Fatalf("Analyze: %v", err)
	}
	if cached || client.calls != 2 || result.Summary == "" {
		t.Fatalf("cached=%v calls=%d summary=%q", cached, client.calls, result.Summary)
	}
}

func TestAnalyzeReturnsInvalidOutputAfterTwoBadReplies(t *testing.T) {
	client := &fakeCompleter{replies: []string{"nope", "still nope"}}
	service, _ := NewService(Options{Client: client})
	_, _, _, err := service.Analyze(context.Background(), "key", map[string]string{"a": "b"}, true)
	if !errors.Is(err, ErrInvalidOutput) {
		t.Fatalf("err = %v, want ErrInvalidOutput", err)
	}
	if client.calls != 2 {
		t.Fatalf("calls = %d", client.calls)
	}
}

func TestAnalyzeCachesTenMinutesAndRefreshBypasses(t *testing.T) {
	now := time.Date(2026, 12, 6, 10, 0, 0, 0, time.UTC)
	client := &fakeCompleter{replies: []string{validAnalysisJSON(), validAnalysisJSON(), validAnalysisJSON()}}
	service, err := NewService(Options{
		Client: client,
		Now:    func() time.Time { return now },
	})
	if err != nil {
		t.Fatalf("NewService: %v", err)
	}
	payload := map[string]string{"a": "b"}

	first, cached, generatedAt, err := service.Analyze(context.Background(), "k", payload, false)
	if err != nil || cached || client.calls != 1 {
		t.Fatalf("first: err=%v cached=%v calls=%d", err, cached, client.calls)
	}
	if first.Summary == "" || generatedAt != now.Unix() {
		t.Fatalf("first result = %+v generatedAt=%d", first, generatedAt)
	}

	now = now.Add(9 * time.Minute)
	_, cached, cachedAt, err := service.Analyze(context.Background(), "k", payload, false)
	if err != nil || !cached || client.calls != 1 || cachedAt != generatedAt {
		t.Fatalf("cache hit: err=%v cached=%v calls=%d at=%d", err, cached, client.calls, cachedAt)
	}

	now = now.Add(2 * time.Minute)
	_, cached, _, err = service.Analyze(context.Background(), "k", payload, false)
	if err != nil || cached || client.calls != 2 {
		t.Fatalf("expired: err=%v cached=%v calls=%d", err, cached, client.calls)
	}

	_, cached, _, err = service.Analyze(context.Background(), "k", payload, true)
	if err != nil || cached || client.calls != 3 {
		t.Fatalf("refresh: err=%v cached=%v calls=%d", err, cached, client.calls)
	}
}

func TestBuildPromptContainsDataAndReadOnlyRules(t *testing.T) {
	system, user, err := BuildPrompt(map[string]any{"accounts": []map[string]string{{"name": "GLM 主号"}}})
	if err != nil {
		t.Fatalf("BuildPrompt: %v", err)
	}
	if !strings.Contains(system, "只读") || !strings.Contains(system, "必须是单个 JSON 对象") {
		t.Fatalf("system prompt missing constraints: %s", system)
	}
	if !strings.Contains(user, "GLM 主号") || !strings.Contains(user, `"accounts"`) {
		t.Fatalf("user prompt missing payload: %s", user)
	}
}
