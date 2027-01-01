package ke.co.baharilink.baharimrv.data.local

import android.content.ContentValues
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import ke.co.baharilink.baharimrv.domain.ATTESTATION_STATEMENT
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MonitoringSyncMigrationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun createV1Database() {
        val file = context.getDatabasePath(DB_NAME)
        file.parentFile?.mkdirs()
        context.deleteDatabase(DB_NAME)
        val v1CreateRecord = """
            CREATE TABLE IF NOT EXISTS `monitoring_records` (
                `clientId` TEXT NOT NULL, `serverId` TEXT, `projectId` TEXT NOT NULL, `plotId` TEXT NOT NULL,
                `activityId` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL,
                `gpsAccuracyMeters` REAL NOT NULL, `plantedCount` INTEGER NOT NULL, `aliveCount` INTEGER NOT NULL,
                `averageHeightMeters` REAL NOT NULL, `species` TEXT NOT NULL, `deviceCapturedAtEpochMs` INTEGER NOT NULL,
                `serverReceiptAtEpochMs` INTEGER, `methodologyVersion` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL,
                `syncState` TEXT NOT NULL, `contentCommitment` TEXT NOT NULL, `attestationStatus` TEXT NOT NULL,
                `syncAttempts` INTEGER NOT NULL, `lastError` TEXT, `createdAtEpochMs` INTEGER NOT NULL,
                `updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`clientId`)
            )
        """.trimIndent()
        val v1CreateEvidence = """
            CREATE TABLE IF NOT EXISTS `evidence_objects` (
                `clientId` TEXT NOT NULL, `serverId` TEXT, `recordClientId` TEXT NOT NULL, `kind` TEXT NOT NULL,
                `localUri` TEXT NOT NULL, `originalFileName` TEXT NOT NULL, `mimeType` TEXT NOT NULL,
                `sizeBytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, `capturedAtEpochMs` INTEGER NOT NULL,
                `latitude` REAL, `longitude` REAL, `transcription` TEXT, `uploadState` TEXT NOT NULL,
                PRIMARY KEY(`clientId`), FOREIGN KEY(`recordClientId`) REFERENCES `monitoring_records`(`clientId`)
                ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()

        val sqlite = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            sqlite.execSQL(v1CreateRecord)
            sqlite.execSQL(v1CreateEvidence)
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_syncState` ON `monitoring_records` (`syncState`)")
            sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_monitoring_records_serverId` ON `monitoring_records` (`serverId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_activityId` ON `monitoring_records` (`activityId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_recordClientId` ON `evidence_objects` (`recordClientId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_sha256` ON `evidence_objects` (`sha256`)")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            sqlite.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '734f305e7316bdab7a0008a98c67f107')")
            val values = ContentValues().apply {
                put("clientId", "legacy-1")
                put("projectId", "p1")
                put("plotId", "plot-1")
                put("activityId", "act-1")
                put("latitude", -6.79)
                put("longitude", 39.2)
                put("gpsAccuracyMeters", 4.0)
                put("plantedCount", 50)
                put("aliveCount", 48)
                put("averageHeightMeters", 1.1)
                put("species", "Avicennia marina")
                put("deviceCapturedAtEpochMs", 1_730_000_000_000L)
                put("methodologyVersion", "1.0")
                put("schemaVersion", 1)
                put("syncState", "SYNC_FAILED")
                put("contentCommitment", "abc123")
                put("attestationStatus", "IDENTITY_SIGNATURE_PENDING")
                put("syncAttempts", 2)
                put("lastError", "timeout")
                put("createdAtEpochMs", 1_730_000_000_000L)
                put("updatedAtEpochMs", 1_730_000_000_000L)
            }
            sqlite.insertOrThrow("monitoring_records", null, values)
            sqlite.version = 1
        } finally {
            sqlite.close()
        }
    }

    @Test
    fun migrationFromV1PreservesDataWithHonestDefaultsAndNonDestructiveUpgrade() = runBlocking {
        createV1Database()
        val db = Room.databaseBuilder(context, BahariMrvDatabase::class.java, DB_NAME)
            // Every step has to be named: Room will not invent how a version-1 table reaches the
            // current schema, and an unnamed gap fails here rather than on a phone with a queue full.
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()
        try {
            val migrated = db.monitoringDao().getRecord("legacy-1", UNOWNED_USER_ID)
            assertNotNull(migrated)
            requireNotNull(migrated)
            assertEquals(UNOWNED_USER_ID, migrated.userId)
            assertEquals("Avicennia marina", migrated.species)
            assertEquals(SyncState.SYNC_FAILED, migrated.syncState)
            assertEquals("timeout", migrated.lastError)
            assertEquals("", migrated.observations)
            assertEquals("unrecorded", migrated.coordinateSource)
            assertTrue(migrated.retryableFailure)
            assertNull(migrated.identityDid)
            assertNull(migrated.attestationSignature)

            // Migrated legacy SYNC_FAILED rows stay retryable for their owner, but no signed-in
            // scope can select them: an unowned row must not surface for whoever signs in next.
            assertTrue(db.monitoringDao().pendingRecords(UNOWNED_USER_ID).any { it.clientId == "legacy-1" })
            assertTrue(db.monitoringDao().pendingRecords("monitor-a").isEmpty())

            db.referenceCacheDao().put(ReferenceCacheEntity("k", "{\"rows\":[]}", 42L))
            assertEquals("{\"rows\":[]}", db.referenceCacheDao().get("k")?.payloadJson)
        } finally {
            db.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    @Test
    fun migrationFromV2BackfillsUnownedUserIdWithoutDeletingLegacyRows() = runBlocking {
        createV2Database()
        val db = Room.databaseBuilder(context, BahariMrvDatabase::class.java, DB_NAME)
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()
        try {
            val record = db.monitoringDao().getRecord("v2-1", UNOWNED_USER_ID)
            assertNotNull(record)
            assertEquals(UNOWNED_USER_ID, record?.userId)
            assertEquals("Avicennia marina", record?.species)

            val evidence = db.evidenceDao().forRecord("v2-1", UNOWNED_USER_ID)
            assertEquals(1, evidence.size)
            assertEquals(UNOWNED_USER_ID, evidence.single().userId)

            // Scoped reads for a real account cannot reach the pre-upgrade rows.
            assertTrue(db.monitoringDao().allRecords("monitor-b").isEmpty())
            assertTrue(db.evidenceDao().pendingUploads(50, "monitor-b").isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    @Test
    fun migrationFromV3AddsTheMockClaimWithoutRetroactivelySuspectingAnyone() = runBlocking {
        createV3Database()
        val file = context.getDatabasePath(DB_NAME)
        val db = Room.databaseBuilder(context, BahariMrvDatabase::class.java, DB_NAME)
            .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
            .build()
        try {
            // Reading through the DAO is the proof the column exists: a migration that forgot it
            // fails here rather than on a phone, mid-sync, with no log anyone reads.
            val legacy = db.monitoringDao().getRecord("v3-1", "monitor-1")
            assertTrue(!requireNotNull(legacy).locationMocked)
            assertEquals("Avicennia marina", legacy.species)

            // A capture made after the upgrade still records the claim in the same table, and
            // writing one cannot suspect the row that predates the field.
            db.monitoringDao().insert(rec("v4-mock", "monitor-1", SyncState.ON_DEVICE).copy(locationMocked = true))
            assertTrue(requireNotNull(db.monitoringDao().getRecord("v4-mock", "monitor-1")).locationMocked)
            assertTrue(!requireNotNull(db.monitoringDao().getRecord("v3-1", "monitor-1")).locationMocked)
        } finally {
            db.close()
        }

        // The column also has to keep its shape, not merely exist: nullable would let a legacy row
        // read as "unknown", which is the ambiguity this whole field avoids. Read off the file
        // because Room's SupportSQLiteDatabase exposes no rawQuery.
        var notNull = -1
        var defaultValue: String? = null
        val sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
            file.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
        )
        try {
            val info = sqlite.rawQuery("PRAGMA table_info(monitoring_records)", null)
            try {
                val nameIdx = info.getColumnIndexOrThrow("name")
                val notNullIdx = info.getColumnIndexOrThrow("notnull")
                val defaultIdx = info.getColumnIndexOrThrow("dflt_value")
                while (info.moveToNext()) {
                    if (info.getString(nameIdx) == "locationMocked") {
                        notNull = info.getInt(notNullIdx)
                        defaultValue = if (info.isNull(defaultIdx)) null else info.getString(defaultIdx)
                    }
                }
            } finally {
                info.close()
            }
        } finally {
            sqlite.close()
            context.deleteDatabase(DB_NAME)
        }
        assertEquals("the column must be NOT NULL, matching the entity", 1, notNull)
        assertEquals("a legacy row defaults to unclaimed", "0", defaultValue)
    }

    @Test
    fun migrationFromV4GivesLegacyRowsTheSentenceTheServerAlreadyHashed() = runBlocking {
        createV3Database(mockColumn = true)
        val db = Room.databaseBuilder(context, BahariMrvDatabase::class.java, DB_NAME)
            .addMigrations(MIGRATION_4_5)
            .build()
        // Opening at all is half the proof: Room refuses a migration whose resulting table does not
        // match the entity and its declared defaults, column for column.
        try {
            val legacy = requireNotNull(db.monitoringDao().getRecord("v3-1", "monitor-1"))
            // Not blank and not this build's copy of the sentence: the commitment stored on the server
            // was computed over these bytes, so a retry of an unsynced pre-upgrade capture still matches.
            assertEquals(ATTESTATION_STATEMENT, legacy.attestedStatement)
            // The migration cannot know when these were affirmed. Inventing a date would stamp a
            // timestamp onto a claim nobody ever recorded one for.
            assertEquals(0L, legacy.attestedAtEpochMs)

            db.monitoringDao().insert(
                rec("v5-sw", "monitor-1", SyncState.ON_DEVICE).copy(
                    attestedStatement = "Niliandika uchunguzi huu kwenye kigawo",
                    attestedAtEpochMs = 1_730_000_000_500L,
                ),
            )
            val fresh = requireNotNull(db.monitoringDao().getRecord("v5-sw", "monitor-1"))
            assertEquals("Niliandika uchunguzi huu kwenye kigawo", fresh.attestedStatement)
            assertEquals(1_730_000_000_500L, fresh.attestedAtEpochMs)
            // Two affirmations in one table, each its own: the upgrade does not homogenise them.
            assertEquals(
                ATTESTATION_STATEMENT,
                requireNotNull(db.monitoringDao().getRecord("v3-1", "monitor-1")).attestedStatement,
            )
        } finally {
            db.close()
        }

        val shape = columnShape("attestedStatement", "attestedAtEpochMs")
        assertEquals(
            "TEXT NOT NULL defaulting to the legacy sentence, as the entity declares",
            1 to "'$ATTESTATION_STATEMENT'",
            shape["attestedStatement"],
        )
        assertEquals(1 to "0", shape["attestedAtEpochMs"])
        // Removed before the next test runs: Robolectric reuses this data directory, and the file on
        // disk is a v5 database the following test would not expect.
        val cleaned = context.deleteDatabase(DB_NAME)
        assertTrue("the migrated database was removed", cleaned)
    }

    /** `PRAGMA table_info` for the named columns: the NOT NULL flag and the default as SQLite kept it. */
    private fun columnShape(vararg names: String): Map<String, Pair<Int, String?>> {
        val out = mutableMapOf<String, Pair<Int, String?>>()
        val sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
            context.getDatabasePath(DB_NAME).absolutePath, null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
        )
        try {
            val info = sqlite.rawQuery("PRAGMA table_info(monitoring_records)", null)
            try {
                val nameIdx = info.getColumnIndexOrThrow("name")
                val notNullIdx = info.getColumnIndexOrThrow("notnull")
                val defaultIdx = info.getColumnIndexOrThrow("dflt_value")
                while (info.moveToNext()) {
                    val name = info.getString(nameIdx)
                    if (name in names) {
                        out[name] = info.getInt(notNullIdx) to
                            (if (info.isNull(defaultIdx)) null else info.getString(defaultIdx))
                    }
                }
            } finally {
                info.close()
            }
        } finally {
            sqlite.close()
        }
        return out
    }

    @Test
    fun scopedReadsIsolateOneUsersRowsFromAnother() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        try {
            db.monitoringDao().insert(rec("a-1", "monitor-a", SyncState.ON_DEVICE, serverId = "srv-a"))
            db.monitoringDao().insert(rec("b-1", "monitor-b", SyncState.ON_DEVICE, serverId = "srv-b"))
            db.evidenceDao().insertAll(listOf(ev("ev-a", "a-1", "monitor-a"), ev("ev-b", "b-1", "monitor-b")))

            assertEquals(listOf("a-1"), db.monitoringDao().allRecords("monitor-a").map { it.clientId })
            assertTrue(db.monitoringDao().getRecord("b-1", "monitor-a") == null)
            assertTrue(db.monitoringDao().get("b-1", "monitor-a") == null)
            assertEquals(listOf("a-1"), db.monitoringDao().pendingRecords("monitor-a").map { it.clientId })
            assertEquals(listOf("ev-a"), db.evidenceDao().forRecord("a-1", "monitor-a").map { it.clientId })
            assertTrue(db.evidenceDao().forRecord("a-1", "monitor-b").isEmpty())
            assertEquals(listOf("ev-a"), db.evidenceDao().pendingUploads(50, "monitor-a").map { it.clientId })
            assertEquals(1, db.monitoringDao().observePendingCount("monitor-a").first())
            assertEquals(1, db.evidenceDao().observePendingUploadCount("monitor-a").first())
            assertEquals(emptyList<String>(), db.monitoringDao().observeAll("monitor-c").first().map { it.record.clientId })

            // Writes are keyed too: another user's row cannot be flipped by id alone.
            db.monitoringDao().enableRetry(listOf("b-1"), 200L, "monitor-a")
            assertNull(db.monitoringDao().getRecord("b-1", "monitor-a"))
            assertEquals(1, db.monitoringDao().observePendingCount("monitor-b").first())
            db.evidenceDao().markFailed("ev-b", "gone", false, "monitor-a")
            assertEquals(EvidenceUploadState.PENDING, db.evidenceDao().forRecord("b-1", "monitor-b").single().uploadState)
            assertEquals(0, db.evidenceDao().observeFailedEvidenceCount("monitor-b").first())
        } finally {
            db.close()
        }
    }

    @Test
    fun signOutPurgeHidesOneUsersRowsAndKeepsTheOthers() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        try {
            db.monitoringDao().insert(rec("a-draft", "monitor-a", SyncState.ON_DEVICE))
            db.monitoringDao().insert(rec("a-sent", "monitor-a", SyncState.ANCHORED, serverId = "srv-a"))
            db.monitoringDao().insert(rec("b-draft", "monitor-b", SyncState.SYNC_FAILED, serverId = "srv-b"))
            db.monitoringDao().insert(rec("legacy", UNOWNED_USER_ID, SyncState.ON_DEVICE))
            db.evidenceDao().insertAll(
                listOf(
                    ev("ev-a", "a-draft", "monitor-a"),
                    ev("ev-b", "b-draft", "monitor-b"),
                    ev("ev-legacy", "legacy", UNOWNED_USER_ID),
                ),
            )

            db.monitoringDao().deleteForUser("monitor-a")
            db.evidenceDao().deleteForUser("monitor-a")

            assertTrue(db.monitoringDao().allRecords("monitor-a").isEmpty())
            assertTrue(db.evidenceDao().pendingUploads(50, "monitor-a").isEmpty())
            // The other monitor's unsynced queue survives the account switch untouched.
            assertEquals(listOf("b-draft"), db.monitoringDao().allRecords("monitor-b").map { it.clientId })
            assertEquals(listOf("ev-b"), db.evidenceDao().pendingUploads(50, "monitor-b").map { it.clientId })
            // So do rows nobody owns yet.
            assertEquals(listOf("legacy"), db.monitoringDao().allRecords(UNOWNED_USER_ID).map { it.clientId })
            assertEquals(listOf("ev-legacy"), db.evidenceDao().forRecord("legacy", UNOWNED_USER_ID).map { it.clientId })
        } finally {
            db.close()
        }
    }

    @Test
    fun daoPendingRulesCountsAndForeignKeyCascadeWorkOnV3() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        try {
            val owner = "monitor-a"

            db.monitoringDao().insert(rec("on-device", owner, SyncState.ON_DEVICE, serverId = "srv-1"))
            db.monitoringDao().insert(rec("failed-retry", owner, SyncState.SYNC_FAILED, retryable = true, serverId = "srv-2"))
            db.monitoringDao().insert(rec("failed-perm", owner, SyncState.SYNC_FAILED, retryable = false, serverId = "srv-3"))
            db.monitoringDao().insert(rec("conflict", owner, SyncState.SYNC_CONFLICT))
            db.monitoringDao().insert(rec("local-draft", owner, SyncState.ON_DEVICE)) // no serverId
            db.monitoringDao().insert(rec("uploading-rec", owner, SyncState.UPLOADING))

            db.evidenceDao().insertAll(
                listOf(
                    ev("ev-ok", "on-device", owner),
                    ev("ev-failed-retry", "failed-retry", owner, EvidenceUploadState.FAILED, retryable = true),
                    ev("ev-failed-perm", "failed-perm", owner, EvidenceUploadState.FAILED, retryable = false),
                    ev("ev-conflict", "conflict", owner),
                    ev("ev-no-server", "local-draft", owner),
                    ev("ev-uploaded", "on-device", owner, EvidenceUploadState.UPLOADED),
                ),
            )

            assertEquals(
                setOf("on-device", "failed-retry", "local-draft"),
                db.monitoringDao().pendingRecords(owner).map { it.clientId }.toSet(),
            )
            assertEquals(
                setOf("ev-ok", "ev-failed-retry"),
                db.evidenceDao().pendingUploads(50, owner).map { it.clientId }.toSet(),
            )

            assertEquals(4, db.monitoringDao().observePendingCount(owner).first()) // ON_DEVICE x2 + UPLOADING + retryable SYNC_FAILED
            assertEquals(1, db.monitoringDao().observeConflictCount(owner).first())
            assertEquals(1, db.monitoringDao().observeFailedCount(owner).first())
            assertEquals(2, db.evidenceDao().observePendingUploadCount(owner).first()) // ev-ok + ev-failed-retry (eligible parent)
            assertEquals(1, db.evidenceDao().observeFailedEvidenceCount(owner).first()) // ev-failed-perm

            // Manual retry enables non-retryable failure and its failed evidence.
            db.monitoringDao().enableRetry(listOf("failed-perm"), 200L, owner)
            assertTrue(db.monitoringDao().getRecord("failed-perm", owner)?.retryableFailure == true)
            db.evidenceDao().retryFailedForRecord("failed-perm", owner)
            assertEquals(EvidenceUploadState.PENDING, db.evidenceDao().forRecord("failed-perm", owner).single().uploadState)

            // Mark uploaded clears lastError and removes item from pending counts.
            db.evidenceDao().markFailed("ev-ok", "temporary error", true, owner)
            db.evidenceDao().markUploaded("ev-ok", "srv-ev-ok", owner)
            val uploadedEv = db.evidenceDao().forRecord("on-device", owner).first { it.clientId == "ev-ok" }
            assertNull(uploadedEv.lastError)
            assertEquals("srv-ev-ok", uploadedEv.serverId)

            // Deleting parent cascades to evidence rows and removes media ownership locally.
            assertEquals(2, db.evidenceDao().forRecord("on-device", owner).size)
            db.monitoringDao().delete("on-device", owner)
            assertNull(db.monitoringDao().getRecord("on-device", owner))
            assertTrue(db.evidenceDao().forRecord("on-device", owner).isEmpty())
        } finally {
            db.close()
        }
    }

    private fun rec(
        id: String,
        userId: String,
        state: SyncState,
        retryable: Boolean = true,
        serverId: String? = null,
    ) = MonitoringRecordEntity(
        clientId = id,
        userId = userId,
        serverId = serverId,
        projectId = "p",
        plotId = "plot",
        activityId = "act",
        latitude = 1.0,
        longitude = 2.0,
        gpsAccuracyMeters = 3.0,
        plantedCount = 10,
        aliveCount = 9,
        averageHeightMeters = 1.0,
        species = "sp",
        deviceCapturedAtEpochMs = 100L,
        methodologyVersion = "v1",
        schemaVersion = 1,
        syncState = state,
        contentCommitment = "c-$id",
        createdAtEpochMs = 100L,
        updatedAtEpochMs = 100L,
        retryableFailure = retryable,
    )

    private fun ev(
        id: String,
        recordId: String,
        userId: String,
        state: EvidenceUploadState = EvidenceUploadState.PENDING,
        retryable: Boolean = true,
    ) = EvidenceEntity(
        clientId = id,
        userId = userId,
        recordClientId = recordId,
        kind = EvidenceKind.PHOTO,
        localUri = "file:///tmp/$id",
        originalFileName = "$id.jpg",
        mimeType = "image/jpeg",
        sizeBytes = 10L,
        sha256 = "sha-$id",
        capturedAtEpochMs = 100L,
        uploadState = state,
        uploadRetryable = retryable,
    )

    /**
     * Builds the owner-scoped database the way Room 2.6.1 would have written version 3, or version 4
     * when [mockColumn] is set. Schema 4 is exactly schema 3 plus the one column `MIGRATION_3_4` adds,
     * and writing it that way keeps the two snapshots from drifting apart.
     */
    private fun createV3Database(mockColumn: Boolean = false) {
        val file = context.getDatabasePath(DB_NAME)
        file.parentFile?.mkdirs()
        context.deleteDatabase(DB_NAME)
        val sqlite = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `monitoring_records` (" +
                    "`clientId` TEXT NOT NULL, `userId` TEXT NOT NULL, `serverId` TEXT, `projectId` TEXT NOT NULL, " +
                    "`plotId` TEXT NOT NULL, `activityId` TEXT NOT NULL, `latitude` REAL NOT NULL, " +
                    "`longitude` REAL NOT NULL, `gpsAccuracyMeters` REAL NOT NULL, `plantedCount` INTEGER NOT NULL, " +
                    "`aliveCount` INTEGER NOT NULL, `averageHeightMeters` REAL NOT NULL, `species` TEXT NOT NULL, " +
                    "`deviceCapturedAtEpochMs` INTEGER NOT NULL, `serverReceiptAtEpochMs` INTEGER, " +
                    "`methodologyVersion` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, `syncState` TEXT NOT NULL, " +
                    "`contentCommitment` TEXT NOT NULL, `attestationStatus` TEXT NOT NULL, `syncAttempts` INTEGER NOT NULL, " +
                    "`lastError` TEXT, `createdAtEpochMs` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, " +
                    "`observations` TEXT NOT NULL DEFAULT '', `coordinateSource` TEXT NOT NULL DEFAULT 'unrecorded', " +
                    "`identityDid` TEXT, `attestationSignature` TEXT, `retryableFailure` INTEGER NOT NULL DEFAULT 1, " +
                    (if (mockColumn) "`locationMocked` INTEGER NOT NULL DEFAULT 0, " else "") +
                    "PRIMARY KEY(`clientId`))"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `evidence_objects` (" +
                    "`clientId` TEXT NOT NULL, `userId` TEXT NOT NULL, `serverId` TEXT, `recordClientId` TEXT NOT NULL, " +
                    "`kind` TEXT NOT NULL, `localUri` TEXT NOT NULL, `originalFileName` TEXT NOT NULL, " +
                    "`mimeType` TEXT NOT NULL, `sizeBytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, " +
                    "`capturedAtEpochMs` INTEGER NOT NULL, `latitude` REAL, `longitude` REAL, `transcription` TEXT, " +
                    "`uploadState` TEXT NOT NULL, `lastError` TEXT, `uploadRetryable` INTEGER NOT NULL DEFAULT 1, " +
                    "PRIMARY KEY(`clientId`), " +
                    "FOREIGN KEY(`recordClientId`) REFERENCES `monitoring_records`(`clientId`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `reference_cache` (`cacheKey` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, " +
                    "`updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_syncState` ON `monitoring_records` (`syncState`)")
            sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_monitoring_records_serverId` ON `monitoring_records` (`serverId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_activityId` ON `monitoring_records` (`activityId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_userId` ON `monitoring_records` (`userId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_recordClientId` ON `evidence_objects` (`recordClientId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_sha256` ON `evidence_objects` (`sha256`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_userId` ON `evidence_objects` (`userId`)")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            sqlite.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, " +
                    "'" + (if (mockColumn) V4_IDENTITY_HASH else V3_IDENTITY_HASH) + "')"
            )
            sqlite.execSQL(
                "INSERT INTO monitoring_records (clientId, userId, projectId, plotId, activityId, latitude, longitude, " +
                    "gpsAccuracyMeters, plantedCount, aliveCount, averageHeightMeters, species, deviceCapturedAtEpochMs, " +
                    "methodologyVersion, schemaVersion, syncState, contentCommitment, attestationStatus, syncAttempts, " +
                    "coordinateSource, createdAtEpochMs, updatedAtEpochMs) VALUES " +
                    "('v3-1', 'monitor-1', 'p1', 'plot-1', 'act-1', -6.79, 39.2, 4.0, 50, 48, 1.1, 'Avicennia marina', " +
                    "1730000000000, '1.0', 1, 'SUBMITTED', 'abc123', 'IDENTITY_SIGNATURE_PENDING', 1, " +
                    "'gps', 1730000000000, 1730000000000)"
            )
            sqlite.version = if (mockColumn) 4 else 3
        } finally {
            sqlite.close()
        }
    }

    /** Builds the pre-owner database the way Room 2.6.1 would have written version 2. */
    private fun createV2Database() {
        val file = context.getDatabasePath(DB_NAME)
        file.parentFile?.mkdirs()
        context.deleteDatabase(DB_NAME)
        val sqlite = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `monitoring_records` (" +
                    "`clientId` TEXT NOT NULL, `serverId` TEXT, `projectId` TEXT NOT NULL, `plotId` TEXT NOT NULL, " +
                    "`activityId` TEXT NOT NULL, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL, " +
                    "`gpsAccuracyMeters` REAL NOT NULL, `plantedCount` INTEGER NOT NULL, `aliveCount` INTEGER NOT NULL, " +
                    "`averageHeightMeters` REAL NOT NULL, `species` TEXT NOT NULL, `deviceCapturedAtEpochMs` INTEGER NOT NULL, " +
                    "`serverReceiptAtEpochMs` INTEGER, `methodologyVersion` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, " +
                    "`syncState` TEXT NOT NULL, `contentCommitment` TEXT NOT NULL, `attestationStatus` TEXT NOT NULL, " +
                    "`syncAttempts` INTEGER NOT NULL, `lastError` TEXT, `createdAtEpochMs` INTEGER NOT NULL, " +
                    "`updatedAtEpochMs` INTEGER NOT NULL, `observations` TEXT NOT NULL DEFAULT '', " +
                    "`coordinateSource` TEXT NOT NULL DEFAULT 'unrecorded', `identityDid` TEXT, `attestationSignature` TEXT, " +
                    "`retryableFailure` INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(`clientId`))"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `evidence_objects` (" +
                    "`clientId` TEXT NOT NULL, `serverId` TEXT, `recordClientId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`localUri` TEXT NOT NULL, `originalFileName` TEXT NOT NULL, `mimeType` TEXT NOT NULL, " +
                    "`sizeBytes` INTEGER NOT NULL, `sha256` TEXT NOT NULL, `capturedAtEpochMs` INTEGER NOT NULL, " +
                    "`latitude` REAL, `longitude` REAL, `transcription` TEXT, `uploadState` TEXT NOT NULL, `lastError` TEXT, " +
                    "`uploadRetryable` INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(`clientId`), " +
                    "FOREIGN KEY(`recordClientId`) REFERENCES `monitoring_records`(`clientId`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `reference_cache` (`cacheKey` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, " +
                    "`updatedAtEpochMs` INTEGER NOT NULL, PRIMARY KEY(`cacheKey`))"
            )
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_syncState` ON `monitoring_records` (`syncState`)")
            sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_monitoring_records_serverId` ON `monitoring_records` (`serverId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_activityId` ON `monitoring_records` (`activityId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_recordClientId` ON `evidence_objects` (`recordClientId`)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_sha256` ON `evidence_objects` (`sha256`)")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            sqlite.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '$V2_IDENTITY_HASH')")
            sqlite.execSQL(
                "INSERT INTO monitoring_records (clientId, projectId, plotId, activityId, latitude, longitude, " +
                    "gpsAccuracyMeters, plantedCount, aliveCount, averageHeightMeters, species, deviceCapturedAtEpochMs, " +
                    "methodologyVersion, schemaVersion, syncState, contentCommitment, attestationStatus, syncAttempts, " +
                    "createdAtEpochMs, updatedAtEpochMs) VALUES " +
                    "('v2-1', 'p1', 'plot-1', 'act-1', -6.79, 39.2, 4.0, 50, 48, 1.1, 'Avicennia marina', " +
                    "1730000000000, '1.0', 1, 'SYNC_FAILED', 'abc123', 'IDENTITY_SIGNATURE_PENDING', 2, " +
                    "1730000000000, 1730000000000)"
            )
            sqlite.execSQL(
                "INSERT INTO evidence_objects (clientId, recordClientId, kind, localUri, originalFileName, mimeType, " +
                    "sizeBytes, sha256, capturedAtEpochMs, uploadState) VALUES " +
                    "('ev-v2-1', 'v2-1', 'PHOTO', 'file:///tmp/v2-1.jpg', 'v2-1.jpg', 'image/jpeg', 10, 'sha-v2', " +
                    "1730000000000, 'PENDING')"
            )
            sqlite.version = 2
        } finally {
            sqlite.close()
        }
    }

    companion object {
        private const val DB_NAME = "monitoring-migration-test.db"
        private const val V2_IDENTITY_HASH = "5a1d70fffe9f1bf071e024cfd7532af0"
        private const val V3_IDENTITY_HASH = "14eb5b269d74e9514b0d521570aa45ed"
        // schemas/.../4.json, as exported by Room 2.6.1 for the entity set at version 4.
        private const val V4_IDENTITY_HASH = "7f5e5b370cda23f232c9f03e2c756385"
    }
}
