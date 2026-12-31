package chain

import (
	"context"
	"errors"
	"strings"
)

var ErrNotFound = errors.New("chain object not found")
var ErrUnavailable = errors.New("chain integration unavailable")

type IdentityResult struct {
	DID            string
	DIDDocumentRef string
	Address        string
	TransactionRef string
	Network        string
}

type AnchorRequest struct {
	IdempotencyKey   string `json:"idempotency_key"`
	Kind             string `json:"kind"`
	Commitment       string `json:"commitment"`
	CanonicalJSON    []byte `json:"canonical_json"`
	IssuerDID        string `json:"issuer_did"`
	PreviousObjectID string `json:"previous_object_id,omitempty"`
}

type AnchorRecord struct {
	// The executor answers with `objectId` for every operation; `object_id`
	// here would silently decode to an empty string.
	ObjectID       string `json:"objectId"`
	TransactionRef string `json:"transaction_reference"`
	Commitment     string `json:"commitment"`
	IssuerDID      string `json:"issuer_did"`
	Status         string `json:"status"`
	Network        string `json:"network"`
	// The deployed ProvenanceAnchor has `superseded: bool`; there is no
	// superseded_by_id field on chain.
	Superseded bool `json:"superseded"`
	Revoked    bool `json:"revoked"`
}

type Adapter interface {
	Mode() string
	Network() string
	ProvisionIdentity(ctx context.Context, userID string, publicKey []byte) (IdentityResult, error)
	Anchor(ctx context.Context, request AnchorRequest) (AnchorRecord, error)
	ReadAnchor(ctx context.Context, objectID string) (AnchorRecord, error)
	ResolveIdentity(ctx context.Context, didDocumentRef string) (bool, error)
	// Cap issuance (conservation_chain roles + bahari_identity linking)
	IssueManagerCap(ctx context.Context, req IssueCapRequest) (CapResult, error)
	IssueMonitorCap(ctx context.Context, req IssueMonitorCapRequest) (CapResult, error)
	IssueVerifierCap(ctx context.Context, req IssueCapRequest) (CapResult, error)
	LinkRoleObject(ctx context.Context, docObjectID string, roleObjectID string) error
	// Extended conservation_chain operations
	CreateLedger(ctx context.Context, req LedgerRequest) (LedgerResult, error)
	LinkJahazi(ctx context.Context, req LinkJahaziRequest) (LedgerResult, error)
	IssueContributionCap(ctx context.Context, req IssueContributionCapRequest) (LedgerResult, error)
	AnchorRestorationClaim(ctx context.Context, req RestorationClaimRequest) (AnchorRecord, error)
	CreatePlantingRecord(ctx context.Context, req PlantingRecordRequest) (AnchorRecord, error)
	AppendPlantingEntry(ctx context.Context, req PlantingEntryRequest) (LedgerResult, error)
	RecordFulfillment(ctx context.Context, req FulfillmentRequest) (AnchorRecord, error)
	// Carbon credit token operations (conservation_chain::carbon_credit)
	IssueCarbonCredit(ctx context.Context, req CarbonCreditIssueRequest) (CarbonCreditResult, error)
	TransferCarbonCredit(ctx context.Context, req CarbonCreditTransferRequest) (CarbonCreditResult, error)
	RetireCarbonCredit(ctx context.Context, req CarbonCreditRetireRequest) (CarbonCreditResult, error)
}

type CarbonCreditIssueRequest struct {
	Recipient            string `json:"recipient"`
	ConservationRecordID string `json:"conservation_record_id"`
	ActivityType         string `json:"activity_type"`
	EarnerDID            string `json:"earner_did"`
	KgCO2e               uint64 `json:"kg_co2e"`
	VintageYear          uint64 `json:"vintage_year"`
	ProvenanceAnchorID   string `json:"provenance_anchor_id,omitempty"`
	ProvenanceTxDigest   string `json:"provenance_tx_digest,omitempty"`
	Standard             string `json:"standard"`
}

type CarbonCreditTransferRequest struct {
	CreditObjectID string `json:"credit_object_id"`
	NewHolder      string `json:"new_holder"`
}

type CarbonCreditRetireRequest struct {
	CreditObjectID string `json:"credit_object_id"`
	Reason         string `json:"reason"`
}

type CarbonCreditResult struct {
	ObjectID       string `json:"objectId"`
	TransactionRef string `json:"transaction_reference"`
	Network        string `json:"network"`
}

// ExplorerBase derives the public explorer root for the adapter's network. Sandbox
// and any unrecognised network have no explorer, so no link is ever invented.
func ExplorerBase(network, override string) string {
	if override != "" {
		return strings.TrimRight(override, "/")
	}
	switch network {
	case "testnet":
		return "https://explorer.testnet.iota.cafe"
	case "mainnet":
		return "https://explorer.iota.cafe"
	default:
		return ""
	}
}

func ExplorerTransaction(network, override, reference string) string {
	base := ExplorerBase(network, override)
	if base == "" || reference == "" {
		return ""
	}
	return base + "/transaction/" + reference
}

func ExplorerObject(network, override, objectID string) string {
	base := ExplorerBase(network, override)
	if base == "" || objectID == "" {
		return ""
	}
	return base + "/object/" + objectID
}
