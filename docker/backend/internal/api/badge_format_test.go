package api

import (
	"net/http"
	"strings"
	"testing"

	"github.com/mytoken/server/internal/model"
)

func TestBadgeMoneyKnownCurrenciesKeepSymbolsAndUnknownUnitsCompact(t *testing.T) {
	cases := []struct {
		name     string
		amount   float64
		currency string
		want     string
	}{
		{"USD", 12.34, "USD", "$12.34"},
		{"USD lowercase", 12.34, "usd", "$12.34"},
		{"CNY", 36.83, "CNY", "¥36.83"},
		{"RMB alias", 5, "RMB", "¥5.00"},
		{"EUR", 7.5, "EUR", "€7.50"},
		{"GBP", 8.25, "GBP", "£8.25"},
		{"GBP lowercase", 8.25, "gbp", "£8.25"},
		{"pound symbol", 8.25, "£", "£8.25"},
		{"JPY", 1200, "JPY", "JP¥1200.00"},
		{"JPY lowercase", 1200, "jpy", "JP¥1200.00"},
		{"HKD", 12.3, "hkd", "HK$12.30"},
		{"yuan sign alias", 12.3, "￥", "¥12.30"},
		{"yuan char alias", 12.3, "元", "¥12.30"},
		{"renminbi alias", 12.3, "人民币", "¥12.30"},
		{"US dollar alias", 12.3, "US$", "$12.30"},
		{"US dollar alias lowercase", 12.3, "us$", "$12.30"},
		{"AUD ISO code", 100, "aud", "AUD 100.00"},
		{"CAD ISO code", 100, "CAD", "CAD 100.00"},
		{"CHF ISO code", 100, "CHF", "CHF 100.00"},
		{"SGD ISO code", 100, "SGD", "SGD 100.00"},
		{"unit alias", 12.3, "单位", "单位 12.30"},
		{"empty unit keeps legacy number", 12.34, "", "12.34"},
		{"unknown credit", 3800, "积分", "3.8k"},
		{"unknown credit decimal", 1500, "积分", "1.5k"},
		{"unknown credit millions", 1500000, "积分", "1.5M"},
		{"unknown credit billions", 2500000000, "积分", "2.5B"},
		{"unknown credit trillions", 2500000000000, "积分", "2.5T"},
		{"unknown comma value", 12.34, "credits", "12.34"},
		{"unknown under one", 0.5, "积分", "0.5"},
		{"unknown tiny rounds to zero", 0.004, "积分", "0"},
		{"unknown tiny half rounds up", 0.005, "积分", "0.01"},
		{"unknown zero", 0, "积分", "0"},
		{"unknown negative tiny rounds to zero", -0.001, "积分", "0"},
		{"unknown negative half rounds up", -0.005, "积分", "-0.01"},
		{"unknown negative compact", -1500, "积分", "-1.5k"},
		{"compact promotes at 999.95", 999.95, "积分", "1k"},
		{"compact promotes at 999.99", 999.99, "积分", "1k"},
		{"compact keeps 999.94", 999.94, "积分", "999.94"},
		{"compact promotes 999950 to M", 999950, "积分", "1M"},
		{"compact promotes 999999999 to B", 999999999, "积分", "1B"},
		{"compact promotes 999949000000 to 999.9B", 999949000000, "积分", "999.9B"},
		{"compact promotes 999950000000 to T", 999950000000, "积分", "1T"},
		{"compact promotes 1000B to T", 1000000000000, "积分", "1T"},
		{"compact trims whole tenths", 10000, "积分", "10k"},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			if got := badgeMoney(testCase.amount, testCase.currency); got != testCase.want {
				t.Fatalf("badgeMoney(%v, %q) = %q, want %q", testCase.amount, testCase.currency, got, testCase.want)
			}
		})
	}
}

func TestBadgeSVGCompactsUnknownCreditUnits(t *testing.T) {
	env := newTestEnvWithOptions(t, false, false, func(deps *Deps) {
		deps.EmbedPolicy = &EmbedPolicy{
			Enabled:          true,
			ForceHideBalance: false,
			FrameAncestors:   "'self'",
		}
	})
	seedPublicAccount(t, env, "cred-grsai", "Grsai 主号", "grsai", model.HealthNormal, "",
		publicBalanceMetric("balance", "剩余积分", 3800, "积分"))
	seedPublicAccount(t, env, "cred-usd", "USD 账户", "newAPI", model.HealthNormal, "",
		publicBalanceMetric("balance", "余额", 12.34, "USD"))

	creditBadge := env.do(http.MethodGet, "/badge/cred-grsai.svg", nil, nil)
	if creditBadge.Code != http.StatusOK {
		t.Fatalf("credit badge = %d, body = %s", creditBadge.Code, creditBadge.Body.String())
	}
	body := creditBadge.Body.String()
	if !strings.Contains(body, ">3.8k<") {
		t.Fatalf("credit badge missing compact 3.8k: %s", body)
	}
	for _, forbidden := range []string{"3800.00", "积分"} {
		if strings.Contains(body, forbidden) {
			t.Fatalf("credit badge leaked legacy format %q: %s", forbidden, body)
		}
	}
	usdBadge := env.do(http.MethodGet, "/badge/cred-usd.svg", nil, nil)
	if usdBadge.Code != http.StatusOK || !strings.Contains(usdBadge.Body.String(), "$12.34") {
		t.Fatalf("USD badge formatting changed: %d %s", usdBadge.Code, usdBadge.Body.String())
	}
}
