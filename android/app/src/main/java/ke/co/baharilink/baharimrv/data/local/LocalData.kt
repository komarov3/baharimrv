package ke.co.baharilink.baharimrv.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import ke.co.baharilink.baharimrv.domain.ATTESTATION_STATEMENT
import kotlinx.coroutines.flow.Flow

enum class SyncState {
    ON_DEVICE,
    UPLOADING,
    SUBMITTED,
    AWAITING_VERIFICATION,
    ANCHORING,
    ANCHORED,
    VERIFICATION_FAILED,
    SYNC_CONFLICT,
    SYNC_FAILED,
}

enum class EvidenceKind { PHOTO, VOICE }
enum class EvidenceUploadState { PENDING, UPLOADING, UPLOADED, FAILED }

/**
 * Owner column for every cached row. A scoped read never asks for this value, so an unowned row stays
 * invisible until a sign-in retags it — `claimUnowned` (TODO.md item 18) files it under that account.
 */
const val UNOWNED_USER_ID = "__unowned__"

/**
 * What `attestedStatement` holds for a row written before schema 5, when the tick was collected and
 * thrown away. Not blank and not "unknown": the commitment the server stored for such a record was
 * computed over exactly these bytes, so a retry has to keep sending them. The sentence contains no
 * apostrophe, which is what makes the quoted form below safe to interpolate into DDL.
 */
const val LEGACY_ATTESTED_STATEMENT = ATTESTATION_STATEMENT

/** The same bytes as a SQL string literal: `@ColumnInfo` and `ALTER TABLE` must agree exactly. */
const val LEGACY_ATTESTED_STATEMENT_SQL = "'" + LEGACY_ATTESTED_STATEMENT + "'"

/**
 * The signed-in user's subject id (see [SessionMetadata.subject]) or null while nobody is
 * signed in. Reads keyed on it therefore return nothing when logged out.
 */
typealias UserScope = String?

@Entity(
    tableName = "monitoring_records",
    indices = [Index("syncState"), Index("serverId", unique = true), Index("activityId"), Index("userId")],
)
data class MonitoringRecordEntity(
    @PrimaryKey val clientId: String,
    // Owning user. Scoped reads filter on it so a shared field phone cannot show one
    // monitor's cached captures to the next one. The column is added with a sentinel default at
    // v2 -> v3 (see MIGRATION_2_3), so every persisted row carries an owner.
    val userId: String,
    val serverId: String? = null,
    val projectId: String,
    val plotId: String,
    val activityId: String,
    val latitude: Double,
    val longitude: Double,
    val gpsAccuracyMeters: Double,
    val plantedCount: Int,
    val aliveCount: Int,
    val averageHeightMeters: Double,
    val species: String,
    val deviceCapturedAtEpochMs: Long,
    val serverReceiptAtEpochMs: Long? = null,
    val methodologyVersion: String,
    val schemaVersion: Int,
    val syncState: SyncState = SyncState.ON_DEVICE,
    val contentCommitment: String,
    val attestationStatus: String = "IDENTITY_SIGNATURE_PENDING",
    val syncAttempts: Int = 0,
    val lastError: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    @ColumnInfo(defaultValue = "''")
    val observations: String = "",
    // Legacy v1 rows migrate to "unrecorded": never re-label pre-upgrade coords as verified GPS.
    @ColumnInfo(defaultValue = "'unrecorded'")
    val coordinateSource: String = "unrecorded",
    val identityDid: String? = null,
    val attestationSignature: String? = null,
    // Legacy SYNC_FAILED rows are retryable by default so pre-upgrade failures are not stranded.
    @ColumnInfo(defaultValue = "1")
    val retryableFailure: Boolean = true,
    // The device's own claim about the fix it reported, not something this app can measure.
    // Kept apart from coordinateSource: a spoofed GPS fix is still a fix the device called GPS.
    @ColumnInfo(defaultValue = "0")
    val locationMocked: Boolean = false,
    // The sentence the monitor actually ticked, kept per record so what was affirmed can still be
    // read after the app's copy of the text changes. Rows written before schema 5 keep the constant's
    // bytes ([LEGACY_ATTESTED_STATEMENT]) because the server folded those into the commitment it
    // stored; a re-upload with different words comes back a conflict.
    @ColumnInfo(defaultValue = LEGACY_ATTESTED_STATEMENT_SQL)
    val attestedStatement: String = LEGACY_ATTESTED_STATEMENT,
    // 0 = no affirmation was timestamped on this device: a migrated row, or one pulled from the
    // server, whose own affirmation time the phone never saw.
    @ColumnInfo(defaultValue = "0")
    val attestedAtEpochMs: Long = 0L,
)

@Entity(
    tableName = "evidence_objects",
    foreignKeys = [
        ForeignKey(
            entity = MonitoringRecordEntity::class,
            parentColumns = ["clientId"],
            childColumns = ["recordClientId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("recordClientId"), Index("sha256"), Index("userId")],
)
data class EvidenceEntity(
    @PrimaryKey val clientId: String,
    // Denormalised from the owning record so the media queue can be filtered without a join.
    val userId: String,
    val serverId: String? = null,
    val recordClientId: String,
    val kind: EvidenceKind,
    val localUri: String,
    val originalFileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val capturedAtEpochMs: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val transcription: String? = null,
    val uploadState: EvidenceUploadState = EvidenceUploadState.PENDING,
    val lastError: String? = null,
    @ColumnInfo(defaultValue = "1")
    val uploadRetryable: Boolean = true,
)

@Entity(tableName = "reference_cache")
data class ReferenceCacheEntity(
    @PrimaryKey val cacheKey: String,
    val payloadJson: String,
    val updatedAtEpochMs: Long,
)

data class MonitoringWithEvidence(
    @Embedded val record: MonitoringRecordEntity,
    @Relation(parentColumn = "clientId", entityColumn = "recordClientId")
    val evidence: List<EvidenceEntity>,
)

class RoomConverters {
    @TypeConverter fun syncState(value: SyncState): String = value.name
    @TypeConverter fun syncState(value: String): SyncState = SyncState.valueOf(value)
    @TypeConverter fun evidenceKind(value: EvidenceKind): String = value.name
    @TypeConverter fun evidenceKind(value: String): EvidenceKind = EvidenceKind.valueOf(value)
    @TypeConverter fun evidenceState(value: EvidenceUploadState): String = value.name
    @TypeConverter fun evidenceState(value: String): EvidenceUploadState = EvidenceUploadState.valueOf(value)
}

@Dao
interface MonitoringDao {
    @Transaction
    @Query("SELECT * FROM monitoring_records WHERE userId = :userId ORDER BY createdAtEpochMs DESC")
    fun observeAll(userId: String): Flow<List<MonitoringWithEvidence>>

    @Transaction
    @Query("SELECT * FROM monitoring_records WHERE clientId = :clientId AND userId = :userId")
    suspend fun get(clientId: String, userId: String): MonitoringWithEvidence?

    @Query("SELECT * FROM monitoring_records WHERE clientId = :clientId AND userId = :userId")
    suspend fun getRecord(clientId: String, userId: String): MonitoringRecordEntity?

    @Query("SELECT * FROM monitoring_records WHERE userId = :userId")
    suspend fun allRecords(userId: String): List<MonitoringRecordEntity>

    @Query(
        "SELECT * FROM monitoring_records WHERE userId = :userId AND (syncState = 'ON_DEVICE' " +
            "OR (syncState = 'SYNC_FAILED' AND retryableFailure = 1)) " +
            "ORDER BY clientId ASC"
    )
    suspend fun pendingRecords(userId: String): List<MonitoringRecordEntity>

    @Query(
        "SELECT COUNT(*) FROM monitoring_records WHERE userId = :userId AND (syncState IN ('ON_DEVICE', 'UPLOADING') " +
            "OR (syncState = 'SYNC_FAILED' AND retryableFailure = 1))"
    )
    fun observePendingCount(userId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM monitoring_records WHERE userId = :userId AND syncState = 'SYNC_CONFLICT'")
    fun observeConflictCount(userId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM monitoring_records WHERE userId = :userId AND syncState = 'SYNC_FAILED' AND retryableFailure = 0")
    fun observeFailedCount(userId: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: MonitoringRecordEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(records: List<MonitoringRecordEntity>)

    @Update
    suspend fun update(record: MonitoringRecordEntity)

    @Query("UPDATE monitoring_records SET syncState = 'UPLOADING', syncAttempts = syncAttempts + 1, updatedAtEpochMs = :timestamp WHERE userId = :userId AND clientId IN (:clientIds)")
    suspend fun markUploading(clientIds: List<String>, timestamp: Long, userId: String)

    @Query("UPDATE monitoring_records SET syncState = 'ON_DEVICE', updatedAtEpochMs = :timestamp WHERE userId = :userId AND syncState = 'UPLOADING'")
    suspend fun resetStrandedUploading(timestamp: Long, userId: String)

    @Query("UPDATE monitoring_records SET syncState = 'ON_DEVICE', retryableFailure = 1, lastError = :lastError, updatedAtEpochMs = :timestamp WHERE userId = :userId AND clientId IN (:clientIds)")
    suspend fun markOnDeviceRetryable(clientIds: List<String>, lastError: String?, timestamp: Long, userId: String)

    @Query("UPDATE monitoring_records SET syncState = 'ON_DEVICE', retryableFailure = 1, lastError = NULL, updatedAtEpochMs = :timestamp WHERE userId = :userId AND clientId IN (:clientIds)")
    suspend fun enableRetry(clientIds: List<String>, timestamp: Long, userId: String)

    @Query("DELETE FROM monitoring_records WHERE clientId = :clientId AND userId = :userId")
    suspend fun delete(clientId: String, userId: String)

    /** Rows cached for one account only; other users' queues survive an account switch. */
    @Query("DELETE FROM monitoring_records WHERE userId = :userId")
    suspend fun deleteForUser(userId: String)

    @Query("SELECT DISTINCT userId FROM monitoring_records")
    suspend fun ownerIds(): List<String>

    /**
     * Retags the rows the v2 to v3 migration could not attribute to anyone. An update rather than
     * a migration because only a sign-in knows which account exists, and `userId` sits outside both
     * content commitments, so no record's fingerprint moves with it.
     */
    @Query("UPDATE monitoring_records SET userId = :owner WHERE userId = :sentinel")
    suspend fun claimUnowned(owner: String, sentinel: String): Int
}

@Dao
interface EvidenceDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(evidence: List<EvidenceEntity>)

    @Query("SELECT * FROM evidence_objects WHERE recordClientId = :recordClientId AND userId = :userId ORDER BY capturedAtEpochMs")
    suspend fun forRecord(recordClientId: String, userId: String): List<EvidenceEntity>

    /**
     * Media streams only to the server record that owns this exact client version.
     * Conflict rows are excluded so local media never attaches to a different server version.
     */
    @Query(
        """
        SELECT evidence_objects.* FROM evidence_objects
        INNER JOIN monitoring_records ON monitoring_records.clientId = evidence_objects.recordClientId
        WHERE evidence_objects.userId = :userId
          AND monitoring_records.userId = :userId
          AND monitoring_records.serverId IS NOT NULL
          AND monitoring_records.syncState != 'SYNC_CONFLICT'
          AND (evidence_objects.uploadState IN ('PENDING', 'UPLOADING')
               OR (evidence_objects.uploadState = 'FAILED' AND evidence_objects.uploadRetryable = 1))
        ORDER BY evidence_objects.capturedAtEpochMs ASC, evidence_objects.clientId ASC
        LIMIT :limit
        """
    )
    suspend fun pendingUploads(limit: Int, userId: String): List<EvidenceEntity>

    @Query("UPDATE evidence_objects SET uploadState = 'UPLOADING' WHERE clientId = :clientId AND userId = :userId")
    suspend fun markUploading(clientId: String, userId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'UPLOADED', serverId = :serverId, lastError = NULL, uploadRetryable = 1 WHERE clientId = :clientId AND userId = :userId")
    suspend fun markUploaded(clientId: String, serverId: String, userId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'FAILED', lastError = :lastError, uploadRetryable = :retryable WHERE clientId = :clientId AND userId = :userId")
    suspend fun markFailed(clientId: String, lastError: String?, retryable: Boolean, userId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'PENDING', uploadRetryable = 1, lastError = NULL WHERE recordClientId = :recordClientId AND userId = :userId AND uploadState = 'FAILED'")
    suspend fun retryFailedForRecord(recordClientId: String, userId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'PENDING' WHERE userId = :userId AND uploadState = 'UPLOADING'")
    suspend fun resetStrandedUploading(userId: String)

    @Query(
        """
        SELECT COUNT(*) FROM evidence_objects
        INNER JOIN monitoring_records ON monitoring_records.clientId = evidence_objects.recordClientId
        WHERE evidence_objects.userId = :userId
          AND monitoring_records.userId = :userId
          AND monitoring_records.serverId IS NOT NULL
          AND monitoring_records.syncState != 'SYNC_CONFLICT'
          AND (evidence_objects.uploadState IN ('PENDING', 'UPLOADING')
               OR (evidence_objects.uploadState = 'FAILED' AND evidence_objects.uploadRetryable = 1))
        """
    )
    fun observePendingUploadCount(userId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM evidence_objects WHERE userId = :userId AND uploadState = 'FAILED' AND uploadRetryable = 0")
    fun observeFailedEvidenceCount(userId: String): Flow<Int>

    @Update
    suspend fun update(evidence: EvidenceEntity)

    @Query("DELETE FROM evidence_objects WHERE userId = :userId")
    suspend fun deleteForUser(userId: String)

    /** Moves with [MonitoringDao.claimUnowned]: the queue hides a record whose evidence disagrees about the owner. */
    @Query("UPDATE evidence_objects SET userId = :owner WHERE userId = :sentinel")
    suspend fun claimUnowned(owner: String, sentinel: String): Int
}

@Dao
interface ReferenceCacheDao {
    @Query("SELECT * FROM reference_cache WHERE cacheKey = :key LIMIT 1")
    suspend fun get(key: String): ReferenceCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: ReferenceCacheEntity)

    @Query("DELETE FROM reference_cache WHERE cacheKey = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM reference_cache WHERE updatedAtEpochMs < :cutoffEpochMs")
    suspend fun deleteOlderThan(cutoffEpochMs: Long)
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE monitoring_records ADD COLUMN observations TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE monitoring_records ADD COLUMN coordinateSource TEXT NOT NULL DEFAULT 'unrecorded'")
        db.execSQL("ALTER TABLE monitoring_records ADD COLUMN identityDid TEXT")
        db.execSQL("ALTER TABLE monitoring_records ADD COLUMN attestationSignature TEXT")
        db.execSQL("ALTER TABLE monitoring_records ADD COLUMN retryableFailure INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE evidence_objects ADD COLUMN lastError TEXT")
        db.execSQL("ALTER TABLE evidence_objects ADD COLUMN uploadRetryable INTEGER NOT NULL DEFAULT 1")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `reference_cache` (" +
                "`cacheKey` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`cacheKey`))"
        )
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // A migration has no auth context, so rows cannot be attributed to whoever signs in
        // next. The sentinel is never a valid scope value, so an unowned row stays invisible
        // until the app can identify its author — and it is kept, not deleted, because it may
        // be the only copy of an unsynced capture on this phone.
        db.execSQL(
            "ALTER TABLE monitoring_records ADD COLUMN `userId` TEXT NOT NULL DEFAULT '$UNOWNED_USER_ID'"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_monitoring_records_userId` ON `monitoring_records` (`userId`)")
        db.execSQL(
            "ALTER TABLE evidence_objects ADD COLUMN `userId` TEXT NOT NULL DEFAULT '$UNOWNED_USER_ID'"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_evidence_objects_userId` ON `evidence_objects` (`userId`)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // The phone is the only witness to whether the fix was injected, and it said nothing on
        // these captures, so legacy rows migrate to unclaimed rather than suspect. The claim is
        // not part of contentCommitment (domain/SyncMapping.kt), mirroring the server: a field
        // added to that hash would make every stored record come back a conflict.
        db.execSQL(
            "ALTER TABLE monitoring_records ADD COLUMN `locationMocked` INTEGER NOT NULL DEFAULT 0"
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // The affirmation becomes a fact about the record instead of a fact about the build. A legacy
        // row is given the sentence this app has always sent for it, not a blank, so retrying an
        // unsynced capture written before the upgrade still matches the commitment on the server. The
        // timestamp defaults to 0 rather than to the migration moment: these rows were affirmed at an
        // unknown time, and inventing one would put a date on a claim nobody recorded.
        db.execSQL(
            "ALTER TABLE monitoring_records ADD COLUMN `attestedStatement` TEXT NOT NULL DEFAULT " +
                LEGACY_ATTESTED_STATEMENT_SQL
        )
        db.execSQL(
            "ALTER TABLE monitoring_records ADD COLUMN `attestedAtEpochMs` INTEGER NOT NULL DEFAULT 0"
        )
    }
}

@Database(
    entities = [MonitoringRecordEntity::class, EvidenceEntity::class, ReferenceCacheEntity::class],
    version = 5,
    exportSchema = true,
)
@TypeConverters(RoomConverters::class)
abstract class BahariMrvDatabase : RoomDatabase() {
    abstract fun monitoringDao(): MonitoringDao
    abstract fun evidenceDao(): EvidenceDao
    abstract fun referenceCacheDao(): ReferenceCacheDao
}
