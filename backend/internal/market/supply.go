package market

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/money"
	"github.com/google/uuid"
	"github.com/shopspring/decimal"
	"gorm.io/gorm"
)

// ListingFilter narrows marketplace listings returned to buyers.
type ListingFilter struct {
	ProjectID   string
	ProductType string
	Vintage     int
	Search      string
	MinPrice    string
	MaxPrice    string
}

type CreateBatchInput struct {
	ActivityID         string `json:"activityId,omitempty"`
	RegistryName       string `json:"registryName"`
	RegistryIssuanceID string `json:"registryIssuanceId"`
	Vintage            int    `json:"vintage"`
	SerialStart        string `json:"serialStart"`
	SerialEnd          string `json:"serialEnd"`
	QuantityTonnes     string `json:"quantityTonnes"`
}

type ReconcileBatchInput struct {
	RegistryIssuanceID string `json:"registryIssuanceId"`
	SerialStart        string `json:"serialStart"`
	SerialEnd          string `json:"serialEnd"`
}

type CreateListingInput struct {
	BatchID       string `json:"batchId"`
	ProductType   string `json:"productType"`
	PricePerTonne string `json:"pricePerTonne"`
	Currency      string `json:"currency"`
	Status        string `json:"status"`
}

type UpdateListingInput struct {
	ProductType   string `json:"productType"`
	PricePerTonne string `json:"pricePerTonne"`
	Currency      string `json:"currency"`
	Status        string `json:"status"`
}

type Holding struct {
	BatchID      string `json:"batchId"`
	ProjectID    string `json:"projectId"`
	ProjectName  string `json:"projectName"`
	RegistryName string `json:"registryName"`
	Vintage      string `json:"vintage"`
	SerialStart  string `json:"serialStart"`
	SerialEnd    string `json:"serialEnd"`
	OwnedTonnes  string `json:"ownedTonnes"`
	AdapterMode  string `json:"adapterMode"`
	Reconciled   bool   `json:"reconciled"`
}

type OrderView struct {
	ID                  string       `json:"id"`
	ListingID           string       `json:"listingId"`
	BatchID             string       `json:"batchId"`
	ProjectID           string       `json:"projectId"`
	ProjectName         string       `json:"projectName"`
	Vintage             string       `json:"vintage"`
	RegistryName        string       `json:"registryName"`
	QuantityTonnes      string       `json:"quantityTonnes"`
	Total               money.Amount `json:"total"`
	Status              string       `json:"status"`
	Mode                string       `json:"mode"`
	SettlementReference string       `json:"settlementReference,omitempty"`
	CreatedAt           time.Time    `json:"createdAt"`
}

type TransferInput struct {
	RecipientEmail string `json:"recipientEmail"`
	QuantityTonnes string `json:"quantityTonnes"`
	StepUpCode     string `json:"stepUpCode"`
	IdempotencyKey string `json:"idempotencyKey"`
}

type TransferResult struct {
	ID              string    `json:"id"`
	BatchID         string    `json:"batchId"`
	RecipientID     string    `json:"recipientId"`
	RecipientEmail  string    `json:"recipientEmail"`
	QuantityTonnes  string    `json:"quantityTonnes"`
	Status          string    `json:"status"`
	TransferredAt   time.Time `json:"transferredAt"`
	PaymentOrderID  string    `json:"paymentOrderId,omitempty"`
	CheckoutURL     string    `json:"checkoutUrl,omitempty"`
	PaymentProvider string    `json:"paymentProvider,omitempty"`
	Detail          string    `json:"detail,omitempty"`
}

// FilteredListings returns active marketplace listings narrowed by optional query filters.
func (s *Service) FilteredListings(filter ListingFilter) ([]Listing, error) {
	items, err := s.Listings()
	if err != nil {
		return nil, err
	}
	var minPrice, maxPrice decimal.Decimal
	hasMin, hasMax := false, false
	if strings.TrimSpace(filter.MinPrice) != "" {
		v, parseErr := money.ParseMoney(filter.MinPrice)
		if parseErr != nil {
			return nil, fmt.Errorf("%w: invalid minPrice", ErrValidation)
		}
		minPrice, hasMin = v, true
	}
	if strings.TrimSpace(filter.MaxPrice) != "" {
		v, parseErr := money.ParseMoney(filter.MaxPrice)
		if parseErr != nil {
			return nil, fmt.Errorf("%w: invalid maxPrice", ErrValidation)
		}
		maxPrice, hasMax = v, true
	}
	search := strings.ToLower(strings.TrimSpace(filter.Search))
	out := make([]Listing, 0, len(items))
	for _, item := range items {
		if filter.ProjectID != "" && item.ProjectID != filter.ProjectID {
			continue
		}
		if filter.ProductType != "" && item.ProductType != filter.ProductType {
			continue
		}
		if filter.Vintage > 0 && item.Vintage != fmt.Sprint(filter.Vintage) {
			continue
		}
		if search != "" {
			hay := strings.ToLower(item.ProjectName + " " + item.Registry.Name + " " + item.Vintage + " " + item.BatchID)
			if !strings.Contains(hay, search) {
				continue
			}
		}
		if hasMin || hasMax {
			price, parseErr := decimal.NewFromString(item.PricePerTonne.Amount)
			if parseErr != nil {
				continue
			}
			if hasMin && price.Cmp(minPrice) < 0 {
				continue
			}
			if hasMax && price.Cmp(maxPrice) > 0 {
				continue
			}
		}
		out = append(out, item)
	}
	return out, nil
}

// CreateCreditBatch registers a project's issuance claim awaiting registry reconciliation.
// It never self-reconciles: reconciliation must come from an admin review or live registry adapter.
func (s *Service) CreateCreditBatch(userID, projectID string, in CreateBatchInput) (models.CreditBatch, error) {
	if err := s.projects.AssertProjectManager(userID, projectID); err != nil {
		return models.CreditBatch{}, ErrForbidden
	}
	var project models.ConservationProject
	if err := s.db.Where("id = ?", projectID).First(&project).Error; err != nil {
		return models.CreditBatch{}, ErrNotFound
	}
	registryName := strings.TrimSpace(in.RegistryName)
	issuanceID := strings.TrimSpace(in.RegistryIssuanceID)
	serialStart := strings.TrimSpace(in.SerialStart)
	serialEnd := strings.TrimSpace(in.SerialEnd)
	if registryName == "" || issuanceID == "" || serialStart == "" || serialEnd == "" {
		return models.CreditBatch{}, fmt.Errorf("%w: registryName, registryIssuanceId, serialStart, and serialEnd are required", ErrValidation)
	}
	now := s.now()
	if in.Vintage < 2000 || in.Vintage > now.Year()+1 {
		return models.CreditBatch{}, fmt.Errorf("%w: vintage must be between 2000 and %d", ErrValidation, now.Year()+1)
	}
	qty, err := money.ParseQuantity(in.QuantityTonnes)
	if err != nil || !qty.IsPositive() {
		return models.CreditBatch{}, fmt.Errorf("%w: quantityTonnes must be a positive decimal", ErrValidation)
	}
	var dup int64
	s.db.Model(&models.CreditBatch{}).Where("registry_issuance_id = ?", issuanceID).Count(&dup)
	if dup > 0 {
		return models.CreditBatch{}, fmt.Errorf("%w: a batch with registry issuance ID %q already exists", ErrValidation, issuanceID)
	}
	s.db.Model(&models.CreditBatch{}).Where("serial_start = ? AND serial_end = ?", serialStart, serialEnd).Count(&dup)
	if dup > 0 {
		return models.CreditBatch{}, fmt.Errorf("%w: that serial range is already registered", ErrValidation)
	}

	var activityPtr *string
	if aid := strings.TrimSpace(in.ActivityID); aid != "" {
		var activity models.ConservationActivity
		if err := s.db.Where("id = ? AND project_id = ?", aid, projectID).First(&activity).Error; err != nil {
			return models.CreditBatch{}, fmt.Errorf("%w: linked activity not found in this project", ErrValidation)
		}
		if activity.Status != models.ActivityVerified {
			return models.CreditBatch{}, fmt.Errorf("%w: only independently verified activities can be linked to a credit batch", ErrValidation)
		}
		s.db.Model(&models.CreditBatch{}).Where("activity_id = ?", aid).Count(&dup)
		if dup > 0 {
			return models.CreditBatch{}, fmt.Errorf("%w: this conservation activity is already linked to another credit batch", ErrValidation)
		}
		activityPtr = &aid
	}

	batch := models.CreditBatch{
		ID:                 uuid.NewString(),
		ProjectID:          projectID,
		ActivityID:         activityPtr,
		RegistryIssuanceID: issuanceID,
		RegistryName:       registryName,
		Vintage:            in.Vintage,
		SerialStart:        serialStart,
		SerialEnd:          serialEnd,
		Quantity:           money.Quantity(qty),
		AvailableQuantity:  money.Quantity(qty),
		Status:             "pending_reconciliation",
		AdapterMode:        s.registryMode,
		CreatedAt:          now,
		UpdatedAt:          now,
	}
	if err := s.db.Create(&batch).Error; err != nil {
		return models.CreditBatch{}, err
	}
	return batch, nil
}

// ProjectCreditBatches lists credit batches registered under a project.
func (s *Service) ProjectCreditBatches(userID, projectID string) ([]models.CreditBatch, error) {
	if err := s.projects.AssertProjectAccess(userID, projectID); err != nil {
		return nil, ErrForbidden
	}
	var batches []models.CreditBatch
	if err := s.db.Where("project_id = ?", projectID).Order("created_at desc").Find(&batches).Error; err != nil {
		return nil, err
	}
	return batches, nil
}

// ReconcileCreditBatch records registry reconciliation for a credit batch.
// AdapterMode always stays bound to the server's configured REGISTRY_MODE so sandbox
// batches can never be mislabelled as live registry issuances.
func (s *Service) ReconcileCreditBatch(batchID string, in ReconcileBatchInput) (models.CreditBatch, error) {
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", batchID).First(&batch).Error; err != nil {
		return models.CreditBatch{}, ErrNotFound
	}
	if batch.Status == "partially_sold" || batch.Status == "sold_out" {
		return models.CreditBatch{}, fmt.Errorf("%w: cannot re-reconcile a batch that already has recorded sales", ErrValidation)
	}
	updates := map[string]any{}
	if v := strings.TrimSpace(in.RegistryIssuanceID); v != "" {
		var dup int64
		s.db.Model(&models.CreditBatch{}).Where("registry_issuance_id = ? AND id != ?", v, batch.ID).Count(&dup)
		if dup > 0 {
			return models.CreditBatch{}, fmt.Errorf("%w: a batch with registry issuance ID %q already exists", ErrValidation, v)
		}
		updates["registry_issuance_id"] = v
	}
	nextStart := batch.SerialStart
	nextEnd := batch.SerialEnd
	if v := strings.TrimSpace(in.SerialStart); v != "" {
		updates["serial_start"] = v
		nextStart = v
	}
	if v := strings.TrimSpace(in.SerialEnd); v != "" {
		updates["serial_end"] = v
		nextEnd = v
	}
	if nextStart != batch.SerialStart || nextEnd != batch.SerialEnd {
		var dup int64
		s.db.Model(&models.CreditBatch{}).Where("serial_start = ? AND serial_end = ? AND id != ?", nextStart, nextEnd, batch.ID).Count(&dup)
		if dup > 0 {
			return models.CreditBatch{}, fmt.Errorf("%w: that serial range is already registered", ErrValidation)
		}
	}
	now := s.now()
	updates["reconciled_at"] = &now
	updates["status"] = "issued"
	updates["updated_at"] = now
	if err := s.db.Model(&models.CreditBatch{}).Where("id = ?", batch.ID).Updates(updates).Error; err != nil {
		return models.CreditBatch{}, err
	}
	if err := s.db.Where("id = ?", batch.ID).First(&batch).Error; err != nil {
		return models.CreditBatch{}, err
	}
	return batch, nil
}

// CreateListing publishes or drafts a marketplace listing for a project's credit batch.
func (s *Service) CreateListing(userID string, in CreateListingInput) (Listing, error) {
	if strings.TrimSpace(in.BatchID) == "" {
		return Listing{}, fmt.Errorf("%w: batchId is required", ErrValidation)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", in.BatchID).First(&batch).Error; err != nil {
		return Listing{}, ErrNotFound
	}
	if err := s.projects.AssertProjectManager(userID, batch.ProjectID); err != nil {
		return Listing{}, ErrForbidden
	}
	var project models.ConservationProject
	if err := s.db.Where("id = ?", batch.ProjectID).First(&project).Error; err != nil {
		return Listing{}, ErrNotFound
	}
	if project.CommunityShareBPS <= 0 || project.CommunityShareBPS >= money.BasisPointsWhole {
		return Listing{}, fmt.Errorf("%w: configure a project community revenue share before listing credits", ErrValidation)
	}
	available, err := decimal.NewFromString(batch.AvailableQuantity)
	if err != nil || !available.IsPositive() {
		return Listing{}, fmt.Errorf("%w: this batch has no available tonnes to list", ErrValidation)
	}
	var existing int64
	s.db.Model(&models.MarketplaceListing{}).Where("batch_id = ?", batch.ID).Count(&existing)
	if existing > 0 {
		return Listing{}, fmt.Errorf("%w: a listing already exists for this batch", ErrValidation)
	}
	productType := strings.TrimSpace(in.ProductType)
	if productType == "" {
		productType = ProductRegistryIssued
	}
	if productType != ProductRegistryIssued && productType != ProductForward {
		return Listing{}, fmt.Errorf("%w: productType must be registry_issued or forward", ErrValidation)
	}
	price, err := money.ParseMoney(in.PricePerTonne)
	if err != nil || !price.IsPositive() {
		return Listing{}, fmt.Errorf("%w: pricePerTonne must be a positive decimal", ErrValidation)
	}
	currency := strings.ToUpper(strings.TrimSpace(in.Currency))
	if currency == "" {
		currency = "USD"
	}
	if len(currency) != 3 {
		return Listing{}, fmt.Errorf("%w: currency must be a 3-letter ISO code", ErrValidation)
	}
	status := strings.TrimSpace(in.Status)
	if status == "" {
		status = ListingActive
	}
	if status != ListingDraft && status != ListingActive {
		return Listing{}, fmt.Errorf("%w: initial status must be draft or active", ErrValidation)
	}

	now := s.now()
	row := models.MarketplaceListing{
		ID:            uuid.NewString(),
		BatchID:       batch.ID,
		ProjectID:     batch.ProjectID,
		ProductType:   productType,
		PricePerTonne: money.Cash(price),
		Currency:      currency,
		Status:        status,
		CreatedAt:     now,
		UpdatedAt:     now,
	}
	if err := s.db.Create(&row).Error; err != nil {
		return Listing{}, err
	}
	return s.listingView(row, batch, project), nil
}

// UpdateListing updates price, currency, productType, or lifecycle status for a listing.
// When isAdmin is true, project-manager ownership is bypassed.
func (s *Service) UpdateListing(userID, listingID string, isAdmin bool, in UpdateListingInput) (Listing, error) {
	var row models.MarketplaceListing
	if err := s.db.Where("id = ?", listingID).First(&row).Error; err != nil {
		return Listing{}, ErrNotFound
	}
	if !isAdmin {
		if err := s.projects.AssertProjectManager(userID, row.ProjectID); err != nil {
			return Listing{}, ErrForbidden
		}
	}
	updates := map[string]any{}
	if v := strings.TrimSpace(in.ProductType); v != "" {
		if v != ProductRegistryIssued && v != ProductForward {
			return Listing{}, fmt.Errorf("%w: productType must be registry_issued or forward", ErrValidation)
		}
		updates["product_type"] = v
	}
	if v := strings.TrimSpace(in.PricePerTonne); v != "" {
		price, err := money.ParseMoney(v)
		if err != nil || !price.IsPositive() {
			return Listing{}, fmt.Errorf("%w: pricePerTonne must be a positive decimal", ErrValidation)
		}
		updates["price_per_tonne"] = money.Cash(price)
	}
	if v := strings.ToUpper(strings.TrimSpace(in.Currency)); v != "" {
		if len(v) != 3 {
			return Listing{}, fmt.Errorf("%w: currency must be a 3-letter ISO code", ErrValidation)
		}
		updates["currency"] = v
	}
	if v := strings.TrimSpace(in.Status); v != "" {
		switch v {
		case ListingDraft, ListingActive, ListingPaused, ListingDelisted:
			if v == ListingActive {
				var batch models.CreditBatch
				if err := s.db.Where("id = ?", row.BatchID).First(&batch).Error; err == nil {
					if avail, parseErr := decimal.NewFromString(batch.AvailableQuantity); parseErr == nil && !avail.IsPositive() {
						return Listing{}, fmt.Errorf("%w: cannot activate a listing for a sold-out batch", ErrValidation)
					}
				}
			}
			updates["status"] = v
		default:
			return Listing{}, fmt.Errorf("%w: status must be draft, active, paused, or delisted", ErrValidation)
		}
	}
	if len(updates) == 0 {
		return Listing{}, fmt.Errorf("%w: no fields provided to update", ErrValidation)
	}
	updates["updated_at"] = s.now()
	if err := s.db.Model(&models.MarketplaceListing{}).Where("id = ?", row.ID).Updates(updates).Error; err != nil {
		return Listing{}, err
	}
	if err := s.db.Where("id = ?", row.ID).First(&row).Error; err != nil {
		return Listing{}, err
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", row.BatchID).First(&batch).Error; err != nil {
		return Listing{}, ErrNotFound
	}
	var project models.ConservationProject
	if err := s.db.Where("id = ?", row.ProjectID).First(&project).Error; err != nil {
		return Listing{}, ErrNotFound
	}
	return s.listingView(row, batch, project), nil
}

// ProjectListings returns all listings (any status) belonging to a project.
func (s *Service) ProjectListings(userID, projectID string) ([]Listing, error) {
	if err := s.projects.AssertProjectAccess(userID, projectID); err != nil {
		return nil, ErrForbidden
	}
	var rows []models.MarketplaceListing
	if err := s.db.Where("project_id = ?", projectID).Order("created_at desc").Find(&rows).Error; err != nil {
		return nil, err
	}
	var project models.ConservationProject
	if err := s.db.Where("id = ?", projectID).First(&project).Error; err != nil {
		return nil, ErrNotFound
	}
	out := make([]Listing, 0, len(rows))
	for _, row := range rows {
		var batch models.CreditBatch
		if err := s.db.Where("id = ?", row.BatchID).First(&batch).Error; err != nil {
			continue
		}
		out = append(out, s.listingView(row, batch, project))
	}
	return out, nil
}

// Holdings computes net credit batch balances held by the given user from CustodyEvent history.
func (s *Service) Holdings(userID string) ([]Holding, error) {
	var events []models.CustodyEvent
	if err := s.db.Where("owner_id = ?", userID).Find(&events).Error; err != nil {
		return nil, err
	}
	seen := map[string]bool{}
	batchIDs := make([]string, 0)
	for _, ev := range events {
		if !seen[ev.BatchID] {
			seen[ev.BatchID] = true
			batchIDs = append(batchIDs, ev.BatchID)
		}
	}
	out := make([]Holding, 0, len(batchIDs))
	for _, batchID := range batchIDs {
		owned, err := s.ownedBy(batchID, userID)
		if err != nil || !owned.IsPositive() {
			continue
		}
		var batch models.CreditBatch
		if err := s.db.Where("id = ?", batchID).First(&batch).Error; err != nil {
			continue
		}
		var project models.ConservationProject
		projectName := ""
		if err := s.db.Where("id = ?", batch.ProjectID).First(&project).Error; err == nil {
			projectName = project.Name
		}
		out = append(out, Holding{
			BatchID:      batch.ID,
			ProjectID:    batch.ProjectID,
			ProjectName:  projectName,
			RegistryName: batch.RegistryName,
			Vintage:      fmt.Sprint(batch.Vintage),
			SerialStart:  batch.SerialStart,
			SerialEnd:    batch.SerialEnd,
			OwnedTonnes:  money.Quantity(owned),
			AdapterMode:  batch.AdapterMode,
			Reconciled:   batch.ReconciledAt != nil && batch.AdapterMode == "live",
		})
	}
	return out, nil
}

// Orders returns the buyer's purchase history enriched with project and batch metadata.
func (s *Service) Orders(buyerID string) ([]OrderView, error) {
	var rows []models.Purchase
	if err := s.db.Where("buyer_id = ?", buyerID).Order("created_at desc").Find(&rows).Error; err != nil {
		return nil, err
	}
	out := make([]OrderView, 0, len(rows))
	for _, p := range rows {
		var batch models.CreditBatch
		s.db.Where("id = ?", p.BatchID).First(&batch)
		var project models.ConservationProject
		s.db.Where("id = ?", batch.ProjectID).First(&project)
		gross, _ := decimal.NewFromString(p.GrossAmount)
		out = append(out, OrderView{
			ID:                  p.ID,
			ListingID:           p.ListingID,
			BatchID:             p.BatchID,
			ProjectID:           batch.ProjectID,
			ProjectName:         project.Name,
			Vintage:             fmt.Sprint(batch.Vintage),
			RegistryName:        batch.RegistryName,
			QuantityTonnes:      p.Quantity,
			Total:               money.NewAmount(gross, p.Currency),
			Status:              p.Status,
			Mode:                modeLabel(batch.AdapterMode, p.PaymentMode),
			SettlementReference: p.PaymentReference,
			CreatedAt:           p.CreatedAt,
		})
	}
	return out, nil
}

// Transfer records a secondary custody transfer between two registered accounts.
func (s *Service) Transfer(ctx context.Context, ownerID, batchID string, in TransferInput) (TransferResult, error) {
	if strings.TrimSpace(in.IdempotencyKey) == "" {
		return TransferResult{}, fmt.Errorf("%w: an idempotency key is required", ErrValidation)
	}
	if replay, ok := s.replayTransfer(ownerID, actionTransfer, in.IdempotencyKey); ok {
		return replay, nil
	}
	if err := s.stepUp.Consume(ownerID, in.StepUpCode, StepUpTransfer); err != nil {
		return TransferResult{}, ErrStepUp
	}
	qty, err := money.ParseQuantity(in.QuantityTonnes)
	if err != nil || !qty.IsPositive() {
		return TransferResult{}, fmt.Errorf("%w: quantityTonnes must be a positive decimal", ErrValidation)
	}
	email := strings.ToLower(strings.TrimSpace(in.RecipientEmail))
	if email == "" {
		return TransferResult{}, fmt.Errorf("%w: recipientEmail is required", ErrValidation)
	}
	var recipient models.User
	if err := s.db.Where("LOWER(email) = ?", email).First(&recipient).Error; err != nil {
		return TransferResult{}, fmt.Errorf("%w: recipient account not found", ErrNotFound)
	}
	if recipient.ID == ownerID {
		return TransferResult{}, fmt.Errorf("%w: cannot transfer credits to your own account", ErrValidation)
	}
	var batch models.CreditBatch
	if err := s.db.Where("id = ?", batchID).First(&batch).Error; err != nil {
		return TransferResult{}, ErrNotFound
	}
	owned, err := s.ownedBy(batch.ID, ownerID)
	if err != nil {
		return TransferResult{}, err
	}
	if owned.Cmp(qty) < 0 {
		return TransferResult{}, fmt.Errorf("%w: this account holds %s tCO2e of this batch", ErrValidation, money.Quantity(owned))
	}

	now := s.now()
	outEvent := models.CustodyEvent{
		ID: uuid.NewString(), BatchID: batch.ID, OwnerID: ownerID,
		EventType: "transferred_out", Quantity: money.Quantity(qty), CreatedAt: now,
	}
	inEvent := models.CustodyEvent{
		ID: uuid.NewString(), BatchID: batch.ID, OwnerID: recipient.ID,
		EventType: "transferred_in", Quantity: money.Quantity(qty), CreatedAt: now,
	}
	err = s.db.WithContext(ctx).Transaction(func(tx *gorm.DB) error {
		currentOwned, checkErr := ownedByTx(tx, batch.ID, ownerID)
		if checkErr != nil {
			return checkErr
		}
		locked, lockErr := lockedResaleTx(tx, batch.ID, ownerID)
		if lockErr != nil {
			return lockErr
		}
		unlocked := currentOwned.Sub(locked)
		if unlocked.Cmp(qty) < 0 {
			return fmt.Errorf("%w: only %s tCO2e are unlocked for transfer (%s tCO2e locked in resale listings)", ErrValidation, money.Quantity(unlocked), money.Quantity(locked))
		}
		if err := tx.Create(&outEvent).Error; err != nil {
			return err
		}
		return tx.Create(&inEvent).Error
	})
	if err != nil {
		return TransferResult{}, err
	}
	s.TryTransferOnChain(ctx, batch, recipient.ID)
	result := TransferResult{
		ID: outEvent.ID, BatchID: batch.ID, RecipientID: recipient.ID,
		RecipientEmail: recipient.Email, QuantityTonnes: money.Quantity(qty),
		Status: "transferred", TransferredAt: now,
	}
	s.persist(ctx, ownerID, actionTransfer, in.IdempotencyKey, result)
	return result, nil
}

func (s *Service) replayTransfer(userID, action, key string) (TransferResult, bool) {
	var record models.SyncAction
	err := s.db.Where("user_id = ? AND client_id = ? AND action_type = ? AND status = ?",
		userID, key, action, "completed").First(&record).Error
	if err != nil {
		return TransferResult{}, false
	}
	var result TransferResult
	if json.Unmarshal(record.Response, &result) != nil || result.ID == "" {
		return TransferResult{}, false
	}
	return result, true
}

// ReconciliationCases lists all reconciliation cases for admin review.
func (s *Service) ReconciliationCases() ([]models.ReconciliationCase, error) {
	var cases []models.ReconciliationCase
	if err := s.db.Order("created_at desc").Find(&cases).Error; err != nil {
		return nil, err
	}
	return cases, nil
}

// ResolveReconciliationCase updates a reconciliation case status between open and resolved.
func (s *Service) ResolveReconciliationCase(caseID, status string) (models.ReconciliationCase, error) {
	var record models.ReconciliationCase
	if err := s.db.Where("id = ?", caseID).First(&record).Error; err != nil {
		return models.ReconciliationCase{}, ErrNotFound
	}
	status = strings.TrimSpace(status)
	if status != "open" && status != "resolved" {
		return models.ReconciliationCase{}, fmt.Errorf("%w: status must be open or resolved", ErrValidation)
	}
	now := s.now()
	updates := map[string]any{"status": status}
	if status == "resolved" {
		updates["resolved_at"] = &now
	} else {
		updates["resolved_at"] = nil
	}
	if err := s.db.Model(&models.ReconciliationCase{}).Where("id = ?", record.ID).Updates(updates).Error; err != nil {
		return models.ReconciliationCase{}, err
	}
	if err := s.db.Where("id = ?", record.ID).First(&record).Error; err != nil {
		return models.ReconciliationCase{}, err
	}
	return record, nil
}

func (s *Service) listingView(row models.MarketplaceListing, batch models.CreditBatch, project models.ConservationProject) Listing {
	available, _ := decimal.NewFromString(batch.AvailableQuantity)
	unitPrice, _ := decimal.NewFromString(row.PricePerTonne)
	reconciled := batch.ReconciledAt != nil && batch.AdapterMode == "live"
	registryStatus := "pending"
	reference := ""
	if reconciled {
		registryStatus = "reconciled"
		reference = batch.RegistryIssuanceID
	}
	return Listing{
		ID:              row.ID,
		BatchID:         batch.ID,
		ProjectID:       batch.ProjectID,
		ProjectName:     project.Name,
		Vintage:         fmt.Sprint(batch.Vintage),
		ProductType:     row.ProductType,
		Status:          row.Status,
		Registry:        RegistryBlock{Name: batch.RegistryName, Status: registryStatus, Reference: reference},
		AvailableTonnes: money.Quantity(available),
		CoBenefits:      s.coBenefits(batch.ProjectID),
		PricePerTonne:   money.NewAmount(unitPrice, row.Currency),
		Mode:            modeLabel(batch.AdapterMode, s.paymentMode),
	}
}
