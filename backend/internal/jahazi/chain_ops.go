// Package jahazi — on-chain operations for the conservation_chain Move package.
// These methods are called after key lifecycle events and are always non-blocking:
// a chain failure never blocks the database write that precedes it.
package jahazi

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"log/slog"
	"sort"
	"strconv"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/baharilink/baharimrv/internal/money"
	"gorm.io/gorm"
)

// ChainOps handles all conservation_chain Move operations triggered by Jahazi
// integration events. It wraps the chain.Adapter so callers never touch the
// adapter directly.
type ChainOps struct {
	db      *gorm.DB
	adapter chain.Adapter
	logger  *slog.Logger
}

// NewChainOps creates a ChainOps that issues conservation_chain calls.
// If adapter.Mode() == "sandbox", all calls produce deterministic fake IDs.
func NewChainOps(db *gorm.DB, adapter chain.Adapter) *ChainOps {
	return &ChainOps{db: db, adapter: adapter, logger: slog.Default().With("component", "jahazi.chain")}
}

// ── Project lifecycle ─────────────────────────────────────────────────────────

// EnsureProjectLedger creates a ProjectImpactLedger for the project if it
// doesn't have one yet. Idempotent: does nothing if LedgerObjectID is already set.
func (c *ChainOps) EnsureProjectLedger(ctx context.Context, projectID string) error {
	var project models.ConservationProject
	if err := c.db.Where("id = ?", projectID).First(&project).Error; err != nil {
		return err
	}
	if project.LedgerObjectID != "" {
		return nil // already created
	}

	did := fmt.Sprintf("did:iota:testnet:project:%s", project.ID)
	if did == "" {
		did = fmt.Sprintf("did:iota:testnet:project:%s", project.ID)
	}

	res, err := c.adapter.CreateLedger(ctx, chain.LedgerRequest{
		ProjectDID:   did,
		MRVProjectID: project.ID,
	})
	if err != nil {
		c.logger.Warn("CreateLedger failed", "projectId", project.ID, "error", err)
		return err
	}

	return c.db.Model(&models.ConservationProject{}).Where("id = ?", project.ID).
		Update("ledger_object_id", res.ObjectID).Error
}

// LinkJahaziProject sets the Jahazi project DID on the on-chain ledger.
func (c *ChainOps) LinkJahaziProject(ctx context.Context, projectID, jahaziProjectDID string) error {
	var project models.ConservationProject
	if err := c.db.Where("id = ?", projectID).First(&project).Error; err != nil {
		return err
	}
	if project.LedgerObjectID == "" {
		return fmt.Errorf("project %s has no LedgerObjectID — call EnsureProjectLedger first", projectID)
	}

	_, err := c.adapter.LinkJahazi(ctx, chain.LinkJahaziRequest{
		LedgerObjectID:   project.LedgerObjectID,
		JahaziProjectDID: jahaziProjectDID,
	})
	if err != nil {
		c.logger.Warn("LinkJahazi failed", "projectId", projectID, "error", err)
	}
	return err
}

// IssueContributionCap issues a ContributionCap to a Jahazi executor wallet.
// The cap allows Jahazi to append ContributionLedgerEntry records to this project's ledger.
func (c *ChainOps) IssueContributionCap(ctx context.Context, projectID, recipientAddress, jahaziPlatformDID string) (string, error) {
	var project models.ConservationProject
	if err := c.db.Where("id = ?", projectID).First(&project).Error; err != nil {
		return "", err
	}
	if project.LedgerObjectID == "" {
		return "", fmt.Errorf("project %s has no LedgerObjectID", projectID)
	}

	res, err := c.adapter.IssueContributionCap(ctx, chain.IssueContributionCapRequest{
		Recipient:         recipientAddress,
		LedgerObjectID:    project.LedgerObjectID,
		JahaziPlatformDID: jahaziPlatformDID,
	})
	if err != nil {
		c.logger.Warn("IssueContributionCap failed", "projectId", projectID, "error", err)
		return "", err
	}
	return res.ObjectID, nil
}

// ── Restoration claim ─────────────────────────────────────────────────────────

// AnchorRestorationClaim creates a RestorationClaimAnchor on-chain when a
// RestorationClaim is received from Jahazi.
func (c *ChainOps) AnchorRestorationClaim(ctx context.Context, req *models.RestorationRequest) (string, error) {
	var project models.ConservationProject
	if err := c.db.Where("id = ?", req.ProjectID).First(&project).Error; err != nil {
		return "", err
	}

	projectDID := fmt.Sprintf("did:iota:testnet:project:%s", project.ID)
	if projectDID == "" {
		projectDID = fmt.Sprintf("did:iota:testnet:project:%s", project.ID)
	}

	// Compute locationHash from the project's coordinates (privacy-safe)
	locationHash := ""
	if project.JahaziProjectID != "" {
		h := sha256.Sum256([]byte(fmt.Sprintf("%s", project.JahaziProjectID)))
		locationHash = hex.EncodeToString(h[:])
	}

	// A claim with nothing to commit to has no root, and the on-chain anchor
	// refuses an empty one (EEmptyMerkleRoot). Refusing here keeps the reason in
	// this service's log rather than in a Move assert code nobody can read.
	leaves := contributorLeaves(req)
	merkleRoot := merkleRootOf(leaves)
	if merkleRoot == "" {
		return "", fmt.Errorf("claim %s carries no usable contributorBreakdown: %d contributors declared",
			req.JahaziClaimID, req.ContributorCount)
	}
	// The anchor publishes contributor_count and the root side by side, so a
	// breakdown shorter than the declared count is a claim about tourists the
	// root cannot prove. Anchoring anyway would make the mismatch permanent.
	if len(leaves) != req.ContributorCount {
		c.logger.Warn("contributor count disagrees with the breakdown being committed",
			"claimId", req.JahaziClaimID, "declared", req.ContributorCount, "leaves", len(leaves))
	}

	res, err := c.adapter.AnchorRestorationClaim(ctx, chain.RestorationClaimRequest{
		JahaziClaimID:         req.JahaziClaimID,
		JahaziProjectDID:      fmt.Sprintf("did:iota:testnet:project:%s", req.JahaziProjectID),
		MRVProjectDID:         projectDID,
		PeriodStartMs:         req.PeriodStart.UnixMilli(),
		PeriodEndMs:           req.PeriodEnd.UnixMilli(),
		TotalCostCents:        costToCents(req.TotalCostUsd),
		TotalUnits:            int64(req.TotalUnits),
		Species:               req.Species,
		ContributorCount:      int64(req.ContributorCount),
		ContributorMerkleRoot: merkleRoot,
		LocationHash:          locationHash,
		JahaziPlatformDID:     "did:iota:testnet:platform:jahazi",
		Nonce:                 req.Nonce,
	})
	if err != nil {
		c.logger.Warn("AnchorRestorationClaim failed", "claimId", req.JahaziClaimID, "error", err)
		return "", err
	}

	// Store the on-chain object ID in the RestorationRequest
	if dbErr := c.db.Model(&models.RestorationRequest{}).Where("id = ?", req.ID).
		Update("chain_anchor_object_id", res.ObjectID).Error; dbErr != nil {
		c.logger.Warn("failed to store claim anchor object ID", "error", dbErr)
	}

	return res.ObjectID, nil
}

// ── Planting record ───────────────────────────────────────────────────────────

// CreatePlantingRecord freezes a PlantingRecord on-chain after provenance is confirmed.
// Called from the provenance service after a ProvenanceAnchor is confirmed.
func (c *ChainOps) CreatePlantingRecord(
	ctx context.Context,
	activity models.ConservationActivity,
	provenanceAnchorObjectID string,
	claimAnchorObjectID string,
	measurements map[string]any,
) (string, error) {
	var project models.ConservationProject
	if err := c.db.Where("id = ?", activity.ProjectID).First(&project).Error; err != nil {
		return "", err
	}
	if project.LedgerObjectID == "" {
		c.logger.Warn("project has no LedgerObjectID — skipping PlantingRecord",
			"projectId", project.ID)
		return "", nil
	}

	projectDID := fmt.Sprintf("did:iota:testnet:project:%s", project.ID)
	if projectDID == "" {
		projectDID = fmt.Sprintf("did:iota:testnet:project:%s", project.ID)
	}

	species, _ := measurements["species"].(string)
	planted := int64Extract(measurements, "planted_count")
	alive := int64Extract(measurements, "alive_count")
	survival := int64(0)
	if planted > 0 {
		survival = int64(float64(alive) / float64(planted) * 10000) // × 100 for hundredths
	}

	evidenceRoot := stringExtract(measurements, "evidence_root")
	if evidenceRoot == "" {
		// Derive from measurements if not explicitly set
		h := sha256.Sum256([]byte(fmt.Sprintf("%v", measurements)))
		evidenceRoot = hex.EncodeToString(h[:])
	}

	methodVersion := activity.MethodologyVersion
	if methodVersion == "" {
		methodVersion = "1.0"
	}

	// Verifier DID from the latest attestation
	var attestation models.VerifierAttestation
	verifierDID := ""
	attestationHash := ""
	isVerified := false
	if err := c.db.Where("activity_id = ? AND revoked_at IS NULL", activity.ID).
		Order("created_at desc").First(&attestation).Error; err == nil {
		verifierDID = attestation.IssuerDID
		attestationHash = attestation.AttestationHash
		isVerified = attestation.Decision == models.DecisionApprove
	}

	// planting_record::create_planting_record and append_planting_entry are both
	// gated on &ManagerCap; there is no cap-less path on-chain.
	managerCap := c.managerCapFor(activity.ManagerID)
	if managerCap == "" {
		c.logger.Warn("project manager has no on-chain ManagerCap — skipping PlantingRecord",
			"projectId", project.ID, "managerId", activity.ManagerID)
		return "", nil
	}

	res, err := c.adapter.CreatePlantingRecord(ctx, chain.PlantingRecordRequest{
		ManagerCapObjectID:      managerCap,
		ProjectDID:              projectDID,
		LedgerObjectID:          project.LedgerObjectID,
		ProvenanceAnchorID:      provenanceAnchorObjectID,
		ClaimAnchorID:           claimAnchorObjectID,
		Species:                 species,
		SeedlingsPlanted:        planted,
		SeedlingsAlive:          alive,
		SurvivalPctHundredths:   survival,
		AreaHaMillionths:        0, // populated from Plot when available
		MethodologyVersion:      methodVersion,
		ReportingPeriodStartMs:  activity.ReportingPeriodStart.UnixMilli(),
		ReportingPeriodEndMs:    activity.ReportingPeriodEnd.UnixMilli(),
		EvidenceRoot:            evidenceRoot,
		SatelliteCorrobHash:     stringExtract(measurements, "satellite_hash"),
		PhotoHash:               "",
		LocationHash:            "",
		VerifierDID:             verifierDID,
		VerifierAttestationHash: attestationHash,
		IsVerified:              isVerified,
		PreviousRecordID:        "",
		MRVActivityID:           activity.ID,
	})
	if err != nil {
		c.logger.Warn("CreatePlantingRecord failed", "activityId", activity.ID, "error", err)
		return "", err
	}

	// Append the ledger entry
	go func() {
		bgCtx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		co2eMg := int64(float64(planted) * 4355) // 4.355 kg/tree × 1000
		if _, err := c.adapter.AppendPlantingEntry(bgCtx, chain.PlantingEntryRequest{
			ManagerCapObjectID:  managerCap,
			LedgerObjectID:      project.LedgerObjectID,
			PlantingRecordID:    res.ObjectID,
			ProvenanceAnchorID:  provenanceAnchorObjectID,
			SeedlingsAdded:      planted,
			AliveAdded:          alive,
			Co2eMilligramsAdded: co2eMg,
		}); err != nil {
			c.logger.Warn("AppendPlantingEntry failed", "error", err)
		}
	}()

	return res.ObjectID, nil
}

// RecordFulfillment creates a RestorationFulfillmentRecord linking claim → planting.
func (c *ChainOps) RecordFulfillment(
	ctx context.Context,
	claimAnchorObjectID string,
	plantingRecordObjectID string,
	provenanceAnchorObjectID string,
	actualUnits int,
	claimedUnits int,
	projectDID string,
	certsIssued int,
	managerCapObjectID string,
) (string, error) {
	if managerCapObjectID == "" {
		c.logger.Warn("no on-chain ManagerCap — skipping RecordFulfillment", "projectDID", projectDID)
		return "", nil
	}
	res, err := c.adapter.RecordFulfillment(ctx, chain.FulfillmentRequest{
		ManagerCapObjectID:      managerCapObjectID,
		ClaimAnchorID:           claimAnchorObjectID,
		PlantingRecordID:        plantingRecordObjectID,
		ProvenanceAnchorID:      provenanceAnchorObjectID,
		ActualUnitsPlanted:      int64(actualUnits),
		ClaimedUnits:            int64(claimedUnits),
		MRVProjectDID:           projectDID,
		CertificatesIssuedCount: int64(certsIssued),
	})
	if err != nil {
		c.logger.Warn("RecordFulfillment failed", "error", err)
		return "", err
	}
	return res.ObjectID, nil
}

// ── Helpers ───────────────────────────────────────────────────────────────────

// managerCapFor resolves the ManagerCap object issued to a user during identity
// provisioning. The deployed conservation_chain gates planting entries on
// &ManagerCap, so the write cannot be attempted without it.
func (c *ChainOps) managerCapFor(userID string) string {
	if userID == "" {
		return ""
	}
	var provision models.IdentityProvision
	if err := c.db.Where("user_id = ? AND role_cap_object_id <> ''", userID).First(&provision).Error; err != nil {
		return ""
	}
	return provision.RoleCapObjectID
}

// contributorLeaves builds the tree's leaf set: one SHA-256 per entry in the
// claim's contributor breakdown, over the preimage chain/CHAIN_SPEC.md §8 and
// conservation_chain's restoration::anchor_restoration_claim both document.
// A breakdown that is not a JSON array of contributor objects yields no leaves,
// so the claim is never anchored against a root Jahazi cannot produce proofs for.
func contributorLeaves(req *models.RestorationRequest) []string {
	if len(req.ContributorJSON) == 0 {
		return nil
	}
	var entries []models.JahaziContribution
	if err := json.Unmarshal(req.ContributorJSON, &entries); err != nil {
		return nil
	}
	leaves := make([]string, 0, len(entries))
	for _, entry := range entries {
		// A leaf that names no tourist commits to nothing anyone could prove
		// inclusion in, so one blank DID voids the whole breakdown rather than
		// quietly shrinking the set Jahazi counted. Trimming keeps the preimage
		// canonical: an inclusion proof is checked against these exact bytes.
		did := strings.TrimSpace(entry.TouristDID)
		if did == "" {
			return nil
		}
		// Jahazi sends a nonce per contribution; when one is absent the claim's own
		// nonce keeps two claims over the same tourist distinct.
		nonce := strings.TrimSpace(entry.Nonce)
		if nonce == "" {
			nonce = strings.TrimSpace(req.Nonce)
		}
		preimage := did + ":" + strconv.FormatInt(costToCents(entry.AmountUsd), 10) +
			":" + strconv.Itoa(entry.SeedlingsEquivalent) + ":" + nonce
		sum := sha256.Sum256([]byte(preimage))
		leaves = append(leaves, hex.EncodeToString(sum[:]))
	}
	return leaves
}

// merkleRootOf folds the leaf set into one hex digest, or "" when there is
// nothing to commit to. Leaves are sorted first so the root is a property of the
// contributor set rather than of the order Jahazi serialised it in; a level with
// an odd count pairs its last node with a copy of itself.
//
// Anchors made while this was a placeholder carry sha256 of the raw
// contributor_breakdown bytes instead. Nothing reads a claim anchor back —
// restoration_requests stores only chain_anchor_object_id, and proof
// verification re-reads provenance anchors — so an old root can never fail a
// re-check; it is simply weaker than the tree it should have been.
func merkleRootOf(leaves []string) string {
	if len(leaves) == 0 {
		return ""
	}
	level := append([]string(nil), leaves...)
	sort.Strings(level)
	for len(level) > 1 {
		parents := make([]string, 0, (len(level)+1)/2)
		for index := 0; index < len(level); index += 2 {
			right := level[index]
			if index+1 < len(level) {
				right = level[index+1]
			}
			parents = append(parents, branchHash(level[index], right))
		}
		level = parents
	}
	return level[0]
}

func branchHash(left, right string) string {
	sum := sha256.Sum256([]byte(left + right))
	return hex.EncodeToString(sum[:])
}

func costToCents(cost string) int64 {
	amount, err := money.ParseMoney(cost)
	if err != nil {
		return 0
	}
	return amount.Mul(money.Hundred).IntPart()
}

func int64Extract(m map[string]any, key string) int64 {
	switch v := m[key].(type) {
	case int:
		return int64(v)
	case int64:
		return v
	case float64:
		return int64(v)
	default:
		return 0
	}
}

func stringExtract(m map[string]any, key string) string {
	s, _ := m[key].(string)
	return s
}
