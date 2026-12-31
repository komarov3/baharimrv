package chain_test

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"github.com/baharilink/baharimrv/internal/chain"
)

// executorStub records the payloads the adapter sends and replies with a fixed
// body. The wire format between the Go adapter and the Node executor is a real
// contract with no other enforcement, so it is pinned here.
type executorStub struct {
	t        *testing.T
	payloads []map[string]any
	response string
	status   int
}

func (s *executorStub) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	raw, _ := io.ReadAll(r.Body)
	var payload map[string]any
	if err := json.Unmarshal(raw, &payload); err != nil {
		s.t.Fatalf("executor received non-JSON body: %v", err)
	}
	s.payloads = append(s.payloads, payload)
	if s.status != 0 && s.status != http.StatusOK {
		w.WriteHeader(s.status)
		_, _ = w.Write([]byte(s.response))
		return
	}
	w.Header().Set("Content-Type", "application/json")
	_, _ = w.Write([]byte(s.response))
}

func TestAnchorDecodesExecutorObjectID(t *testing.T) {
	stub := &executorStub{
		t:        t,
		response: `{"txHash":"0x7","objectId":"0x5e35190fa03c290ad0ebab782d74db42bf77decc8fe3ba8dda894202ac97524b","transaction_reference":"0x7:1:ABC"}`,
	}
	exec := httptest.NewServer(stub)
	defer exec.Close()
	rpc := httptest.NewServer(http.NotFoundHandler())
	defer rpc.Close()

	adapter := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "")
	record, err := adapter.Anchor(context.Background(), chain.AnchorRequest{
		IdempotencyKey: "event-1",
		Kind:           "activity_proof",
		Commitment:     strings.Repeat("ab", 32),
		IssuerDID:      "did:iota:testnet:user-1",
	})
	if err != nil {
		t.Fatalf("anchor: %v", err)
	}
	if record.ObjectID == "" {
		t.Fatal("executor objectId must decode into AnchorRecord.ObjectID; an empty object ID makes the proof fail")
	}
	if record.TransactionRef != "0x7:1:ABC" {
		t.Fatalf("unexpected transaction reference %q", record.TransactionRef)
	}
	if record.Network != "testnet" {
		t.Fatalf("expected testnet network, got %q", record.Network)
	}

	if len(stub.payloads) != 1 {
		t.Fatalf("expected 1 executor call, got %d", len(stub.payloads))
	}
	sent := stub.payloads[0]
	for key, want := range map[string]string{
		"operation":       "anchor",
		"kind":            "activity_proof",
		"commitment":      strings.Repeat("ab", 32),
		"issuer_did":      "did:iota:testnet:user-1",
		"idempotency_key": "event-1",
	} {
		if got, _ := sent[key].(string); got != want {
			t.Fatalf("executor payload %s = %v, want %q", key, sent[key], want)
		}
	}
}

func TestAnchorIncompleteResultFails(t *testing.T) {
	stub := &executorStub{t: t, response: `{"transaction_reference":"0x7:1:ABC"}`}
	exec := httptest.NewServer(stub)
	defer exec.Close()
	rpc := httptest.NewServer(http.NotFoundHandler())
	defer rpc.Close()

	_, err := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "").Anchor(context.Background(), chain.AnchorRequest{
		IdempotencyKey: "event-1", Commitment: "abc", IssuerDID: "did:iota:testnet:user-1",
	})
	if err == nil || strings.Contains(err.Error(), "unexpected end of JSON") {
		t.Fatalf("expected incomplete-result rejection, got %v", err)
	}
	if errors.Is(err, chain.ErrUnavailable) {
		t.Fatal("an incomplete executor result is not an outage; it must not be recorded as pending")
	}
}

// A non-2xx answer from the executor is a definite rejection, and the reason has
// to survive into anchor_attempts.error. Without the body, every contract abort
// is stored as "testnet executor returned HTTP 500".
func TestAnchorExecutorFailureKeepsReason(t *testing.T) {
	stub := &executorStub{
		t:        t,
		status:   http.StatusInternalServerError,
		response: `{"error":"ADMIN_CAP_OBJECT_ID not set"}`,
	}
	exec := httptest.NewServer(stub)
	defer exec.Close()
	rpc := httptest.NewServer(http.NotFoundHandler())
	defer rpc.Close()

	_, err := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "").Anchor(context.Background(), chain.AnchorRequest{
		IdempotencyKey: "event-1", Commitment: "abc", IssuerDID: "did:iota:testnet:user-1",
	})
	if err == nil {
		t.Fatal("expected HTTP 500 from the executor to surface as an error")
	}
	if !strings.Contains(err.Error(), "ADMIN_CAP_OBJECT_ID not set") {
		t.Fatalf("executor reason dropped from error: %v", err)
	}
	if errors.Is(err, chain.ErrUnavailable) {
		t.Fatal("a rejected transaction is not an outage; it must not be recorded as pending")
	}
}

// No executor listening means the request may still have landed. That is unknown,
// so it has to stay retryable instead of being written off as a failed anchor.
func TestAnchorUnreachableExecutorIsRetryable(t *testing.T) {
	rpc := httptest.NewServer(http.NotFoundHandler())
	defer rpc.Close()
	exec := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {}))
	execURL := exec.URL
	exec.Close()

	_, err := chain.NewIOTA(rpc.URL, execURL, "0x43a3977b", "").Anchor(context.Background(), chain.AnchorRequest{
		IdempotencyKey: "event-1", Commitment: "abc", IssuerDID: "did:iota:testnet:user-1",
	})
	if !errors.Is(err, chain.ErrUnavailable) {
		t.Fatalf("an unreachable executor must be ErrUnavailable so the event stays pending, got %v", err)
	}
}

// TestReadAnchorParsesMoveStrings mirrors the object shape the testnet RPC
// actually returns for std::string::String fields: plain JSON strings under
// content.fields, sent as positional RPC parameters.
func TestReadAnchorParsesMoveStrings(t *testing.T) {
	var gotMethod string
	var gotParams []any
	rpc := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		raw, _ := io.ReadAll(r.Body)
		var req struct {
			Method string          `json:"method"`
			Params json.RawMessage `json:"params"`
		}
		_ = json.Unmarshal(raw, &req)
		gotMethod = req.Method
		_ = json.Unmarshal(req.Params, &gotParams)
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"jsonrpc":"2.0","id":1,"result":{"data":{"objectId":"0xaa","content":{"dataType":"moveObject","fields":{` +
			`"id":{"id":"0xaa"},` +
			`"event_id":"event-1",` +
			`"kind":"activity_proof",` +
			`"commitment":"` + strings.Repeat("ab", 32) + `",` +
			`"issuer_did":"did:iota:testnet:user-1",` +
			`"previous_object_id":null,` +
			`"superseded":false,` +
			`"revoked":false}}}}}`))
	}))
	defer rpc.Close()
	exec := httptest.NewServer(http.NotFoundHandler())
	defer exec.Close()

	record, err := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "").ReadAnchor(context.Background(), "0xaa")
	if err != nil {
		t.Fatalf("read anchor: %v", err)
	}
	if gotMethod != "iota_getObject" {
		t.Fatalf("unexpected RPC method %q", gotMethod)
	}
	if len(gotParams) != 2 {
		t.Fatalf("expected positional RPC params, got %v", gotParams)
	}
	if record.Commitment != strings.Repeat("ab", 32) {
		t.Fatalf("commitment = %q", record.Commitment)
	}
	if record.IssuerDID != "did:iota:testnet:user-1" {
		t.Fatalf("issuer did = %q", record.IssuerDID)
	}
	if record.Revoked {
		t.Fatal("object says revoked=false")
	}
}

func TestReadAnchorReportsSuperseded(t *testing.T) {
	rpc := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"jsonrpc":"2.0","id":1,"result":{"data":{"objectId":"0xaa","content":{"dataType":"moveObject","fields":{` +
			`"id":{"id":"0xaa"},` +
			`"commitment":"` + strings.Repeat("ab", 32) + `",` +
			`"issuer_did":"did:iota:testnet:user-1",` +
			`"superseded":true,` +
			`"revoked":false}}}}}`))
	}))
	defer rpc.Close()
	exec := httptest.NewServer(http.NotFoundHandler())
	defer exec.Close()

	record, err := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "").ReadAnchor(context.Background(), "0xaa")
	if err != nil {
		t.Fatalf("read anchor: %v", err)
	}
	if !record.Superseded {
		t.Fatal("the on-chain field is `superseded: bool`; it must decode so verification can reject the version")
	}
}

func TestReadAnchorRejectsForeignObject(t *testing.T) {
	rpc := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte(`{"jsonrpc":"2.0","id":1,"result":{"data":{"objectId":"0xbb","content":{"dataType":"moveObject","fields":{` +
			`"did":"did:iota:testnet:x","platform":"baharimrv","revoked":false}}}}}`))
	}))
	defer rpc.Close()
	exec := httptest.NewServer(http.NotFoundHandler())
	defer exec.Close()

	if _, err := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "").ReadAnchor(context.Background(), "0xbb"); err == nil {
		t.Fatal("an IdentityDocument must not be accepted as an anchor")
	}
}

// TestManagerGatedOperationsSendCapArg keeps the Go payloads aligned with the
// deployed Move signatures, which take &ManagerCap first.
func TestManagerGatedOperationsSendCapArg(t *testing.T) {
	stub := &executorStub{t: t, response: `{"objectId":"0xcc","transaction_reference":"0xcc:1"}`}
	exec := httptest.NewServer(stub)
	defer exec.Close()
	rpc := httptest.NewServer(http.NotFoundHandler())
	defer rpc.Close()

	adapter := chain.NewIOTA(rpc.URL, exec.URL, "0x43a3977b", "")
	ctx := context.Background()
	if _, err := adapter.CreatePlantingRecord(ctx, chain.PlantingRecordRequest{ManagerCapObjectID: "0xcap"}); err != nil {
		t.Fatalf("create planting record: %v", err)
	}
	if _, err := adapter.AppendPlantingEntry(ctx, chain.PlantingEntryRequest{ManagerCapObjectID: "0xcap"}); err != nil {
		t.Fatalf("append planting entry: %v", err)
	}
	if _, err := adapter.RecordFulfillment(ctx, chain.FulfillmentRequest{ManagerCapObjectID: "0xcap"}); err != nil {
		t.Fatalf("record fulfillment: %v", err)
	}
	if len(stub.payloads) != 3 {
		t.Fatalf("expected 3 executor calls, got %d", len(stub.payloads))
	}
	for _, payload := range stub.payloads {
		if got, _ := payload["manager_cap_object_id"].(string); got != "0xcap" {
			t.Fatalf("%s payload missing manager cap: %v", payload["operation"], payload)
		}
	}
}
