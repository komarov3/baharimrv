package market

import (
	"context"
	"errors"
	"fmt"
	"sort"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/money"
	"github.com/baharilink/baharimrv/internal/payments"
	"github.com/google/uuid"
	"github.com/shopspring/decimal"
	"gorm.io/gorm"
	"gorm.io/gorm/clause"
)

const StepUpWithdrawal = "withdrawal_payout"

type PayoutAccountView struct {
	MpesaPhone             string `json:"mpesaPhone,omitempty"`
	StripeAccountID        string `json:"stripeAccountId,omitempty"`
	StripeDetailsSubmitted bool   `json:"stripeDetailsSubmitted"`
	StripePayoutsEnabled   bool   `json:"stripePayoutsEnabled"`
}

type PayoutBalanceView struct {
	Currency        string       `json:"currency"`
	Earned          money.Amount `json:"earned"`
	HeldOrWithdrawn money.Amount `json:"heldOrWithdrawn"`
	Available       money.Amount `json:"available"`
}

type ProjectPayoutsView struct {
	Balances     []PayoutBalanceView   `json:"balances"`
	Account      PayoutAccountView     `json:"account"`
	Capabilities payments.Capabilities `json:"capabilities"`
	PaymentMode  string                `json:"paymentMode"`
}

type WithdrawalInput struct {
	Amount         string `json:"amount"`
	Currency       string `json:"currency"`
	Rail           string `json:"rail"`
	PhoneNumber    string `json:"phoneNumber,omitempty"`
	StepUpCode     string `json:"stepUpCode"`
	IdempotencyKey string `json:"idempotencyKey"`
}

func payoutAccountView(row models.PaymentAccount) PayoutAccountView {
	return PayoutAccountView{
		MpesaPhone: row.MpesaPhone, StripeAccountID: row.StripeAccountID,
		StripeDetailsSubmitted: row.StripeDetailsSubmitted, StripePayoutsEnabled: row.StripePayoutsEnabled,
	}
}

func (s *Service) loadOrCreatePaymentAccount(ctx context.Context, userID string) (models.PaymentAccount, error) {
	var row models.PaymentAccount
	err := s.db.WithContext(ctx).Where("user_id = ?", userID).First(&row).Error
	if err == nil {
		return row, nil
	}
	if !errors.Is(err, gorm.ErrRecordNotFound) {
		return models.PaymentAccount{}, err
	}
	now := s.now()
	row = models.PaymentAccount{ID: uuid.NewString(), UserID: userID, CreatedAt: now, UpdatedAt: now}
	if err := s.db.WithContext(ctx).Create(&row).Error; err != nil {
		// Another concurrent request may have inserted it first.
		if qerr := s.db.WithContext(ctx).Where("user_id = ?", userID).First(&row).Error; qerr != nil {
			return models.PaymentAccount{}, err
		}
	}
	return row, nil
}

func (s *Service) GetPayoutAccount(ctx context.Context, userID string, refresh bool) (PayoutAccountView, error) {
	row, err := s.loadOrCreatePaymentAccount(ctx, userID)
	if err != nil {
		return PayoutAccountView{}, err
	}
	if refresh && row.StripeAccountID != "" {
		row = s.refreshStripeAccountStatus(ctx, row)
	}
	return payoutAccountView(row), nil
}

func (s *Service) refreshStripeAccountStatus(ctx context.Context, row models.PaymentAccount) models.PaymentAccount {
	gw, err := s.gatewayReady()
	if err != nil {
		return row
	}
	st, err := gw.ConnectAccountStatus(ctx, row.StripeAccountID)
	if err != nil {
		return row
	}
	_ = s.db.WithContext(ctx).Model(&models.PaymentAccount{}).Where("id = ?", row.ID).
		Updates(map[string]any{
			"stripe_details_submitted": st.DetailsSubmitted,
			"stripe_payouts_enabled":   st.PayoutsEnabled,
			"updated_at":               s.now(),
		}).Error
	row.StripeDetailsSubmitted = st.DetailsSubmitted
	row.StripePayoutsEnabled = st.PayoutsEnabled
	return row
}

func (s *Service) UpdatePayoutAccount(ctx context.Context, userID, mpesaPhone string) (PayoutAccountView, error) {
	normalized := ""
	if strings.TrimSpace(mpesaPhone) != "" {
		var err error
		normalized, err = payments.NormalizeKenyanPhone(mpesaPhone)
		if err != nil {
			return PayoutAccountView{}, fmt.Errorf("%w: %s", ErrValidation, err.Error())
		}
	}
	row, err := s.loadOrCreatePaymentAccount(ctx, userID)
	if err != nil {
		return PayoutAccountView{}, err
	}
	if err := s.db.WithContext(ctx).Model(&models.PaymentAccount{}).Where("id = ?", row.ID).
		Updates(map[string]any{"mpesa_phone": normalized, "updated_at": s.now()}).Error; err != nil {
		return PayoutAccountView{}, err
	}
	row.MpesaPhone = normalized
	return payoutAccountView(row), nil
}

func (s *Service) StartStripeConnectOnboarding(ctx context.Context, userID, country string) (string, PayoutAccountView, error) {
	gw, err := s.gatewayReady()
	if err != nil {
		return "", PayoutAccountView{}, err
	}
	if !gw.Capabilities().StripeConnect {
		return "", PayoutAccountView{}, fmt.Errorf("%w: Stripe is not configured on the server", ErrUnavailable)
	}
	row, err := s.loadOrCreatePaymentAccount(ctx, userID)
	if err != nil {
		return "", PayoutAccountView{}, err
	}
	var user models.User
	if err := s.db.WithContext(ctx).Where("id = ?", userID).First(&user).Error; err != nil {
		return "", PayoutAccountView{}, ErrNotFound
	}
	if row.StripeAccountID == "" {
		country = strings.ToUpper(strings.TrimSpace(country))
		if len(country) != 2 {
			country = ""
		}
		acct, cerr := gw.CreateConnectAccount(ctx, userID, user.Email, country)
		if cerr != nil {
			return "", PayoutAccountView{}, providerCallError(cerr)
		}
		row.StripeAccountID = acct
		if err := s.db.WithContext(ctx).Model(&models.PaymentAccount{}).Where("id = ?", row.ID).
			Updates(map[string]any{"stripe_account_id": acct, "updated_at": s.now()}).Error; err != nil {
			return "", PayoutAccountView{}, err
		}
	}
	url, err := gw.CreateAccountLink(ctx, row.StripeAccountID)
	if err != nil {
		return "", PayoutAccountView{}, providerCallError(err)
	}
	return url, payoutAccountView(row), nil
}

func providerCallError(err error) error {
	if payments.IsTransport(err) || payments.KindOf(err) == "unavailable" {
		return fmt.Errorf("%w: %s", ErrUnavailable, err.Error())
	}
	return fmt.Errorf("%w: %s", ErrValidation, err.Error())
}

func operationsBalanceTx(tx *gorm.DB, projectID, currency string) (earned, held decimal.Decimal, err error) {
	var allocations []models.RevenueAllocation
	if err = tx.Where("project_id = ? AND recipient = ? AND currency = ?", projectID, recipientOperations, currency).Find(&allocations).Error; err != nil {
		return
	}
	earned = decimal.Zero
	for _, a := range allocations {
		v, perr := decimal.NewFromString(a.Amount)
		if perr != nil {
			err = fmt.Errorf("stored allocation amount is unreadable")
			return
		}
		earned = earned.Add(v)
	}
	var withdrawals []models.Withdrawal
	if err = tx.Where("project_id = ? AND currency = ? AND status IN ?", projectID, currency, []string{"pending", "processing", "paid"}).Find(&withdrawals).Error; err != nil {
		return
	}
	held = decimal.Zero
	for _, w := range withdrawals {
		v, perr := decimal.NewFromString(w.Amount)
		if perr != nil {
			err = fmt.Errorf("stored withdrawal amount is unreadable")
			return
		}
		held = held.Add(v)
	}
	return earned, held, nil
}

func (s *Service) ProjectPayouts(ctx context.Context, projectID, userID string) (ProjectPayoutsView, error) {
	if err := s.projects.AssertProjectManager(userID, projectID); err != nil {
		return ProjectPayoutsView{}, ErrForbidden
	}
	row, err := s.loadOrCreatePaymentAccount(ctx, userID)
	if err != nil {
		return ProjectPayoutsView{}, err
	}
	if row.StripeAccountID != "" {
		row = s.refreshStripeAccountStatus(ctx, row)
	}
	var allocations []models.RevenueAllocation
	if err := s.db.WithContext(ctx).Where("project_id = ? AND recipient = ?", projectID, recipientOperations).Find(&allocations).Error; err != nil {
		return ProjectPayoutsView{}, err
	}
	currencies := map[string]bool{}
	for _, a := range allocations {
		currencies[a.Currency] = true
	}
	codes := make([]string, 0, len(currencies))
	for c := range currencies {
		codes = append(codes, c)
	}
	sort.Strings(codes)
	balances := make([]PayoutBalanceView, 0, len(codes))
	for _, code := range codes {
		earned, held, berr := operationsBalanceTx(s.db.WithContext(ctx), projectID, code)
		if berr != nil {
			return ProjectPayoutsView{}, berr
		}
		avail := earned.Sub(held)
		if avail.IsNegative() {
			avail = decimal.Zero
		}
		balances = append(balances, PayoutBalanceView{
			Currency: code, Earned: money.NewAmount(earned, code),
			HeldOrWithdrawn: money.NewAmount(held, code), Available: money.NewAmount(avail, code),
		})
	}
	caps := payments.Capabilities{}
	if s.paymentGateway != nil {
		caps = s.paymentGateway.Capabilities()
	}
	return ProjectPayoutsView{
		Balances: balances, Account: payoutAccountView(row), Capabilities: caps, PaymentMode: s.paymentMode,
	}, nil
}

func (s *Service) ListWithdrawals(ctx context.Context, projectID, userID string) ([]models.Withdrawal, error) {
	if err := s.projects.AssertProjectManager(userID, projectID); err != nil {
		return nil, ErrForbidden
	}
	var rows []models.Withdrawal
	if err := s.db.WithContext(ctx).Where("project_id = ?", projectID).Order("created_at desc").Limit(200).Find(&rows).Error; err != nil {
		return nil, err
	}
	for i := range rows {
		if rows[i].Status == "processing" && s.now().Sub(rows[i].UpdatedAt) > 45*time.Second {
			rows[i] = s.reconcileWithdrawal(ctx, rows[i], false)
		}
	}
	return rows, nil
}

func (s *Service) ListAllWithdrawals(ctx context.Context) ([]models.Withdrawal, error) {
	var rows []models.Withdrawal
	if err := s.db.WithContext(ctx).Order("created_at desc").Limit(500).Find(&rows).Error; err != nil {
		return nil, err
	}
	return rows, nil
}

// RequestWithdrawal reserves a manager's share of project operating revenue and
// dispatches an M-Pesa B2C payout or Stripe Connect Transfer. The ledger hold is
// created atomically before any external provider call so concurrent withdrawals
// can never double-spend the same balance.
func (s *Service) RequestWithdrawal(ctx context.Context, projectID, userID string, in WithdrawalInput) (models.Withdrawal, error) {
	if err := s.projects.AssertProjectManager(userID, projectID); err != nil {
		return models.Withdrawal{}, ErrForbidden
	}
	in.IdempotencyKey = strings.TrimSpace(in.IdempotencyKey)
	if in.IdempotencyKey == "" {
		return models.Withdrawal{}, fmt.Errorf("%w: an idempotency key is required", ErrValidation)
	}
	// Idempotent replay must run before consuming the single-use step-up ticket.
	var existing models.Withdrawal
	if err := s.db.WithContext(ctx).Where("user_id = ? AND idempotency_key = ?", userID, in.IdempotencyKey).First(&existing).Error; err == nil {
		return existing, nil
	}
	if s.paymentMode != "live" {
		// Sandbox mode has no live disbursements; never fake a cash-out.
		return models.Withdrawal{}, fmt.Errorf("%w: withdrawals require live payment mode", ErrUnavailable)
	}
	gw, err := s.gatewayReady()
	if err != nil {
		return models.Withdrawal{}, err
	}
	amount, err := money.ParseMoney(in.Amount)
	if err != nil || !amount.IsPositive() {
		return models.Withdrawal{}, fmt.Errorf("%w: withdrawal amount must be a positive decimal", ErrValidation)
	}
	currency := strings.ToUpper(strings.TrimSpace(in.Currency))
	if len(currency) != 3 {
		return models.Withdrawal{}, fmt.Errorf("%w: currency must be a 3-letter ISO code", ErrValidation)
	}
	rail := strings.ToLower(strings.TrimSpace(in.Rail))
	if rail == "" {
		if currency == "KES" {
			rail = payments.RailMpesa
		} else {
			rail = payments.RailStripe
		}
	}
	amountText := money.Cash(amount)
	phone := ""
	destination := ""
	if rail == payments.RailMpesa {
		if currency != "KES" {
			return models.Withdrawal{}, fmt.Errorf("%w: M-Pesa withdrawals require currency KES", ErrValidation)
		}
		if _, werr := payments.WholeAmount(amountText, currency); werr != nil {
			return models.Withdrawal{}, fmt.Errorf("%w: %s", ErrValidation, werr.Error())
		}
		phone = strings.TrimSpace(in.PhoneNumber)
		if phone == "" {
			if acct, aerr := s.loadOrCreatePaymentAccount(ctx, userID); aerr == nil {
				phone = acct.MpesaPhone
			}
		}
		phone, err = payments.NormalizeKenyanPhone(phone)
		if err != nil {
			return models.Withdrawal{}, fmt.Errorf("%w: %s", ErrValidation, err.Error())
		}
		if !gw.Capabilities().MpesaB2C {
			return models.Withdrawal{}, fmt.Errorf("%w: M-Pesa B2C credentials are not configured on the server", ErrUnavailable)
		}
	} else if rail == payments.RailStripe {
		if currency == "KES" {
			return models.Withdrawal{}, fmt.Errorf("%w: use M-Pesa for KES withdrawals; Stripe is for international currencies", ErrValidation)
		}
		if _, merr := payments.MinorUnits(amountText, currency); merr != nil {
			return models.Withdrawal{}, fmt.Errorf("%w: %s", ErrValidation, merr.Error())
		}
		if !gw.Capabilities().StripeConnect {
			return models.Withdrawal{}, fmt.Errorf("%w: Stripe credentials are not configured on the server", ErrUnavailable)
		}
		acct, aerr := s.loadOrCreatePaymentAccount(ctx, userID)
		if aerr != nil {
			return models.Withdrawal{}, aerr
		}
		acct = s.refreshStripeAccountStatus(ctx, acct)
		if acct.StripeAccountID == "" || !acct.StripePayoutsEnabled {
			return models.Withdrawal{}, fmt.Errorf("%w: complete Stripe Connect onboarding before withdrawing international funds", ErrValidation)
		}
		destination = acct.StripeAccountID
	} else {
		return models.Withdrawal{}, fmt.Errorf("%w: rail must be mpesa or stripe", ErrValidation)
	}

	if err := s.stepUp.Consume(userID, in.StepUpCode, StepUpWithdrawal); err != nil {
		return models.Withdrawal{}, ErrStepUp
	}

	now := s.now()
	w := models.Withdrawal{
		ID: uuid.NewString(), UserID: userID, ProjectID: projectID, Rail: rail, Currency: currency,
		Amount: amountText, PhoneNumber: phone, DestinationRef: destination, Status: "pending",
		IdempotencyKey: in.IdempotencyKey, CreatedAt: now, UpdatedAt: now,
	}
	err = s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		// Lock the project row so concurrent withdrawals on this project serialize
		// on Postgres and balance checks cannot race.
		var project models.ConservationProject
		if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ?", projectID).First(&project).Error; err != nil {
			return err
		}
		earned, held, berr := operationsBalanceTx(tx, projectID, currency)
		if berr != nil {
			return berr
		}
		available := earned.Sub(held)
		if amount.GreaterThan(available) {
			return fmt.Errorf("%w: only %s %s is available for withdrawal", ErrValidation, money.Cash(available), currency)
		}
		return tx.Create(&w).Error
	})
	if err != nil {
		if errors.Is(err, gorm.ErrDuplicatedKey) {
			if qerr := s.db.WithContext(ctx).Where("user_id = ? AND idempotency_key = ?", userID, in.IdempotencyKey).First(&existing).Error; qerr == nil {
				return existing, nil
			}
		}
		return models.Withdrawal{}, err
	}

	remarks := "Project revenue withdrawal"
	out, perr := gw.InitiatePayout(ctx, payments.PayoutRequest{
		WithdrawalID: w.ID, Amount: w.Amount, Currency: w.Currency, PhoneNumber: w.PhoneNumber,
		StripeAccountID: w.DestinationRef, Remarks: remarks, IdempotencyKey: w.IdempotencyKey,
	}, w.Rail)
	now = s.now()
	if perr != nil {
		if payments.IsTransport(perr) || payments.KindOf(perr) == "transport" {
			// Ambiguous timeout: NEVER release the hold — the provider may still pay.
			// Reconciliation happens via result callbacks or status queries with the
			// same provider idempotency reference.
			_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ?", w.ID).
				Updates(map[string]any{
					"status": "processing", "updated_at": now,
					"failure_reason": "Provider confirmation pending; funds remain reserved pending callback",
				}).Error
			s.db.Where("id = ?", w.ID).First(&w)
			return w, nil
		}
		// Explicit provider rejection releases the hold immediately.
		_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ?", w.ID).
			Updates(map[string]any{"status": "failed", "failure_reason": truncateStr(perr.Error(), 500), "updated_at": now}).Error
		s.db.Where("id = ?", w.ID).First(&w)
		return w, nil
	}
	updates := map[string]any{
		"provider_reference": out.ProviderReference,
		"provider_ref_alt":   out.ProviderRefAlt,
		"updated_at":         now,
	}
	if out.Status == "paid" || w.Rail == payments.RailStripe {
		updates["status"] = "paid"
		updates["completed_at"] = &now
		updates["provider_receipt"] = out.ProviderReference
		updates["failure_reason"] = ""
	} else {
		updates["status"] = "processing"
	}
	_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ?", w.ID).Updates(updates).Error
	s.db.Where("id = ?", w.ID).First(&w)
	return w, nil
}

func (s *Service) RefreshWithdrawal(ctx context.Context, userID, withdrawalID string) (models.Withdrawal, error) {
	var w models.Withdrawal
	if err := s.db.WithContext(ctx).Where("id = ?", withdrawalID).First(&w).Error; err != nil {
		return models.Withdrawal{}, ErrNotFound
	}
	if err := s.projects.AssertProjectManager(userID, w.ProjectID); err != nil {
		return models.Withdrawal{}, ErrForbidden
	}
	w = s.reconcileWithdrawal(ctx, w, true)
	return w, nil
}

func (s *Service) reconcileWithdrawal(ctx context.Context, w models.Withdrawal, force bool) models.Withdrawal {
	if w.Status != "pending" && w.Status != "processing" {
		return w
	}
	if !force && s.now().Sub(w.UpdatedAt) < 20*time.Second {
		return w
	}
	if s.paymentGateway == nil {
		return w
	}
	// Daraja TransactionStatusQuery requires the M-Pesa receipt/transaction ID which
	// is only known once a callback or earlier query supplies it. Without it, keep
	// processing until the result callback arrives rather than guessing an outcome.
	ref := firstNonEmptyStr(w.ProviderReceipt, "")
	if w.Rail == payments.RailStripe {
		ref = firstNonEmptyStr(w.ProviderReference, ref)
	}
	if ref == "" {
		return w
	}
	st, err := s.paymentGateway.QueryPayout(ctx, w.Rail, ref)
	if err != nil {
		return w
	}
	now := s.now()
	switch st.Status {
	case "paid":
		_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ? AND status IN ?", w.ID, []string{"pending", "processing"}).
			Updates(map[string]any{
				"status": "paid", "completed_at": &now, "updated_at": now,
				"provider_receipt": firstNonEmptyStr(st.ProviderReceipt, w.ProviderReceipt), "failure_reason": "",
			}).Error
	case "failed":
		_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ? AND status IN ?", w.ID, []string{"pending", "processing"}).
			Updates(map[string]any{
				"status": "failed", "updated_at": now,
				"failure_reason": firstNonEmptyStr(st.FailureReason, "Provider payout failed"),
			}).Error
	}
	s.db.WithContext(ctx).Where("id = ?", w.ID).First(&w)
	return w
}
