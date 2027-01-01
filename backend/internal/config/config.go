package config

import (
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"net/url"
	"os"
	"strconv"
	"strings"
	"time"
)

type Config struct {
	Environment        string
	Port               string
	DatabaseURL        string
	CORSOrigins        []string
	PublicBaseURL      string
	SessionTTL         time.Duration
	RefreshTTL         time.Duration
	KMSKEK             []byte
	ChainMode          string
	IOTANetwork        string
	IOTARPCURL         string
	IOTAExecutorURL    string
	IOTAExecutorAPIKey string
	IOTAPackageID      string
	SatelliteMode      string
	SatelliteProvider  string
	S2WorkerURL        string
	S2WorkerToken      string
	// SatelliteTilesRoot is the shared filesystem the s2-worker writes rendered
	// PNGs into. Empty disables tile advertisement: the overlay omits
	// tileBaseUrl and the proxy answers 410 for every tile request.
	SatelliteTilesRoot string
	RegistryMode       string
	PaymentMode        string

	// M-Pesa (Safaricom Daraja) payment and B2C payout credentials. Secrets come
	// from environment only and are never committed or returned by any API.
	MpesaEnvironment           string
	MpesaBaseURL               string
	MpesaConsumerKey           string
	MpesaConsumerSecret        string
	MpesaShortCode             string
	MpesaPassKey               string
	MpesaTransactionType       string
	MpesaPartyB                string
	MpesaSTKCallbackURL        string
	MpesaB2CShortCode          string
	MpesaB2CInitiatorName      string
	MpesaB2CSecurityCredential string
	MpesaB2CInitiatorPassword  string
	MpesaB2CCertPEM            string
	MpesaB2CCertPath           string
	MpesaB2CCommandID          string
	MpesaB2CResultURL          string
	MpesaB2CTimeoutURL         string

	// Stripe international card checkout, webhooks and Connect Express payouts.
	StripeBaseURL            string
	StripeSecretKey          string
	StripePublishableKey     string
	StripeWebhookSecret      string
	StripeCheckoutSuccessURL string
	StripeCheckoutCancelURL  string
	StripeConnectRefreshURL  string
	StripeConnectReturnURL   string
	StripeConnectCountry     string

	EvidenceRoot string
	// EvidenceRetention is how long a stored evidence object survives without a row
	// pointing at it. It has to stay above the gap between an upload landing on disk
	// and its row committing, or the sweep deletes a photo mid-request.
	EvidenceRetention time.Duration
	// EvidencePruneInterval is how often the sweep walks the evidence root.
	EvidencePruneInterval time.Duration
	// SatelliteTileRetention is how long a scene keeps its rendered tiles after the
	// project's active summary stops naming it. Tiles are derived pixels the worker
	// repaints, so this only bounds wasted disk.
	SatelliteTileRetention time.Duration
	// ExportsRoot holds rendered admin CSV artefacts until their download window closes.
	ExportsRoot        string
	RevocationInterval time.Duration
	IOTAExplorerURL    string
	// Gas station: monitors sponsor wallet and auto-faucets when low
	IOTASponsorAddress  string
	IOTAGasThreshold    uint64
	GasExecutorURL      string
	OIDCIssuer          string
	OIDCSigningKeyPEM   string
	OIDCSigningKeyID    string
	FederationClients   map[string]string
	AuthRatePerMinute   int
	PublicRatePerMinute int
	MaxRequestBytes     int64
	SeedDemoData        bool
	DemoSeedPassword    string

	// Jahazi cross-platform integration
	JahaziEnabled       bool
	JahaziWebhookURL    string
	JahaziWebhookSecret string

	// BahariLink hub for cross-platform identity caching.
	BahariLinkHubURL string
	BahariLinkAPIKey string
}

func Load() (Config, error) {
	environment := value("APP_ENV", "development")
	chainMode := value("CHAIN_MODE", "sandbox")
	if environment == "production" && chainMode != "iota" {
		return Config{}, fmt.Errorf("production requires CHAIN_MODE=iota")
	}
	if environment == "production" && boolean("SEED_DEMO_DATA", false) {
		return Config{}, fmt.Errorf("demo seeding is forbidden in production")
	}
	databaseURL := value("DATABASE_URL", "file:baharimrv-local.db?_busy_timeout=5000&_journal_mode=WAL")
	if environment == "production" {
		if !strings.HasPrefix(databaseURL, "postgres://") && !strings.HasPrefix(databaseURL, "postgresql://") {
			return Config{}, fmt.Errorf("production DATABASE_URL must use PostgreSQL")
		}
		if strings.Contains(databaseURL, "sslmode=disable") {
			return Config{}, fmt.Errorf("production PostgreSQL SSL cannot be disabled")
		}
	}
	kekText := os.Getenv("KMS_KEK")
	var kek []byte
	var err error
	if kekText != "" {
		kek, err = base64.StdEncoding.DecodeString(kekText)
		if err != nil || len(kek) != 32 {
			return Config{}, fmt.Errorf("KMS_KEK must be a base64-encoded 32-byte key-encryption key")
		}
	} else if environment == "production" {
		return Config{}, fmt.Errorf("KMS_KEK is required in production")
	} else {
		kek = make([]byte, 32)
		if _, err = rand.Read(kek); err != nil {
			return Config{}, fmt.Errorf("generate development KEK: %w", err)
		}
	}
	origins := split(value("CORS_ORIGINS", "http://localhost:3000"))
	for _, origin := range origins {
		if origin == "*" {
			return Config{}, fmt.Errorf("wildcard CORS origins are forbidden")
		}
	}
	// Trimmed because the Daraja callback defaults below concatenate this value
	// with a path, and gin does not route the double slash a trailing slash
	// would leave behind.
	publicURL := strings.TrimRight(value("PUBLIC_BASE_URL", "http://localhost:8080"), "/")
	paymentMode := value("PAYMENT_MODE", "sandbox")
	if environment == "production" {
		if paymentMode != "live" {
			return Config{}, fmt.Errorf("production requires PAYMENT_MODE=live")
		}
	}
	mpesaEnv := value("MPESA_ENVIRONMENT", "sandbox")
	if environment == "production" && os.Getenv("MPESA_ENVIRONMENT") == "" {
		mpesaEnv = "production"
	}
	webAppURL := strings.TrimRight(value("WEB_APP_BASE_URL", publicURL), "/")
	if environment == "production" {
		parsed, parseErr := url.Parse(publicURL)
		if parseErr != nil || parsed.Scheme != "https" {
			return Config{}, fmt.Errorf("production PUBLIC_BASE_URL must be HTTPS")
		}
		if len(origins) == 0 {
			return Config{}, fmt.Errorf("production CORS_ORIGINS is required")
		}
		if os.Getenv("OIDC_SIGNING_PRIVATE_KEY") == "" || os.Getenv("OIDC_SIGNING_KID") == "" {
			return Config{}, fmt.Errorf("production OIDC signing key and kid are required")
		}
	}
	if boolean("SEED_DEMO_DATA", false) && os.Getenv("DEMO_SEED_PASSWORD") == "" {
		return Config{}, fmt.Errorf("DEMO_SEED_PASSWORD is required when demo seeding is enabled")
	}
	return Config{
		Environment:        environment,
		Port:               value("PORT", "8080"),
		DatabaseURL:        databaseURL,
		CORSOrigins:        origins,
		PublicBaseURL:      strings.TrimRight(publicURL, "/"),
		SessionTTL:         duration("SESSION_TTL", 5*time.Hour),
		RefreshTTL:         duration("REFRESH_TTL", 7*24*time.Hour),
		KMSKEK:             kek,
		ChainMode:          chainMode,
		IOTANetwork:        value("IOTA_NETWORK", "testnet"),
		IOTARPCURL:         value("IOTA_RPC_URL", "https://api.testnet.iota.cafe"),
		IOTAExecutorURL:    os.Getenv("IOTA_EXECUTOR_URL"),
		IOTAExecutorAPIKey: os.Getenv("IOTA_EXECUTOR_API_KEY"),
		IOTAPackageID:      os.Getenv("IOTA_PACKAGE_ID"),
		SatelliteMode:      value("SATELLITE_MODE", "sandbox"),
		// An empty worker URL is not a boot failure: a live deployment with no
		// imagery answers `unavailable`, which is honest, while answering a
		// synthetic figure would not be.
		SatelliteProvider:  value("SATELLITE_PROVIDER", "sandbox"),
		S2WorkerURL:        os.Getenv("S2_WORKER_URL"),
		S2WorkerToken:      os.Getenv("S2_WORKER_TOKEN"),
		SatelliteTilesRoot: os.Getenv("SATELLITE_TILES_ROOT"),
		RegistryMode:       value("REGISTRY_MODE", "sandbox"),
		PaymentMode:        paymentMode,

		MpesaEnvironment:           mpesaEnv,
		MpesaBaseURL:               os.Getenv("MPESA_BASE_URL"),
		MpesaConsumerKey:           os.Getenv("MPESA_CONSUMER_KEY"),
		MpesaConsumerSecret:        os.Getenv("MPESA_CONSUMER_SECRET"),
		MpesaShortCode:             os.Getenv("MPESA_SHORTCODE"),
		MpesaPassKey:               os.Getenv("MPESA_PASSKEY"),
		MpesaTransactionType:       value("MPESA_TRANSACTION_TYPE", "CustomerPayBillOnline"),
		MpesaPartyB:                os.Getenv("MPESA_PARTY_B"),
		MpesaSTKCallbackURL:        value("MPESA_CALLBACK_URL", publicURL+"/api/v1/webhooks/mpesa/stk"),
		MpesaB2CShortCode:          os.Getenv("MPESA_B2C_SHORTCODE"),
		MpesaB2CInitiatorName:      os.Getenv("MPESA_B2C_INITIATOR_NAME"),
		MpesaB2CSecurityCredential: os.Getenv("MPESA_B2C_SECURITY_CREDENTIAL"),
		MpesaB2CInitiatorPassword:  os.Getenv("MPESA_B2C_INITIATOR_PASSWORD"),
		MpesaB2CCertPEM:            os.Getenv("MPESA_B2C_PUBLIC_CERT_PEM"),
		MpesaB2CCertPath:           os.Getenv("MPESA_B2C_PUBLIC_CERT_PATH"),
		MpesaB2CCommandID:          value("MPESA_B2C_COMMAND_ID", "BusinessPayment"),
		MpesaB2CResultURL:          value("MPESA_B2C_RESULT_URL", publicURL+"/api/v1/webhooks/mpesa/b2c/result"),
		MpesaB2CTimeoutURL:         value("MPESA_B2C_TIMEOUT_URL", publicURL+"/api/v1/webhooks/mpesa/b2c/timeout"),

		StripeBaseURL:            os.Getenv("STRIPE_BASE_URL"),
		StripeSecretKey:          os.Getenv("STRIPE_SECRET_KEY"),
		StripePublishableKey:     os.Getenv("STRIPE_PUBLISHABLE_KEY"),
		StripeWebhookSecret:      os.Getenv("STRIPE_WEBHOOK_SECRET"),
		StripeCheckoutSuccessURL: value("STRIPE_CHECKOUT_SUCCESS_URL", webAppURL+"/app/credits?payment=success"),
		StripeCheckoutCancelURL:  value("STRIPE_CHECKOUT_CANCEL_URL", webAppURL+"/app/credits?payment=cancelled"),
		StripeConnectRefreshURL:  value("STRIPE_CONNECT_REFRESH_URL", webAppURL+"/app/wallet?stripe=refresh"),
		StripeConnectReturnURL:   value("STRIPE_CONNECT_RETURN_URL", webAppURL+"/app/wallet?stripe=return"),
		StripeConnectCountry:     value("STRIPE_CONNECT_COUNTRY", "US"),

		EvidenceRoot:           value("EVIDENCE_ROOT", "data/evidence"),
		EvidenceRetention:      duration("EVIDENCE_RETENTION", 24*time.Hour),
		EvidencePruneInterval:  duration("EVIDENCE_PRUNE_INTERVAL", 6*time.Hour),
		SatelliteTileRetention: duration("SATELLITE_TILE_RETENTION", 30*24*time.Hour),
		ExportsRoot:            value("EXPORTS_ROOT", "data/exports"),
		RevocationInterval:     duration("REVOCATION_INTERVAL", 15*time.Minute),
		IOTAExplorerURL:        os.Getenv("IOTA_EXPLORER_URL"),
		IOTASponsorAddress:     os.Getenv("IOTA_SPONSOR_ADDRESS"),
		IOTAGasThreshold:       uint64Value("IOTA_GAS_THRESHOLD", 100000000),
		GasExecutorURL:         os.Getenv("GAS_EXECUTOR_URL"),
		OIDCIssuer:             value("OIDC_ISSUER", strings.TrimRight(publicURL, "/")),
		OIDCSigningKeyPEM:      os.Getenv("OIDC_SIGNING_PRIVATE_KEY"),
		OIDCSigningKeyID:       value("OIDC_SIGNING_KID", "baharimrv-local-development"),
		FederationClients:      federationClients(os.Getenv("FEDERATION_CLIENTS")),
		AuthRatePerMinute:      integer("AUTH_RATE_PER_MINUTE", 10),
		PublicRatePerMinute:    integer("PUBLIC_RATE_PER_MINUTE", 30),
		MaxRequestBytes:        int64(integer("MAX_REQUEST_BYTES", 2*1024*1024)),
		SeedDemoData:           boolean("SEED_DEMO_DATA", false),
		DemoSeedPassword:       os.Getenv("DEMO_SEED_PASSWORD"),
		JahaziEnabled:          boolean("JAHAZI_ENABLED", false),
		JahaziWebhookURL:       value("JAHAZI_WEBHOOK_URL", ""),
		JahaziWebhookSecret:    os.Getenv("JAHAZI_WEBHOOK_SECRET"),
		BahariLinkHubURL:       os.Getenv("BAHARILINK_HUB_URL"),
		BahariLinkAPIKey:       os.Getenv("BAHARILINK_API_KEY"),
	}, nil
}

func value(key, fallback string) string {
	if current := os.Getenv(key); current != "" {
		return current
	}
	return fallback
}

func boolean(key string, fallback bool) bool {
	current := os.Getenv(key)
	if current == "" {
		return fallback
	}
	parsed, err := strconv.ParseBool(current)
	return err == nil && parsed
}

func integer(key string, fallback int) int {
	current, err := strconv.Atoi(os.Getenv(key))
	if err != nil || current <= 0 {
		return fallback
	}
	return current
}

func duration(key string, fallback time.Duration) time.Duration {
	current, err := time.ParseDuration(os.Getenv(key))
	if err != nil || current <= 0 {
		return fallback
	}
	return current
}

func split(current string) []string {
	var values []string
	for _, item := range strings.Split(current, ",") {
		if item = strings.TrimSpace(item); item != "" {
			values = append(values, item)
		}
	}
	return values
}

func federationClients(current string) map[string]string {
	clients := make(map[string]string)
	for _, item := range split(current) {
		parts := strings.SplitN(item, "=", 2)
		if len(parts) == 2 && strings.HasPrefix(parts[0], "https://") && parts[1] != "" {
			clients[strings.TrimRight(parts[0], "/")] = parts[1]
		}
	}
	return clients
}

func uint64Value(key string, fallback uint64) uint64 {
	v := os.Getenv(key)
	if v == "" {
		return fallback
	}
	n, err := strconv.ParseUint(v, 10, 64)
	if err != nil {
		return fallback
	}
	return n
}
