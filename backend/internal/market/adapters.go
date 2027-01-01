package market

import (
	"context"
	"fmt"
	"strings"
	"time"

	"github.com/google/uuid"
)

// RegistryVerification is returned by a live or sandbox registry adapter.
type RegistryVerification struct {
	Verified    bool
	Reference   string
	Certificate string
	Provider    string
}

// RegistryAdapter abstracts external carbon registries (e.g. Verra VCS, Gold Standard, Plan Vivo).
type RegistryAdapter interface {
	Mode() string
	VerifyIssuance(ctx context.Context, registryName, issuanceID, serialStart, serialEnd string) (RegistryVerification, error)
	ConfirmRetirement(ctx context.Context, registryName, issuanceID, serialStart, serialEnd, quantity, reason string) (RegistryVerification, error)
}

// PaymentSettlement is returned by a payment adapter.
type PaymentSettlement struct {
	Reference string
	Provider  string
	Settled   bool
}

// PaymentAdapter abstracts settlement and disbursement rails (e.g. M-Pesa, Stripe, bank wire).
type PaymentAdapter interface {
	Mode() string
	Charge(ctx context.Context, buyerID, amount, currency, idempotencyKey string) (PaymentSettlement, error)
}

// KYCVerifier gates live seller/buyer compliance once a KYC provider is selected.
type KYCVerifier interface {
	Mode() string
	CheckAccount(ctx context.Context, userID, role string) (approved bool, reason string, err error)
}

type sandboxRegistryAdapter struct{ mode string }

func (a sandboxRegistryAdapter) Mode() string { return a.mode }

func (a sandboxRegistryAdapter) VerifyIssuance(_ context.Context, registryName, issuanceID, _, _ string) (RegistryVerification, error) {
	if a.mode == "live" {
		return RegistryVerification{}, fmt.Errorf("%w: no live registry provider is configured for %s", ErrUnavailable, registryName)
	}
	return RegistryVerification{Verified: false, Reference: issuanceID, Provider: "sandbox"}, nil
}

func (a sandboxRegistryAdapter) ConfirmRetirement(_ context.Context, registryName, issuanceID, _, _, _, _ string) (RegistryVerification, error) {
	if a.mode == "live" {
		return RegistryVerification{}, fmt.Errorf("%w: no live registry provider is configured for retirement confirmation on %s", ErrUnavailable, registryName)
	}
	return RegistryVerification{Verified: false, Reference: issuanceID, Provider: "sandbox"}, nil
}

type sandboxPaymentAdapter struct{ mode string }

func (a sandboxPaymentAdapter) Mode() string { return a.mode }

func (a sandboxPaymentAdapter) Charge(_ context.Context, _, _, _, _ string) (PaymentSettlement, error) {
	if a.mode == "live" {
		return PaymentSettlement{}, fmt.Errorf("%w: no live payment provider is configured", ErrUnavailable)
	}
	suffix := strings.ReplaceAll(uuid.NewString(), "-", "")[:12]
	return PaymentSettlement{Reference: "sandbox-pay-" + suffix, Provider: "sandbox", Settled: false}, nil
}

// unconfiguredKYCVerifier is the default when no external KYC provider is installed.
// CheckAccount refuses to approve an account it cannot verify, and live gateway
// purchases refuse to run while its mode is not "live". Sandbox purchases still skip
// KYC; install a Mode()=="live" verifier via SetKYCVerifier to enable live gating.
type unconfiguredKYCVerifier struct{}

func (k unconfiguredKYCVerifier) Mode() string { return "unconfigured" }

func (k unconfiguredKYCVerifier) CheckAccount(_ context.Context, _, _ string) (bool, string, error) {
	return false, "No external KYC verifier configured; refusing to vouch for an account.", nil
}

// AdapterStatuses exposes honest provider readiness for /admin/integrations.
func (s *Service) AdapterStatuses() map[string]string {
	registry := s.registryMode
	if s.registryAdapter != nil {
		registry = s.registryAdapter.Mode()
	}
	payment := s.paymentMode
	if s.paymentAdapter != nil {
		payment = s.paymentAdapter.Mode()
	}
	kyc := "unconfigured"
	if s.kycVerifier != nil {
		kyc = s.kycVerifier.Mode()
	}
	chainMode := "unconfigured"
	if s.chainAdapter != nil {
		chainMode = s.chainAdapter.Mode()
	}
	return map[string]string{
		"registryAdapter": registry,
		"paymentAdapter":  payment,
		"kycVerifier":     kyc,
		"chainCredits":    chainMode,
		"checkedAt":       time.Now().UTC().Format(time.RFC3339),
	}
}
