// Package payments implements live payment and payout rails for M-Pesa (Safaricom
// Daraja) and Stripe (Checkout, webhooks and Connect Express transfers). All
// secrets are supplied through configuration and money uses decimal strings.
package payments

import (
	"context"
	"errors"
	"net/http"
	"time"
)

const (
	RailMpesa  = "mpesa"
	RailStripe = "stripe"
)

var ErrTransport = errors.New("payment provider transport error")

type MpesaConfig struct {
	Environment           string
	BaseURL               string
	ConsumerKey           string
	ConsumerSecret        string
	ShortCode             string
	PassKey               string
	TransactionType       string
	PartyB                string
	CallbackURL           string
	B2CShortCode          string
	B2CInitiatorName      string
	B2CSecurityCredential string
	B2CInitiatorPassword  string
	B2CCertPEM            string
	B2CCommandID          string
	B2CResultURL          string
	B2CTimeoutURL         string
}

type StripeConfig struct {
	BaseURL               string
	SecretKey             string
	PublishableKey        string
	WebhookSecret         string
	CheckoutSuccessURL    string
	CheckoutCancelURL     string
	ConnectRefreshURL     string
	ConnectReturnURL      string
	DefaultConnectCountry string
}

type Config struct {
	Mpesa  MpesaConfig
	Stripe StripeConfig
}

type Capabilities struct {
	MpesaSTK      bool `json:"mpesaSTK"`
	MpesaB2C      bool `json:"mpesaB2C"`
	StripeCharges bool `json:"stripeCharges"`
	StripeConnect bool `json:"stripeConnect"`
}

type ChargeRequest struct {
	OrderID        string
	Amount         string
	Currency       string
	CustomerPhone  string
	CustomerEmail  string
	Description    string
	Reference      string
	ReturnURL      string
	CancelURL      string
	IdempotencyKey string
}

type ChargeInitiation struct {
	Provider          string
	ProviderReference string
	ProviderRefAlt    string
	PaymentIntentID   string
	CheckoutURL       string
	Status            string
}

type ChargeStatus struct {
	Status          string
	ProviderReceipt string
	FailureReason   string
	AmountMinor     int64
	Currency        string
	HasAmount       bool
}

type PayoutRequest struct {
	WithdrawalID    string
	Amount          string
	Currency        string
	PhoneNumber     string
	StripeAccountID string
	Remarks         string
	IdempotencyKey  string
}

type PayoutInitiation struct {
	ProviderReference string
	ProviderRefAlt    string
	Status            string
}

type PayoutStatus struct {
	Status          string
	ProviderReceipt string
	FailureReason   string
}

type ConnectAccountStatus struct {
	DetailsSubmitted bool
	PayoutsEnabled   bool
}

type Service struct {
	Mpesa  *MpesaClient
	Stripe *StripeClient
}

func NewService(cfg Config, httpClient *http.Client, now func() time.Time) *Service {
	if httpClient == nil {
		httpClient = &http.Client{Timeout: 30 * time.Second}
	}
	if now == nil {
		now = func() time.Time { return time.Now().UTC() }
	}
	return &Service{
		Mpesa:  newMpesaClient(cfg.Mpesa, httpClient, now),
		Stripe: newStripeClient(cfg.Stripe, httpClient, now),
	}
}

func (s *Service) Capabilities() Capabilities {
	return Capabilities{
		MpesaSTK:      s.Mpesa.STKEnabled(),
		MpesaB2C:      s.Mpesa.B2CEnabled(),
		StripeCharges: s.Stripe.Enabled(),
		StripeConnect: s.Stripe.Enabled(),
	}
}

func (s *Service) InitiateCharge(ctx context.Context, req ChargeRequest, rail string) (ChargeInitiation, error) {
	switch rail {
	case RailMpesa:
		if !s.Mpesa.STKEnabled() {
			return ChargeInitiation{}, unavailableError("M-Pesa STK Push credentials are not configured")
		}
		amount, err := wholePositiveInteger(req.Amount, "KES")
		if err != nil {
			return ChargeInitiation{}, err
		}
		return s.Mpesa.STKPush(ctx, req.CustomerPhone, amount, req.Reference, req.Description)
	case RailStripe:
		if !s.Stripe.Enabled() {
			return ChargeInitiation{}, unavailableError("Stripe secret key is not configured")
		}
		return s.Stripe.InitiateCheckout(ctx, req)
	default:
		return ChargeInitiation{}, invalidError("unsupported payment rail %q", rail)
	}
}

func (s *Service) QueryCharge(ctx context.Context, rail, providerRef string) (ChargeStatus, error) {
	switch rail {
	case RailMpesa:
		return s.Mpesa.STKQuery(ctx, providerRef)
	case RailStripe:
		return s.Stripe.QueryCheckout(ctx, providerRef)
	default:
		return ChargeStatus{}, invalidError("unsupported payment rail %q", rail)
	}
}

func (s *Service) InitiatePayout(ctx context.Context, req PayoutRequest, rail string) (PayoutInitiation, error) {
	switch rail {
	case RailMpesa:
		if !s.Mpesa.B2CEnabled() {
			return PayoutInitiation{}, unavailableError("M-Pesa B2C payout credentials are not configured")
		}
		amount, err := wholePositiveInteger(req.Amount, "KES")
		if err != nil {
			return PayoutInitiation{}, err
		}
		return s.Mpesa.B2CPayment(ctx, req.PhoneNumber, amount, req.Remarks)
	case RailStripe:
		if !s.Stripe.Enabled() {
			return PayoutInitiation{}, unavailableError("Stripe secret key is not configured")
		}
		return s.Stripe.InitiateTransfer(ctx, req)
	default:
		return PayoutInitiation{}, invalidError("unsupported payout rail %q", rail)
	}
}

func (s *Service) QueryPayout(ctx context.Context, rail, providerRef string) (PayoutStatus, error) {
	switch rail {
	case RailMpesa:
		return s.Mpesa.B2CStatus(ctx, providerRef)
	case RailStripe:
		return s.Stripe.TransferStatus(ctx, providerRef)
	default:
		return PayoutStatus{}, invalidError("unsupported payout rail %q", rail)
	}
}

func (s *Service) QueryPaymentIntent(ctx context.Context, id string) (ChargeStatus, error) {
	return s.Stripe.QueryPaymentIntent(ctx, id)
}

func (s *Service) CreateConnectAccount(ctx context.Context, userID, email, country string) (string, error) {
	if !s.Stripe.Enabled() {
		return "", unavailableError("Stripe secret key is not configured")
	}
	return s.Stripe.CreateConnectAccount(ctx, userID, email, country)
}

func (s *Service) CreateAccountLink(ctx context.Context, accountID string) (string, error) {
	if !s.Stripe.Enabled() {
		return "", unavailableError("Stripe secret key is not configured")
	}
	return s.Stripe.CreateAccountLink(ctx, accountID, "", "")
}

func (s *Service) ConnectAccountStatus(ctx context.Context, accountID string) (ConnectAccountStatus, error) {
	return s.Stripe.AccountStatus(ctx, accountID)
}

func (s *Service) VerifyStripeWebhook(payload []byte, signatureHeader string) (StripeEvent, error) {
	return s.Stripe.VerifyWebhook(payload, signatureHeader)
}
