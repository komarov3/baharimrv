package ke.co.baharilink.baharimrv.data.repository

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.math.BigDecimal
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.lang.reflect.Type
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.local.ReferenceCacheDao
import ke.co.baharilink.baharimrv.data.local.ReferenceCacheEntity
import ke.co.baharilink.baharimrv.data.remote.ActivitiesResponse
import ke.co.baharilink.baharimrv.data.remote.AssignVerifierRequest
import ke.co.baharilink.baharimrv.data.remote.MethodologyDto
import ke.co.baharilink.baharimrv.data.remote.PlotDto
import ke.co.baharilink.baharimrv.data.remote.ProjectActivityDto
import ke.co.baharilink.baharimrv.data.remote.ProjectRowDto
import ke.co.baharilink.baharimrv.data.remote.ProjectsResponse
import ke.co.baharilink.baharimrv.data.remote.BahariMrvApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import ke.co.baharilink.baharimrv.data.remote.CreateCreditBatchRequest
import ke.co.baharilink.baharimrv.data.remote.CreateListingRequest
import ke.co.baharilink.baharimrv.data.remote.DecisionRequest
import ke.co.baharilink.baharimrv.data.remote.CreateActivityRequestDto
import ke.co.baharilink.baharimrv.data.remote.CreatePlotRequestDto
import ke.co.baharilink.baharimrv.data.remote.CreateProjectRequest
import ke.co.baharilink.baharimrv.data.remote.UpdateListingRequest
import ke.co.baharilink.baharimrv.data.remote.UpdatePlotRequest
import ke.co.baharilink.baharimrv.data.remote.UpdateProjectRequest
import ke.co.baharilink.baharimrv.data.remote.DisputeRequest
import ke.co.baharilink.baharimrv.data.remote.GenerateProofRequest
import ke.co.baharilink.baharimrv.data.remote.PurchaseRequest
import ke.co.baharilink.baharimrv.data.remote.RetirementRequest
import ke.co.baharilink.baharimrv.data.remote.StepUpRequest
import ke.co.baharilink.baharimrv.data.remote.TransferRequest
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.ui.components.CopyFailure
import ke.co.baharilink.baharimrv.domain.hasListedField

/**
 * Every gated write mints a fresh single-use step-up ticket from the password the
 * user just entered. The ticket is bound to one action name on the server, so the
 * action constant here must match the server's own, or the call is rejected.
 */
private const val ACTION_VERIFICATION_DECISION = "verification_decision"
private const val ACTION_PURCHASE = "marketplace_purchase"
private const val ACTION_RETIREMENT = "credit_retirement"
private const val ACTION_TRANSFER = "credit_transfer"
private const val ACTION_WITHDRAWAL = "withdrawal_payout"

@Singleton
class ProjectRepository @Inject constructor(
    private val api: BahariMrvApi,
    // Default keeps manual construction (e.g. plain Retrofit unit tests) source-compatible.
    private val referenceCacheDao: ReferenceCacheDao? = null,
) {
    suspend fun health() = api.health()
    suspend fun projects() = api.projects()
    suspend fun activities(projectId: String) = api.activities(projectId).items
    suspend fun createActivity(projectId: String, request: CreateActivityRequestDto) =
        api.createActivity(projectId, request)
    suspend fun updateActivityTitle(activityId: String, title: String) =
        api.updateActivityTitle(activityId, ke.co.baharilink.baharimrv.data.remote.ActivityTitleRequest(title))
    suspend fun weather(projectId: String) = api.weather(projectId)
    suspend fun salinity(projectId: String) = api.salinity(projectId)
    suspend fun conditions(projectId: String, plotId: String? = null, lat: Double? = null, lon: Double? = null) =
        api.conditions(projectId, plotId, lat, lon)
    suspend fun satellitePasses(projectId: String, mission: String) =
        api.satellitePasses(projectId, mission).items
    suspend fun satelliteLatest(projectId: String, mission: String) =
        api.satelliteLatest(projectId, mission).pass
    suspend fun satelliteOverlay(projectId: String) = api.satelliteOverlay(projectId)
    suspend fun satelliteChange(projectId: String) = api.satelliteChange(projectId)
    suspend fun satelliteRefresh(projectId: String) = api.satelliteRefresh(projectId)
    suspend fun satelliteRefreshStatus(projectId: String, jobId: String) =
        api.satelliteRefreshStatus(projectId, jobId)
    suspend fun satelliteTile(
        projectId: String,
        z: Int,
        x: Int,
        y: Int,
        scene: String,
    ) = api.satelliteTile(projectId, z, x, y, "ndvi", scene)
    suspend fun monitors() = api.monitors().items
    suspend fun assignMonitor(projectId: String, plotId: String, monitorId: String?) =
        api.updatePlot(projectId, plotId, UpdatePlotRequest(assignedMonitorId = monitorId ?: ""))
    suspend fun updatePlot(projectId: String, plotId: String, request: UpdatePlotRequest) =
        api.updatePlot(projectId, plotId, request)
    suspend fun deletePlot(projectId: String, plotId: String) = api.deletePlot(projectId, plotId)
    suspend fun updateProject(projectId: String, request: UpdateProjectRequest) =
        api.updateProject(projectId, request)
    suspend fun archiveProject(projectId: String) = api.archiveProject(projectId)
    suspend fun unarchiveProject(projectId: String) = api.unarchiveProject(projectId)
    suspend fun createPlot(projectId: String, request: CreatePlotRequestDto) =
        api.createPlot(projectId, request)

    suspend fun methodologies() = api.methodologies()
    suspend fun createProject(
        name: String,
        methodologyId: String,
        conservationType: String,
        communityGroup: String,
        species: String,
        communityShareBasisPoints: Int,
        sites: List<String>,
        plots: List<CreatePlotRequestDto>,
        county: String? = null,
        region: String? = null,
    ) = api.createProject(
        CreateProjectRequest(
            name = name.trim().ifBlank { throw CopyFailure(UiText(R.string.repo_err_project_name_required)) },
            methodologyId = methodologyId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_methodology_required)) },
            county = county?.trim()?.ifBlank { null },
            region = region?.trim()?.ifBlank { null },
            communityGroup = communityGroup.trim().ifBlank { null },
            species = species.trim().ifBlank { null },
            conservationType = conservationType.trim().ifBlank { null },
            communityShareBasisPoints = communityShareBasisPoints,
            sites = if (sites.map { it.trim() }.filter { it.isNotBlank() }.isEmpty()) {
            listOf("Site 1")
        } else {
            sites.map { it.trim() }.filter { it.isNotBlank() }
        },
            plots = plots.map { plot ->
            if (plot.siteName.isBlank()) plot.copy(siteName = "Site 1") else plot
        },
        ),
    )
    suspend fun dashboard(projectId: String) = api.dashboard(projectId)
    suspend fun wallet(projectId: String) = api.wallet(projectId)
    suspend fun reconciliation(projectId: String) = api.reconciliation(projectId)
    suspend fun documents(projectId: String) = api.documents(projectId)
    suspend fun downloadDocument(documentId: String) = api.downloadDocument(documentId)
    suspend fun provenance(activityId: String) = api.provenance(activityId)

    /**
     * What the ledger actually says about one provenance event. The argument is an event id from
     * [provenance]'s timeline (or from a retry response), never an activity id, and the answer is
     * the server's readback — this call is the only place the app may take an anchored claim from.
     */
    suspend fun anchorStatus(eventId: String) = api.anchorStatus(
        eventId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_anchor_event_id_required)) },
    )

    /** Server-published evidence for an activity, as distinct from what this handset still holds. */
    suspend fun activityEvidence(activityId: String) = api.activityEvidence(
        activityId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_activity_id_required)) },
    ).items

    suspend fun verificationQueue() = api.verificationQueue()
    suspend fun listings() = api.listings()
    suspend fun holdings() = api.holdings().holdings
    suspend fun orders() = api.orders().orders
    suspend fun projectCreditBatches(projectId: String) = api.projectCreditBatches(projectId).batches
    suspend fun createCreditBatch(projectId: String, request: CreateCreditBatchRequest) =
        api.createCreditBatch(projectId, request)
    suspend fun projectListings(projectId: String) = api.projectListings(projectId).listings
    suspend fun createListing(request: CreateListingRequest) = api.createListing(request)

    /**
     * Sends only what the seller changed. `UpdateListing` reads a blank field as "leave it alone"
     * and answers an all-blank patch with a 422, so an edit that changed nothing is stopped here
     * rather than sent as a guaranteed failure.
     */
    suspend fun updateListing(listingId: String, request: UpdateListingRequest) = api.updateListing(
        listingId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_listing_id_required)) },
        request.takeIf { it.hasListedField() }
            ?: throw CopyFailure(UiText(R.string.cred_err_listing_edit_nothing)),
    )
    suspend fun transferCredits(
        password: String,
        creditBatchId: String,
        recipientEmail: String,
        quantityTonnes: String,
    ) = api.transferCredits(
        creditBatchId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_credit_batch_id_required)) },
        TransferRequest(
            recipientEmail = recipientEmail.trim().ifBlank { throw CopyFailure(UiText(R.string.repo_err_recipient_email_required)) },
            quantityTonnes = requirePositiveDecimal(quantityTonnes),
            stepUpCode = stepUpCode(password, ACTION_TRANSFER),
            idempotencyKey = newKey(),
        ),
    )
    suspend fun identity() = api.identity()
    suspend fun retryIdentity() = api.retryIdentity()
    suspend fun activityDetail(activityId: String) = api.activityDetail(activityId)
    suspend fun activityNdvi(activityId: String) = api.activityNdvi(activityId)
    suspend fun recaptureActivityNdvi(activityId: String) = api.recaptureActivityNdvi(activityId)
    suspend fun evidenceMedia(evidenceId: String) = api.evidenceMedia(evidenceId)
    suspend fun activityEvidenceMedia(activityId: String, evidenceId: String) = api.activityEvidenceMedia(activityId, evidenceId)
    suspend fun uploadActivityPhoto(activityId: String, bytes: ByteArray, mediaType: String): ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto {
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return api.uploadActivityEvidence(
            activityId,
            okhttp3.MultipartBody.Part.createFormData("file", "photo", bytes.toRequestBody(mediaType.toMediaType())),
            "photo".toRequestBody(), hash.toRequestBody(), mediaType.toRequestBody(),
        )
    }
    suspend fun links() = api.links()

    /**
     * Records a verifier decision. `decision` is the server's own vocabulary:
     * approve, reject, or request_corrections.
     */
    suspend fun decide(
        requestId: String,
        password: String,
        decision: String,
        notes: String,
        methodologyVersion: String,
    ) = api.decision(
        requestId,
        DecisionRequest(
            decision = requireDecision(decision),
            notes = notes.trim().ifBlank { throw CopyFailure(UiText(R.string.repo_err_rationale_required)) },
            methodologyVersion = methodologyVersion.ifBlank { throw CopyFailure(UiText(R.string.repo_err_methodology_version_required)) },
            stepUpCode = stepUpCode(password, ACTION_VERIFICATION_DECISION),
            idempotencyKey = newKey(),
        ),
    )

    suspend fun proofs(achievementId: String) = api.proofs(achievementId)

    /** The manager's own claim that the activity is achieved; it is recorded as unverified. */
    suspend fun completeActivity(activityId: String) = api.complete(
        activityId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_activity_id_required)) },
    )

    suspend fun dispute(activityId: String, reason: String) = api.dispute(
        activityId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_activity_id_required)) },
        DisputeRequest(reason.trim().ifBlank { throw CopyFailure(UiText(R.string.repo_err_dispute_reason_required)) }),
    )

    /** Re-submits an unconfirmed anchor. The server, not this device, decides the new status. */
    suspend fun retryAnchor(activityId: String) = api.retryAnchor(
        activityId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_activity_id_required)) },
    )

    /**
     * Names an independent verifier for a completed activity. The server re-checks the caller's
     * role, that the verifier is active, and that the verifier is not the caller, so this method
     * only refuses an obviously unusable id before the request leaves the handset.
     */
    suspend fun submitVerification(activityId: String, verifierId: String) = api.submitVerification(
        activityId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_activity_id_required)) },
        AssignVerifierRequest(
            verifierId.trim().ifBlank { throw CopyFailure(UiText(R.string.assign_err_verifier_required)) },
        ),
    )

    /** A proof is rebuilt from current server state on every call; the key only guards retries. */
    suspend fun generateProof(achievementId: String) = api.generateProof(
        achievementId,
        GenerateProofRequest(format = null, idempotencyKey = newKey()),
    )

    suspend fun downloadProof(proofId: String, format: String) = api.downloadProof(proofId, requireFormat(format))

    suspend fun purchase(
        password: String,
        listingId: String,
        quantityTonnes: String,
        paymentMethod: String? = null,
        phoneNumber: String? = null,
    ) = api.purchase(
        PurchaseRequest(
            listingId = listingId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_select_listing)) },
            quantityTonnes = requirePositiveDecimal(quantityTonnes),
            stepUpCode = stepUpCode(password, ACTION_PURCHASE),
            idempotencyKey = newKey(),
            paymentMethod = paymentMethod?.trim()?.lowercase()?.ifBlank { null },
            phoneNumber = phoneNumber?.trim()?.ifBlank { null },
        ),
    )

    suspend fun paymentOrder(orderId: String) = api.paymentOrder(orderId)

    suspend fun projectPayouts(projectId: String) = api.projectPayouts(projectId)

    suspend fun projectWithdrawals(projectId: String) = api.projectWithdrawals(projectId).items

    /**
     * The payout handle the server holds for this account, read fresh. It is not immutable: closing
     * an account clears `mpesaPhone`, and an empty answer is reported as null rather than as a
     * previously-shown number, so a shared handset cannot leave one seller's handle on screen.
     */
    suspend fun payoutAccount(refresh: Boolean = false) = api.payoutAccount(refresh)

    suspend fun updatePayoutAccount(mpesaPhone: String) =
        api.updatePayoutAccount(ke.co.baharilink.baharimrv.data.remote.UpdatePayoutAccountRequest(mpesaPhone.trim()))

    suspend fun startStripeOnboarding(country: String? = null) =
        api.startStripeOnboarding(ke.co.baharilink.baharimrv.data.remote.StripeOnboardRequest(country))

    suspend fun requestWithdrawal(
        password: String,
        projectId: String,
        amount: String,
        currency: String,
        rail: String,
        phoneNumber: String? = null,
    ) = api.requestWithdrawal(
        projectId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_project_id_required)) },
        ke.co.baharilink.baharimrv.data.remote.CreateWithdrawalRequest(
            amount = requirePositiveDecimal(amount),
            currency = currency.trim().uppercase().ifBlank { throw CopyFailure(UiText(R.string.repo_err_select_currency)) },
            rail = rail.trim().lowercase().ifBlank { throw CopyFailure(UiText(R.string.repo_err_select_withdrawal_rail)) },
            phoneNumber = phoneNumber?.trim()?.ifBlank { null },
            stepUpCode = stepUpCode(password, ACTION_WITHDRAWAL),
            idempotencyKey = newKey(),
        ),
    )

    suspend fun retire(
        password: String,
        creditBatchId: String,
        quantityTonnes: String,
        reason: String,
    ) = api.retire(
        creditBatchId.ifBlank { throw CopyFailure(UiText(R.string.repo_err_credit_batch_id_required)) },
        RetirementRequest(
            quantityTonnes = requirePositiveDecimal(quantityTonnes),
            reason = reason.trim().ifBlank { throw CopyFailure(UiText(R.string.repo_err_retirement_reason_required)) },
            stepUpCode = stepUpCode(password, ACTION_RETIREMENT),
            idempotencyKey = newKey(),
        ),
    )

    private suspend fun stepUpCode(password: String, action: String): String {
        if (!(password.isNotBlank())) throw CopyFailure(UiText(R.string.repo_err_confirm_password))
        val ticket = api.stepUp(StepUpRequest(password, action))
        if (!(ticket.stepUpCode.isNotBlank())) throw CopyFailure(UiText(R.string.market_err_no_ticket))
        if (!(ticket.action == action)) throw CopyFailure(UiText(R.string.market_err_ticket_wrong_action))
        return ticket.stepUpCode
    }

    private fun requireDecision(value: String) = value.trim().lowercase().ifEmpty {
        throw CopyFailure(UiText(R.string.repo_err_choose_decision))
    }.also {
        if (it !in setOf("approve", "reject", "request_corrections")) {
            throw CopyFailure(UiText(R.string.repo_err_decision_vocabulary))
        }
    }

    private fun requireFormat(value: String) = value.trim().lowercase().ifEmpty {
        throw CopyFailure(UiText(R.string.repo_err_choose_format))
    }.also {
        if (it !in setOf("pdf", "json", "zip")) throw CopyFailure(UiText(R.string.repo_err_proof_formats))
    }

    private fun requirePositiveDecimal(value: String): String {
        val trimmed = value.trim()
        val isPositive = runCatching { BigDecimal(trimmed).signum() > 0 }.getOrDefault(false)
        if (!isPositive) throw CopyFailure(UiText(R.string.repo_err_quantity_positive))
        return trimmed
    }

    private fun newKey(): String = UUID.randomUUID().toString()

    // ── Offline-cached field reference data (Room reference_cache) ────────────

    data class CachedReference<T>(
        val value: T,
        val fromCache: Boolean,
        val notice: UiText? = null,
    )

    private val gson: Gson by lazy { Gson() }

    suspend fun loadCachedProjectsList(): CachedReference<List<ProjectRowDto>> {
        val result = loadCachedReference(
            cacheKey = CACHE_KEY_PROJECTS,
            type = ProjectsResponse::class.java,
            emptyValue = ProjectsResponse(),
            fetch = { api.projects() },
        )
        return CachedReference(result.value.rows, result.fromCache, result.notice)
    }

    suspend fun loadCachedMethodologiesList(): CachedReference<List<MethodologyDto>> =
        loadCachedReference(
            cacheKey = CACHE_KEY_METHODOLOGIES,
            type = TypeToken.getParameterized(List::class.java, MethodologyDto::class.java).type,
            emptyValue = emptyList(),
            fetch = { api.methodologies().items },
        )

    suspend fun loadCachedPlots(projectId: String): CachedReference<List<PlotDto>> =
        loadCachedReference(
            cacheKey = "$CACHE_KEY_PROJECT_PREFIX$projectId.plots",
            type = TypeToken.getParameterized(List::class.java, PlotDto::class.java).type,
            emptyValue = emptyList(),
            fetch = { api.dashboard(projectId).plots },
        )

    /** Warms plot and activity caches for every project the user can access while online. */
    suspend fun preCacheProjectReferences(projectIds: List<String>) {
        for (id in projectIds.map { it.trim() }.distinct().filter { it.isNotEmpty() }) {
            try {
                loadCachedPlots(id)
                loadCachedActivitiesList(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Per-project cache warm failures must not abort remaining projects.
            }
        }
    }

    suspend fun loadCachedActivitiesList(projectId: String): CachedReference<List<ProjectActivityDto>> {
        val result = loadCachedReference(
            cacheKey = "$CACHE_KEY_PROJECT_PREFIX$projectId.activities",
            type = ActivitiesResponse::class.java,
            emptyValue = ActivitiesResponse(),
            fetch = { api.activities(projectId) },
        )
        return CachedReference(result.value.items, result.fromCache, result.notice)
    }

    private suspend fun <T> loadCachedReference(
        cacheKey: String,
        type: Type,
        emptyValue: T,
        fetch: suspend () -> T,
    ): CachedReference<T> = withContext(Dispatchers.IO) {
        try {
            val fresh = fetch()
            runCatching {
                referenceCacheDao?.put(
                    ReferenceCacheEntity(
                        cacheKey = cacheKey,
                        payloadJson = gson.toJson(fresh),
                        updatedAtEpochMs = System.currentTimeMillis(),
                    ),
                )
            }
            CachedReference(value = fresh, fromCache = false, notice = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val (cached, corrupted) = readCachedPayload<T>(cacheKey, type)
            when {
                cached != null -> CachedReference(
                    value = cached,
                    fromCache = true,
                    notice = UiText(R.string.repo_notice_offline_reference),
                )
                corrupted -> CachedReference(
                    value = emptyValue,
                    fromCache = false,
                    notice = UiText(R.string.repo_notice_cache_unreadable),
                )
                else -> CachedReference(
                    value = emptyValue,
                    fromCache = false,
                    notice = UiText(R.string.repo_notice_no_cache),
                )
            }
        }
        // Non-IO errors fall back to cache too, and always surface an explicit notice
        // when no usable cache exists (never silently swallowed).
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> readCachedPayload(cacheKey: String, type: Type): Pair<T?, Boolean> {
        val dao = referenceCacheDao ?: return null to false
        val row = dao.get(cacheKey) ?: return null to false
        val parsed = runCatching { gson.fromJson<Any>(row.payloadJson, type) }.getOrNull() ?: run {
            runCatching { dao.delete(cacheKey) }
            return null to true
        }
        return (parsed as? T) to false
    }

    companion object {
        private const val CACHE_KEY_PROJECTS = "reference.projects.v1"
        private const val CACHE_KEY_METHODOLOGIES = "reference.methodologies.v1"
        private const val CACHE_KEY_PROJECT_PREFIX = "reference.project."
    }
}
