package market

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"log/slog"
	"path/filepath"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/money"
	"github.com/google/uuid"
	"github.com/jung-kurt/gofpdf"
	"github.com/shopspring/decimal"
	"gorm.io/gorm"
)

// ─── Batch Issuance Certificate Upload / Download ─────────────────────────────

func (s *Service) AttachBatchCertificate(userID, batchID string, isAdmin bool, filename, mimeType string, body io.Reader) (models.CreditBatch, error) {
	if s.evidence == nil || s.pruner == nil {
		return models.CreditBatch{}, fmt.Errorf("%w: certificate storage is unavailable", ErrUnavailable)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", batchID).First(&batch).Error; err != nil {
		return models.CreditBatch{}, ErrNotFound
	}
	if !isAdmin {
		if err := s.projects.AssertProjectManager(userID, batch.ProjectID); err != nil {
			return models.CreditBatch{}, ErrForbidden
		}
	}
	data, err := io.ReadAll(io.LimitReader(body, 25*1024*1024+1))
	if err != nil {
		return models.CreditBatch{}, fmt.Errorf("%w: could not read certificate upload", ErrValidation)
	}
	if len(data) == 0 {
		return models.CreditBatch{}, fmt.Errorf("%w: certificate file is empty", ErrValidation)
	}
	if len(data) > 25*1024*1024 {
		return models.CreditBatch{}, fmt.Errorf("%w: certificate exceeds 25 MB limit", ErrValidation)
	}
	sum := sha256.Sum256(data)
	digest := hex.EncodeToString(sum[:])
	fileID := uuid.NewString()
	uri, storedHash, _, err := s.evidence.Put("credit-certificates", fileID, digest, bytes.NewReader(data))
	if err != nil {
		return models.CreditBatch{}, err
	}
	safeName := filepath.Base(strings.TrimSpace(filename))
	if safeName == "" || safeName == "." {
		safeName = "certificate.pdf"
	}
	if strings.TrimSpace(mimeType) == "" {
		mimeType = "application/pdf"
	}
	now := s.now()
	previous := batch.CertificateURI
	updates := map[string]any{
		"certificate_uri":    uri,
		"certificate_name":   safeName,
		"certificate_sha256": storedHash,
		"certificate_mime":   mimeType,
		"updated_at":         now,
	}
	if err := s.db.Model(&models.CreditBatch{}).Where("id = ?", batch.ID).Updates(updates).Error; err != nil {
		// No row ever named the new object, so it is unreachable the moment this
		// returns. Leaving it means every refused upload adds a blob to the store.
		_ = s.evidence.Delete(uri)
		return models.CreditBatch{}, err
	}
	if previous != "" && previous != uri {
		// The reference check covers every table that can name a stored object, not
		// just batches: a certificate path is the evidence store's, and a row in
		// another table could be pointing at the same file.
		if err := s.pruner.Release(context.Background(), previous); err != nil {
			slog.Warn("replaced certificate could not be removed", "error", err)
		}
	}
	if err := s.db.Where("id = ?", batch.ID).First(&batch).Error; err != nil {
		return models.CreditBatch{}, err
	}
	return batch, nil
}

func (s *Service) OpenBatchCertificate(userID, batchID string, isAdmin bool) (io.ReadCloser, int64, models.CreditBatch, error) {
	if s.evidence == nil {
		return nil, 0, models.CreditBatch{}, fmt.Errorf("%w: certificate storage is unavailable", ErrUnavailable)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", batchID).First(&batch).Error; err != nil {
		return nil, 0, models.CreditBatch{}, ErrNotFound
	}
	if !isAdmin {
		if err := s.projects.AssertProjectAccess(userID, batch.ProjectID); err != nil {
			// Buyers holding or viewing an active listing may inspect the certificate.
			var active int64
			s.db.Model(&models.MarketplaceListing{}).Where("batch_id = ? AND status = ?", batch.ID, ListingActive).Count(&active)
			if active == 0 {
				return nil, 0, models.CreditBatch{}, ErrForbidden
			}
		}
	}
	if batch.CertificateURI == "" {
		return nil, 0, models.CreditBatch{}, ErrNotFound
	}
	reader, size, err := s.evidence.Open(batch.CertificateURI)
	if err != nil {
		return nil, 0, models.CreditBatch{}, err
	}
	return reader, size, batch, nil
}

// TryIssueOnChain invokes the configured chain adapter's carbon_credit::issue_credit
// when a batch is reconciled and has a linked activity + manager identity.
func (s *Service) TryIssueOnChain(ctx context.Context, batch models.CreditBatch) models.CreditBatch {
	if s.chainAdapter == nil || batch.ChainCreditObjectID != "" {
		return batch
	}
	var project models.ConservationProject
	if err := s.db.Where("id = ?", batch.ProjectID).First(&project).Error; err != nil {
		return batch
	}
	var provision models.IdentityProvision
	if err := s.db.Where("user_id = ? AND state = ?", project.ManagerID, models.IdentityActive).First(&provision).Error; err != nil || provision.Address == "" {
		return batch
	}
	qty, err := decimal.NewFromString(batch.Quantity)
	if err != nil || !qty.IsPositive() {
		return batch
	}
	kg := qty.Mul(decimal.NewFromInt(1000)).Round(0).IntPart()
	if kg <= 0 {
		return batch
	}
	recordID := batch.ID
	if batch.ActivityID != nil && *batch.ActivityID != "" {
		recordID = *batch.ActivityID
	}
	res, err := s.chainAdapter.IssueCarbonCredit(ctx, chain.CarbonCreditIssueRequest{
		Recipient:            provision.Address,
		ConservationRecordID: recordID,
		ActivityType:         "mangrove_planting",
		EarnerDID:            provision.DID,
		KgCO2e:               uint64(kg),
		VintageYear:          uint64(batch.Vintage),
		Standard:             batch.RegistryName,
	})
	if err != nil || res.ObjectID == "" {
		return batch
	}
	s.db.Model(&models.CreditBatch{}).Where("id = ?", batch.ID).Updates(map[string]any{
		"chain_credit_object_id": res.ObjectID,
		"chain_tx_ref":           res.TransactionRef,
		"updated_at":             s.now(),
	})
	batch.ChainCreditObjectID = res.ObjectID
	batch.ChainTxRef = res.TransactionRef
	return batch
}

// TryTransferOnChain records an on-chain carbon_credit transfer when the batch
// has a minted object ID and the recipient holds an active DID address.
func (s *Service) TryTransferOnChain(ctx context.Context, batch models.CreditBatch, recipientID string) {
	if s.chainAdapter == nil || batch.ChainCreditObjectID == "" {
		return
	}
	var provision models.IdentityProvision
	if err := s.db.Where("user_id = ? AND state = ?", recipientID, models.IdentityActive).First(&provision).Error; err != nil || provision.Address == "" {
		return
	}
	_, _ = s.chainAdapter.TransferCarbonCredit(ctx, chain.CarbonCreditTransferRequest{
		CreditObjectID: batch.ChainCreditObjectID,
		NewHolder:      provision.Address,
	})
}

// TryRetireOnChain records an on-chain carbon_credit retirement when the batch
// has a minted object ID.
func (s *Service) TryRetireOnChain(ctx context.Context, batch models.CreditBatch, reason string) {
	if s.chainAdapter == nil || batch.ChainCreditObjectID == "" {
		return
	}
	_, _ = s.chainAdapter.RetireCarbonCredit(ctx, chain.CarbonCreditRetireRequest{
		CreditObjectID: batch.ChainCreditObjectID,
		Reason:         reason,
	})
}

func lockedResaleTx(db *gorm.DB, batchID, sellerID string) (decimal.Decimal, error) {
	var rows []models.ResaleListing
	if err := db.Where("batch_id = ? AND seller_id = ? AND status IN ?", batchID, sellerID, []string{ListingActive, ListingPaused}).Find(&rows).Error; err != nil {
		return decimal.Zero, err
	}
	locked := decimal.Zero
	for _, row := range rows {
		avail, err := decimal.NewFromString(row.AvailableQuantity)
		if err != nil {
			return decimal.Zero, ErrUnavailable
		}
		locked = locked.Add(avail)
	}
	return locked, nil
}

// ─── Forward Orders (pre-issuance reservations) ───────────────────────────────

type ForwardOrderInput struct {
	ListingID      string `json:"listingId"`
	QuantityTonnes string `json:"quantityTonnes"`
	Notes          string `json:"notes"`
	StepUpCode     string `json:"stepUpCode"`
	IdempotencyKey string `json:"idempotencyKey"`
}

func (s *Service) CreateForwardOrder(ctx context.Context, buyerID string, in ForwardOrderInput) (models.ForwardOrder, error) {
	if strings.TrimSpace(in.IdempotencyKey) == "" {
		return models.ForwardOrder{}, fmt.Errorf("%w: an idempotency key is required", ErrValidation)
	}
	if replay, ok := s.replayForward(buyerID, actionForwardReservation, in.IdempotencyKey); ok {
		return replay, nil
	}
	if err := s.stepUp.Consume(buyerID, in.StepUpCode, StepUpForwardReservation); err != nil {
		return models.ForwardOrder{}, ErrStepUp
	}
	qty, err := money.ParseQuantity(in.QuantityTonnes)
	if err != nil || !qty.IsPositive() {
		return models.ForwardOrder{}, fmt.Errorf("%w: quantityTonnes must be a positive decimal", ErrValidation)
	}
	var listing models.MarketplaceListing
	if err := s.db.Where("id = ? AND status = ?", in.ListingID, ListingActive).First(&listing).Error; err != nil {
		return models.ForwardOrder{}, ErrNotFound
	}
	if listing.ProductType != ProductForward {
		return models.ForwardOrder{}, fmt.Errorf("%w: only forward listings accept pre-issuance reservations", ErrValidation)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", listing.BatchID).First(&batch).Error; err != nil {
		return models.ForwardOrder{}, ErrNotFound
	}
	unitPrice, err := decimal.NewFromString(listing.PricePerTonne)
	if err != nil {
		return models.ForwardOrder{}, ErrUnavailable
	}
	gross := money.Total(unitPrice, qty)
	now := s.now()
	order := models.ForwardOrder{
		ID:          uuid.NewString(),
		ListingID:   listing.ID,
		BatchID:     batch.ID,
		ProjectID:   batch.ProjectID,
		BuyerID:     buyerID,
		Quantity:    money.Quantity(qty),
		UnitPrice:   money.Cash(unitPrice),
		GrossAmount: money.Cash(gross),
		Currency:    listing.Currency,
		Status:      "reserved",
		PaymentMode: s.paymentMode,
		Notes:       strings.TrimSpace(in.Notes),
		CreatedAt:   now,
		UpdatedAt:   now,
	}
	if err := s.db.WithContext(ctx).Create(&order).Error; err != nil {
		return models.ForwardOrder{}, err
	}
	s.persist(ctx, buyerID, actionForwardReservation, in.IdempotencyKey, order)
	return order, nil
}

func (s *Service) replayForward(userID, action, key string) (models.ForwardOrder, bool) {
	var record models.SyncAction
	err := s.db.Where("user_id = ? AND client_id = ? AND action_type = ? AND status = ?",
		userID, key, action, "completed").First(&record).Error
	if err != nil {
		return models.ForwardOrder{}, false
	}
	var order models.ForwardOrder
	if json.Unmarshal(record.Response, &order) != nil || order.ID == "" {
		return models.ForwardOrder{}, false
	}
	return order, true
}

func (s *Service) ListForwardOrders(buyerID string) ([]models.ForwardOrder, error) {
	var items []models.ForwardOrder
	if err := s.db.Where("buyer_id = ?", buyerID).Order("created_at desc").Find(&items).Error; err != nil {
		return nil, err
	}
	return items, nil
}

func (s *Service) CancelForwardOrder(buyerID, orderID string) (models.ForwardOrder, error) {
	var order models.ForwardOrder
	if err := s.db.Where("id = ?", orderID).First(&order).Error; err != nil {
		return models.ForwardOrder{}, ErrNotFound
	}
	if order.BuyerID != buyerID {
		return models.ForwardOrder{}, ErrForbidden
	}
	if order.Status != "reserved" {
		return models.ForwardOrder{}, fmt.Errorf("%w: only reserved forward orders can be cancelled", ErrValidation)
	}
	now := s.now()
	if err := s.db.Model(&models.ForwardOrder{}).Where("id = ?", order.ID).
		Updates(map[string]any{"status": "cancelled", "updated_at": now}).Error; err != nil {
		return models.ForwardOrder{}, err
	}
	order.Status = "cancelled"
	order.UpdatedAt = now
	return order, nil
}

func (s *Service) ListProjectForwardOrders(userID, projectID string) ([]models.ForwardOrder, error) {
	if err := s.projects.AssertProjectAccess(userID, projectID); err != nil {
		return nil, ErrForbidden
	}
	var items []models.ForwardOrder
	if err := s.db.Where("project_id = ?", projectID).Order("created_at desc").Find(&items).Error; err != nil {
		return nil, err
	}
	return items, nil
}

func (s *Service) ListAllForwardOrders() ([]models.ForwardOrder, error) {
	var items []models.ForwardOrder
	if err := s.db.Order("created_at desc").Find(&items).Error; err != nil {
		return nil, err
	}
	return items, nil
}

func (s *Service) FulfillForwardOrder(userID, orderID string, isAdmin bool) (models.ForwardOrder, error) {
	var order models.ForwardOrder
	if err := s.db.Where("id = ?", orderID).First(&order).Error; err != nil {
		return models.ForwardOrder{}, ErrNotFound
	}
	if !isAdmin {
		if err := s.projects.AssertProjectManager(userID, order.ProjectID); err != nil {
			return models.ForwardOrder{}, ErrForbidden
		}
	}
	if order.Status != "reserved" {
		return models.ForwardOrder{}, fmt.Errorf("%w: only reserved forward orders can be fulfilled", ErrValidation)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", order.BatchID).First(&batch).Error; err != nil {
		return models.ForwardOrder{}, ErrNotFound
	}
	if batch.ReconciledAt == nil {
		return models.ForwardOrder{}, fmt.Errorf("%w: cannot fulfill a forward order before the batch is reconciled", ErrValidation)
	}
	now := s.now()
	if err := s.db.Model(&models.ForwardOrder{}).Where("id = ?", order.ID).
		Updates(map[string]any{"status": "fulfilled", "updated_at": now}).Error; err != nil {
		return models.ForwardOrder{}, err
	}
	order.Status = "fulfilled"
	order.UpdatedAt = now
	return order, nil
}

// ─── Secondary Resale Listings ────────────────────────────────────────────────

type CreateResaleInput struct {
	BatchID        string `json:"batchId"`
	QuantityTonnes string `json:"quantityTonnes"`
	PricePerTonne  string `json:"pricePerTonne"`
	Currency       string `json:"currency"`
}

type ResaleListingView struct {
	ID              string       `json:"id"`
	BatchID         string       `json:"batchId"`
	ProjectID       string       `json:"projectId"`
	ProjectName     string       `json:"projectName"`
	Vintage         string       `json:"vintage"`
	RegistryName    string       `json:"registryName"`
	SellerID        string       `json:"sellerId"`
	QuantityTonnes  string       `json:"quantityTonnes"`
	AvailableTonnes string       `json:"availableTonnes"`
	PricePerTonne   money.Amount `json:"pricePerTonne"`
	Status          string       `json:"status"`
	Mode            string       `json:"mode"`
	CreatedAt       time.Time    `json:"createdAt"`
}

type ResalePurchaseInput struct {
	QuantityTonnes string `json:"quantityTonnes"`
	StepUpCode     string `json:"stepUpCode"`
	IdempotencyKey string `json:"idempotencyKey"`
	PaymentMethod  string `json:"paymentMethod,omitempty"`
	PhoneNumber    string `json:"phoneNumber,omitempty"`
}

func (s *Service) CreateResaleListing(sellerID string, in CreateResaleInput) (ResaleListingView, error) {
	qty, err := money.ParseQuantity(in.QuantityTonnes)
	if err != nil || !qty.IsPositive() {
		return ResaleListingView{}, fmt.Errorf("%w: quantityTonnes must be a positive decimal", ErrValidation)
	}
	price, err := money.ParseMoney(in.PricePerTonne)
	if err != nil || !price.IsPositive() {
		return ResaleListingView{}, fmt.Errorf("%w: pricePerTonne must be a positive decimal", ErrValidation)
	}
	currency := strings.ToUpper(strings.TrimSpace(in.Currency))
	if currency == "" {
		currency = "USD"
	}
	if len(currency) != 3 {
		return ResaleListingView{}, fmt.Errorf("%w: currency must be a 3-letter ISO code", ErrValidation)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", in.BatchID).First(&batch).Error; err != nil {
		return ResaleListingView{}, ErrNotFound
	}
	owned, err := s.ownedBy(batch.ID, sellerID)
	if err != nil {
		return ResaleListingView{}, err
	}
	if owned.Cmp(qty) < 0 {
		return ResaleListingView{}, fmt.Errorf("%w: this account holds %s tCO2e of this batch", ErrValidation, money.Quantity(owned))
	}
	now := s.now()
	row := models.ResaleListing{
		ID:                uuid.NewString(),
		BatchID:           batch.ID,
		ProjectID:         batch.ProjectID,
		SellerID:          sellerID,
		Quantity:          money.Quantity(qty),
		AvailableQuantity: money.Quantity(qty),
		PricePerTonne:     money.Cash(price),
		Currency:          currency,
		Status:            ListingActive,
		CreatedAt:         now,
		UpdatedAt:         now,
	}
	err = s.db.Transaction(func(tx *gorm.DB) error {
		currentOwned, checkErr := ownedByTx(tx, batch.ID, sellerID)
		if checkErr != nil {
			return checkErr
		}
		locked, lockErr := lockedResaleTx(tx, batch.ID, sellerID)
		if lockErr != nil {
			return lockErr
		}
		availableToList := currentOwned.Sub(locked)
		if availableToList.Cmp(qty) < 0 {
			return fmt.Errorf("%w: only %s tCO2e are unlocked to list (%s tCO2e already listed)", ErrValidation, money.Quantity(availableToList), money.Quantity(locked))
		}
		return tx.Create(&row).Error
	})
	if err != nil {
		return ResaleListingView{}, err
	}
	var project models.ConservationProject
	s.db.Where("id = ?", batch.ProjectID).First(&project)
	return s.resaleView(row, batch, project), nil
}

func (s *Service) ListMyResaleListings(sellerID string) ([]ResaleListingView, error) {
	var rows []models.ResaleListing
	if err := s.db.Where("seller_id = ?", sellerID).Order("created_at desc").Find(&rows).Error; err != nil {
		return nil, err
	}
	out := make([]ResaleListingView, 0, len(rows))
	for _, row := range rows {
		var batch models.CreditBatch
		if err := s.db.Where("id = ?", row.BatchID).First(&batch).Error; err != nil {
			continue
		}
		var project models.ConservationProject
		s.db.Where("id = ?", row.ProjectID).First(&project)
		out = append(out, s.resaleView(row, batch, project))
	}
	return out, nil
}

func (s *Service) ListResaleListings() ([]ResaleListingView, error) {
	var rows []models.ResaleListing
	if err := s.db.Where("status = ?", ListingActive).Order("created_at desc").Find(&rows).Error; err != nil {
		return nil, err
	}
	out := make([]ResaleListingView, 0, len(rows))
	for _, row := range rows {
		var batch models.CreditBatch
		if err := s.db.Where("id = ?", row.BatchID).First(&batch).Error; err != nil {
			continue
		}
		var project models.ConservationProject
		s.db.Where("id = ?", row.ProjectID).First(&project)
		out = append(out, s.resaleView(row, batch, project))
	}
	return out, nil
}

func (s *Service) UpdateResaleListing(userID, listingID string, isAdmin bool, status string) (ResaleListingView, error) {
	var row models.ResaleListing
	if err := s.db.Where("id = ?", listingID).First(&row).Error; err != nil {
		return ResaleListingView{}, ErrNotFound
	}
	if !isAdmin && row.SellerID != userID {
		return ResaleListingView{}, ErrForbidden
	}
	switch status {
	case ListingActive, ListingPaused, ListingDelisted:
	default:
		return ResaleListingView{}, fmt.Errorf("%w: status must be active, paused, or delisted", ErrValidation)
	}
	if err := s.db.Model(&models.ResaleListing{}).Where("id = ?", row.ID).
		Updates(map[string]any{"status": status, "updated_at": s.now()}).Error; err != nil {
		return ResaleListingView{}, err
	}
	row.Status = status
	var batch models.CreditBatch
	s.db.Where("id = ?", row.BatchID).First(&batch)
	var project models.ConservationProject
	s.db.Where("id = ?", row.ProjectID).First(&project)
	return s.resaleView(row, batch, project), nil
}

func (s *Service) PurchaseResaleListing(ctx context.Context, buyerID, listingID string, in ResalePurchaseInput) (TransferResult, error) {
	if strings.TrimSpace(in.IdempotencyKey) == "" {
		return TransferResult{}, fmt.Errorf("%w: an idempotency key is required", ErrValidation)
	}
	if replay, ok := s.replayTransfer(buyerID, actionResalePurchase, in.IdempotencyKey); ok {
		return replay, nil
	}
	if s.paymentMode == "live" {
		var existing models.PaymentOrder
		if err := s.db.WithContext(ctx).Where("buyer_id = ? AND idempotency_key = ? AND kind = ?", buyerID, in.IdempotencyKey, "resale").First(&existing).Error; err == nil {
			if existing.Status == "pending" || existing.Status == "processing" {
				existing = s.reconcilePaymentOrder(ctx, existing)
			}
			return s.resalePendingResult(existing)
		}
	}
	if err := s.stepUp.Consume(buyerID, in.StepUpCode, StepUpPurchase); err != nil {
		return TransferResult{}, ErrStepUp
	}
	qty, err := money.ParseQuantity(in.QuantityTonnes)
	if err != nil || !qty.IsPositive() {
		return TransferResult{}, fmt.Errorf("%w: quantityTonnes must be a positive decimal", ErrValidation)
	}
	var listing models.ResaleListing
	if err := s.db.Where("id = ? AND status = ?", listingID, ListingActive).First(&listing).Error; err != nil {
		return TransferResult{}, ErrNotFound
	}
	if listing.SellerID == buyerID {
		return TransferResult{}, fmt.Errorf("%w: cannot purchase your own resale listing", ErrValidation)
	}
	avail, err := decimal.NewFromString(listing.AvailableQuantity)
	if err != nil || qty.Cmp(avail) > 0 {
		return TransferResult{}, fmt.Errorf("%w: only %s tCO2e remain on this resale listing", ErrValidation, listing.AvailableQuantity)
	}
	if s.paymentMode == "live" {
		return s.purchaseResaleWithGateway(ctx, buyerID, in, listing, qty)
	}
	now := s.now()
	remaining := avail.Sub(qty)
	nextStatus := ListingActive
	if remaining.IsZero() {
		nextStatus = "sold_out"
	}
	outEvent := models.CustodyEvent{
		ID: uuid.NewString(), BatchID: listing.BatchID, OwnerID: listing.SellerID,
		EventType: "transferred_out", Quantity: money.Quantity(qty), CreatedAt: now,
	}
	inEvent := models.CustodyEvent{
		ID: uuid.NewString(), BatchID: listing.BatchID, OwnerID: buyerID,
		EventType: "transferred_in", Quantity: money.Quantity(qty), CreatedAt: now,
	}
	err = s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		sellerOwned, checkErr := ownedByTx(tx, listing.BatchID, listing.SellerID)
		if checkErr != nil {
			return checkErr
		}
		if sellerOwned.Cmp(qty) < 0 {
			return fmt.Errorf("%w: seller no longer holds enough credits in this batch", ErrValidation)
		}
		upd := tx.Model(&models.ResaleListing{}).
			Where("id = ? AND available_quantity = ?", listing.ID, listing.AvailableQuantity).
			Updates(map[string]any{"available_quantity": money.Quantity(remaining), "status": nextStatus, "updated_at": now})
		if upd.Error != nil {
			return upd.Error
		}
		if upd.RowsAffected == 0 {
			return fmt.Errorf("%w: resale listing balance changed during purchase", ErrUnavailable)
		}
		if err := tx.Create(&outEvent).Error; err != nil {
			return err
		}
		return tx.Create(&inEvent).Error
	})
	if err != nil {
		return TransferResult{}, err
	}
	var buyer models.User
	s.db.Where("id = ?", buyerID).First(&buyer)
	result := TransferResult{
		ID: outEvent.ID, BatchID: listing.BatchID, RecipientID: buyerID,
		RecipientEmail: buyer.Email, QuantityTonnes: money.Quantity(qty),
		Status: "transferred", TransferredAt: now,
	}
	s.persist(ctx, buyerID, actionResalePurchase, in.IdempotencyKey, result)
	return result, nil
}

func (s *Service) resaleView(row models.ResaleListing, batch models.CreditBatch, project models.ConservationProject) ResaleListingView {
	price, _ := decimal.NewFromString(row.PricePerTonne)
	return ResaleListingView{
		ID: row.ID, BatchID: row.BatchID, ProjectID: row.ProjectID,
		ProjectName: project.Name, Vintage: fmt.Sprint(batch.Vintage), RegistryName: batch.RegistryName,
		SellerID: row.SellerID, QuantityTonnes: row.Quantity, AvailableTonnes: row.AvailableQuantity,
		PricePerTonne: money.NewAmount(price, row.Currency), Status: row.Status,
		Mode: modeLabel(batch.AdapterMode, s.paymentMode), CreatedAt: row.CreatedAt,
	}
}

// ─── Purchase Receipts (JSON + PDF) ───────────────────────────────────────────

type PurchaseReceipt struct {
	PurchaseID          string       `json:"purchaseId"`
	ListingID           string       `json:"listingId"`
	BatchID             string       `json:"batchId"`
	ProjectName         string       `json:"projectName"`
	RegistryName        string       `json:"registryName"`
	RegistryIssuanceID  string       `json:"registryIssuanceId"`
	SerialRange         string       `json:"serialRange"`
	Vintage             int          `json:"vintage"`
	BuyerID             string       `json:"buyerId"`
	QuantityTonnes      string       `json:"quantityTonnes"`
	Total               money.Amount `json:"total"`
	Status              string       `json:"status"`
	PaymentMode         string       `json:"paymentMode"`
	SettlementReference string       `json:"settlementReference"`
	Notice              string       `json:"notice"`
	IssuedAt            time.Time    `json:"issuedAt"`
}

func (s *Service) BuildPurchaseReceipt(userID, purchaseID string, isAdmin bool) (PurchaseReceipt, error) {
	var p models.Purchase
	if err := s.db.Where("id = ?", purchaseID).First(&p).Error; err != nil {
		return PurchaseReceipt{}, ErrNotFound
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", p.BatchID).First(&batch).Error; err != nil {
		return PurchaseReceipt{}, ErrNotFound
	}
	if !isAdmin && p.BuyerID != userID {
		if err := s.projects.AssertProjectAccess(userID, batch.ProjectID); err != nil {
			return PurchaseReceipt{}, ErrForbidden
		}
	}
	var project models.ConservationProject
	s.db.Where("id = ?", batch.ProjectID).First(&project)
	gross, _ := decimal.NewFromString(p.GrossAmount)
	notice := "Live settlement receipt."
	if p.PaymentMode != "live" {
		notice = "SANDBOX RECEIPT — No funds moved and this document is not a tax invoice."
	}
	return PurchaseReceipt{
		PurchaseID: p.ID, ListingID: p.ListingID, BatchID: p.BatchID,
		ProjectName: project.Name, RegistryName: batch.RegistryName,
		RegistryIssuanceID: batch.RegistryIssuanceID,
		SerialRange:        batch.SerialStart + " - " + batch.SerialEnd,
		Vintage:            batch.Vintage, BuyerID: p.BuyerID,
		QuantityTonnes: p.Quantity, Total: money.NewAmount(gross, p.Currency),
		Status: p.Status, PaymentMode: p.PaymentMode,
		SettlementReference: p.PaymentReference, Notice: notice, IssuedAt: p.CreatedAt,
	}, nil
}

func RenderReceiptPDF(r PurchaseReceipt) ([]byte, error) {
	pdf := gofpdf.New("P", "mm", "A4", "")
	pdf.AddPage()
	pdf.SetFont("Helvetica", "B", 18)
	pdf.Cell(0, 12, "BahariMRV Credit Purchase Receipt")
	pdf.Ln(10)
	pdf.SetFont("Helvetica", "", 10)
	pdf.SetTextColor(96, 112, 128)
	pdf.Cell(0, 7, r.Notice)
	pdf.Ln(10)
	pdf.SetTextColor(20, 36, 52)
	rows := [][2]string{
		{"Purchase ID", r.PurchaseID},
		{"Project", r.ProjectName},
		{"Registry", r.RegistryName},
		{"Issuance ID", r.RegistryIssuanceID},
		{"Serial range", r.SerialRange},
		{"Vintage", fmt.Sprint(r.Vintage)},
		{"Quantity", r.QuantityTonnes + " tCO2e"},
		{"Total", r.Total.Currency + " " + r.Total.Amount},
		{"Status", r.Status},
		{"Payment mode", r.PaymentMode},
		{"Settlement reference", r.SettlementReference},
		{"Issued at (UTC)", r.IssuedAt.UTC().Format(time.RFC3339)},
	}
	for _, row := range rows {
		pdf.SetFont("Helvetica", "B", 10)
		pdf.CellFormat(52, 8, row[0], "B", 0, "L", false, 0, "")
		pdf.SetFont("Helvetica", "", 10)
		pdf.CellFormat(0, 8, row[1], "B", 1, "L", false, 0, "")
	}
	var buf bytes.Buffer
	if err := pdf.Output(&buf); err != nil {
		return nil, err
	}
	return buf.Bytes(), nil
}
