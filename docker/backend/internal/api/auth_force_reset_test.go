package api

import (
	"bytes"
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"golang.org/x/crypto/bcrypt"
)

func TestForceResetPasswordEnforcesPasswordPolicy(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	key := bytes.Repeat([]byte{0x44}, 32)

	cases := []struct {
		name     string
		password string
		wantErr  error
		message  string
	}{
		{"too short", "short", ErrPasswordTooShort, "at least 8 characters"},
		{"too long", strings.Repeat("a", maxPasswordBytes+1), ErrPasswordTooLong, "at most 72 bytes"},
	}
	for _, testCase := range cases {
		t.Run(testCase.name, func(t *testing.T) {
			_, err := NewAuth(env.store, key, testCase.password,
				WithBcryptCost(bcrypt.MinCost),
				WithClock(func() time.Time { return env.now }),
				WithForceResetPassword(true),
			)
			if err == nil {
				t.Fatal("NewAuth accepted a policy-violating force-reset password")
			}
			if !errors.Is(err, testCase.wantErr) {
				t.Fatalf("error = %v, want %v", err, testCase.wantErr)
			}
			if !strings.Contains(err.Error(), "MYTOKEN_FORCE_RESET_PASSWORD") || !strings.Contains(err.Error(), testCase.message) {
				t.Fatalf("error message is not explicit: %v", err)
			}
			if strings.Contains(err.Error(), testCase.password) {
				t.Fatal("error message leaked the plaintext password")
			}
		})
	}

	// The failed force resets must not have changed the stored password.
	if _, err := env.auth.Login(context.Background(), "admin", testPassword, "198.51.100.1"); err != nil {
		t.Fatalf("original admin password no longer works after rejected force reset: %v", err)
	}

	// A valid force-reset password still overrides the stored hash.
	if _, err := NewAuth(env.store, key, newTestPassword,
		WithBcryptCost(bcrypt.MinCost),
		WithClock(func() time.Time { return env.now }),
		WithForceResetPassword(true),
	); err != nil {
		t.Fatalf("NewAuth valid force reset: %v", err)
	}
	fresh, err := NewAuth(env.store, key, "", WithBcryptCost(bcrypt.MinCost), WithClock(func() time.Time { return env.now }))
	if err != nil {
		t.Fatalf("NewAuth reopen: %v", err)
	}
	if _, err := fresh.Login(context.Background(), "admin", newTestPassword, "198.51.100.2"); err != nil {
		t.Fatalf("new forced-reset password login: %v", err)
	}
	if _, err := fresh.Login(context.Background(), "admin", testPassword, "198.51.100.3"); !errors.Is(err, ErrInvalidCredentials) {
		t.Fatalf("old password after force reset error = %v, want invalid credentials", err)
	}
}

func TestForceResetFalseKeepsStoredPasswordEvenForWeakEnvValue(t *testing.T) {
	env := newTestEnv(t)
	env.setupAdmin()
	key := bytes.Repeat([]byte{0x44}, 32)
	auth, err := NewAuth(env.store, key, "short",
		WithBcryptCost(bcrypt.MinCost),
		WithClock(func() time.Time { return env.now }),
	)
	if err != nil {
		t.Fatalf("NewAuth with weak env value and forceReset=false: %v", err)
	}
	if _, err := auth.Login(context.Background(), "admin", testPassword, "198.51.100.4"); err != nil {
		t.Fatalf("stored password changed without force reset: %v", err)
	}
}
