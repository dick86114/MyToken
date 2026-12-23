package api

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
)

func TestBadgeFormatMatchesSharedCurrencyContract(t *testing.T) {
	path := filepath.Join("..", "..", "..", "..", "shared", "currency-contracts", "currency-format-v1.json")
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read currency contract: %v", err)
	}
	var contract struct {
		Symbols map[string]string `json:"symbols"`
		Known   struct {
			UnsymbolizedCodes []string `json:"unsymbolizedCodes"`
		} `json:"knownCurrencies"`
		Unknown struct {
			Examples map[string]string `json:"examples"`
		} `json:"unknownCurrency"`
		Vectors []struct {
			Input      *string `json:"input"`
			Normalized string  `json:"normalized"`
			Unknown    bool    `json:"unknown"`
			Kind       string  `json:"kind"`
			Symbol     *string `json:"symbol"`
		} `json:"currencyVectors"`
	}
	if err := json.Unmarshal(data, &contract); err != nil {
		t.Fatalf("decode currency contract: %v", err)
	}

	for code, symbol := range contract.Symbols {
		if got, want := badgeMoney(100, code), symbol+"100.00"; got != want {
			t.Fatalf("badgeMoney(100, %q) = %q, want %q", code, got, want)
		}
	}
	for _, code := range contract.Known.UnsymbolizedCodes {
		if got, want := badgeMoney(100, code), code+" 100.00"; got != want {
			t.Fatalf("badgeMoney(100, %q) = %q, want %q", code, got, want)
		}
	}
	for input, want := range contract.Unknown.Examples {
		amount, err := strconv.ParseFloat(input, 64)
		if err != nil {
			t.Fatalf("parse example %q: %v", input, err)
		}
		if got := badgeMoney(amount, "积分"); got != want {
			t.Fatalf("badgeMoney(%s, 积分) = %q, want %q", input, got, want)
		}
	}
	for _, vector := range contract.Vectors {
		if vector.Input == nil {
			continue
		}
		input := *vector.Input
		trimmed := strings.TrimSpace(input)
		unknown := trimmed != "" && !badgeIsKnownCurrency(trimmed)
		if unknown != vector.Unknown {
			t.Fatalf("unknown(%q) = %v, want %v", input, unknown, vector.Unknown)
		}
		switch vector.Kind {
		case "known-symbol":
			if vector.Symbol == nil {
				t.Fatalf("vector %q missing symbol", input)
			}
			if got, want := badgeMoney(100, input), *vector.Symbol+"100.00"; got != want {
				t.Fatalf("badgeMoney(100, %q) = %q, want %q", input, got, want)
			}
		case "known-code-prefix":
			if got, want := badgeMoney(100, input), vector.Normalized+" 100.00"; got != want {
				t.Fatalf("badgeMoney(100, %q) = %q, want %q", input, got, want)
			}
		case "empty-legacy":
			if got, want := badgeMoney(100, input), "100.00"; got != want {
				t.Fatalf("badgeMoney(100, %q) = %q, want %q", input, got, want)
			}
		}
	}
}
