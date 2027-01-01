package market

import (
	"context"
	"errors"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/auth"
	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/database"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/google/uuid"
	"github.com/shopspring/decimal"
	"golang.org/x/crypto/bcrypt"
)

type stubRegistryAdapter struct {
	result RegistryVerification
	err    error
	calls  int
}

func (a *stubRegistryAdapter) Mode() string { return "live" }
func (a *stubRegistryAdapter) VerifyIssuance(context.Context, string, string, string, string) (RegistryVerification, error) {
	return RegistryVerification{}, nil
}
func (a *stubRegistryAdapter) ConfirmRetirement(context.Context, string, string, string, string, string, string) (RegistryVerification, error) {
	a.calls++
	return a.result, a.err
}

type countingChainAdapter struct {
	chain.Adapter
	retireCalls int
}

func (c *countingChainAdapter) RetireCarbonCredit(context.Context, chain.CarbonCreditRetireRequest) (chain.CarbonCreditResult, error) {
	c.retireCalls++
	return chain.CarbonCreditResult{}, nil
}

func TestRetireLiveHonestConfirmation(t *testing.T) {
	cases := []struct {
		name         string
		nilAdapter   bool
		adapter      *stubRegistryAdapter
		wantStatus   string
		wantCert     string
		wantRetireOn bool
	}{
		{
			name:       "nil adapter stays pending",
			nilAdapter: true, wantStatus: "reconciliation_pending",
		},
		{
			name:       "adapter error stays pending",
			adapter:    &stubRegistryAdapter{err: errors.New("registry timeout")},
			wantStatus: "reconciliation_pending",
		},
		{
			name:       "unverified response stays pending",
			adapter:    &stubRegistryAdapter{result: RegistryVerification{Verified: false, Certificate: "UNVERIFIED-CERT"}},
			wantStatus: "reconciliation_pending",
		},
		{
			name:       "blank certificate stays pending",
			adapter:    &stubRegistryAdapter{result: RegistryVerification{Verified: true, Certificate: "   "}},
			wantStatus: "reconciliation_pending",
		},
		{
			name:       "verified non-blank certificate completes",
			adapter:    &stubRegistryAdapter{result: RegistryVerification{Verified: true, Certificate: "VERRA-RET-9001"}},
			wantStatus: "completed", wantCert: "VERRA-RET-9001", wantRetireOn: true,
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			db, err := database.Open("file:"+filepath.Join(t.TempDir(), "market.db")+"?_busy_timeout=5000", false)
			if err != nil {
				t.Fatalf("open db: %v", err)
			}
			now := time.Now().UTC()
			password := "Market-Retire-Pass-1"
			hash, err := bcrypt.GenerateFromPassword([]byte(password), 12)
			if err != nil {
				t.Fatal(err)
			}
			owner := models.User{
				ID: uuid.NewString(), Email: "owner-" + uuid.NewString() + "@example.test", PasswordHash: string(hash),
				DisplayName: "Owner", Role: models.RoleBuyer, Status: models.IdentityActive, CreatedAt: now, UpdatedAt: now,
			}
			if err := db.Create(&owner).Error; err != nil {
				t.Fatalf("create owner: %v", err)
			}
			batch := models.CreditBatch{
				ID: uuid.NewString(), ProjectID: uuid.NewString(), RegistryIssuanceID: "VCS-9000",
				RegistryName: "Verra VCS", Vintage: 2026, SerialStart: "S-100", SerialEnd: "S-110",
				Quantity: "10.000000", AvailableQuantity: "10.000000", Status: "issued",
				AdapterMode: "live", ChainCreditObjectID: "0xdeadbeef", CreatedAt: now, UpdatedAt: now,
			}
			if err := db.Create(&batch).Error; err != nil {
				t.Fatalf("create batch: %v", err)
			}
			if err := db.Create(&models.CustodyEvent{
				ID: uuid.NewString(), BatchID: batch.ID, OwnerID: owner.ID, EventType: "purchased",
				Quantity: "10.000000", CreatedAt: now,
			}).Error; err != nil {
				t.Fatalf("create custody: %v", err)
			}

			sessions := auth.NewService(db, nil, time.Hour, 24*time.Hour)
			stepUp := auth.NewStepUp(db, sessions)
			chainSpy := &countingChainAdapter{}
			svc := NewService(db, nil, nil, stepUp, "live", "sandbox")
			svc.SetChainAdapter(chainSpy)
			if tc.nilAdapter {
				svc.SetRegistryAdapter(nil)
			} else {
				svc.SetRegistryAdapter(tc.adapter)
			}

			ticket, err := stepUp.Issue(owner.ID, password, StepUpRetirement)
			if err != nil {
				t.Fatalf("step-up issue: %v", err)
			}
			result, err := svc.Retire(context.Background(), owner.ID, batch.ID, RetirementInput{
				QuantityTonnes: "2.000000", Reason: "corporate offset",
				StepUpCode: ticket.StepUpCode, IdempotencyKey: uuid.NewString(),
			})
			if err != nil {
				t.Fatalf("Retire: %v", err)
			}
			if result.Status != tc.wantStatus || result.RegistryCertificateReference != tc.wantCert {
				t.Fatalf("unexpected result: status=%s cert=%q", result.Status, result.RegistryCertificateReference)
			}
			if strings.Contains(result.RegistryCertificateReference, "-CERT-") && tc.wantCert == "" {
				t.Fatalf("fabricated certificate returned: %s", result.RegistryCertificateReference)
			}

			var stored models.Retirement
			if err := db.Where("id = ?", result.ID).First(&stored).Error; err != nil {
				t.Fatalf("load retirement: %v", err)
			}
			if stored.Status != tc.wantStatus || stored.RegistryCertificate != tc.wantCert {
				t.Fatalf("stored retirement mismatch: %+v", stored)
			}
			if tc.wantStatus == "completed" {
				if stored.CompletedAt == nil || result.RetiredAt == nil {
					t.Fatal("completed retirement must have CompletedAt and RetiredAt")
				}
				if stored.LastError != "" {
					t.Fatalf("completed retirement should not carry LastError, got %q", stored.LastError)
				}
			} else {
				if stored.CompletedAt != nil || result.RetiredAt != nil {
					t.Fatal("pending retirement must not have CompletedAt or RetiredAt")
				}
				if stored.LastError == "" {
					t.Fatal("pending live retirement should record a non-secret reason in LastError")
				}
				var casesCount int64
				if err := db.Model(&models.ReconciliationCase{}).Where("batch_id = ?", batch.ID).Count(&casesCount).Error; err != nil {
					t.Fatal(err)
				}
				if casesCount != 1 {
					t.Fatalf("expected 1 reconciliation case for pending retirement, got %d", casesCount)
				}
			}
			if tc.wantRetireOn && chainSpy.retireCalls != 1 {
				t.Fatalf("expected 1 on-chain retirement for completed retirement, got %d", chainSpy.retireCalls)
			}
			if !tc.wantRetireOn && chainSpy.retireCalls != 0 {
				t.Fatalf("unverified retirement must not burn on-chain credits, got %d calls", chainSpy.retireCalls)
			}
		})
	}
}

type modeKYCStub struct {
	mode    string
	approve bool
	err     error
	calls   int
}

func (s *modeKYCStub) Mode() string { return s.mode }
func (s *modeKYCStub) CheckAccount(context.Context, string, string) (bool, string, error) {
	s.calls++
	return s.approve, "modeKYCStub decision", s.err
}

func TestUnconfiguredKYCDoesNotApproveAccounts(t *testing.T) {
	uv := unconfiguredKYCVerifier{}
	ok, reason, err := uv.CheckAccount(context.Background(), "buyer-1", models.RoleBuyer)
	if err != nil {
		t.Fatalf("CheckAccount returned error: %v", err)
	}
	if ok {
		t.Fatalf("unconfigured verifier must never vouch for an account; got true (%s)", reason)
	}
	if uv.Mode() != "unconfigured" {
		t.Fatalf("mode changed to %q", uv.Mode())
	}
}

func TestLiveGatewayPurchaseRequiresLiveKYCVerifier(t *testing.T) {
	ctx := context.Background()
	call := func(svc *Service) error {
		_, err := svc.purchaseWithGateway(ctx, "buyer-1", PurchaseInput{},
			models.MarketplaceListing{}, models.CreditBatch{}, models.ConservationProject{},
			decimal.NewFromInt(100), decimal.NewFromInt(1))
		return err
	}
	cases := []struct {
		name string
		v    KYCVerifier
	}{{"nil verifier", nil}, {"unconfigured", unconfiguredKYCVerifier{}},
		{"sandbox-mode verifier", &modeKYCStub{mode: "sandbox", approve: true}}}
	for _, tc := range cases {
		stub, _ := tc.v.(*modeKYCStub)
		svc := &Service{kycVerifier: tc.v}
		err := call(svc)
		if !errors.Is(err, ErrForbidden) || !strings.Contains(err.Error(), "live KYC verifier") {
			t.Fatalf("%s: got %v, want ErrForbidden naming the live KYC verifier", tc.name, err)
		}
		if stub != nil && stub.calls != 0 {
			t.Fatalf("%s: mode gate must refuse before calling CheckAccount, calls=%d", tc.name, stub.calls)
		}
	}
	svc := &Service{}
	svc.SetKYCVerifier(&modeKYCStub{mode: "live", approve: true})
	err := call(svc)
	if errors.Is(err, ErrForbidden) || !errors.Is(err, ErrUnavailable) {
		t.Fatalf("a Mode()==live verifier must pass the mode gate and fail next at gatewayReady; got %v", err)
	}
}

func TestResaleGatewayPurchaseRunsLiveKYCGate(t *testing.T) {
	ctx := context.Background()
	call := func(svc *Service) error {
		_, err := svc.purchaseResaleWithGateway(ctx, "buyer-1", ResalePurchaseInput{},
			models.ResaleListing{}, decimal.NewFromInt(1))
		return err
	}
	// A nil *gorm.DB on Service proves refusal happens before stock/DB work.
	for _, v := range []KYCVerifier{nil, unconfiguredKYCVerifier{}, &modeKYCStub{mode: "sandbox"}} {
		svc := &Service{kycVerifier: v}
		err := call(svc)
		if !errors.Is(err, ErrForbidden) {
			t.Fatalf("non-live verifier %#v: got %v, want ErrForbidden before DB access", v, err)
		}
	}
	deny := &modeKYCStub{mode: "live", approve: false}
	err := call(&Service{kycVerifier: deny})
	if !errors.Is(err, ErrForbidden) || deny.calls != 1 {
		t.Fatalf("live verifier denial: err=%v calls=%d, want ErrForbidden and 1 CheckAccount call", err, deny.calls)
	}
	failing := &modeKYCStub{mode: "live", err: errors.New("vendor timeout")}
	err = call(&Service{kycVerifier: failing})
	if !errors.Is(err, ErrUnavailable) || failing.calls != 1 {
		t.Fatalf("live verifier error: err=%v calls=%d, want ErrUnavailable and 1 CheckAccount call", err, failing.calls)
	}
	ok := &modeKYCStub{mode: "live", approve: true}
	err = call(&Service{kycVerifier: ok})
	if errors.Is(err, ErrForbidden) || !errors.Is(err, ErrUnavailable) || ok.calls != 1 {
		t.Fatalf("live verifier approval: err=%v calls=%d, want ErrUnavailable from gatewayReady and 1 CheckAccount call", err, ok.calls)
	}
}
