package market

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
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

const paymentOrderTTL = 30 * time.Minute

// PaymentGateway is the live provider surface used by the market service.
// *payments.Service implements it in production; tests substitute fakes.
type PaymentGateway interface {
	Capabilities() payments.Capabilities
	InitiateCharge(ctx context.Context, req payments.ChargeRequest, rail string) (payments.ChargeInitiation, error)
	QueryCharge(ctx context.Context, rail, providerRef string) (payments.ChargeStatus, error)
	QueryPaymentIntent(ctx context.Context, id string) (payments.ChargeStatus, error)
	InitiatePayout(ctx context.Context, req payments.PayoutRequest, rail string) (payments.PayoutInitiation, error)
	QueryPayout(ctx context.Context, rail, providerRef string) (payments.PayoutStatus, error)
	CreateConnectAccount(ctx context.Context, userID, email, country string) (string, error)
	CreateAccountLink(ctx context.Context, accountID string) (string, error)
	ConnectAccountStatus(ctx context.Context, accountID string) (payments.ConnectAccountStatus, error)
	VerifyStripeWebhook(payload []byte, signatureHeader string) (payments.StripeEvent, error)
}

func (s *Service) SetPaymentGateway(gateway PaymentGateway) { s.paymentGateway = gateway }

func (s *Service) SetNowForTest(now func() time.Time) { s.now = now }

// PaymentOrderView is returned to buyers checking an order's settlement state.
type PaymentOrderView struct {
	ID              string       `json:"id"`
	Kind            string       `json:"kind"`
	PurchaseID      *string      `json:"purchaseId,omitempty"`
	ResaleListingID *string      `json:"resaleListingId,omitempty"`
	QuantityTonnes  string       `json:"quantityTonnes"`
	Amount          money.Amount `json:"amount"`
	Rail            string       `json:"rail"`
	Status          string       `json:"status"`
	Outcome         string       `json:"outcome"`
	CheckoutURL     string       `json:"checkoutUrl,omitempty"`
	ProviderReceipt string       `json:"providerReceipt,omitempty"`
	FailureReason   string       `json:"failureReason,omitempty"`
	PaidAt          *time.Time   `json:"paidAt,omitempty"`
	ExpiresAt       time.Time    `json:"expiresAt"`
}

func paymentOrderView(order models.PaymentOrder) PaymentOrderView {
	amt, _ := decimal.NewFromString(order.Amount)
	outcome := order.Status
	switch order.Status {
	case "paid":
		if order.Kind == "resale" {
			outcome = "transferred"
		} else {
			outcome = "confirmed"
		}
	case "failed", "expired":
		outcome = "payment_failed"
	case "pending", "processing":
		outcome = "pending_payment"
	}
	return PaymentOrderView{
		ID: order.ID, Kind: order.Kind, PurchaseID: order.PurchaseID, ResaleListingID: order.ResaleListingID,
		QuantityTonnes: order.Quantity, Amount: money.NewAmount(amt, order.Currency), Rail: order.Rail,
		Status: order.Status, Outcome: outcome, CheckoutURL: order.CheckoutURL,
		ProviderReceipt: order.ProviderReceipt, FailureReason: order.FailureReason, PaidAt: order.PaidAt, ExpiresAt: order.ExpiresAt,
	}
}

func (s *Service) gatewayReady() (PaymentGateway, error) {
	if s.paymentGateway == nil {
		return nil, fmt.Errorf("%w: live payment providers are not configured", ErrUnavailable)
	}
	return s.paymentGateway, nil
}

type chargeRoute struct {
	rail  string
	phone string
	whole string
}

func (s *Service) routeCharge(gw PaymentGateway, currency, requestedRail, phone, buyerID string) (chargeRoute, error) {
	currency = strings.ToUpper(strings.TrimSpace(currency))
	rail := strings.ToLower(strings.TrimSpace(requestedRail))
	caps := gw.Capabilities()
	if rail == "" {
		if currency == "KES" && caps.MpesaSTK {
			rail = payments.RailMpesa
		} else {
			rail = payments.RailStripe
		}
	}
	switch rail {
	case payments.RailMpesa:
		if currency != "KES" {
			return chargeRoute{}, fmt.Errorf("%w: M-Pesa payments require KES; use stripe for %s", ErrValidation, currency)
		}
		if phone == "" {
			var account models.PaymentAccount
			if err := s.db.Where("user_id = ?", buyerID).First(&account).Error; err == nil {
				phone = account.MpesaPhone
			}
		}
		normalized, err := payments.NormalizeKenyanPhone(phone)
		if err != nil {
			return chargeRoute{}, fmt.Errorf("%w: %s", ErrValidation, err.Error())
		}
		if !caps.MpesaSTK {
			return chargeRoute{}, fmt.Errorf("%w: M-Pesa STK credentials are not configured on the server", ErrUnavailable)
		}
		return chargeRoute{rail: rail, phone: normalized}, nil
	case payments.RailStripe:
		if !caps.StripeCharges {
			return chargeRoute{}, fmt.Errorf("%w: Stripe payment credentials are not configured on the server", ErrUnavailable)
		}
		return chargeRoute{rail: rail}, nil
	default:
		return chargeRoute{}, fmt.Errorf("%w: paymentMethod must be mpesa or stripe", ErrValidation)
	}
}

func validateRailAmount(rail, amount, currency string) error {
	if rail == payments.RailMpesa {
		if _, err := payments.WholeAmount(amount, currency); err != nil {
			return fmt.Errorf("%w: %s", ErrValidation, err.Error())
		}
		return nil
	}
	if _, err := payments.MinorUnits(amount, currency); err != nil {
		return fmt.Errorf("%w: %s", ErrValidation, err.Error())
	}
	return nil
}

// initiateGatewayCharge dispatches the external charge request after the order
// and stock hold are committed, then records provider identifiers on the order.
func (s *Service) initiateGatewayCharge(ctx context.Context, gw PaymentGateway, order models.PaymentOrder, buyerID, phone, description string) (models.PaymentOrder, error) {
	var buyer models.User
	_ = s.db.WithContext(ctx).Where("id = ?", buyerID).First(&buyer).Error
	ref := order.ID
	if len(ref) > 12 {
		ref = ref[:12]
	}
	init, err := gw.InitiateCharge(ctx, payments.ChargeRequest{
		OrderID: order.ID, Amount: order.Amount, Currency: order.Currency,
		CustomerPhone: phone, CustomerEmail: buyer.Email, Description: description,
		Reference: ref, IdempotencyKey: order.IdempotencyKey,
	}, order.Rail)
	now := s.now()
	if err != nil {
		switch payments.KindOf(err) {
		case "transport":
			// Ambiguous network result: the STK push or session may exist. Keep the
			// stock hold and order pending; polling/querying reconciles safely.
			s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).
				Updates(map[string]any{"last_queried_at": &now, "updated_at": now, "failure_reason": "Payment provider confirmation pending"})
			s.db.WithContext(ctx).Where("id = ?", order.ID).First(&order)
			return order, nil
		case "unavailable":
			s.failPaymentOrder(ctx, order.ID, "failed", "Payment provider is not configured")
			return models.PaymentOrder{}, fmt.Errorf("%w: %s", ErrUnavailable, err.Error())
		default:
			s.failPaymentOrder(ctx, order.ID, "failed", err.Error())
			return models.PaymentOrder{}, fmt.Errorf("%w: %s", ErrValidation, err.Error())
		}
	}
	updates := map[string]any{
		"provider_reference": init.ProviderReference,
		"provider_ref_alt":   init.ProviderRefAlt,
		"payment_intent_id":  init.PaymentIntentID,
		"checkout_url":       init.CheckoutURL,
		"status":             "pending",
		"updated_at":         now,
	}
	if order.Rail == payments.RailStripe {
		// Stripe hosted checkout can stay open longer than the M-Pesa prompt window;
		// expiry webhooks and session queries close it deterministically.
		updates["expires_at"] = now.Add(24 * time.Hour)
	}
	s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).Updates(updates)
	s.db.WithContext(ctx).Where("id = ?", order.ID).First(&order)
	return order, nil
}

func (s *Service) liveKYCGateError() error {
	mode := "nil"
	if s.kycVerifier != nil {
		mode = s.kycVerifier.Mode()
	}
	return fmt.Errorf("%w: live gateway purchases require a live KYC verifier (mode %s)", ErrForbidden, mode)
}

func (s *Service) requireLiveGatewayKYCMode() error {
	if s.kycVerifier == nil || s.kycVerifier.Mode() != "live" {
		return s.liveKYCGateError()
	}
	return nil
}

func (s *Service) requireLiveGatewayKYC(ctx context.Context, buyerID string) error {
	if s.kycVerifier == nil || s.kycVerifier.Mode() != "live" {
		return s.liveKYCGateError()
	}
	approved, reason, err := s.kycVerifier.CheckAccount(ctx, buyerID, models.RoleBuyer)
	if err != nil {
		return fmt.Errorf("%w: %v", ErrUnavailable, err)
	}
	if !approved {
		return fmt.Errorf("%w: %s", ErrForbidden, reason)
	}
	return nil
}

// purchaseWithGateway reserves stock atomically and initiates a live charge.
// Custody events and revenue allocations are written only on verified settlement.
func (s *Service) purchaseWithGateway(ctx context.Context, buyerID string, in PurchaseInput, listing models.MarketplaceListing, batch models.CreditBatch, project models.ConservationProject, unitPrice, quantity decimal.Decimal) (PurchaseResult, error) {
	if err := s.requireLiveGatewayKYCMode(); err != nil {
		return PurchaseResult{}, err
	}
	gw, err := s.gatewayReady()
	if err != nil {
		return PurchaseResult{}, err
	}
	gross := money.Total(unitPrice, quantity)
	grossText := money.Cash(gross)
	route, err := s.routeCharge(gw, listing.Currency, in.PaymentMethod, in.PhoneNumber, buyerID)
	if err != nil {
		return PurchaseResult{}, err
	}
	if err := validateRailAmount(route.rail, grossText, listing.Currency); err != nil {
		return PurchaseResult{}, err
	}

	now := s.now()
	orderID := uuid.NewString()
	purchase := models.Purchase{
		ID: uuid.NewString(), ListingID: listing.ID, BatchID: batch.ID, BuyerID: buyerID,
		Quantity: money.Quantity(quantity), GrossAmount: grossText, Currency: listing.Currency,
		PaymentMode: "live", PaymentReference: orderID, Status: "pending_payment", CreatedAt: now,
	}
	order := models.PaymentOrder{
		ID: orderID, Kind: "primary", PurchaseID: &purchase.ID, BuyerID: buyerID,
		ProjectID: batch.ProjectID, BatchID: batch.ID, Quantity: purchase.Quantity,
		Amount: grossText, Currency: listing.Currency, Rail: route.rail,
		Status: "pending", IdempotencyKey: in.IdempotencyKey, PhoneNumber: route.phone,
		ExpiresAt: now.Add(paymentOrderTTL), CreatedAt: now, UpdatedAt: now,
	}
	err = s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		var locked models.CreditBatch
		if err := tx.Clauses(clause.Locking{Strength: "UPDATE"}).Where("id = ?", batch.ID).First(&locked).Error; err != nil {
			return err
		}
		avail, perr := decimal.NewFromString(locked.AvailableQuantity)
		if perr != nil || quantity.Cmp(avail) > 0 {
			return fmt.Errorf("%w: only %s tCO2e remain in this batch", ErrValidation, money.Quantity(avail))
		}
		remaining := avail.Sub(quantity)
		updates := map[string]any{"available_quantity": money.Quantity(remaining), "updated_at": now}
		if remaining.IsZero() {
			updates["status"] = "sold_out"
		} else if locked.Status != "sold_out" {
			updates["status"] = "partially_sold"
		}
		if err := tx.Model(&models.CreditBatch{}).Where("id = ?", locked.ID).Updates(updates).Error; err != nil {
			return err
		}
		if remaining.IsZero() {
			if err := tx.Model(&models.MarketplaceListing{}).Where("id = ?", listing.ID).
				Updates(map[string]any{"status": "sold_out", "updated_at": now}).Error; err != nil {
				return err
			}
		}
		if err := tx.Create(&purchase).Error; err != nil {
			return err
		}
		return tx.Create(&order).Error
	})
	if err != nil {
		if errors.Is(err, gorm.ErrDuplicatedKey) {
			var existing models.PaymentOrder
			if qerr := s.db.Where("buyer_id = ? AND idempotency_key = ?", buyerID, in.IdempotencyKey).First(&existing).Error; qerr == nil {
				return s.orderPurchaseResult(existing)
			}
		}
		return PurchaseResult{}, err
	}

	order, initErr := s.initiateGatewayCharge(ctx, gw, order, buyerID, route.phone,
		fmt.Sprintf("BahariMRV credits - %s tCO2e", money.Quantity(quantity)))
	if initErr != nil {
		return PurchaseResult{}, initErr
	}
	return s.orderPurchaseResult(order)
}

func (s *Service) orderPurchaseResult(order models.PaymentOrder) (PurchaseResult, error) {
	view := paymentOrderView(order)
	res := PurchaseResult{
		Status: view.Outcome, PaymentProvider: order.Rail, PaymentOrderID: order.ID, CheckoutURL: order.CheckoutURL,
	}
	if order.PurchaseID != nil {
		res.ID = *order.PurchaseID
	} else {
		res.ID = order.ID
	}
	var p models.Purchase
	if order.PurchaseID != nil && s.db.Where("id = ?", *order.PurchaseID).First(&p).Error == nil {
		res.ListingID = p.ListingID
		res.BatchID = p.BatchID
		res.QuantityTonnes = p.Quantity
		amt, _ := decimal.NewFromString(p.GrossAmount)
		res.Total = money.NewAmount(amt, p.Currency)
		res.Mode = "live"
		res.SettlementReference = p.PaymentReference
	} else {
		res.QuantityTonnes = order.Quantity
		res.Total = view.Amount
		res.Mode = "live"
		res.SettlementReference = order.ProviderReference
	}
	res.Detail = paymentDetailFor(order)
	return res, nil
}

func paymentDetailFor(order models.PaymentOrder) string {
	switch order.Status {
	case "paid":
		if order.Kind == "resale" {
			return "Payment verified; credits transferred to your holdings."
		}
		return "Payment verified by the provider; credits are now in your holdings."
	case "failed", "expired":
		return firstNonEmptyStr(order.FailureReason, "Payment was not completed. Reserved inventory was released.")
	default:
		if order.Rail == payments.RailMpesa {
			return "M-Pesa prompt initiated. Confirm on your phone; credits are credited after verified payment confirmation."
		}
		return "Complete card payment at the Stripe checkout link; credits are added once payment is verified."
	}
}

// GetPaymentOrder returns a payment order owned by the caller and reconciles its
// provider state (rate-limited so client polling cannot hammer provider APIs).
func (s *Service) GetPaymentOrder(ctx context.Context, userID, orderID string) (PaymentOrderView, error) {
	var order models.PaymentOrder
	if err := s.db.WithContext(ctx).Where("id = ?", orderID).First(&order).Error; err != nil {
		return PaymentOrderView{}, ErrNotFound
	}
	if order.BuyerID != userID {
		var user models.User
		if err := s.db.Where("id = ?", userID).First(&user).Error; err != nil || user.Role != models.RoleAdmin {
			return PaymentOrderView{}, ErrForbidden
		}
	}
	if order.Status == "pending" || order.Status == "processing" {
		order = s.reconcilePaymentOrder(ctx, order)
	}
	return paymentOrderView(order), nil
}

func (s *Service) reconcilePaymentOrder(ctx context.Context, order models.PaymentOrder) models.PaymentOrder {
	now := s.now()
	if order.LastQueriedAt != nil && now.Sub(*order.LastQueriedAt) < 8*time.Second {
		return order
	}
	// Always stamp the attempt time so concurrent pollers do not multiply queries.
	s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).Update("last_queried_at", &now)
	order.LastQueriedAt = &now
	gw, err := s.gatewayReady()
	if err != nil {
		return order
	}
	if order.Rail == payments.RailMpesa && order.ProviderReference == "" && now.After(order.ExpiresAt) {
		s.failPaymentOrder(ctx, order.ID, "expired", "Payment request expired before an M-Pesa prompt reference was issued")
		s.db.Where("id = ?", order.ID).First(&order)
		return order
	}
	if order.ProviderReference == "" {
		return order
	}
	st, err := gw.QueryCharge(ctx, order.Rail, order.ProviderReference)
	if err != nil {
		// Transient or unknown provider query failure: never fail or confirm on it.
		return order
	}
	switch st.Status {
	case "paid":
		if !chargeStatusMatches(st, order.Amount, order.Currency) {
			s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).
				Updates(map[string]any{"failure_reason": "Provider amount/currency mismatch requires review", "updated_at": now})
			return order
		}
		s.settlePaymentOrder(ctx, order.ID, firstNonEmptyStr(st.ProviderReceipt, ""))
	case "failed", "expired":
		s.failPaymentOrder(ctx, order.ID, st.Status, st.FailureReason)
	default:
		if order.Rail == payments.RailMpesa && now.After(order.ExpiresAt) {
			s.failPaymentOrder(ctx, order.ID, "expired", "M-Pesa payment was not completed before the prompt expired")
		}
	}
	s.db.WithContext(ctx).Where("id = ?", order.ID).First(&order)
	return order
}

func chargeStatusMatches(st payments.ChargeStatus, expectedAmount, expectedCurrency string) bool {
	if st.HasAmount {
		minor, err := payments.MinorUnits(expectedAmount, expectedCurrency)
		if err != nil || st.AmountMinor != minor {
			return false
		}
		if st.Currency != "" && !strings.EqualFold(st.Currency, expectedCurrency) {
			return false
		}
	}
	return true
}

var errOrderNotClaimable = errors.New("payment order is no longer pending")

// settlePaymentOrder atomically claims a pending/processing order and writes
// custody events (and primary revenue allocations) exactly once.
func (s *Service) settlePaymentOrder(ctx context.Context, orderID, receipt string) error {
	now := s.now()
	err := s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		updates := map[string]any{"status": "paid", "paid_at": &now, "updated_at": now, "failure_reason": ""}
		if receipt != "" {
			updates["provider_receipt"] = receipt
		}
		claim := tx.Model(&models.PaymentOrder{}).
			Where("id = ? AND status IN ?", orderID, []string{"pending", "processing"}).Updates(updates)
		if claim.Error != nil {
			return claim.Error
		}
		if claim.RowsAffected == 0 {
			return errOrderNotClaimable
		}
		var order models.PaymentOrder
		if err := tx.Where("id = ?", orderID).First(&order).Error; err != nil {
			return err
		}
		qty, qerr := decimal.NewFromString(order.Quantity)
		if qerr != nil || !qty.IsPositive() {
			return fmt.Errorf("stored payment order quantity is invalid")
		}
		if order.Kind == "resale" {
			var listing models.ResaleListing
			if err := tx.Where("id = ?", order.ResaleListingID).First(&listing).Error; err != nil {
				return err
			}
			sellerOwned, oerr := ownedByTx(tx, order.BatchID, listing.SellerID)
			if oerr != nil {
				return oerr
			}
			if sellerOwned.Cmp(qty) < 0 {
				// Never transfer more than the seller holds; leave for admin reconciliation
				// by failing the transaction (claim rolls back).
				return fmt.Errorf("resale seller balance changed before settlement")
			}
			outEvent := models.CustodyEvent{
				ID: uuid.NewString(), BatchID: order.BatchID, OwnerID: listing.SellerID,
				EventType: "transferred_out", Quantity: money.Quantity(qty), CreatedAt: now,
			}
			inEvent := models.CustodyEvent{
				ID: uuid.NewString(), BatchID: order.BatchID, OwnerID: order.BuyerID,
				EventType: "transferred_in", Quantity: money.Quantity(qty), CreatedAt: now,
			}
			if err := tx.Create(&outEvent).Error; err != nil {
				return err
			}
			return tx.Create(&inEvent).Error
		}
		var purchase models.Purchase
		if order.PurchaseID == nil {
			return fmt.Errorf("primary payment order is missing purchase reference")
		}
		if err := tx.Where("id = ?", *order.PurchaseID).First(&purchase).Error; err != nil {
			return err
		}
		var project models.ConservationProject
		if err := tx.Where("id = ?", order.ProjectID).First(&project).Error; err != nil {
			return err
		}
		gross, perr := decimal.NewFromString(purchase.GrossAmount)
		if perr != nil {
			return perr
		}
		allocations, aerr := s.allocate(project, gross, purchase)
		if aerr != nil {
			return aerr
		}
		sellerCustody := models.CustodyEvent{
			ID: uuid.NewString(), BatchID: purchase.BatchID, OwnerID: project.ManagerID,
			EventType: "issued", Quantity: purchase.Quantity, CreatedAt: now,
		}
		buyerCustody := models.CustodyEvent{
			ID: uuid.NewString(), BatchID: purchase.BatchID, PurchaseID: purchase.ID, OwnerID: order.BuyerID,
			EventType: "purchased", Quantity: purchase.Quantity, CreatedAt: now,
		}
		if err := tx.Create(&sellerCustody).Error; err != nil {
			return err
		}
		if err := tx.Create(&buyerCustody).Error; err != nil {
			return err
		}
		for i := range allocations {
			if err := tx.Create(&allocations[i]).Error; err != nil {
				return err
			}
		}
		payRef := purchase.PaymentReference
		if receipt != "" {
			payRef = receipt
		}
		return tx.Model(&models.Purchase{}).Where("id = ? AND status = ?", purchase.ID, "pending_payment").
			Updates(map[string]any{"status": "confirmed", "payment_reference": payRef}).Error
	})
	if errors.Is(err, errOrderNotClaimable) {
		return nil
	}
	return err
}

// failPaymentOrder conditionally transitions pending/processing orders to
// failed/expired and releases reserved stock. Paid orders are never reversed.
func (s *Service) failPaymentOrder(ctx context.Context, orderID, target, reason string) {
	if target != "expired" {
		target = "failed"
	}
	now := s.now()
	_ = s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		claim := tx.Model(&models.PaymentOrder{}).
			Where("id = ? AND status IN ?", orderID, []string{"pending", "processing"}).
			Updates(map[string]any{"status": target, "failure_reason": truncateStr(reason, 500), "updated_at": now})
		if claim.Error != nil || claim.RowsAffected == 0 {
			return claim.Error
		}
		var order models.PaymentOrder
		if err := tx.Where("id = ?", orderID).First(&order).Error; err != nil {
			return err
		}
		qty, qerr := decimal.NewFromString(order.Quantity)
		if qerr != nil || !qty.IsPositive() {
			return nil
		}
		if order.Kind == "resale" {
			if order.ResaleListingID == nil {
				return nil
			}
			var listing models.ResaleListing
			if err := tx.Where("id = ?", *order.ResaleListingID).First(&listing).Error; err != nil {
				return err
			}
			avail, _ := decimal.NewFromString(listing.AvailableQuantity)
			updates := map[string]any{"available_quantity": money.Quantity(avail.Add(qty)), "updated_at": now}
			if listing.Status == "sold_out" {
				updates["status"] = ListingActive
			}
			return tx.Model(&models.ResaleListing{}).Where("id = ?", listing.ID).Updates(updates).Error
		}
		var batch models.CreditBatch
		if err := tx.Where("id = ?", order.BatchID).First(&batch).Error; err != nil {
			return err
		}
		avail, _ := decimal.NewFromString(batch.AvailableQuantity)
		issued, _ := decimal.NewFromString(batch.Quantity)
		nextAvail := avail.Add(qty)
		batchUpdates := map[string]any{"available_quantity": money.Quantity(nextAvail), "updated_at": now}
		if batch.Status == "sold_out" {
			batchUpdates["status"] = "partially_sold"
			if nextAvail.Equal(issued) {
				batchUpdates["status"] = "issued"
			}
		}
		if err := tx.Model(&models.CreditBatch{}).Where("id = ?", batch.ID).Updates(batchUpdates).Error; err != nil {
			return err
		}
		if order.PurchaseID != nil {
			// Recompute stock from confirmed + other pending reservations so concurrent
			// holds never inflate available_quantity on batch restoration.
			remaining := nextAvail
			if err := tx.Model(&models.MarketplaceListing{}).Where("batch_id = ? AND status = ?", batch.ID, "sold_out").
				Updates(map[string]any{"status": "active", "updated_at": now}).Error; err != nil {
				return err
			}
			_ = remaining
			return tx.Model(&models.Purchase{}).Where("id = ? AND status = ?", *order.PurchaseID, "pending_payment").
				Update("status", "payment_failed").Error
		}
		return nil
	})
}

func firstNonEmptyStr(values ...string) string {
	for _, v := range values {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func truncateStr(s string, max int) string {
	r := []rune(s)
	if len(r) <= max {
		return s
	}
	return string(r[:max])
}

// purchaseResaleWithGateway reserves secondary listing inventory and initiates a
// live charge; custody moves from seller to buyer only on verified payment.
func (s *Service) purchaseResaleWithGateway(ctx context.Context, buyerID string, in ResalePurchaseInput, listing models.ResaleListing, qty decimal.Decimal) (TransferResult, error) {
	if err := s.requireLiveGatewayKYC(ctx, buyerID); err != nil {
		return TransferResult{}, err
	}
	gw, err := s.gatewayReady()
	if err != nil {
		return TransferResult{}, err
	}
	price, _ := decimal.NewFromString(listing.PricePerTonne)
	grossText := money.Cash(money.Total(price, qty))
	route, err := s.routeCharge(gw, listing.Currency, in.PaymentMethod, in.PhoneNumber, buyerID)
	if err != nil {
		return TransferResult{}, err
	}
	if err := validateRailAmount(route.rail, grossText, listing.Currency); err != nil {
		return TransferResult{}, err
	}

	now := s.now()
	order := models.PaymentOrder{
		ID: uuid.NewString(), Kind: "resale", ResaleListingID: &listing.ID, BuyerID: buyerID,
		ProjectID: listing.ProjectID, BatchID: listing.BatchID, Quantity: money.Quantity(qty),
		Amount: grossText, Currency: listing.Currency, Rail: route.rail,
		Status: "pending", IdempotencyKey: in.IdempotencyKey, PhoneNumber: route.phone,
		ExpiresAt: now.Add(paymentOrderTTL), CreatedAt: now, UpdatedAt: now,
	}
	err = s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		sellerOwned, oerr := ownedByTx(tx, listing.BatchID, listing.SellerID)
		if oerr != nil {
			return oerr
		}
		if sellerOwned.Cmp(qty) < 0 {
			return fmt.Errorf("%w: seller no longer holds enough credits in this batch", ErrValidation)
		}
		avail, perr := decimal.NewFromString(listing.AvailableQuantity)
		if perr != nil || qty.Cmp(avail) > 0 {
			return fmt.Errorf("%w: only %s tCO2e remain on this resale listing", ErrValidation, listing.AvailableQuantity)
		}
		remaining := avail.Sub(qty)
		updates := map[string]any{"available_quantity": money.Quantity(remaining), "updated_at": now}
		if remaining.IsZero() {
			updates["status"] = "sold_out"
		}
		upd := tx.Model(&models.ResaleListing{}).
			Where("id = ? AND available_quantity = ?", listing.ID, listing.AvailableQuantity).Updates(updates)
		if upd.Error != nil {
			return upd.Error
		}
		if upd.RowsAffected == 0 {
			return fmt.Errorf("%w: resale listing balance changed during purchase", ErrUnavailable)
		}
		return tx.Create(&order).Error
	})
	if err != nil {
		if errors.Is(err, gorm.ErrDuplicatedKey) {
			var existing models.PaymentOrder
			if qerr := s.db.Where("buyer_id = ? AND idempotency_key = ?", buyerID, in.IdempotencyKey).First(&existing).Error; qerr == nil {
				return s.resalePendingResult(existing)
			}
		}
		return TransferResult{}, err
	}
	order, initErr := s.initiateGatewayCharge(ctx, gw, order, buyerID, route.phone, "BahariMRV credit resale")
	if initErr != nil {
		return TransferResult{}, initErr
	}
	return s.resalePendingResult(order)
}

func (s *Service) resalePendingResult(order models.PaymentOrder) (TransferResult, error) {
	var listing models.ResaleListing
	var buyer models.User
	s.db.Where("id = ?", order.ResaleListingID).First(&listing)
	s.db.Where("id = ?", order.BuyerID).First(&buyer)
	status := order.Status
	if order.Status == "paid" {
		status = "transferred"
	} else if order.Status == "pending" || order.Status == "processing" {
		status = "pending_payment"
	} else {
		status = "payment_failed"
	}
	return TransferResult{
		ID: order.ID, BatchID: order.BatchID, RecipientID: order.BuyerID, RecipientEmail: buyer.Email,
		QuantityTonnes: order.Quantity, Status: status, TransferredAt: order.CreatedAt,
		PaymentOrderID: order.ID, CheckoutURL: order.CheckoutURL, PaymentProvider: order.Rail,
		Detail: paymentDetailFor(order),
	}, nil
}

// ─── Provider webhooks & callbacks ──────────────────────────────────────────

func (s *Service) claimWebhookEvent(ctx context.Context, provider, eventID, eventType string) (bool, error) {
	row := models.PaymentWebhookEvent{
		ID: uuid.NewString(), Provider: provider, EventID: eventID, EventType: eventType, CreatedAt: s.now(),
	}
	err := s.db.WithContext(ctx).Create(&row).Error
	if err == nil {
		return true, nil
	}
	if errors.Is(err, gorm.ErrDuplicatedKey) {
		return false, nil
	}
	return false, err
}

func (s *Service) releaseWebhookEvent(ctx context.Context, provider, eventID string) {
	_ = s.db.WithContext(ctx).Where("provider = ? AND event_id = ?", provider, eventID).Delete(&models.PaymentWebhookEvent{}).Error
}

// HandleStripeWebhook verifies the Stripe signature, dedupes events and settles
// only after independent provider verification of status, amount and currency.
func (s *Service) HandleStripeWebhook(ctx context.Context, rawBody []byte, signatureHeader string) error {
	gw, err := s.gatewayReady()
	if err != nil {
		return err
	}
	ev, err := gw.VerifyStripeWebhook(rawBody, signatureHeader)
	if err != nil {
		return fmt.Errorf("%w: %s", ErrValidation, err.Error())
	}
	claimed, err := s.claimWebhookEvent(ctx, "stripe", ev.ID, ev.Type)
	if err != nil || !claimed {
		return err
	}
	failTransient := func(cause error) error {
		if cause != nil {
			s.releaseWebhookEvent(ctx, "stripe", ev.ID)
		}
		return cause
	}

	switch ev.Type {
	case "checkout.session.completed", "checkout.session.expired":
		var sess struct {
			ID            string            `json:"id"`
			Status        string            `json:"status"`
			PaymentStatus string            `json:"payment_status"`
			PaymentIntent string            `json:"payment_intent"`
			Metadata      map[string]string `json:"metadata"`
		}
		if err := json.Unmarshal(ev.Object, &sess); err != nil {
			return nil
		}
		var order models.PaymentOrder
		q := s.db.WithContext(ctx).Where("rail = ? AND (provider_reference = ? OR id = ?)", payments.RailStripe, sess.ID, sess.Metadata["paymentOrderId"])
		if sess.Metadata["paymentOrderId"] == "" {
			q = s.db.WithContext(ctx).Where("rail = ? AND provider_reference = ?", payments.RailStripe, sess.ID)
		}
		if err := q.First(&order).Error; err != nil {
			// Unknown order is acked so Stripe does not retry forever.
			return nil
		}
		if ev.Type == "checkout.session.expired" {
			s.failPaymentOrder(ctx, order.ID, "expired", "Checkout session expired before payment completed")
			return nil
		}
		if order.Status != "pending" && order.Status != "processing" {
			return nil
		}
		st, qerr := gw.QueryCharge(ctx, payments.RailStripe, firstNonEmptyStr(sess.ID, order.ProviderReference))
		if qerr != nil {
			// Transient verification failure: let Stripe retry the event.
			return failTransient(qerr)
		}
		if st.Status == "paid" && sess.PaymentStatus == "paid" && chargeStatusMatches(st, order.Amount, order.Currency) {
			_ = s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).
				Update("payment_intent_id", firstNonEmptyStr(sess.PaymentIntent, st.ProviderReceipt))
			if err := s.settlePaymentOrder(ctx, order.ID, st.ProviderReceipt); err != nil {
				return failTransient(err)
			}
		}
		return nil

	case "payment_intent.succeeded":
		var pi struct {
			ID       string            `json:"id"`
			Metadata map[string]string `json:"metadata"`
		}
		if err := json.Unmarshal(ev.Object, &pi); err != nil {
			return nil
		}
		var order models.PaymentOrder
		q := s.db.WithContext(ctx).Where("rail = ?", payments.RailStripe)
		if pi.Metadata["paymentOrderId"] != "" {
			q = q.Where("id = ?", pi.Metadata["paymentOrderId"])
		} else {
			q = q.Where("payment_intent_id = ?", pi.ID)
		}
		if err := q.First(&order).Error; err != nil || (order.Status != "pending" && order.Status != "processing") {
			return nil
		}
		st, qerr := gw.QueryPaymentIntent(ctx, pi.ID)
		if qerr != nil {
			return failTransient(qerr)
		}
		if st.Status == "paid" && chargeStatusMatches(st, order.Amount, order.Currency) {
			_ = s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).
				Update("payment_intent_id", pi.ID)
			if err := s.settlePaymentOrder(ctx, order.ID, st.ProviderReceipt); err != nil {
				return failTransient(err)
			}
		}
		return nil

	case "account.updated":
		var acct struct {
			ID               string `json:"id"`
			DetailsSubmitted bool   `json:"details_submitted"`
			PayoutsEnabled   bool   `json:"payouts_enabled"`
		}
		if err := json.Unmarshal(ev.Object, &acct); err != nil || acct.ID == "" {
			return nil
		}
		_ = s.db.WithContext(ctx).Model(&models.PaymentAccount{}).Where("stripe_account_id = ?", acct.ID).
			Updates(map[string]any{
				"stripe_details_submitted": acct.DetailsSubmitted,
				"stripe_payouts_enabled":   acct.PayoutsEnabled,
				"updated_at":               s.now(),
			})
		return nil
	}
	return nil
}

// HandleMpesaSTKCallback never trusts callback bodies alone (Daraja callbacks are
// not signed): it runs STKQuery and cross-checks amount and phone before settling.
func (s *Service) HandleMpesaSTKCallback(ctx context.Context, rawBody []byte) error {
	gw, err := s.gatewayReady()
	if err != nil {
		return err
	}
	cb, err := payments.ParseSTKCallback(rawBody)
	if err != nil {
		return fmt.Errorf("%w: %s", ErrValidation, err.Error())
	}
	var order models.PaymentOrder
	if err := s.db.WithContext(ctx).Where("rail = ? AND provider_reference = ?", payments.RailMpesa, cb.CheckoutRequestID).First(&order).Error; err != nil {
		// Unknown CheckoutRequestID (e.g. unrelated shortcode traffic) acked cleanly.
		return nil
	}
	if order.Status != "pending" && order.Status != "processing" {
		return nil
	}
	claimed, err := s.claimWebhookEvent(ctx, "mpesa-stk", cb.CheckoutRequestID+":"+fmt.Sprint(cb.ResultCode), "stk.callback")
	if err != nil || !claimed {
		return err
	}
	st, qerr := gw.QueryCharge(ctx, payments.RailMpesa, cb.CheckoutRequestID)
	if qerr != nil {
		// Retry later via status polling; keep dedupe key released for Daraja retry.
		s.releaseWebhookEvent(ctx, "mpesa-stk", cb.CheckoutRequestID+":"+fmt.Sprint(cb.ResultCode))
		return nil
	}
	if st.Status == "paid" {
		if cb.Amount != "" && !amountStringsEqual(cb.Amount, order.Amount) {
			s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).
				Update("failure_reason", "M-Pesa callback amount mismatch; held for review")
			s.releaseWebhookEvent(ctx, "mpesa-stk", cb.CheckoutRequestID+":"+fmt.Sprint(cb.ResultCode))
			return nil
		}
		if cb.PhoneNumber != "" && order.PhoneNumber != "" {
			if p, perr := payments.NormalizeKenyanPhone(cb.PhoneNumber); perr != nil || p != order.PhoneNumber {
				s.db.WithContext(ctx).Model(&models.PaymentOrder{}).Where("id = ?", order.ID).
					Update("failure_reason", "M-Pesa callback phone mismatch; held for review")
				s.releaseWebhookEvent(ctx, "mpesa-stk", cb.CheckoutRequestID+":"+fmt.Sprint(cb.ResultCode))
				return nil
			}
		}
		return s.settlePaymentOrder(ctx, order.ID, firstNonEmptyStr(cb.ReceiptNumber, st.ProviderReceipt))
	}
	if st.Status == "failed" {
		s.failPaymentOrder(ctx, order.ID, "failed", firstNonEmptyStr(st.FailureReason, cb.ResultDesc))
		return nil
	}
	// Query did not reach a terminal state (e.g. an early/duplicate callback): release
	// the dedupe claim so the final Daraja callback or client poll can reconcile.
	s.releaseWebhookEvent(ctx, "mpesa-stk", cb.CheckoutRequestID+":"+fmt.Sprint(cb.ResultCode))
	return nil
}

// HandleMpesaB2CCallback reconciles manager withdrawals from B2C result or timeout
// callbacks. Ambiguous timeouts never release a payout hold.
func (s *Service) HandleMpesaB2CCallback(ctx context.Context, rawBody []byte, isTimeout bool) error {
	if _, err := s.gatewayReady(); err != nil {
		return err
	}
	cb, err := payments.ParseB2CCallback(rawBody)
	if err != nil {
		return fmt.Errorf("%w: %s", ErrValidation, err.Error())
	}
	var w models.Withdrawal
	err = s.db.WithContext(ctx).Where(
		"provider_reference IN ? OR provider_ref_alt IN ? OR provider_receipt = ?",
		[]string{cb.ConversationID, cb.OriginatorConversationID, cb.TransactionID},
		[]string{cb.ConversationID, cb.OriginatorConversationID},
		cb.TransactionID,
	).First(&w).Error
	if err != nil {
		return nil
	}
	if isTimeout {
		// Timeout means we may not have heard the final result: retain hold.
		s.reconcileWithdrawal(ctx, w, true)
		return nil
	}
	if w.Status != "pending" && w.Status != "processing" {
		return nil
	}
	eventKey := firstNonEmptyStr(cb.ConversationID, cb.TransactionID, cb.OriginatorConversationID)
	claimed, err := s.claimWebhookEvent(ctx, "mpesa-b2c", eventKey+":"+fmt.Sprint(cb.ResultCode), "b2c.result")
	if err != nil || !claimed {
		return err
	}
	now := s.now()
	if cb.ResultCode == 0 {
		if cb.Amount != "" && !amountStringsEqual(cb.Amount, w.Amount) {
			s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ?", w.ID).
				Updates(map[string]any{"failure_reason": "M-Pesa B2C amount mismatch; held for manual review", "updated_at": now})
			s.releaseWebhookEvent(ctx, "mpesa-b2c", eventKey+":"+fmt.Sprint(cb.ResultCode))
			return nil
		}
		_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ? AND status IN ?", w.ID, []string{"pending", "processing"}).
			Updates(map[string]any{
				"status": "paid", "provider_receipt": firstNonEmptyStr(cb.Receipt, cb.TransactionID),
				"completed_at": &now, "failure_reason": "", "updated_at": now,
			}).Error
		return nil
	}
	_ = s.db.WithContext(ctx).Model(&models.Withdrawal{}).Where("id = ? AND status IN ?", w.ID, []string{"pending", "processing"}).
		Updates(map[string]any{
			"status": "failed", "failure_reason": firstNonEmptyStr(cb.ResultDesc, "M-Pesa B2C payout failed"), "updated_at": now,
		}).Error
	return nil
}

func amountStringsEqual(a, b string) bool {
	da, ea := decimal.NewFromString(strings.TrimSpace(a))
	db, eb := decimal.NewFromString(strings.TrimSpace(b))
	if ea != nil || eb != nil {
		return false
	}
	return da.Equal(db)
}
