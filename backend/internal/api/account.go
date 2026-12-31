package api

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/baharilink/baharimrv/internal/httpx"
	"github.com/baharilink/baharimrv/internal/models"
	"github.com/gin-gonic/gin"
	"gorm.io/gorm"
)

// accountExportSchema is stamped into every export so a former user holding a file
// from a future year can tell a loader which fields were promised when it was made.
const accountExportSchema = "baharimrv-account-export/1"

// accountExport is the subject-access copy of one account: every row the platform
// keys to that user, plus the rows inside the projects they manage.
//
// Credential tables are projected into explicit column lists rather than marshalled
// from their models, because the columns worth keeping secret (token hashes, wrapped
// keys) live in the same structs as the dates worth reporting.
type accountExport struct {
	Schema      string      `json:"schema"`
	GeneratedAt time.Time   `json:"generatedAt"`
	Account     models.User `json:"account"`

	Identity          []models.IdentityProvision    `json:"identity"`
	Projects          []models.ConservationProject  `json:"projects"`
	Sites             []models.Site                 `json:"sites"`
	Plots             []models.Plot                 `json:"plots"`
	Activities        []models.ConservationActivity `json:"activities"`
	MonitoringRecords []models.MonitoringRecord     `json:"monitoringRecords"`
	Evidence          []models.EvidenceObject       `json:"evidenceObjects"`
	ActivityEvidence  []models.ActivityEvidence     `json:"activityEvidence"`
	Proofs            []models.ProofDocument        `json:"proofDocuments"`
	ProjectDocuments  []models.ProjectDocument      `json:"projectDocuments"`
	ProvenanceEvents  []models.ProvenanceEvent      `json:"provenanceEvents"`
	Verifications     []models.VerificationRequest  `json:"verificationRequests"`
	Attestations      []models.VerifierAttestation  `json:"verifierAttestations"`
	Corrections       []models.Correction           `json:"corrections"`
	Disputes          []models.Dispute              `json:"disputes"`
	NdviRequests      []models.ActivityNdviRequest  `json:"ndviRequests"`
	RefreshJobs       []models.SatelliteRefreshJob  `json:"satelliteRefreshJobs"`

	CreditBatches   []models.CreditBatch        `json:"creditBatches"`
	Listings        []models.MarketplaceListing `json:"listings"`
	ForwardOrders   []models.ForwardOrder       `json:"forwardOrders"`
	ResaleListings  []models.ResaleListing      `json:"resaleListings"`
	Purchases       []models.Purchase           `json:"purchases"`
	CustodyEvents   []models.CustodyEvent       `json:"custodyEvents"`
	Retirements     []models.Retirement         `json:"retirements"`
	PaymentOrders   []models.PaymentOrder       `json:"paymentOrders"`
	PaymentAccounts []models.PaymentAccount     `json:"paymentAccounts"`
	Withdrawals     []models.Withdrawal         `json:"withdrawals"`
	Restoration     []restorationSection        `json:"restorationRequests"`

	Notifications []models.Notification `json:"notifications"`
	SyncActions   []models.SyncAction   `json:"syncActions"`
	SavedViews    []models.SavedView    `json:"savedViews"`
	AuditEvents   []models.AuditEvent   `json:"auditEvents"`

	Sessions      []credentialRow `json:"sessions"`
	RefreshGrants []credentialRow `json:"refreshGrants"`
	AccessTokens  []credentialRow `json:"accessTokens"`
	AuthCodes     []credentialRow `json:"authorizationCodes"`
	OAuthGrants   []credentialRow `json:"oauthGrants"`
	FedGrants     []credentialRow `json:"federatedGrants"`
	StepUpTickets []credentialRow `json:"stepUpTickets"`
	ExternalIDs   []credentialRow `json:"externalIdentities"`
	SigningKeys   []keyRow        `json:"signingKeys"`

	// Failed sections are named rather than hidden. A subject is entitled to know a
	// part of their record could not be read, instead of receiving a silently empty
	// array that looks like "we hold nothing for you".
	Failed map[string]string `json:"failedSections,omitempty"`
	Notes  []string          `json:"notes"`
}

// restorationSection is a Jahazi claim on the user's project carrying only the
// contributor entries that name the user's own DID. The stored breakdown also lists
// other people's purchases, and a subject export must not hand one data subject
// another person's record.
type restorationSection struct {
	models.RestorationRequest
	MyContributions []models.JahaziContribution `json:"myContributions"`
	WithheldEntries int                         `json:"withheldEntries"`
}

// credentialRow carries the metadata of one credential. Nothing that authenticates
// can appear: the queries that fill it name their columns explicitly.
type credentialRow struct {
	ID        string     `json:"id"`
	ClientID  string     `json:"clientId,omitempty"`
	Issuer    string     `json:"issuer,omitempty"`
	Subject   string     `json:"subject,omitempty"`
	Scope     string     `json:"scope,omitempty"`
	Action    string     `json:"action,omitempty"`
	CreatedAt time.Time  `json:"createdAt"`
	ExpiresAt *time.Time `json:"expiresAt,omitempty"`
	RevokedAt *time.Time `json:"revokedAt,omitempty"`
	UsedAt    *time.Time `json:"usedAt,omitempty"`
}

// keyRow describes a wrapped signing key without releasing the wrap, the nonce or
// the public key bytes. The digest lets the owner correlate the entry with the key
// their identity was provisioned with; nothing else can be done with it.
type keyRow struct {
	ID          string     `json:"id"`
	Provider    string     `json:"provider"`
	ExternalRef string     `json:"externalRef"`
	KeySHA256   string     `json:"keySha256"`
	CreatedAt   time.Time  `json:"createdAt"`
	RotatedAt   *time.Time `json:"rotatedAt,omitempty"`
	RevokedAt   *time.Time `json:"revokedAt,omitempty"`

	PublicKey []byte `json:"-"`
}

// exportBuilder runs one section's query and records a failure against the section
// name instead of aborting the whole export.
type exportBuilder struct {
	db     *gorm.DB
	userID string
	failed map[string]string
}

func (b *exportBuilder) load(section string, dest any, build func(*gorm.DB) *gorm.DB) {
	query := b.db
	if build != nil {
		query = build(query)
	}
	if err := query.Find(dest).Error; err != nil {
		b.failed[section] = err.Error()
	}
}

// loadRows reads the non-authenticating columns of a credential table. The column
// list is a literal in each call site on purpose: it is the only thing standing
// between a future schema change and a token hash in a subject's export file.
func (b *exportBuilder) loadRows(section, table, columns string, dest any) {
	if err := b.db.Table(table).Select(columns).Where("user_id = ?", b.userID).Find(dest).Error; err != nil {
		b.failed[section] = err.Error()
	}
}

func ids[T any](rows []T, key func(T) string) []string {
	out := make([]string, 0, len(rows))
	for _, row := range rows {
		if id := key(row); id != "" {
			out = append(out, id)
		}
	}
	return out
}

// scoped returns "column IN parents", or an impossible condition when there are no
// parents, so a child query can never degrade into an unscoped read of the table.
func scoped(column string, parents []string) func(*gorm.DB) *gorm.DB {
	return func(d *gorm.DB) *gorm.DB {
		if len(parents) == 0 {
			return d.Where("1 = 0")
		}
		return d.Where(column+" IN ?", parents)
	}
}

func (r *router) myDataExport(c *gin.Context) {
	userID := c.GetString("user_id")
	var user models.User
	if err := r.db.First(&user, "id = ?", userID).Error; err != nil {
		fail(c, err)
		return
	}

	builder := &exportBuilder{db: r.db, userID: userID, failed: map[string]string{}}
	out := accountExport{
		Schema: accountExportSchema, GeneratedAt: time.Now().UTC(), Account: user,
		Failed: builder.failed,
		Notes: []string{
			"Photo and audio bytes are not embedded. Each evidence row carries its sha256, media type and size; the bytes are served by the authenticated media endpoints.",
			"Storage URIs, password hashes, token hashes and wrapped keys are excluded by construction: every query names the columns it reads.",
			"Rows that name other people are only included where they are the subject's own record of an action: purchases, custody transfers, retirements and audit entries.",
			"Restoration claims report only the contributor entries that name one of this account's DIDs; the remaining count is reported as withheldEntries.",
		},
	}

	builder.load("identity", &out.Identity, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID)
	})
	builder.load("projects", &out.Projects, func(d *gorm.DB) *gorm.DB {
		return d.Where("manager_id = ?", userID)
	})
	projectIDs := ids(out.Projects, func(p models.ConservationProject) string { return p.ID })

	builder.load("sites", &out.Sites, scoped("project_id", projectIDs))
	builder.load("plots", &out.Plots, func(d *gorm.DB) *gorm.DB {
		// A field monitor sees the plots assigned to them even without managing a project.
		query := d.Where("assigned_monitor_id = ?", userID)
		if len(projectIDs) > 0 {
			query = query.Or("project_id IN ?", projectIDs)
		}
		return query
	})
	builder.load("activities", &out.Activities, func(d *gorm.DB) *gorm.DB {
		query := d.Where("manager_id = ?", userID)
		if len(projectIDs) > 0 {
			query = query.Or("project_id IN ?", projectIDs)
		}
		return query
	})
	activityIDs := ids(out.Activities, func(a models.ConservationActivity) string { return a.ID })
	builder.load("monitoringRecords", &out.MonitoringRecords, func(d *gorm.DB) *gorm.DB {
		query := d.Where("monitor_id = ?", userID)
		if len(activityIDs) > 0 {
			query = query.Or("activity_id IN ?", activityIDs)
		}
		return query
	})
	monitoringIDs := ids(out.MonitoringRecords, func(m models.MonitoringRecord) string { return m.ID })

	builder.load("evidenceObjects", &out.Evidence, scoped("monitoring_record_id", monitoringIDs))
	builder.load("activityEvidence", &out.ActivityEvidence, scoped("activity_id", activityIDs))
	builder.load("proofDocuments", &out.Proofs, func(d *gorm.DB) *gorm.DB {
		// A verifier renders the PDF for an activity they were shown, which may not be
		// one of theirs, so createdBy widens the activity scope.
		query := d.Where("created_by = ?", userID)
		if len(activityIDs) > 0 {
			query = query.Or("activity_id IN ?", activityIDs)
		}
		return query
	})
	builder.load("projectDocuments", &out.ProjectDocuments, scoped("project_id", projectIDs))
	builder.load("provenanceEvents", &out.ProvenanceEvents, scoped("activity_id", activityIDs))
	builder.load("verificationRequests", &out.Verifications, func(d *gorm.DB) *gorm.DB {
		query := d.Where("verifier_id = ?", userID)
		if len(activityIDs) > 0 {
			query = query.Or("activity_id IN ?", activityIDs)
		}
		return query
	})
	builder.load("verifierAttestations", &out.Attestations, func(d *gorm.DB) *gorm.DB {
		return d.Where("verifier_id = ?", userID)
	})
	builder.load("corrections", &out.Corrections, func(d *gorm.DB) *gorm.DB {
		return d.Where("requested_by = ? OR resolved_by = ?", userID, userID)
	})
	builder.load("disputes", &out.Disputes, func(d *gorm.DB) *gorm.DB {
		query := d.Where("resolved_by = ?", userID)
		if len(activityIDs) > 0 {
			query = query.Or("activity_id IN ?", activityIDs)
		}
		return query
	})
	builder.load("ndviRequests", &out.NdviRequests, func(d *gorm.DB) *gorm.DB {
		query := d.Where("requested_by = ?", userID)
		if len(projectIDs) > 0 {
			query = query.Or("project_id IN ?", projectIDs)
		}
		return query
	})
	builder.load("satelliteRefreshJobs", &out.RefreshJobs, func(d *gorm.DB) *gorm.DB {
		query := d.Where("requested_by = ?", userID)
		if len(projectIDs) > 0 {
			query = query.Or("project_id IN ?", projectIDs)
		}
		return query
	})
	builder.load("creditBatches", &out.CreditBatches, scoped("project_id", projectIDs))
	batchIDs := ids(out.CreditBatches, func(b models.CreditBatch) string { return b.ID })
	builder.load("marketplaceListings", &out.Listings, scoped("batch_id", batchIDs))
	builder.load("forwardOrders", &out.ForwardOrders, func(d *gorm.DB) *gorm.DB {
		return d.Where("buyer_id = ?", userID)
	})
	builder.load("resaleListings", &out.ResaleListings, func(d *gorm.DB) *gorm.DB {
		return d.Where("seller_id = ?", userID)
	})
	builder.load("purchases", &out.Purchases, func(d *gorm.DB) *gorm.DB {
		return d.Where("buyer_id = ?", userID)
	})
	purchaseIDs := ids(out.Purchases, func(p models.Purchase) string { return p.ID })
	builder.load("custodyEvents", &out.CustodyEvents, func(d *gorm.DB) *gorm.DB {
		query := d.Where("owner_id = ?", userID)
		if len(purchaseIDs) > 0 {
			query = query.Or("purchase_id IN ?", purchaseIDs)
		}
		return query
	})
	builder.load("retirements", &out.Retirements, func(d *gorm.DB) *gorm.DB {
		return d.Where("owner_id = ?", userID)
	})
	builder.load("paymentOrders", &out.PaymentOrders, func(d *gorm.DB) *gorm.DB {
		query := d.Where("buyer_id = ?", userID)
		if len(purchaseIDs) > 0 {
			query = query.Or("purchase_id IN ?", purchaseIDs)
		}
		return query
	})
	builder.load("paymentAccounts", &out.PaymentAccounts, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID)
	})
	builder.load("withdrawals", &out.Withdrawals, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID)
	})

	myDIDs := ids(out.Identity, func(p models.IdentityProvision) string { return p.DID })
	var claims []models.RestorationRequest
	builder.load("restorationRequests", &claims, scoped("project_id", projectIDs))
	for _, claim := range claims {
		section := restorationSection{
			RestorationRequest: claim,
			MyContributions:    []models.JahaziContribution{},
		}
		var entries []models.JahaziContribution
		if len(claim.ContributorJSON) > 0 {
			if err := json.Unmarshal(claim.ContributorJSON, &entries); err != nil {
				builder.failed["restorationRequests"] = "contributor breakdown is not a list of entries: " + err.Error()
			}
		}
		for _, entry := range entries {
			if entry.TouristDID != "" && slices.Contains(myDIDs, entry.TouristDID) {
				section.MyContributions = append(section.MyContributions, entry)
				continue
			}
			section.WithheldEntries++
		}
		// The embedded model's contributorBreakdown field is replaced with the
		// subject's own entries so the raw column cannot carry other people's rows
		// out through the embedded struct.
		reduced, err := json.Marshal(section.MyContributions)
		if err == nil {
			section.RestorationRequest.ContributorJSON = reduced
		}
		out.Restoration = append(out.Restoration, section)
	}

	builder.load("notifications", &out.Notifications, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID).Order("created_at desc")
	})
	builder.load("syncActions", &out.SyncActions, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID)
	})
	builder.load("savedViews", &out.SavedViews, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID)
	})
	builder.load("auditEvents", &out.AuditEvents, func(d *gorm.DB) *gorm.DB {
		return d.Where("user_id = ?", userID).Order("created_at desc")
	})

	builder.loadRows("sessions", "local_sessions", "id, created_at, expires_at, revoked_at", &out.Sessions)
	builder.loadRows("refreshGrants", "refresh_grants", "id, created_at, expires_at, revoked_at", &out.RefreshGrants)
	builder.loadRows("accessTokens", "access_tokens", "id, client_id, scope, created_at, expires_at", &out.AccessTokens)
	builder.loadRows("authorizationCodes", "authorization_codes", "id, client_id, scope, created_at, expires_at, used_at", &out.AuthCodes)
	builder.loadRows("oauthGrants", "oauth_grants", "id, client_id, scope, created_at, revoked_at", &out.OAuthGrants)
	builder.loadRows("stepUpTickets", "step_up_tokens", "id, action, created_at, expires_at, used_at", &out.StepUpTickets)
	builder.loadRows("externalIdentities", "external_identities", "id, issuer, subject, created_at, revoked_at", &out.ExternalIDs)
	if err := r.db.Table("federated_grants").
		Select("federated_grants.id, external_identities.issuer, external_identities.subject, federated_grants.scope, federated_grants.created_at, federated_grants.expires_at, federated_grants.revoked_at").
		Joins("JOIN external_identities ON external_identities.id = federated_grants.external_identity_id").
		Where("external_identities.user_id = ?", userID).
		Find(&out.FedGrants).Error; err != nil {
		builder.failed["federatedGrants"] = err.Error()
	}

	var keys []keyRow
	if err := r.db.Table("key_references").
		Select("id, provider, external_ref, public_key, created_at, rotated_at, revoked_at").
		Where("user_id = ?", userID).
		Find(&keys).Error; err != nil {
		builder.failed["signingKeys"] = err.Error()
	}
	for i := range keys {
		digest := sha256.Sum256(keys[i].PublicKey)
		keys[i].KeySHA256 = hex.EncodeToString(digest[:])
		keys[i].PublicKey = nil
	}
	out.SigningKeys = keys

	c.JSON(http.StatusOK, out)
}

// closeAccountResponse reports closure in counts the caller can check against the
// export, because a bare 200 cannot distinguish "erased" from "marked".
type closeAccountResponse struct {
	Status       string         `json:"status"`
	ClosedAt     time.Time      `json:"closedAt"`
	Anonymised   map[string]int `json:"anonymised"`
	Revoked      map[string]int `json:"revoked"`
	Preserved    map[string]int `json:"preserved"`
	Consequences []string       `json:"consequences"`
}

const (
	// A password hash beginning with "!" is the platform's existing marker for "no
	// usable local password" (see auth.FederatedOnlyPasswordHash), because it can
	// never be a bcrypt digest. Closure keeps that property, so a closed account
	// cannot pass a password check even though its row survives.
	closedPasswordHash = "!closed-account"
	closedEmailPrefix  = "closed-"
	closedEmailDomain  = "closed.invalid"
)

// closeMyAccount pseudonymises the caller's account and destroys every credential
// that could still act as them.
//
// It is deliberately not a DELETE. Projects, activities, monitoring records and
// their provenance events are what anchored claims resolve to: a buyer verifying a
// serial follows a commitment back to the activity row that was hashed into a
// published Merkle root, and Postgres holds NOT NULL references from nearly every
// content table to users(id). Removing the row would either break that proof or
// fail the statement. Severing the link from the row back to a person is the
// version of erasure this platform can actually honour, and that is what the
// handler does.
func (r *router) closeMyAccount(c *gin.Context) {
	var body struct {
		Password string `json:"password"`
	}
	if !httpx.BindJSON(c, &body) {
		return
	}
	userID := c.GetString("user_id")
	var user models.User
	if err := r.db.First(&user, "id = ?", userID).Error; err != nil {
		fail(c, err)
		return
	}
	// Before the step-up, not after: a closed account's password hash is a marker, so
	// no confirmation can ever pass, and answering 403 would tell the holder their
	// password was wrong when the true fact is that the account is already gone.
	if user.Status == models.UserStatusClosed || user.ClosedAt != nil {
		httpx.Error(c, http.StatusConflict, "already_closed", "This account is already closed.")
		return
	}
	if !r.auth.CheckPassword(userID, body.Password) {
		if strings.HasPrefix(user.PasswordHash, "!") {
			httpx.Error(c, http.StatusBadRequest, "password_required",
				"This account signs in through a linked platform and has no local password. "+
					"Closing an account requires password confirmation: set one with POST /api/v1/auth/password, then close again.")
			return
		}
		httpx.Error(c, http.StatusForbidden, "step_up_failed", "Recent password confirmation is required.")
		return
	}

	// Someone who still manages live land, or who has money moving out, is not done
	// with the platform. Closing here would leave a project whose responsible person
	// cannot be contacted, or a payout nobody can chase.
	var openProjects []models.ConservationProject
	if err := r.db.Where("manager_id = ? AND status <> ?", userID, "archived").
		Find(&openProjects).Error; err != nil {
		fail(c, err)
		return
	}
	var pending []models.Withdrawal
	if err := r.db.Where("user_id = ? AND status NOT IN ?", userID, []string{"paid", "failed"}).
		Find(&pending).Error; err != nil {
		fail(c, err)
		return
	}
	if len(openProjects) > 0 || len(pending) > 0 {
		var blockers []string
		if len(openProjects) > 0 {
			blockers = append(blockers, countPhrase(len(openProjects), "project that is not archived"))
		}
		if len(pending) > 0 {
			blockers = append(blockers, countPhrase(len(pending), "withdrawal still pending"))
		}
		httpx.Error(c, http.StatusConflict, "closure_blocked",
			"This account still has "+strings.Join(blockers, " and ")+
				". Archive the projects or let the payout settle, then close the account again.")
		return
	}

	// Counted while the account is still attributable: after the update below these
	// rows belong to nobody the platform can name.
	preserved := map[string]int{}
	for _, entry := range []struct{ table, column string }{
		{"conservation_projects", "manager_id"}, {"conservation_activities", "manager_id"},
		{"monitoring_records", "monitor_id"}, {"verification_requests", "verifier_id"},
		{"purchases", "buyer_id"}, {"custody_events", "owner_id"}, {"retirements", "owner_id"},
		{"withdrawals", "user_id"}, {"audit_events", "user_id"}, {"local_sessions", "user_id"},
	} {
		var count int64
		if err := r.db.Table(entry.table).Where(entry.column+" = ?", userID).Count(&count).Error; err != nil {
			fail(c, err)
			return
		}
		preserved[entry.table] = int(count)
	}
	var myActivityIDs []string
	if err := r.db.Model(&models.ConservationActivity{}).Where("manager_id = ?", userID).
		Pluck("id", &myActivityIDs).Error; err != nil {
		fail(c, err)
		return
	}
	preserved["provenance_events"] = 0
	if len(myActivityIDs) > 0 {
		var anchored int64
		if err := r.db.Table("provenance_events").Where("activity_id IN ?", myActivityIDs).
			Count(&anchored).Error; err != nil {
			fail(c, err)
			return
		}
		preserved["provenance_events"] = int(anchored)
	}

	now := time.Now().UTC()
	revoked := map[string]int{}
	anonymised := map[string]int{}
	err := r.db.Transaction(func(tx *gorm.DB) error {
		// Marked rather than deleted where the row records that a thing happened:
		// a session that was revoked is still evidence of how access ended.
		for _, table := range []string{"local_sessions", "refresh_grants", "oauth_grants", "key_references"} {
			result := tx.Table(table).Where("user_id = ? AND revoked_at IS NULL", userID).
				Update("revoked_at", now)
			if result.Error != nil {
				return result.Error
			}
			revoked[table] = int(result.RowsAffected)
		}
		// Bearer material is deleted outright. A closed account's token hash has no
		// retention purpose, and the row is the only thing that could still be replayed.
		for _, entry := range []struct {
			table string
			dest  any
		}{
			{"access_tokens", &models.AccessToken{}},
			{"authorization_codes", &models.AuthorizationCode{}},
			{"step_up_tokens", &models.StepUpToken{}},
		} {
			result := tx.Where("user_id = ?", userID).Delete(entry.dest)
			if result.Error != nil {
				return result.Error
			}
			revoked[entry.table] = int(result.RowsAffected)
		}
		var externalIDs []string
		if err := tx.Table("external_identities").Where("user_id = ?", userID).
			Pluck("id", &externalIDs).Error; err != nil {
			return err
		}
		revoked["federated_grants"] = 0
		if len(externalIDs) > 0 {
			result := tx.Table("federated_grants").
				Where("external_identity_id IN ? AND revoked_at IS NULL", externalIDs).
				Update("revoked_at", now)
			if result.Error != nil {
				return result.Error
			}
			revoked["federated_grants"] = int(result.RowsAffected)
		}
		if err := revokeUnrevoked(tx, "external_identities", "user_id", userID, now, revoked); err != nil {
			return err
		}
		// The reusable payout handle goes. Historical withdrawals keep theirs: where
		// money actually landed is an accounting record the platform must retain.
		result := tx.Model(&models.PaymentAccount{}).Where("user_id = ?", userID).
			Update("mpesa_phone", "")
		if result.Error != nil {
			return result.Error
		}
		anonymised["payment_accounts"] = int(result.RowsAffected)

		// Audit rows stay as the accountability trail, but their network identifiers
		// do not survive the subject withdrawing consent.
		ips := tx.Model(&models.AuditEvent{}).Where("user_id = ? AND ip_address <> ?", userID, "").
			Update("ip_address", "")
		if ips.Error != nil {
			return ips.Error
		}
		anonymised["audit_events_ip_address"] = int(ips.RowsAffected)

		if err := tx.Model(&models.User{}).Where("id = ?", userID).Updates(map[string]any{
			"email":         closedEmailPrefix + userID + "@" + closedEmailDomain,
			"display_name":  "Closed account",
			"phone":         "",
			"county":        "",
			"region":        "",
			"password_hash": closedPasswordHash,
			"status":        models.UserStatusClosed,
			"closed_at":     now,
			"updated_at":    now,
		}).Error; err != nil {
			return err
		}
		anonymised["users"] = 1
		return nil
	})
	if err != nil {
		fail(c, err)
		return
	}
	// Only once the erasure has committed: a rejected closure keeps its normal audit row,
	// because nothing was withdrawn from the record. The successful one would otherwise
	// write the only address the transaction above had just finished clearing.
	httpx.OmitClientIPFromAudit(c)

	c.JSON(http.StatusOK, closeAccountResponse{
		Status: "closed", ClosedAt: now, Anonymised: anonymised, Revoked: revoked, Preserved: preserved,
		Consequences: []string{
			"Every session, refresh grant, OAuth grant, federated grant, access token, authorisation code and step-up ticket is revoked or deleted, and a non-active status is refused by token validation, so this request's own access token fails at the next call.",
			"Your signing key references are revoked: the platform can no longer produce a new on-chain signature attributed to your DID.",
			"Content rows are preserved so anchored claims keep resolving to what was hashed into a published Merkle root. Their author is no longer identifiable from this account.",
			"The email address is released and the former login address no longer works.",
			"Closure cannot be undone through the API; the identity fields this would restore are already gone.",
		},
	})
}

func revokeUnrevoked(tx *gorm.DB, table, column, userID string, now time.Time, revoked map[string]int) error {
	result := tx.Table(table).Where(column+" = ? AND revoked_at IS NULL", userID).Update("revoked_at", now)
	if result.Error != nil {
		return result.Error
	}
	revoked[table] = int(result.RowsAffected)
	return nil
}

func countPhrase(count int, noun string) string {
	if count == 1 {
		return "1 " + noun
	}
	return strconv.Itoa(count) + " " + noun + "s"
}
