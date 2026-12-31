package models

func All() []any {
	return []any{
		&User{}, &IdentityProvision{}, &KeyReference{}, &LocalSession{}, &RefreshGrant{},
		&ExternalIdentity{}, &FederatedGrant{}, &OIDCClient{}, &OAuthGrant{}, &AuthorizationCode{}, &AccessToken{},
		&Methodology{}, &ConservationProject{}, &Site{}, &Plot{}, &ConservationActivity{},
		&MonitoringRecord{}, &EvidenceObject{}, &ActivityEvidence{}, &SatelliteObservation{}, &VerificationRequest{},
		&VerifierAttestation{}, &ProvenanceEvent{}, &AnchorAttempt{}, &Correction{}, &Dispute{},
		&SyncAction{}, &AuditEvent{}, &ProofDocument{}, &CreditBatch{}, &MarketplaceListing{},
		&ForwardOrder{}, &ResaleListing{},
		&Purchase{}, &CustodyEvent{}, &RevenueAllocation{}, &Retirement{}, &ReconciliationCase{},
		&PaymentOrder{}, &PaymentAccount{}, &Withdrawal{}, &PaymentWebhookEvent{},
		&SatellitePass{}, &FinancialImport{}, &ProjectDocument{}, &StepUpToken{},
		&ProjectNdviSummary{}, &SatelliteRefreshJob{}, &ActivityNdviRequest{},
		&SystemConfig{}, &Alert{}, &Incident{}, &AdminNote{}, &ExportJob{}, &SavedView{},
		&VerificationOverride{}, &PublicProofVerificationLog{}, &Notification{},
		&RestorationRequest{},
	}
}
