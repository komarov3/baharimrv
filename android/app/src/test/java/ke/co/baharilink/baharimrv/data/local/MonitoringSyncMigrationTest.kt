package ke.co.baharilink.baharimrv.data.local

import android.content.ContentValues
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
            .addMigrations(MIGRATION_1_2)
            .build()
        try {
            val migrated = db.monitoringDao().getRecord("legacy-1")
            assertNotNull(migrated)
            requireNotNull(migrated)
            assertEquals("Avicennia marina", migrated.species)
            assertEquals(SyncState.SYNC_FAILED, migrated.syncState)
            assertEquals("timeout", migrated.lastError)
            assertEquals("", migrated.observations)
            assertEquals("unrecorded", migrated.coordinateSource)
            assertTrue(migrated.retryableFailure)
            assertNull(migrated.identityDid)
            assertNull(migrated.attestationSignature)

            // Migrated legacy SYNC_FAILED rows are retryable by pendingRecords().
            assertTrue(db.monitoringDao().pendingRecords().any { it.clientId == "legacy-1" })

            db.referenceCacheDao().put(ReferenceCacheEntity("k", "{\"rows\":[]}", 42L))
            assertEquals("{\"rows\":[]}", db.referenceCacheDao().get("k")?.payloadJson)
        } finally {
            db.close()
            context.deleteDatabase(DB_NAME)
        }
    }

    @Test
    fun daoPendingRulesCountsAndForeignKeyCascadeWorkOnV2() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, BahariMrvDatabase::class.java).build()
        try {
            fun rec(id: String, state: SyncState, retryable: Boolean = true, serverId: String? = null) = MonitoringRecordEntity(
                clientId = id,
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
            fun ev(id: String, recordId: String, state: EvidenceUploadState, retryable: Boolean = true) = EvidenceEntity(
                clientId = id,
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

            db.monitoringDao().insert(rec("on-device", SyncState.ON_DEVICE, serverId = "srv-1"))
            db.monitoringDao().insert(rec("failed-retry", SyncState.SYNC_FAILED, retryable = true, serverId = "srv-2"))
            db.monitoringDao().insert(rec("failed-perm", SyncState.SYNC_FAILED, retryable = false, serverId = "srv-3"))
            db.monitoringDao().insert(rec("conflict", SyncState.SYNC_CONFLICT))
            db.monitoringDao().insert(rec("local-draft", SyncState.ON_DEVICE)) // no serverId
            db.monitoringDao().insert(rec("uploading-rec", SyncState.UPLOADING))

            db.evidenceDao().insertAll(
                listOf(
                    ev("ev-ok", "on-device", EvidenceUploadState.PENDING),
                    ev("ev-failed-retry", "failed-retry", EvidenceUploadState.FAILED, retryable = true),
                    ev("ev-failed-perm", "failed-perm", EvidenceUploadState.FAILED, retryable = false),
                    ev("ev-conflict", "conflict", EvidenceUploadState.PENDING),
                    ev("ev-no-server", "local-draft", EvidenceUploadState.PENDING),
                    ev("ev-uploaded", "on-device", EvidenceUploadState.UPLOADED),
                ),
            )

            assertEquals(
                setOf("on-device", "failed-retry", "local-draft"),
                db.monitoringDao().pendingRecords().map { it.clientId }.toSet(),
            )
            assertEquals(
                setOf("ev-ok", "ev-failed-retry"),
                db.evidenceDao().pendingUploads(50).map { it.clientId }.toSet(),
            )

            assertEquals(4, db.monitoringDao().observePendingCount().first()) // ON_DEVICE x2 + UPLOADING + retryable SYNC_FAILED
            assertEquals(1, db.monitoringDao().observeConflictCount().first())
            assertEquals(1, db.monitoringDao().observeFailedCount().first())
            assertEquals(2, db.evidenceDao().observePendingUploadCount().first()) // ev-ok + ev-failed-retry (eligible parent)
            assertEquals(1, db.evidenceDao().observeFailedEvidenceCount().first()) // ev-failed-perm

            // Manual retry enables non-retryable failure and its failed evidence.
            db.monitoringDao().enableRetry(listOf("failed-perm"), 200L)
            assertTrue(db.monitoringDao().getRecord("failed-perm")?.retryableFailure == true)
            db.evidenceDao().retryFailedForRecord("failed-perm")
            assertEquals(EvidenceUploadState.PENDING, db.evidenceDao().forRecord("failed-perm").single().uploadState)

            // Mark uploaded clears lastError and removes item from pending counts.
            db.evidenceDao().markFailed("ev-ok", "temporary error", true)
            db.evidenceDao().markUploaded("ev-ok", "srv-ev-ok")
            val uploadedEv = db.evidenceDao().forRecord("on-device").first { it.clientId == "ev-ok" }
            assertNull(uploadedEv.lastError)
            assertEquals("srv-ev-ok", uploadedEv.serverId)

            // Deleting parent cascades to evidence rows and removes media ownership locally.
            assertEquals(2, db.evidenceDao().forRecord("on-device").size)
            db.monitoringDao().delete("on-device")
            assertNull(db.monitoringDao().getRecord("on-device"))
            assertTrue(db.evidenceDao().forRecord("on-device").isEmpty())
        } finally {
            db.close()
        }
    }

    companion object {
        private const val DB_NAME = "monitoring-migration-test.db"
    }
}
