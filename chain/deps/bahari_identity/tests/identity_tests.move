#[test_only]
module bahari_identity::identity_tests {
    use iota::test_scenario::{Self};
    use iota::object;
    use bahari_identity::identity::{
        Self, IdentityDocument, IdentityRegistry,
    };

    // Pure-hex addresses
    const EXECUTOR_NANGA:    address = @0xE0A1;
    const EXECUTOR_BAHARI:   address = @0xE0A2;
    const EXECUTOR_JAHAZI:   address = @0xE0A3;

    // ─────────────────────────────────────────────────────────────────────────
    // 1. Basic provisioning
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    fun test_provision_nanga_fisher() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);

            identity::provision_identity(
                &mut registry,
                b"fisher-uuid-001",
                b"did:iota:testnet:fisher-uuid-001",
                b"aabbccddeeff00112233445566778899aabbccddeeff00112233445566778899",
                b"nanga",
                ctx,
            );

            assert!(identity::total_identities(&registry) == 1, 0);
            assert!(identity::is_provisioned(&registry, b"fisher-uuid-001"), 1);

            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    #[test]
    fun test_provision_baharimrv_manager() {
        let mut scenario = test_scenario::begin(EXECUTOR_BAHARI);
        test_scenario::next_tx(&mut scenario, EXECUTOR_BAHARI);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);

            identity::provision_identity(
                &mut registry,
                b"manager-uuid-001",
                b"did:iota:testnet:manager-uuid-001",
                b"aabbccddeeff00112233445566778899aabbccddeeff00112233445566778899",
                b"baharimrv",
                ctx,
            );

            assert!(identity::total_identities(&registry) == 1, 0);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    #[test]
    fun test_provision_jahazi_tourist() {
        let mut scenario = test_scenario::begin(EXECUTOR_JAHAZI);
        test_scenario::next_tx(&mut scenario, EXECUTOR_JAHAZI);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);

            identity::provision_identity(
                &mut registry,
                b"tourist-uuid-001",
                b"did:iota:testnet:tourist-uuid-001",
                b"aabbccddeeff00112233445566778899aabbccddeeff00112233445566778899",
                b"jahazi",
                ctx,
            );

            assert!(identity::total_identities(&registry) == 1, 0);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 2. Multi-platform provisioning in one registry
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    fun test_three_platforms_one_registry() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);

            // Nanga fisher
            identity::provision_identity(
                &mut registry,
                b"user-nanga-001",
                b"did:iota:testnet:user-nanga-001",
                b"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                b"nanga", ctx,
            );

            // BahariMRV manager
            identity::provision_identity(
                &mut registry,
                b"user-bahari-001",
                b"did:iota:testnet:user-bahari-001",
                b"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                b"baharimrv", ctx,
            );

            // Jahazi tourist
            identity::provision_identity(
                &mut registry,
                b"user-jahazi-001",
                b"did:iota:testnet:user-jahazi-001",
                b"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
                b"jahazi", ctx,
            );

            assert!(identity::total_identities(&registry) == 3, 0);
            assert!(identity::is_provisioned(&registry, b"user-nanga-001"),  1);
            assert!(identity::is_provisioned(&registry, b"user-bahari-001"), 2);
            assert!(identity::is_provisioned(&registry, b"user-jahazi-001"), 3);
            // Non-existent user
            assert!(!identity::is_provisioned(&registry, b"user-unknown"), 4);

            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 3. Duplicate rejection
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EDuplicateUserId)]
    fun test_duplicate_user_id_rejected() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);

            identity::provision_identity(
                &mut registry,
                b"fisher-dup-001",
                b"did:iota:testnet:fisher-dup-001",
                b"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                b"nanga", ctx,
            );
            // Second call with same user_id — must abort
            identity::provision_identity(
                &mut registry,
                b"fisher-dup-001",
                b"did:iota:testnet:fisher-dup-001",
                b"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                b"nanga", ctx,
            );

            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 4. Validation guards
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EEmptyUserId)]
    fun test_empty_user_id_rejected() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(&mut registry, b"", b"did:iota:testnet:x",
                b"aabbcc", b"nanga", ctx);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EEmptyDID)]
    fun test_empty_did_rejected() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(&mut registry, b"user-x", b"",
                b"aabbcc", b"nanga", ctx);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EEmptyPublicKey)]
    fun test_empty_public_key_rejected() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(&mut registry, b"user-x",
                b"did:iota:testnet:user-x", b"", b"nanga", ctx);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EEmptyPlatform)]
    fun test_empty_platform_rejected() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(&mut registry, b"user-x",
                b"did:iota:testnet:user-x", b"aabbcc", b"", ctx);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 5. Role object linking
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    fun test_link_single_role_object() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);

        // Provision
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry,
                b"fisher-link-001",
                b"did:iota:testnet:fisher-link-001",
                b"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                b"nanga", ctx,
            );
            identity::destroy_registry_for_testing(registry);
        };

        // Link FisherCap object
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            // Synthesise a fake object ID for the FisherCap
            let fake_cap_uid = object::new(ctx);
            let fake_cap_id  = object::uid_to_inner(&fake_cap_uid);
            object::delete(fake_cap_uid);

            assert!(identity::role_count(&doc) == 0, 0);
            identity::link_role_object(&mut doc, fake_cap_id, ctx);
            assert!(identity::role_count(&doc) == 1, 1);
            assert!(identity::has_role_object(&doc, fake_cap_id), 2);

            test_scenario::return_shared(doc);
        };
        test_scenario::end(scenario);
    }

    #[test]
    fun test_link_multiple_role_objects_cross_platform() {
        // Simulates a fisher (Nanga) who is also a field monitor (BahariMRV).
        // Their IdentityDocument ends up with both FisherCap and MonitorCap IDs.
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry,
                b"salim-cross-platform",
                b"did:iota:testnet:salim-cross-platform",
                b"dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd",
                b"nanga", ctx,
            );
            identity::destroy_registry_for_testing(registry);
        };

        // Nanga executor links FisherCap
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            let fisher_uid = object::new(ctx);
            let fisher_id  = object::uid_to_inner(&fisher_uid);
            object::delete(fisher_uid);
            identity::link_role_object(&mut doc, fisher_id, ctx);
            assert!(identity::role_count(&doc) == 1, 0);
            test_scenario::return_shared(doc);
        };

        // BahariMRV executor links MonitorCap
        test_scenario::next_tx(&mut scenario, EXECUTOR_BAHARI);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            let monitor_uid = object::new(ctx);
            let monitor_id  = object::uid_to_inner(&monitor_uid);
            object::delete(monitor_uid);
            identity::link_role_object(&mut doc, monitor_id, ctx);
            assert!(identity::role_count(&doc) == 2, 1);
            test_scenario::return_shared(doc);
        };

        test_scenario::end(scenario);
    }

    #[test]
    fun test_link_role_object_idempotent() {
        // Linking the same object ID twice should not duplicate it.
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry, b"fisher-idem", b"did:iota:testnet:fisher-idem",
                b"eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
                b"nanga", ctx,
            );
            identity::destroy_registry_for_testing(registry);
        };

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            let cap_uid = object::new(ctx);
            let cap_id  = object::uid_to_inner(&cap_uid);
            object::delete(cap_uid);

            identity::link_role_object(&mut doc, cap_id, ctx);
            identity::link_role_object(&mut doc, cap_id, ctx); // duplicate
            identity::link_role_object(&mut doc, cap_id, ctx); // duplicate again
            assert!(identity::role_count(&doc) == 1, 0);       // still 1

            test_scenario::return_shared(doc);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 6. Revocation
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    fun test_revoke_identity() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry, b"revoke-test-001",
                b"did:iota:testnet:revoke-test-001",
                b"ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
                b"nanga", ctx,
            );
            identity::destroy_registry_for_testing(registry);
        };

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            assert!(!identity::is_revoked(&doc), 0);
            identity::revoke_identity(&mut doc, ctx);
            assert!(identity::is_revoked(&doc), 1);
            test_scenario::return_shared(doc);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EAlreadyRevoked)]
    fun test_revoke_twice_fails() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry, b"revoke-twice", b"did:iota:testnet:revoke-twice",
                b"1111111111111111111111111111111111111111111111111111111111111111",
                b"nanga", ctx,
            );
            identity::destroy_registry_for_testing(registry);
        };

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            identity::revoke_identity(&mut doc, ctx);
            identity::revoke_identity(&mut doc, ctx); // must abort
            test_scenario::return_shared(doc);
        };
        test_scenario::end(scenario);
    }

    #[test]
    #[expected_failure(abort_code = bahari_identity::identity::EAlreadyRevoked)]
    fun test_link_role_on_revoked_doc_fails() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry, b"revoked-link",
                b"did:iota:testnet:revoked-link",
                b"2222222222222222222222222222222222222222222222222222222222222222",
                b"nanga", ctx,
            );
            identity::destroy_registry_for_testing(registry);
        };

        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let mut doc = test_scenario::take_shared<IdentityDocument>(&scenario);
            let ctx = test_scenario::ctx(&mut scenario);
            identity::revoke_identity(&mut doc, ctx);

            let cap_uid = object::new(ctx);
            let cap_id  = object::uid_to_inner(&cap_uid);
            object::delete(cap_uid);
            identity::link_role_object(&mut doc, cap_id, ctx); // must abort
            test_scenario::return_shared(doc);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 7. Registry resolve
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    fun test_resolve_identity_returns_object_id() {
        let mut scenario = test_scenario::begin(EXECUTOR_NANGA);
        test_scenario::next_tx(&mut scenario, EXECUTOR_NANGA);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);
            identity::provision_identity(
                &mut registry, b"resolve-test",
                b"did:iota:testnet:resolve-test",
                b"3333333333333333333333333333333333333333333333333333333333333333",
                b"baharimrv", ctx,
            );
            // resolve_identity returns an ID — it will abort if not found
            let _id = identity::resolve_identity(&registry, b"resolve-test");
            assert!(identity::is_provisioned(&registry, b"resolve-test"), 0);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 8. Platform-specific DID formats
    // ─────────────────────────────────────────────────────────────────────────

    #[test]
    fun test_platform_did_formats() {
        let mut scenario = test_scenario::begin(EXECUTOR_JAHAZI);
        test_scenario::next_tx(&mut scenario, EXECUTOR_JAHAZI);
        {
            let ctx = test_scenario::ctx(&mut scenario);
            let mut registry = identity::create_registry_for_testing(ctx);

            // Platform DID (did:iota:testnet:platform:jahazi)
            identity::provision_identity(
                &mut registry, b"platform:jahazi",
                b"did:iota:testnet:platform:jahazi",
                b"4444444444444444444444444444444444444444444444444444444444444444",
                b"jahazi", ctx,
            );

            // Project DID (did:iota:testnet:project:<id>)
            identity::provision_identity(
                &mut registry, b"project:mikoko-001",
                b"did:iota:testnet:project:mikoko-001",
                b"5555555555555555555555555555555555555555555555555555555555555555",
                b"baharimrv", ctx,
            );

            // Operator DID (did:iota:testnet:operator:<id>)
            identity::provision_identity(
                &mut registry, b"operator:dhow-001",
                b"did:iota:testnet:operator:dhow-001",
                b"6666666666666666666666666666666666666666666666666666666666666666",
                b"jahazi", ctx,
            );

            assert!(identity::total_identities(&registry) == 3, 0);
            identity::destroy_registry_for_testing(registry);
        };
        test_scenario::end(scenario);
    }
}
