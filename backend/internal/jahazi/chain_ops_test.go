package jahazi

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"sort"
	"testing"
	"time"

	"github.com/baharilink/baharimrv/internal/chain"
	"github.com/baharilink/baharimrv/internal/models"
	"gorm.io/driver/sqlite"
	"gorm.io/gorm"
	"gorm.io/gorm/logger"
)

// The digests below are recomputed from sha256 inside the test rather than pasted,
// so a change to the primitive fails loudly instead of matching a magic string
// nobody can explain. The leaf preimage is the format chain/CHAIN_SPEC.md §8 and
// conservation_chain's restoration.move both document.
func leaf(t *testing.T, preimage string) string {
	t.Helper()
	sum := sha256.Sum256([]byte(preimage))
	return hex.EncodeToString(sum[:])
}

func branch(left, right string) string {
	sum := sha256.Sum256([]byte(left + right))
	return hex.EncodeToString(sum[:])
}

func claim(t *testing.T, breakdown string, contributors int) *models.RestorationRequest {
	t.Helper()
	return &models.RestorationRequest{
		ID: "claim-1", ProjectID: "project-1", JahaziClaimID: "jahazi-claim-1",
		ContributorCount: contributors, ContributorJSON: []byte(breakdown),
		Nonce: "claim-nonce",
	}
}

func TestContributorLeafPreimageAndSingleContributor(t *testing.T) {
	req := claim(t, `[{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"}]`, 1)
	want := leaf(t, "did:iota:jahazi:t-1:4500:10:c-1")

	got := contributorLeaves(req)
	if len(got) != 1 || got[0] != want {
		t.Fatalf("leaves = %v, want [%s]", got, want)
	}
	// A lone leaf is the root: there is no pair to fold it against.
	if root := merkleRootOf(got); root != want {
		t.Fatalf("single leaf root = %s, want %s", root, want)
	}
}

// A per-contribution nonce is optional in the payload. Falling back to the claim
// nonce is what keeps two claims over the same tourist and amount distinct.
func TestContributorLeafFallsBackToClaimNonce(t *testing.T) {
	req := claim(t, `[{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10}]`, 1)
	want := leaf(t, "did:iota:jahazi:t-1:4500:10:claim-nonce")
	if got := contributorLeaves(req); len(got) != 1 || got[0] != want {
		t.Fatalf("leaves = %v, want [%s]", got, want)
	}
}

func TestContributorMerkleRootTwoLeaves(t *testing.T) {
	req := claim(t, `[
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"},
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"}
	]`, 2)
	pair := []string{
		leaf(t, "did:iota:jahazi:t-1:4500:10:c-1"),
		leaf(t, "did:iota:jahazi:t-2:2000:5:c-2"),
	}
	sort.Strings(pair)
	if got := merkleRootOf(contributorLeaves(req)); got != branch(pair[0], pair[1]) {
		t.Fatalf("two-leaf root = %s, want %s", got, branch(pair[0], pair[1]))
	}
}

func TestContributorMerkleRootThreeLeaves(t *testing.T) {
	req := claim(t, `[
		{"touristId":"did:iota:jahazi:t-3","amountUsd":"7.00","seedlingsEquivalent":2,"nonce":"c-3"},
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"},
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"}
	]`, 3)
	sorted := []string{
		leaf(t, "did:iota:jahazi:t-1:4500:10:c-1"),
		leaf(t, "did:iota:jahazi:t-2:2000:5:c-2"),
		leaf(t, "did:iota:jahazi:t-3:700:2:c-3"),
	}
	sort.Strings(sorted)
	want := branch(branch(sorted[0], sorted[1]), branch(sorted[2], sorted[2]))
	if got := merkleRootOf(contributorLeaves(req)); got != want {
		t.Fatalf("three-leaf root = %s, want %s", got, want)
	}
}

func TestContributorMerkleRootIgnoresInputOrder(t *testing.T) {
	forward := claim(t, `[
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"},
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"},
		{"touristId":"did:iota:jahazi:t-3","amountUsd":"7.00","seedlingsEquivalent":2,"nonce":"c-3"},
		{"touristId":"did:iota:jahazi:t-4","amountUsd":"3.50","seedlingsEquivalent":1,"nonce":"c-4"}
	]`, 4)
	reversed := claim(t, `[
		{"touristId":"did:iota:jahazi:t-4","amountUsd":"3.50","seedlingsEquivalent":1,"nonce":"c-4"},
		{"touristId":"did:iota:jahazi:t-3","amountUsd":"7.00","seedlingsEquivalent":2,"nonce":"c-3"},
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"},
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"}
	]`, 4)
	rotated := claim(t, `[
		{"touristId":"did:iota:jahazi:t-3","amountUsd":"7.00","seedlingsEquivalent":2,"nonce":"c-3"},
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"},
		{"touristId":"did:iota:jahazi:t-4","amountUsd":"3.50","seedlingsEquivalent":1,"nonce":"c-4"},
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"}
	]`, 4)

	want := merkleRootOf(contributorLeaves(forward))
	if want == "" {
		t.Fatal("four contributors produced no root")
	}
	for _, other := range []*models.RestorationRequest{reversed, rotated} {
		if got := merkleRootOf(contributorLeaves(other)); got != want {
			t.Fatalf("root changed with input order: %s != %s", got, want)
		}
	}
	// One amount moving must change the root, or the tree commits to nothing.
	different := claim(t, `[
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"46.00","seedlingsEquivalent":10,"nonce":"c-1"},
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"},
		{"touristId":"did:iota:jahazi:t-3","amountUsd":"7.00","seedlingsEquivalent":2,"nonce":"c-3"},
		{"touristId":"did:iota:jahazi:t-4","amountUsd":"3.50","seedlingsEquivalent":1,"nonce":"c-4"}
	]`, 4)
	if got := merkleRootOf(contributorLeaves(different)); got == want {
		t.Fatal("root ignored a changed contribution amount")
	}
}

func TestContributorMerkleRootWithoutContributors(t *testing.T) {
	for _, breakdown := range []string{"", "null", "[]", "{}", `{"contributors":[]}`, "not json",
		`[{"amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"}]`} {
		req := claim(t, breakdown, 0)
		if got := merkleRootOf(contributorLeaves(req)); got != "" {
			t.Errorf("breakdown %q yielded root %q, want no commitment", breakdown, got)
		}
	}
}

// The on-chain anchor asserts a non-empty root, so a claim with nothing to commit
// to must be refused here rather than sent.
func TestAnchorRestorationClaimRefusesEmptyBreakdown(t *testing.T) {
	ops, adapter := chainOpsFixture(t)
	if _, err := ops.AnchorRestorationClaim(context.Background(), claim(t, "[]", 0)); err == nil {
		t.Fatal("empty breakdown was anchored")
	}
	if len(adapter.claims) != 0 {
		t.Fatalf("refused claim still reached the adapter: %v", adapter.claims)
	}
}

func TestAnchorRestorationClaimAnchorsRealRoot(t *testing.T) {
	ops, adapter := chainOpsFixture(t)
	req := claim(t, `[
		{"touristId":"did:iota:jahazi:t-1","amountUsd":"45.00","seedlingsEquivalent":10,"nonce":"c-1"},
		{"touristId":"did:iota:jahazi:t-2","amountUsd":"20.00","seedlingsEquivalent":5,"nonce":"c-2"}
	]`, 2)
	if _, err := ops.AnchorRestorationClaim(context.Background(), req); err != nil {
		t.Fatalf("anchor: %v", err)
	}
	if len(adapter.claims) != 1 {
		t.Fatalf("claims sent = %d, want 1", len(adapter.claims))
	}
	sent := adapter.claims[0]
	if sent.ContributorMerkleRoot == "" || len(sent.ContributorMerkleRoot) != 64 {
		t.Fatalf("anchor sent %q as a contributor root", sent.ContributorMerkleRoot)
	}
	if got, want := sent.ContributorMerkleRoot, merkleRootOf(contributorLeaves(req)); got != want {
		t.Fatalf("root = %s, want %s", got, want)
	}
	// The placeholder was sha256 over the raw breakdown bytes.
	if got, want := sent.ContributorMerkleRoot, leaf(t, string(req.ContributorJSON)); got == want {
		t.Fatal("anchor still carries the placeholder digest")
	}
}

// Two identical contributions are two leaves: the tree commits to the multiset, so
// a repeated tourist cannot be folded out of the commitment Jahazi counted.
func TestContributorMerkleRootKeepsDuplicateContributions(t *testing.T) {
	same := leaf(t, "did:iota:jahazi:t-1:4500:10:c-1")
	if got, want := merkleRootOf([]string{same, same}), branch(same, same); got != want {
		t.Fatalf("duplicate leaf root = %s, want %s", got, want)
	}
	if merkleRootOf([]string{same}) == merkleRootOf([]string{same, same}) {
		t.Fatal("a duplicated contribution left the root untouched")
	}
	if merkleRootOf(nil) != "" || merkleRootOf([]string{}) != "" {
		t.Fatal("an empty leaf set must commit to nothing")
	}
}

func TestCostToCents(t *testing.T) {
	for _, tc := range []struct {
		text string
		want int64
	}{
		{"45.00", 4500}, {"45.5", 4550}, {"45", 4500}, {"0.07", 7}, {"", 0}, {"-5.00", 0}, {"twelve", 0},
	} {
		if got := costToCents(tc.text); got != tc.want {
			t.Errorf("costToCents(%q) = %d, want %d", tc.text, got, tc.want)
		}
	}
}

type recordingAdapter struct {
	chain.Adapter
	claims []chain.RestorationClaimRequest
}

func (a *recordingAdapter) AnchorRestorationClaim(_ context.Context, req chain.RestorationClaimRequest) (chain.AnchorRecord, error) {
	a.claims = append(a.claims, req)
	return chain.AnchorRecord{ObjectID: "claim-anchor-1", Status: "confirmed"}, nil
}

func chainOpsFixture(t *testing.T) (*ChainOps, *recordingAdapter) {
	t.Helper()
	db, err := gorm.Open(sqlite.Open("file:jahazi_merkle_"+t.Name()+"?mode=memory&cache=shared"),
		&gorm.Config{Logger: logger.Discard, TranslateError: true})
	if err != nil {
		t.Fatalf("open sqlite: %v", err)
	}
	if err := db.AutoMigrate(&models.ConservationProject{}, &models.RestorationRequest{}); err != nil {
		t.Fatalf("migrate: %v", err)
	}
	if err := db.Create(&models.ConservationProject{
		ID: "project-1", JahaziProjectID: "jahazi-project-1", CreatedAt: time.Unix(0, 0).UTC(),
	}).Error; err != nil {
		t.Fatalf("seed project: %v", err)
	}
	adapter := &recordingAdapter{}
	return NewChainOps(db, adapter), adapter
}
