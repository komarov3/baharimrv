package config_test

import (
	"encoding/base64"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"testing"

	"github.com/baharilink/baharimrv/internal/config"
	"github.com/gin-gonic/gin"
)

// Load() reads the process environment, so every case below states the whole
// production guard set explicitly: a value left over in a developer shell must
// never decide whether a guard fired. t.Setenv restores the environment when
// the case ends.
func production(t *testing.T, overrides ...string) {
	t.Helper()
	fixtureKEK := base64.StdEncoding.EncodeToString(make([]byte, 32))
	base := [][2]string{
		{"APP_ENV", "production"},
		{"CHAIN_MODE", "iota"},
		{"SEED_DEMO_DATA", "false"},
		{"DATABASE_URL", "postgresql://baharimrv:fixture@db.example.test:5432/baharimrv?sslmode=require"},
		{"KMS_KEK", fixtureKEK},
		{"CORS_ORIGINS", "https://app.example.test"},
		{"PUBLIC_BASE_URL", "https://api.example.test"},
		{"WEB_APP_BASE_URL", "https://app.example.test"},
		{"OIDC_SIGNING_PRIVATE_KEY", "fixture-not-a-pem"},
		{"OIDC_SIGNING_KID", "fixture-kid"},
		{"PAYMENT_MODE", "live"},
		{"MPESA_ENVIRONMENT", ""},
		{"MPESA_CALLBACK_URL", ""},
		{"MPESA_B2C_RESULT_URL", ""},
		{"MPESA_B2C_TIMEOUT_URL", ""},
		{"STRIPE_CHECKOUT_SUCCESS_URL", ""},
		{"STRIPE_CHECKOUT_CANCEL_URL", ""},
		{"STRIPE_CONNECT_REFRESH_URL", ""},
		{"STRIPE_CONNECT_RETURN_URL", ""},
	}
	for _, kv := range base {
		t.Setenv(kv[0], kv[1])
	}
	for _, pair := range overrides {
		parts := strings.SplitN(pair, "=", 2)
		t.Setenv(parts[0], parts[1])
	}
}

func TestProductionRefusesAnyPaymentModeButLive(t *testing.T) {
	for _, mode := range []string{"", "sandbox", "integrated", "unavailable", "Live"} {
		production(t, "PAYMENT_MODE="+mode)
		cfg, err := config.Load()
		if err == nil {
			t.Fatalf("PAYMENT_MODE=%q booted; production must require live", mode)
		}
		if got, want := err.Error(), "production requires PAYMENT_MODE=live"; got != want {
			t.Fatalf("PAYMENT_MODE=%q error = %q, want %q", mode, got, want)
		}
		if cfg.PaymentMode != "" {
			t.Fatalf("PAYMENT_MODE=%q returned a Config with PaymentMode %q alongside the error", mode, cfg.PaymentMode)
		}
	}
}

// The payment guard sits ahead of the PUBLIC_BASE_URL and OIDC checks in Load,
// so a misconfigured deployment fails for the payment reason first. Pinning the
// order is what keeps "production refuses sandbox payments" true rather than
// merely true-in-a-vacuum: it still fires when the rest of the environment is
// wrong in two other ways.
func TestPaymentGuardPrecedesTheHTTPSAndOIDCGuards(t *testing.T) {
	production(t, "PAYMENT_MODE=", "PUBLIC_BASE_URL=http://api.example.test", "OIDC_SIGNING_PRIVATE_KEY=", "OIDC_SIGNING_KID=")
	if _, err := config.Load(); err == nil || err.Error() != "production requires PAYMENT_MODE=live" {
		t.Fatalf("err = %v, want the payment guard to fire first", err)
	}
	production(t, "PUBLIC_BASE_URL=http://api.example.test")
	if _, err := config.Load(); err == nil || err.Error() != "production PUBLIC_BASE_URL must be HTTPS" {
		t.Fatalf("err = %v, want the HTTPS guard once payments are live", err)
	}
	production(t, "OIDC_SIGNING_PRIVATE_KEY=", "OIDC_SIGNING_KID=")
	if _, err := config.Load(); err == nil || err.Error() != "production OIDC signing key and kid are required" {
		t.Fatalf("err = %v, want the OIDC guard once payments and HTTPS pass", err)
	}
}

// config.go infers production for MPESA_ENVIRONMENT only while the variable is
// absent-or-empty, so an operator who pins sandbox keeps the sandbox Daraja
// host on a live deployment. Both halves of that asymmetry are the contract.
func TestMpesaEnvironmentIsInferredOnlyWhenNotPinned(t *testing.T) {
	for _, tc := range []struct{ set, want string }{
		{"", "production"},
		{"production", "production"},
		{"sandbox", "sandbox"},
		{"SANDBOX", "SANDBOX"},
	} {
		production(t, "MPESA_ENVIRONMENT="+tc.set)
		cfg, err := config.Load()
		if err != nil {
			t.Fatalf("MPESA_ENVIRONMENT=%q: unexpected error %v", tc.set, err)
		}
		if cfg.MpesaEnvironment != tc.want {
			t.Fatalf("MPESA_ENVIRONMENT=%q -> %q, want %q", tc.set, cfg.MpesaEnvironment, tc.want)
		}
	}
}

func TestSandboxDefaultsLeaveEveryPaymentCredentialEmpty(t *testing.T) {
	for _, key := range []string{
		"APP_ENV", "PAYMENT_MODE", "MPESA_ENVIRONMENT", "MPESA_BASE_URL", "MPESA_CONSUMER_KEY",
		"MPESA_CONSUMER_SECRET", "MPESA_SHORTCODE", "MPESA_PASSKEY", "MPESA_CALLBACK_URL",
		"STRIPE_BASE_URL", "STRIPE_SECRET_KEY", "STRIPE_WEBHOOK_SECRET",
	} {
		t.Setenv(key, "")
	}
	cfg, err := config.Load()
	if err != nil {
		t.Fatalf("development Load must not need payment configuration: %v", err)
	}
	if cfg.PaymentMode != "sandbox" {
		t.Fatalf("PaymentMode = %q, want the sandbox default", cfg.PaymentMode)
	}
	if cfg.MpesaEnvironment != "sandbox" {
		t.Fatalf("MpesaEnvironment = %q, want the sandbox default outside production", cfg.MpesaEnvironment)
	}
	if cfg.MpesaConsumerKey != "" || cfg.MpesaConsumerSecret != "" || cfg.StripeSecretKey != "" {
		t.Fatal("an unset credential must stay empty rather than gain a placeholder")
	}
}

func TestProviderCallbackURLsDeriveFromTheConfiguredBases(t *testing.T) {
	production(t)
	cfg, err := config.Load()
	if err != nil {
		t.Fatalf("production Load: %v", err)
	}
	want := [][2]string{
		{cfg.MpesaSTKCallbackURL, "https://api.example.test/api/v1/webhooks/mpesa/stk"},
		{cfg.MpesaB2CResultURL, "https://api.example.test/api/v1/webhooks/mpesa/b2c/result"},
		{cfg.MpesaB2CTimeoutURL, "https://api.example.test/api/v1/webhooks/mpesa/b2c/timeout"},
		{cfg.StripeCheckoutSuccessURL, "https://app.example.test/app/credits?payment=success"},
		{cfg.StripeCheckoutCancelURL, "https://app.example.test/app/credits?payment=cancelled"},
		{cfg.StripeConnectRefreshURL, "https://app.example.test/app/wallet?stripe=refresh"},
		{cfg.StripeConnectReturnURL, "https://app.example.test/app/wallet?stripe=return"},
	}
	for _, pair := range want {
		if pair[0] != pair[1] {
			t.Fatalf("derived callback = %q, want %q", pair[0], pair[1])
		}
	}
	// WEB_APP_BASE_URL drives the Stripe returns only; the Daraja callbacks stay
	// on the API origin because that is where the webhook routes are mounted.
	production(t, "WEB_APP_BASE_URL=https://credits.example.test/")
	cfg, err = config.Load()
	if err != nil {
		t.Fatalf("production Load with a separate web app origin: %v", err)
	}
	if cfg.StripeCheckoutSuccessURL != "https://credits.example.test/app/credits?payment=success" {
		t.Fatalf("Stripe success URL = %q, want it built from WEB_APP_BASE_URL", cfg.StripeCheckoutSuccessURL)
	}
	if cfg.MpesaSTKCallbackURL != "https://api.example.test/api/v1/webhooks/mpesa/stk" {
		t.Fatalf("STK callback = %q, want it built from PUBLIC_BASE_URL", cfg.MpesaSTKCallbackURL)
	}
}

// A trailing slash on PUBLIC_BASE_URL is an easy copy-paste, and the Daraja
// callbacks used to be built from the untrimmed value. The second half of this
// case measures what the router itself does with the resulting double slash, so
// the reason for the trim is an observation rather than a guess.
func TestTrailingSlashOnPublicBaseURLKeepsOneSlashBeforeThePath(t *testing.T) {
	production(t, "PUBLIC_BASE_URL=https://api.example.test/")
	cfg, err := config.Load()
	if err != nil {
		t.Fatalf("production Load with a trailing slash: %v", err)
	}
	for _, pair := range [][2]string{
		{cfg.MpesaSTKCallbackURL, "https://api.example.test/api/v1/webhooks/mpesa/stk"},
		{cfg.MpesaB2CResultURL, "https://api.example.test/api/v1/webhooks/mpesa/b2c/result"},
		{cfg.MpesaB2CTimeoutURL, "https://api.example.test/api/v1/webhooks/mpesa/b2c/timeout"},
		{cfg.PublicBaseURL, "https://api.example.test"},
		{cfg.OIDCIssuer, "https://api.example.test"},
	} {
		if pair[0] != pair[1] {
			t.Fatalf("derived URL = %q, want %q", pair[0], pair[1])
		}
	}
	gin.SetMode(gin.TestMode)
	engine := gin.New()
	v1 := engine.Group("/api/v1")
	v1.POST("/webhooks/mpesa/stk", func(c *gin.Context) { c.String(http.StatusOK, "routed") })
	for _, tc := range []struct {
		path string
		want int
	}{
		{"/api/v1/webhooks/mpesa/stk", http.StatusOK},
		{"/api/v1//webhooks/mpesa/stk", http.StatusNotFound},
	} {
		rec := httptest.NewRecorder()
		engine.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, tc.path, strings.NewReader("{}")))
		if rec.Code != tc.want {
			t.Fatalf("POST %s -> %d, want %d", tc.path, rec.Code, tc.want)
		}
	}
}

// .env.example is the only place these names are explained to whoever deploys
// this, so a payment variable that config.go reads and the example file omits is
// an undocumented production dependency. Both directions are checked: an
// example file that keeps a name config.go no longer reads is stale advice.
func TestEnvExampleDocumentsEveryPaymentVariable(t *testing.T) {
	source, err := os.ReadFile("config.go")
	if err != nil {
		t.Fatalf("read config.go: %v", err)
	}
	example, err := os.ReadFile(filepath.Join("..", "..", ".env.example"))
	if err != nil {
		t.Fatalf("read backend/.env.example: %v", err)
	}
	names := map[string]bool{}
	for _, match := range regexp.MustCompile(`"(MPESA|STRIPE)_[A-Z0-9_]+"`).FindAllStringSubmatch(string(source), -1) {
		names[strings.Trim(match[0], `"`)] = true
	}
	if !regexp.MustCompile(`"PAYMENT_MODE"`).MatchString(string(source)) {
		t.Fatal("config.go no longer reads PAYMENT_MODE; this test and .env.example both need revisiting")
	}
	names["PAYMENT_MODE"] = true
	if len(names) < 28 {
		t.Fatalf("found %d payment variables in config.go, want at least the 28 documented", len(names))
	}
	documented := map[string]bool{}
	for _, line := range strings.Split(string(example), "\n") {
		if match := regexp.MustCompile(`^([A-Z0-9_]+)=`).FindStringSubmatch(line); match != nil {
			documented[match[1]] = true
		}
	}
	var missing []string
	for name := range names {
		if !documented[name] {
			missing = append(missing, name)
		}
	}
	if len(missing) > 0 {
		sort.Strings(missing)
		t.Fatalf(".env.example does not assign %d payment variables read by config.go: %s",
			len(missing), strings.Join(missing, ", "))
	}
	var stale []string
	for name := range documented {
		if (strings.HasPrefix(name, "MPESA_") || strings.HasPrefix(name, "STRIPE_")) && !names[name] {
			stale = append(stale, name)
		}
	}
	if len(stale) > 0 {
		sort.Strings(stale)
		t.Fatalf(".env.example documents %d payment variables config.go does not read: %s",
			len(stale), strings.Join(stale, ", "))
	}
	t.Logf("%d payment variables in config.go, all assigned in .env.example", len(names))
}

// The example file ships placeholders; a real key anywhere in it is a leak.
func TestEnvExampleCarriesNoLivePaymentCredentials(t *testing.T) {
	example, err := os.ReadFile(filepath.Join("..", "..", ".env.example"))
	if err != nil {
		t.Fatalf("read backend/.env.example: %v", err)
	}
	prefixes := []string{"sk_live_", "rk_live_", "whsec_live_", "AIza", "ssh-rsa ", "BEGIN RSA PRIVATE KEY"}
	for _, line := range strings.Split(string(example), "\n") {
		trimmed := strings.TrimSpace(line)
		if strings.HasPrefix(trimmed, "#") || !strings.Contains(trimmed, "=") {
			continue
		}
		value := strings.SplitN(trimmed, "=", 2)[1]
		for _, prefix := range prefixes {
			if strings.Contains(value, prefix) {
				t.Errorf("%s assigns a value containing %q", strings.SplitN(trimmed, "=", 2)[0], prefix)
			}
		}
	}
}
