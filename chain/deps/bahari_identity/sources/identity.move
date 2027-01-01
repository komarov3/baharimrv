/// BahariLink — Shared Identity Layer
///
/// Provides the single canonical identity registry for the entire Mirasi
/// Provisions platform suite: Nanga (fisheries), BahariMRV (conservation),
/// and Jahazi (marine tourism).
///
/// Every registered user across all three platforms receives exactly one
/// IdentityDocument in this shared registry, resolvable by user_id from a
/// single well-known IdentityRegistry shared object.
///
/// DID format (all platforms):
///   Users:      did:iota:testnet:<userId>
///   Platforms:  did:iota:testnet:platform:<name>
///   Projects:   did:iota:testnet:project:<projectId>
///   Operators:  did:iota:testnet:operator:<operatorId>
///
/// Role credential linking:
///   After a platform-specific capability object (FisherCap, OfficerCap,
///   ManagerCap, MonitorCap, VerifierCap, CoopAdminCap) is issued on a
///   domain package, the platform's executor calls link_role_object() to
///   append that object's ID to this document. A cross-platform user who is
///   both a Nanga fisher and a BahariMRV monitor will have both cap object
///   IDs in their role_object_ids vector.
///
/// This package owns NO capability types. Caps are defined in and issued by:
///   fisheries_chain::roles   (Nanga)
///   conservation_chain::roles (BahariMRV)
///
/// Deployment: deployed once by the identity-admin wallet. The resulting
///   BAHARI_IDENTITY_PACKAGE_ID and IDENTITY_REGISTRY_OBJECT_ID are shared
///   across all platform executors and backends as infrastructure config.
module bahari_identity::identity {
    use iota::object::{Self, UID, ID};
    use iota::tx_context::{Self, TxContext};
    use iota::transfer;
    use iota::event;
    use iota::dynamic_field;
    use std::string::{Self, String};
    use std::option::{Self, Option};
    use std::vector;

    // ─── Error codes ─────────────────────────────────────────────────────────
    const EEmptyUserId:     u64 = 1;
    const EEmptyDID:        u64 = 2;
    const EEmptyPublicKey:  u64 = 3;
    const EDuplicateUserId: u64 = 4;
    const EAlreadyRevoked:  u64 = 5;
    const EEmptyPlatform:   u64 = 6;

    // ─── Structs ─────────────────────────────────────────────────────────────

    /// On-chain DID document. Shared (publicly readable) so that any verifier,
    /// auditor, or cross-platform service can resolve a user's identity without
    /// holding an auth token or calling a centralised API.
    ///
    /// Shared (not frozen): link_role_object() must be able to mutate it after
    /// initial provisioning, as role caps are issued after the DID is created.
    public struct IdentityDocument has key, store {
        id:              UID,
        /// Backend user ID (UUID string). The primary cross-platform key.
        /// Also used as the dynamic_field key in IdentityRegistry.
        user_id:         String,
        /// Canonical DID string. Formats:
        ///   "did:iota:testnet:<userId>"          — regular users
        ///   "did:iota:testnet:platform:<name>"   — platform-level DIDs
        ///   "did:iota:testnet:project:<id>"      — conservation projects
        ///   "did:iota:testnet:operator:<id>"     — tourism operators
        did:             String,
        /// Ed25519 public key, hex-encoded (64 hex chars).
        public_key:      String,
        /// Platform of origin. Allowed values: "nanga", "baharimrv", "jahazi".
        /// Reflects where the user first registered; may hold credentials on
        /// multiple platforms after cross-platform usage.
        platform:        String,
        /// True once the identity has been revoked (key rotation, account close).
        /// The document is NOT deleted — it persists as tamper-evident proof
        /// that the DID existed and was later invalidated.
        revoked:         bool,
        /// Object IDs of every role credential this user holds across all platforms.
        /// Populated by link_role_object() after each cap issuance.
        /// Example for a cross-platform user:
        ///   [<FisherCapObjectId>, <MonitorCapObjectId>]
        /// Empty until the first cap is issued (DID-only roles never populate this).
        role_object_ids: vector<ID>,
    }

    /// Shared singleton registry. Maps user_id (String) → IdentityDocument object ID.
    /// One per deployment — deployed once, never recreated, never deleted.
    /// All three platforms resolve DIDs via this single object.
    public struct IdentityRegistry has key {
        id:               UID,
        /// Total number of IdentityDocument objects ever created.
        total_identities: u64,
    }

    // ─── Events ──────────────────────────────────────────────────────────────

    public struct IdentityProvisioned has copy, drop {
        user_id:   String,
        did:       String,
        platform:  String,
        object_id: address,
    }

    public struct RoleObjectLinked has copy, drop {
        user_id:        String,
        did:            String,
        role_object_id: ID,
    }

    public struct IdentityRevoked has copy, drop {
        user_id: String,
        did:     String,
    }

    // ─── Init ─────────────────────────────────────────────────────────────────

    /// Creates and shares the IdentityRegistry on package deployment.
    /// Called automatically by the IOTA runtime on 'iota client publish'.
    fun init(ctx: &mut TxContext) {
        transfer::share_object(IdentityRegistry {
            id:               object::new(ctx),
            total_identities: 0,
        });
    }

    // ─── Entry functions ──────────────────────────────────────────────────────

    /// Provision a new DID document for a platform user.
    ///
    /// Cap-less: any executor (Nanga, BahariMRV, Jahazi) may call this.
    /// Security is enforced off-chain by the executor's API key — the executor
    /// only calls this in response to authenticated backend requests.
    ///
    /// Idempotent per user_id: rejects a second provisioning for the same
    /// user_id via the IdentityRegistry dynamic field map.
    ///
    /// The created document is shared (publicly resolvable), not owned.
    ///
    /// Parameters:
    ///   registry   — the shared IdentityRegistry object
    ///   user_id    — backend UUID (UTF-8 bytes)
    ///   did        — canonical DID string (UTF-8 bytes)
    ///   public_key — Ed25519 public key, hex-encoded (UTF-8 bytes)
    ///   platform   — origin platform: "nanga" | "baharimrv" | "jahazi" (UTF-8 bytes)
    public entry fun provision_identity(
        registry:   &mut IdentityRegistry,
        user_id:    vector<u8>,
        did:        vector<u8>,
        public_key: vector<u8>,
        platform:   vector<u8>,
        ctx:        &mut TxContext
    ) {
        assert!(!user_id.is_empty(),    EEmptyUserId);
        assert!(!did.is_empty(),        EEmptyDID);
        assert!(!public_key.is_empty(), EEmptyPublicKey);
        assert!(!platform.is_empty(),   EEmptyPlatform);

        let user_id_str = string::utf8(user_id);

        // Idempotency guard: one IdentityDocument per user_id
        assert!(
            !dynamic_field::exists_(&registry.id, user_id_str),
            EDuplicateUserId
        );

        let doc_uid  = object::new(ctx);
        let doc_addr = object::uid_to_address(&doc_uid);
        let doc_inner = object::uid_to_inner(&doc_uid);

        let did_str      = string::utf8(did);
        let platform_str = string::utf8(platform);

        let doc = IdentityDocument {
            id:              doc_uid,
            user_id:         user_id_str,
            did:             did_str,
            public_key:      string::utf8(public_key),
            platform:        platform_str,
            revoked:         false,
            role_object_ids: vector::empty(),
        };

        // Register user_id → document object ID in the shared registry
        dynamic_field::add(&mut registry.id, user_id_str, doc_inner);
        registry.total_identities = registry.total_identities + 1;

        event::emit(IdentityProvisioned {
            user_id:   user_id_str,
            did:       did_str,
            platform:  platform_str,
            object_id: doc_addr,
        });

        // Share the document so any verifier can read it without holding a cap
        transfer::share_object(doc);
    }

    /// Append a role credential object ID to an existing IdentityDocument.
    ///
    /// Called by a platform executor after issuing a role capability:
    ///   Nanga    → after issue_fisher_cap, issue_officer_cap, issue_coop_admin_cap
    ///   BahariMRV → after issue_manager_cap, issue_monitor_cap, issue_verifier_cap
    ///
    /// Idempotent: silently skips if role_object_id is already in the vector.
    /// Cannot be called on a revoked document (EAlreadyRevoked).
    ///
    /// Cap-less: security enforced off-chain by executor API key.
    public entry fun link_role_object(
        doc:            &mut IdentityDocument,
        role_object_id: ID,
        _ctx:           &mut TxContext
    ) {
        assert!(!doc.revoked, EAlreadyRevoked);

        // Idempotency: skip if already linked
        if (vector::contains(&doc.role_object_ids, &role_object_id)) {
            return
        };

        vector::push_back(&mut doc.role_object_ids, role_object_id);

        event::emit(RoleObjectLinked {
            user_id:        doc.user_id,
            did:            doc.did,
            role_object_id,
        });
    }

    /// Revoke an identity document.
    ///
    /// Sets revoked=true. Does NOT delete the document — the on-chain record
    /// persists as tamper-evident proof that the DID existed and was later
    /// invalidated. A fresh provisioning (after key rotation) creates a new
    /// IdentityDocument for the same user_id.
    ///
    /// Subsequent link_role_object calls on a revoked document are rejected.
    /// The document is still publicly readable after revocation.
    ///
    /// Cap-less: security enforced off-chain. In production, the executor
    /// should only call this in response to an admin-authenticated request.
    public entry fun revoke_identity(
        doc:  &mut IdentityDocument,
        _ctx: &mut TxContext
    ) {
        assert!(!doc.revoked, EAlreadyRevoked);
        doc.revoked = true;

        event::emit(IdentityRevoked {
            user_id: doc.user_id,
            did:     doc.did,
        });
    }

    // ─── Getters ─────────────────────────────────────────────────────────────

    public fun get_did(doc: &IdentityDocument): String           { doc.did }
    public fun get_user_id(doc: &IdentityDocument): String       { doc.user_id }
    public fun get_public_key(doc: &IdentityDocument): String    { doc.public_key }
    public fun get_platform(doc: &IdentityDocument): String      { doc.platform }
    public fun is_revoked(doc: &IdentityDocument): bool          { doc.revoked }
    public fun get_role_object_ids(doc: &IdentityDocument): vector<ID> {
        doc.role_object_ids
    }
    public fun has_role_object(doc: &IdentityDocument, id: ID): bool {
        vector::contains(&doc.role_object_ids, &id)
    }
    public fun role_count(doc: &IdentityDocument): u64 {
        vector::length(&doc.role_object_ids)
    }
    public fun total_identities(r: &IdentityRegistry): u64 {
        r.total_identities
    }

    /// Returns the IdentityDocument object ID for a given user_id.
    /// Aborts if the user_id was never provisioned (use only when sure it exists).
    public fun resolve_identity(registry: &IdentityRegistry, user_id: vector<u8>): ID {
        let user_id_str = string::utf8(user_id);
        *dynamic_field::borrow<String, ID>(&registry.id, user_id_str)
    }

    /// Returns true if user_id has been provisioned in this registry.
    public fun is_provisioned(registry: &IdentityRegistry, user_id: vector<u8>): bool {
        dynamic_field::exists_(&registry.id, string::utf8(user_id))
    }

    // ─── Test helpers ─────────────────────────────────────────────────────────

    #[test_only]
    public fun create_registry_for_testing(ctx: &mut TxContext): IdentityRegistry {
        IdentityRegistry { id: object::new(ctx), total_identities: 0 }
    }

    #[test_only]
    public fun create_and_share_registry_for_testing(ctx: &mut TxContext) {
        transfer::share_object(IdentityRegistry {
            id:               object::new(ctx),
            total_identities: 0,
        });
    }

    #[test_only]
    public fun destroy_registry_for_testing(r: IdentityRegistry) {
        let IdentityRegistry { id, .. } = r;
        object::delete(id);
    }

    /// Expose error codes for test assertions
    #[test_only] public fun e_empty_user_id(): u64     { EEmptyUserId }
    #[test_only] public fun e_empty_did(): u64         { EEmptyDID }
    #[test_only] public fun e_empty_public_key(): u64  { EEmptyPublicKey }
    #[test_only] public fun e_duplicate_user_id(): u64 { EDuplicateUserId }
    #[test_only] public fun e_already_revoked(): u64   { EAlreadyRevoked }
    #[test_only] public fun e_empty_platform(): u64    { EEmptyPlatform }
}
