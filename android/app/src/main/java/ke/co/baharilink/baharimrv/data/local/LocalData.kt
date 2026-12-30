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

@Entity(
    tableName = "monitoring_records",
    indices = [Index("syncState"), Index("serverId", unique = true), Index("activityId")],
)
data class MonitoringRecordEntity(
    @PrimaryKey val clientId: String,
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
    indices = [Index("recordClientId"), Index("sha256")],
)
data class EvidenceEntity(
    @PrimaryKey val clientId: String,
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
    @Query("SELECT * FROM monitoring_records ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<MonitoringWithEvidence>>

    @Transaction
    @Query("SELECT * FROM monitoring_records WHERE clientId = :clientId")
    suspend fun get(clientId: String): MonitoringWithEvidence?

    @Query("SELECT * FROM monitoring_records WHERE clientId = :clientId")
    suspend fun getRecord(clientId: String): MonitoringRecordEntity?

    @Query("SELECT * FROM monitoring_records")
    suspend fun allRecords(): List<MonitoringRecordEntity>

    @Query(
        "SELECT * FROM monitoring_records WHERE syncState = 'ON_DEVICE' " +
            "OR (syncState = 'SYNC_FAILED' AND retryableFailure = 1) " +
            "ORDER BY clientId ASC"
    )
    suspend fun pendingRecords(): List<MonitoringRecordEntity>

    @Query(
        "SELECT COUNT(*) FROM monitoring_records WHERE syncState IN ('ON_DEVICE', 'UPLOADING') " +
            "OR (syncState = 'SYNC_FAILED' AND retryableFailure = 1)"
    )
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM monitoring_records WHERE syncState = 'SYNC_CONFLICT'")
    fun observeConflictCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM monitoring_records WHERE syncState = 'SYNC_FAILED' AND retryableFailure = 0")
    fun observeFailedCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: MonitoringRecordEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(records: List<MonitoringRecordEntity>)

    @Update
    suspend fun update(record: MonitoringRecordEntity)

    @Query("UPDATE monitoring_records SET syncState = 'UPLOADING', syncAttempts = syncAttempts + 1, updatedAtEpochMs = :timestamp WHERE clientId IN (:clientIds)")
    suspend fun markUploading(clientIds: List<String>, timestamp: Long)

    @Query("UPDATE monitoring_records SET syncState = 'ON_DEVICE', updatedAtEpochMs = :timestamp WHERE syncState = 'UPLOADING'")
    suspend fun resetStrandedUploading(timestamp: Long)

    @Query("UPDATE monitoring_records SET syncState = 'ON_DEVICE', retryableFailure = 1, lastError = :lastError, updatedAtEpochMs = :timestamp WHERE clientId IN (:clientIds)")
    suspend fun markOnDeviceRetryable(clientIds: List<String>, lastError: String?, timestamp: Long)

    @Query("UPDATE monitoring_records SET syncState = 'ON_DEVICE', retryableFailure = 1, lastError = NULL, updatedAtEpochMs = :timestamp WHERE clientId IN (:clientIds)")
    suspend fun enableRetry(clientIds: List<String>, timestamp: Long)

    @Query("DELETE FROM monitoring_records WHERE clientId = :clientId")
    suspend fun delete(clientId: String)
}

@Dao
interface EvidenceDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(evidence: List<EvidenceEntity>)

    @Query("SELECT * FROM evidence_objects WHERE recordClientId = :recordClientId ORDER BY capturedAtEpochMs")
    suspend fun forRecord(recordClientId: String): List<EvidenceEntity>

    /**
     * Media streams only to the server record that owns this exact client version.
     * Conflict rows are excluded so local media never attaches to a different server version.
     */
    @Query(
        """
        SELECT evidence_objects.* FROM evidence_objects
        INNER JOIN monitoring_records ON monitoring_records.clientId = evidence_objects.recordClientId
        WHERE monitoring_records.serverId IS NOT NULL
          AND monitoring_records.syncState != 'SYNC_CONFLICT'
          AND (evidence_objects.uploadState IN ('PENDING', 'UPLOADING')
               OR (evidence_objects.uploadState = 'FAILED' AND evidence_objects.uploadRetryable = 1))
        ORDER BY evidence_objects.capturedAtEpochMs ASC, evidence_objects.clientId ASC
        LIMIT :limit
        """
    )
    suspend fun pendingUploads(limit: Int): List<EvidenceEntity>

    @Query("UPDATE evidence_objects SET uploadState = 'UPLOADING' WHERE clientId = :clientId")
    suspend fun markUploading(clientId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'UPLOADED', serverId = :serverId, lastError = NULL, uploadRetryable = 1 WHERE clientId = :clientId")
    suspend fun markUploaded(clientId: String, serverId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'FAILED', lastError = :lastError, uploadRetryable = :retryable WHERE clientId = :clientId")
    suspend fun markFailed(clientId: String, lastError: String?, retryable: Boolean)

    @Query("UPDATE evidence_objects SET uploadState = 'PENDING', uploadRetryable = 1, lastError = NULL WHERE recordClientId = :recordClientId AND uploadState = 'FAILED'")
    suspend fun retryFailedForRecord(recordClientId: String)

    @Query("UPDATE evidence_objects SET uploadState = 'PENDING' WHERE uploadState = 'UPLOADING'")
    suspend fun resetStrandedUploading()

    @Query(
        """
        SELECT COUNT(*) FROM evidence_objects
        INNER JOIN monitoring_records ON monitoring_records.clientId = evidence_objects.recordClientId
        WHERE monitoring_records.serverId IS NOT NULL
          AND monitoring_records.syncState != 'SYNC_CONFLICT'
          AND (evidence_objects.uploadState IN ('PENDING', 'UPLOADING')
               OR (evidence_objects.uploadState = 'FAILED' AND evidence_objects.uploadRetryable = 1))
        """
    )
    fun observePendingUploadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM evidence_objects WHERE uploadState = 'FAILED' AND uploadRetryable = 0")
    fun observeFailedEvidenceCount(): Flow<Int>

    @Update
    suspend fun update(evidence: EvidenceEntity)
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

@Database(
    entities = [MonitoringRecordEntity::class, EvidenceEntity::class, ReferenceCacheEntity::class],
    version = 2,
    exportSchema = true,
)
@TypeConverters(RoomConverters::class)
abstract class BahariMrvDatabase : RoomDatabase() {
    abstract fun monitoringDao(): MonitoringDao
    abstract fun evidenceDao(): EvidenceDao
    abstract fun referenceCacheDao(): ReferenceCacheDao
}
