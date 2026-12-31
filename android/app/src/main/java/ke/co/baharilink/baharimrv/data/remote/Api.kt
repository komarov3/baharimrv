package ke.co.baharilink.baharimrv.data.remote

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.QueryMap
import retrofit2.http.Streaming

/**
 * The BahariMRV HTTP contract. Field names mirror the server's camelCase JSON
 * exactly, so a rename on either side shows up as a missing value rather than a
 * silent default. Amounts are strings: the server sends decimal strings and this
 * client must never turn them into floats.
 */

// ── shared ────────────────────────────────────────────────────────────────

data class AmountDto(
    val amount: String,
    val currency: String,
)

data class ModesDto(
    val chain: String,
    val satellite: String,
    val registry: String,
    val payment: String,
)

data class HealthDto(
    val status: String,
    val serverTime: String,
    val modes: ModesDto,
)

// ── auth and session ──────────────────────────────────────────────────────

data class LoginRequest(val email: String, val password: String)

data class RegisterRequest(
    val email: String,
    val password: String,
    val displayName: String,
    val phone: String? = null,
    val role: String,
    val county: String? = null,
    val region: String? = null,
)

data class AuthUserDto(
    val id: String,
    val email: String,
    val name: String,
    val phone: String? = null,
    val role: String,
    val status: String,
    val county: String? = null,
    val region: String? = null,
)

/** Mirrors the server's identity provision record; `state` drives every custody label. */
data class ProvisionedIdentityDto(
    val id: String,
    val userId: String,
    val state: String,
    val did: String? = null,
    val didDocumentReference: String? = null,
    val address: String? = null,
    val provisionTransactionReference: String? = null,
    val network: String = "",
    val attempts: Int = 0,
    val lastError: String? = null,
    val activatedAt: String? = null,
)

/**
 * `sessionToken` is absent when the server answers 202 while IOTA provisioning is
 * still running, so it stays nullable rather than pretending to always be issued.
 */
data class LoginResponse(
    val user: AuthUserDto,
    val identity: ProvisionedIdentityDto,
    val sessionToken: String? = null,
    val expiresAt: String? = null,
    val refreshToken: String? = null,
    val refreshExpiresAt: String? = null,
    val message: String? = null,
)

data class RefreshRequest(val refreshToken: String)

data class MeResponse(val user: AuthUserDto, val identity: ProvisionedIdentityDto)

/** `retryIdentity` returns the whole profile, so the screen can refresh in one call. */
data class IdentityResponse(val identity: ProvisionedIdentityDto, val message: String? = null)

/**
 * A step-up ticket is minted from the password and bound to one action. It is
 * single-use, so every gated call carries a freshly minted code.
 */
data class StepUpRequest(val password: String, val action: String)

data class StepUpResponse(
    val stepUpCode: String,
    val action: String,
    val expiresAt: String,
)

// ── projects and dashboard ────────────────────────────────────────────────

data class ProjectSummaryDto(
    val total: Int = 0,
    val active: Int = 0,
    val pendingVerification: Int = 0,
    val achievedUnverified: Int = 0,
)

data class ProjectRowDto(
    val id: String,
    val name: String,
    val communityGroup: String? = null,
    val site: String? = null,
    val species: String? = null,
    val conservationType: String? = null,
    val activityType: String? = null,
    val status: String,
    val verificationState: String? = null,
    val proofAvailable: Boolean = false,
    val sandboxDemo: Boolean = false,
    val county: String? = null,
    val region: String? = null,
    val managerName: String? = null,
    val integrationNote: String? = null,
)

data class ProjectsResponse(
    val rows: List<ProjectRowDto> = emptyList(),
    val summary: ProjectSummaryDto? = null,
)

data class ProjectHeaderDto(
    val id: String,
    val name: String,
    val communityGroup: String? = null,
    val species: String? = null,
    val conservationType: String? = null,
    val siteCount: Int = 0,
    val methodology: String? = null,
    val methodologyId: String? = null,
    val methodologyPeriod: String? = null,
    val county: String? = null,
    val region: String? = null,
    val status: String? = null,
    val communityShareBasisPoints: Int? = null,
    val boundary: GeoPolygonDto? = null,
)

data class PlotDto(
    val id: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val areaHectares: String? = null,
    val activityType: String? = null,
    val status: String,
    val chainState: String? = null,
    val ndvi: Double? = null,
    val boundary: GeoPolygonDto? = null,
    val gpsAccuracyM: Double? = null,
)

data class NdviDto(
    val status: String,
    val source: String? = null,
    val acquiredAt: String? = null,
    val adapterMode: String? = null,
)

/**
 * `status` carries the achievement state the metric was measured under, so a
 * survival rate computed from unverified records cannot read as verified.
 */
data class MetricDto(
    val key: String,
    val label: String,
    val value: String,
    val unit: String? = null,
    val status: String? = null,
    val methodologyPeriod: String? = null,
)

data class AlertDto(
    val id: String,
    val severity: String,
    val title: String,
    val detail: String? = null,
)

data class DashboardDto(
    val project: ProjectHeaderDto,
    val plots: List<PlotDto> = emptyList(),
    val ndvi: NdviDto? = null,
    val chainMode: String? = null,
    val metrics: List<MetricDto> = emptyList(),
    val alerts: List<AlertDto> = emptyList(),
)

// ── project management ────────────────────────────────────────────────────

data class MethodologyDto(
    val id: String,
    val code: String,
    val name: String,
    val version: String,
)

data class MethodologiesResponse(
    val items: List<MethodologyDto> = emptyList(),
)

/** A GeoJSON Polygon in EPSG:4326: one outer ring of [lon, lat] pairs, closed. */
data class GeoPolygonDto(
    val coordinates: List<List<List<Double>>>,
    val type: String = "Polygon",
)

data class CreatePlotRequestDto(
    val siteName: String,
    val code: String,
    val latitude: Double,
    val longitude: Double,
    val areaHectares: String,
    val assignedMonitorId: String? = null,
    val boundary: GeoPolygonDto? = null,
    val gpsAccuracyM: Double? = null,
)

/** Request to create a planting activity bound to one plot and methodology. */
data class CreateActivityRequestDto(
    val plotId: String,
    val activityType: String,
    val methodologyVersion: String,
    val title: String? = null,
    val reportingPeriodStart: String? = null,
    val reportingPeriodEnd: String? = null,
    val measurements: Map<String, String>? = null,
)

data class CreateProjectRequest(
    val name: String,
    val methodologyId: String,
    val county: String? = null,
    val region: String? = null,
    val communityGroup: String? = null,
    val species: String? = null,
    val conservationType: String? = null,
    val communityShareBasisPoints: Int = 0,
    val sites: List<String> = emptyList(),
    val plots: List<CreatePlotRequestDto> = emptyList(),
)

data class CreateProjectResponse(
    val id: String,
    val name: String,
    val status: String,
)

/**
 * Project edit. Only name is required; omitted keys keep their stored values.
 * A sent boundary replaces the project outline and the backend rejects it if any
 * existing plot centroid falls outside.
 */
data class UpdateProjectRequest(
    val name: String,
    val county: String? = null,
    val region: String? = null,
    val communityGroup: String? = null,
    val species: String? = null,
    val conservationType: String? = null,
    val communityShareBasisPoints: Int? = null,
    val boundary: GeoPolygonDto? = null,
)

/** The stored project row, returned by the PATCH endpoint. */
data class ProjectDetailDto(
    val id: String,
    val name: String = "",
    val status: String = "",
    val county: String? = null,
    val region: String? = null,
    val sandboxDemo: Boolean = false,
    val communityGroup: String? = null,
    val species: String? = null,
    val conservationType: String? = null,
    val communityShareBasisPoints: Int = 0,
    val boundary: GeoPolygonDto? = null,
)

data class ProjectStatusDto(val id: String, val status: String)

data class DeletePlotResponse(val deleted: Boolean, val id: String)

// ── wallet, revenue and reconciliation ────────────────────────────────────

data class WalletBalancesDto(
    val tourismContributions: AmountDto? = null,
    val carbonCreditSales: AmountDto? = null,
    val communityShare: AmountDto? = null,
)

data class AllocationDto(
    val label: String,
    val percent: String,
    val amount: AmountDto,
)

data class RevenueRuleDto(
    val id: String,
    val label: String,
    val communityPercent: String,
    val effectiveFrom: String? = null,
    val allocations: List<AllocationDto> = emptyList(),
)

data class WalletEntryDto(
    val id: String,
    val kind: String,
    val description: String,
    val amount: AmountDto,
    val status: String,
    val source: String? = null,
    val occurredAt: String,
    val reference: String? = null,
)

data class WalletDto(
    val projectId: String,
    val mode: String,
    val balances: WalletBalancesDto,
    val revenueRule: RevenueRuleDto? = null,
    val entries: List<WalletEntryDto> = emptyList(),
    val lastImportedAt: String? = null,
)

data class PayoutAccountDto(
    val mpesaPhone: String? = null,
    val stripeAccountId: String? = null,
    val stripeDetailsSubmitted: Boolean = false,
    val stripePayoutsEnabled: Boolean = false,
)

data class PayoutBalanceDto(
    val currency: String,
    val earned: AmountDto,
    val heldOrWithdrawn: AmountDto,
    val available: AmountDto,
)

data class PaymentCapabilitiesDto(
    val mpesaSTK: Boolean = false,
    val mpesaB2C: Boolean = false,
    val stripeCharges: Boolean = false,
    val stripeConnect: Boolean = false,
)

data class ProjectPayoutsDto(
    val balances: List<PayoutBalanceDto> = emptyList(),
    val account: PayoutAccountDto = PayoutAccountDto(),
    val capabilities: PaymentCapabilitiesDto = PaymentCapabilitiesDto(),
    val paymentMode: String = "",
)

data class UpdatePayoutAccountRequest(val mpesaPhone: String)

data class StripeOnboardRequest(val country: String? = null)

data class StripeOnboardResponse(val url: String, val account: PayoutAccountDto)

data class WithdrawalDto(
    val id: String,
    val rail: String,
    val currency: String,
    val amount: String,
    val status: String,
    val phoneNumber: String? = null,
    val destinationRef: String? = null,
    val providerReference: String? = null,
    val providerReceipt: String? = null,
    val failureReason: String? = null,
    val completedAt: String? = null,
    val createdAt: String = "",
)

data class WithdrawalsResponse(val items: List<WithdrawalDto> = emptyList())

data class CreateWithdrawalRequest(
    val amount: String,
    val currency: String,
    val rail: String,
    val phoneNumber: String? = null,
    val stepUpCode: String,
    val idempotencyKey: String,
)

data class PaymentOrderStatusDto(
    val id: String,
    val kind: String = "primary",
    val status: String,
    val outcome: String = "",
    val rail: String = "",
    val amount: AmountDto,
    val quantityTonnes: String = "",
    val checkoutUrl: String? = null,
    val providerReceipt: String? = null,
    val failureReason: String? = null,
    val paidAt: String? = null,
)

data class ReconciliationIssueDto(
    val id: String,
    val detail: String,
    val severity: String,
)

data class ReconciliationDto(
    val projectId: String,
    val status: String,
    val checkedAt: String? = null,
    val issues: List<ReconciliationIssueDto> = emptyList(),
)

data class DocumentDto(
    val id: String,
    val kind: String? = null,
    val name: String,
    val status: String,
    val version: String? = null,
    val updatedAt: String? = null,
    val downloadUrl: String? = null,
)

data class DocumentsResponse(val documents: List<DocumentDto> = emptyList())

// ── identity profile ──────────────────────────────────────────────────────

data class RoleCapabilityDto(
    val role: String,
    val status: String,
    val reference: String? = null,
)

data class LinkedPlatformDto(
    val platform: String,
    val issuer: String,
    val subject: String,
    val status: String,
    val linkedAt: String? = null,
    val id: String? = null,
)

data class LinksResponse(val links: List<LinkedPlatformDto> = emptyList())

/**
 * `keyCustodyReference` is an envelope handle. This client never receives,
 * stores, or asks for key material, a mnemonic, or a wallet password.
 */
data class IdentityProfileDto(
    val user: AuthUserDto,
    val status: String,
    val did: String? = null,
    val address: String? = null,
    val didDocumentReference: String? = null,
    val keyCustodyReference: String? = null,
    val network: String,
    val provisioningError: String? = null,
    val roleCapabilities: List<RoleCapabilityDto> = emptyList(),
    val transactionReferences: List<String> = emptyList(),
    val linkedPlatforms: List<LinkedPlatformDto> = emptyList(),
)

// ── provenance and verification ───────────────────────────────────────────

data class ActivityRefDto(
    val id: String,
    val projectName: String,
    val achievementId: String? = null,
    val verificationRequestId: String? = null,
    val status: String,
)

data class VerificationStageDto(
    val id: String,
    val key: String,
    val label: String,
    val owner: String? = null,
    val status: String,
    val timestamp: String? = null,
    val evidenceReferences: List<String> = emptyList(),
    val exception: String? = null,
    val nextAction: String? = null,
)

/**
 * `network` tells the client which ledger a reference came from. A sandbox
 * reference is labelled sandbox and never rendered as an IOTA claim.
 */
data class ProvenanceEventDto(
    val id: String,
    val type: String,
    val actor: String,
    val timestamp: String,
    val status: String,
    val network: String? = null,
    val commitment: String? = null,
    val chainReference: String? = null,
    val explorerUrl: String? = null,
    val objectId: String? = null,
    val version: Int = 0,
    val detail: String? = null,
)

data class ProvenanceDto(
    val activity: ActivityRefDto,
    val stages: List<VerificationStageDto> = emptyList(),
    val documents: List<DocumentDto> = emptyList(),
    val events: List<ProvenanceEventDto> = emptyList(),
)

/**
 * What the server's anchor worker last managed to establish for one provenance event, read back
 * from `GET api/v1/anchors/{eventId}/status`. Field names mirror `provenance.AnchorStatus` exactly.
 *
 * `readback` is the only field that may be rendered as a chain confirmation, and it is the server's
 * own verdict from a live read: `confirmed`, `failed`, `not_anchored` or `unavailable_in_sandbox`.
 * `status` alone is the platform's row state, which is not the same claim — a pending row that
 * carries an object id was never confirmed by anybody. A client must never turn a local flag, an
 * attempt count or a stored object id into "anchored".
 *
 * `mode` and `network` say where the reference came from. `unavailable_in_sandbox` means there is
 * no public chain to ask, so the surface has to show the mode it was given rather than imply one.
 */
data class AnchorStatusDto(
    val eventId: String,
    val activityId: String,
    val claimType: String = "",
    val version: Int = 0,
    val status: String,
    val network: String? = null,
    val mode: String? = null,
    val commitment: String? = null,
    val objectId: String? = null,
    val transactionReference: String? = null,
    val explorerUrl: String? = null,
    val confirmedAt: String? = null,
    val attempts: Int = 0,
    val lastError: String? = null,
    val readback: String? = null,
    val canRetry: Boolean = false,
    /** "none", "published" or "unpublished" — a frozen anchor is never rewritten in place. */
    val revocation: String? = null,
    val revokedAt: String? = null,
    val revokeError: String? = null,
)

data class QueueItemDto(
    val id: String,
    val activityId: String,
    val projectName: String,
    val plotCode: String? = null,
    val status: String,
    val requestedAt: String? = null,
    val methodologyVersion: String? = null,
    val evidenceCount: Int = 0,
    val recordsCount: Int = 0,
    val unsignedRecords: Int = 0,
)

data class VerificationQueueResponse(val items: List<QueueItemDto> = emptyList())

data class DecisionRequest(
    val decision: String,
    val notes: String,
    val methodologyVersion: String,
    val stepUpCode: String,
    val idempotencyKey: String,
)

data class DecisionDto(
    val status: String,
    val attestationReference: String? = null,
    val provenanceStatus: String? = null,
    val explorerUrl: String? = null,
)

data class ActivityDto(
    val id: String,
    val status: String,
    val projectName: String? = null,
)

data class CompleteResponse(
    val activity: ActivityDto,
    val event: ProvenanceEventDto? = null,
)

// ── proofs ────────────────────────────────────────────────────────────────

data class VerifierAttestationDto(
    val organization: String,
    val decision: String,
    val timestamp: String,
    val did: String? = null,
)

data class ChainBlockDto(
    val network: String,
    val transactionReference: String? = null,
    val commitment: String? = null,
    val explorerUrl: String? = null,
)

data class EvidenceEntryDto(
    val name: String,
    val sha256: String,
    val access: String,
    val kind: String? = null,
)

data class ProofModesDto(
    val chain: String,
    val satellite: String,
    val registry: String,
)

data class ProofDto(
    val id: String,
    val achievementId: String,
    val version: Int,
    val proofType: String,
    val status: String,
    val generatedAt: String,
    val projectName: String,
    val claimSummary: String,
    val issuerDid: String? = null,
    val verifierAttestation: VerifierAttestationDto? = null,
    val chain: ChainBlockDto? = null,
    val registryReferences: List<String> = emptyList(),
    val evidenceManifest: List<EvidenceEntryDto> = emptyList(),
    val events: List<ProvenanceEventDto> = emptyList(),
    val availableFormats: List<String> = emptyList(),
    val supersededBy: String? = null,
    val modes: ProofModesDto? = null,
    val sandboxNotice: String? = null,
    val manifestHash: String? = null,
)

data class ProofsResponse(val proofs: List<ProofDto> = emptyList())

data class GenerateProofRequest(
    val format: String? = null,
    val idempotencyKey: String,
)

// ── marketplace ───────────────────────────────────────────────────────────

data class RegistryDto(
    val name: String,
    val status: String,
    val reference: String? = null,
)

data class ListingDto(
    val id: String,
    val batchId: String,
    val projectId: String = "",
    val projectName: String,
    val vintage: String,
    val productType: String,
    val status: String = "active",
    val registry: RegistryDto,
    val availableTonnes: String,
    val coBenefits: List<String> = emptyList(),
    val pricePerTonne: AmountDto,
    val mode: String,
)

data class ListingsResponse(val listings: List<ListingDto> = emptyList())

data class CreditBatchDto(
    val id: String,
    val projectId: String,
    val registryIssuanceId: String,
    val registryName: String,
    val vintage: Int,
    val serialStart: String,
    val serialEnd: String,
    val quantity: String,
    val availableQuantity: String,
    val status: String,
    val adapterMode: String,
    val reconciledAt: String? = null,
    val certificateName: String? = null,
    val certificateSha256: String? = null,
    val certificateMime: String? = null,
)

data class CreditBatchesResponse(val batches: List<CreditBatchDto> = emptyList())

data class CreateCreditBatchRequest(
    val registryName: String,
    val registryIssuanceId: String,
    val vintage: Int,
    val serialStart: String,
    val serialEnd: String,
    val quantityTonnes: String,
)

data class CreateListingRequest(
    val batchId: String,
    val productType: String,
    val pricePerTonne: String,
    val currency: String,
    val status: String = "active",
)

data class UpdateListingRequest(
    val productType: String? = null,
    val pricePerTonne: String? = null,
    val currency: String? = null,
    val status: String? = null,
)

data class HoldingDto(
    val batchId: String,
    val projectId: String,
    val projectName: String,
    val registryName: String,
    val vintage: String,
    val serialStart: String,
    val serialEnd: String,
    val ownedTonnes: String,
    val adapterMode: String,
    val reconciled: Boolean,
)

data class HoldingsResponse(val holdings: List<HoldingDto> = emptyList())

data class OrderDto(
    val id: String,
    val listingId: String,
    val batchId: String,
    val projectId: String,
    val projectName: String,
    val vintage: String,
    val registryName: String,
    val quantityTonnes: String,
    val total: AmountDto,
    val status: String,
    val mode: String,
    val settlementReference: String? = null,
    val createdAt: String,
)

data class OrdersResponse(val orders: List<OrderDto> = emptyList())

data class TransferRequest(
    val recipientEmail: String,
    val quantityTonnes: String,
    val stepUpCode: String,
    val idempotencyKey: String,
)

data class TransferResultDto(
    val id: String,
    val batchId: String,
    val recipientId: String,
    val recipientEmail: String,
    val quantityTonnes: String,
    val status: String,
    val transferredAt: String,
)

data class PurchaseRequest(
    val listingId: String,
    val quantityTonnes: String,
    val stepUpCode: String,
    val idempotencyKey: String,
    val paymentMethod: String? = null,
    val phoneNumber: String? = null,
)

data class PurchaseResultDto(
    val id: String,
    val listingId: String,
    val batchId: String,
    val quantityTonnes: String,
    val total: AmountDto,
    val status: String,
    val mode: String,
    val custodyReference: String? = null,
    val settlementReference: String? = null,
    val paymentProvider: String? = null,
    val paymentOrderId: String? = null,
    val checkoutUrl: String? = null,
    val detail: String? = null,
)

data class RetirementRequest(
    val quantityTonnes: String,
    val reason: String,
    val stepUpCode: String,
    val idempotencyKey: String,
)

data class RetirementResultDto(
    val id: String,
    val batchId: String,
    val quantityTonnes: String,
    val status: String,
    val mode: String,
    val registrySerialReference: String? = null,
    val registryCertificateReference: String? = null,
    val chainReference: String? = null,
    val chainNetwork: String? = null,
    val explorerUrl: String? = null,
    val retiredAt: String? = null,
    val detail: String? = null,
)

// ── buyer marketplace: receipts, forward reservations, secondary market ──────

/**
 * The receipt the server builds for one purchase. `vintage` is an integer here (it
 * comes from the batch row), unlike the listing view where it is a string. Every
 * amount stays a server string.
 */
data class PurchaseReceiptDto(
    val purchaseId: String,
    val listingId: String = "",
    val batchId: String = "",
    val projectName: String = "",
    val registryName: String = "",
    val registryIssuanceId: String = "",
    val serialRange: String = "",
    val vintage: Int = 0,
    val buyerId: String = "",
    val quantityTonnes: String,
    val total: AmountDto,
    val status: String,
    val paymentMode: String = "",
    val settlementReference: String = "",
    val notice: String = "",
    val issuedAt: String = "",
)

/**
 * A pre-issuance reservation against a `forward` listing. Quantities and prices are
 * the server's decimal strings; `status` is the server's own vocabulary
 * (`reserved`, `cancelled`, `fulfilled`) and is printed unedited.
 */
data class ForwardOrderDto(
    val id: String,
    val listingId: String,
    val batchId: String,
    val projectId: String,
    val buyerId: String,
    val quantity: String,
    val unitPrice: String,
    val grossAmount: String,
    val currency: String,
    val status: String,
    val paymentMode: String = "",
    val notes: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
)

data class ForwardOrdersResponse(val orders: List<ForwardOrderDto> = emptyList())

data class CreateForwardOrderRequest(
    val listingId: String,
    val quantityTonnes: String,
    val notes: String,
    val stepUpCode: String,
    val idempotencyKey: String,
)

/** Another account's custody offered for resale. Read-only on this device. */
data class ResaleListingDto(
    val id: String,
    val batchId: String = "",
    val projectId: String = "",
    val projectName: String = "",
    val vintage: String = "",
    val registryName: String = "",
    val sellerId: String = "",
    val quantityTonnes: String = "",
    val availableTonnes: String = "",
    val pricePerTonne: AmountDto,
    val status: String = "",
    val mode: String = "",
    val createdAt: String = "",
)

data class ResalesResponse(val resales: List<ResaleListingDto> = emptyList())

// ── field capture and sync ────────────────────────────────────────────────

data class LocationDto(
    val latitude: Double,
    val longitude: Double,
    val accuracyMetres: Double,
    val source: String = "unrecorded",
    // Sent as the device reported it. Gson writes false as well as true, so an absent key from an
    // older server and an explicit denial stay distinguishable on the way back.
    val mocked: Boolean = false,
)

data class AttestationDto(
    val statement: String,
    val identityDid: String? = null,
    val signature: String? = null,
)

data class EvidenceManifestItemDto(
    val name: String,
    val kind: String,
    val mediaType: String,
    val size: Long,
    val sha256: String,
)

/**
 * Decimal measures are strings and the timestamp is RFC3339, matching how the
 * server canonicalises a record. `schemaVersion` is a string for the same reason.
 */
data class SyncRecordDto(
    val clientId: String,
    val activityId: String,
    val plotId: String,
    val methodologyVersion: String,
    val schemaVersion: String,
    val deviceTimestamp: String,
    val location: LocationDto,
    val aliveCount: Int,
    val plantedCount: Int,
    val averageHeightMetres: String,
    val species: String,
    val observations: String? = null,
    val attestation: AttestationDto,
    val evidenceManifest: List<EvidenceManifestItemDto> = emptyList(),
)

data class SyncActionDto(
    val type: String,
    val record: SyncRecordDto,
)

data class SyncBatchRequest(val actions: List<SyncActionDto>)

data class ConflictDto(
    val serverVersion: String,
    val detail: String,
)

data class SyncResultDto(
    val clientId: String,
    val monitoringRecordId: String? = null,
    val status: String,
    val error: String? = null,
    val conflict: ConflictDto? = null,
    val signed: Boolean = false,
    val lowAccuracy: Boolean = false,
    val serverReceiptTime: String? = null,
)

data class SyncBatchResponse(val results: List<SyncResultDto> = emptyList())

data class EvidenceUploadResponse(
    val id: String,
    val sha256: String,
    val status: String,
)

data class SignAttestationResponse(
    val identityDid: String,
    val signature: String,
)

data class SetPasswordRequest(
    val currentPassword: String = "",
    val newPassword: String,
)

data class SetPasswordResponse(val ok: Boolean = true)

data class PublicProofResponse(
    val proof: ProofDto? = null,
    val verification: JsonElement? = null,
    val url: String? = null,
)

data class DisputeRequest(val reason: String)

data class AssignVerifierRequest(val verifierId: String)

data class AnchorRetryResponse(
    val status: String,
    val event: ProvenanceEventDto? = null,
)

data class VerificationRequestDto(
    val id: String,
    val activityId: String,
    val verifierId: String,
    val status: String,
    val requestedAt: String? = null,
)

data class DisputeDto(
    val id: String,
    val activityId: String,
    val status: String,
    val reason: String,
    val createdAt: String? = null,
)

// ── notification feed ─────────────────────────────────────────────────────

/**
 * One row of the in-app feed. `data` is a JSON document the producing service wrote,
 * not an object the API embeds, so it stays a raw string and each feature reads the
 * keys it owns. The server marks it `omitempty`, so an empty payload is absent.
 */
data class NotificationDto(
    val id: String,
    val userId: String? = null,
    val title: String,
    val body: String,
    val type: String,
    val data: String? = null,
    val isRead: Boolean = false,
    val createdAt: String? = null,
)

data class NotificationsResponse(
    val items: List<NotificationDto> = emptyList(),
    val unread: Int = 0,
    val limit: Int = 0,
)

/**
 * Ids and `all` are alternatives on the server, which checks `all` first and answers 422
 * `ids_required` when neither is usable. A null `ids` is dropped by the JSON writer, so an
 * "all" request never arrives looking like an empty id list.
 */
data class MarkNotificationsReadRequest(
    val ids: List<String>? = null,
    val all: Boolean = false,
)

/**
 * One route answers two shapes — `{"marked":[…],"unread":n}` for ids and `{"updated":n}` for
 * `all` — so nothing here can be a non-null default. Ids that were not the caller's, or were
 * already read, are skipped silently: `marked` can come back empty.
 */
data class MarkNotificationsReadResponse(
    val marked: List<String>? = null,
    val unread: Int? = null,
    val updated: Int? = null,
)

// ── API ───────────────────────────────────────────────────────────────────
data class SatellitePassDto(
    val id: String,
    val projectId: String,
    val mission: String,
    val passType: String,
    val windowStart: String? = null,
    val windowEnd: String? = null,
    val acquiredAt: String? = null,
    val sceneId: String? = null,
    val cloudCoverPct: Double? = null,
    val coveragePct: Double = 0.0,
    val statusDetail: String? = null,
    val adapterMode: String? = null,
    val processingVersion: String? = null,
    val quality: String? = null,
)

data class SatellitePassesResponse(val items: List<SatellitePassDto> = emptyList())

data class SatelliteLatestResponse(val pass: SatellitePassDto? = null)

/**
 * Envelope the map screen needs to request tiles and label them. A deployment
 * without tiles omits [tileBaseUrl] and [sceneId] rather than sending a second
 * shape the client has to branch on, so a single DTO covers sandbox and live.
 */
data class SatelliteOverlayDto(
    val tileBaseUrl: String? = null,
    val layer: String = "ndvi",
    val sceneId: String? = null,
    val mission: String = "S2",
    val acquiredAt: String? = null,
    val cloudCoverPct: Double? = null,
    val quality: String = "unavailable",
    val adapterMode: String = "sandbox",
    val provider: String? = null,
    val discoverySource: String? = null,
    val processingVersion: String? = null,
    val bbox: SatelliteBBoxDto? = null,
    val zoomRange: SatelliteZoomRangeDto? = null,
    val legend: List<SatelliteLegendStopDto> = emptyList(),
    val cacheExpiresAt: String? = null,
    val summaryId: String? = null,
)

data class SatelliteBBoxDto(
    val minLat: Double = 0.0,
    val minLon: Double = 0.0,
    val maxLat: Double = 0.0,
    val maxLon: Double = 0.0,
)

data class SatelliteZoomRangeDto(val min: Int = 0, val max: Int = 0)

data class SatelliteLegendStopDto(
    val min: Double = 0.0,
    val max: Double = 0.0,
    val color: String = "#9E9E9E",
    val labelKey: String = "",
)

/**
 * Project-level NDVI change headline. `meanNdvi` and `changeAbs` stay nullable
 * so a sandbox figure with no baseline or a project without plots deserializes
 * without inventing zeros.
 */
data class NdviChangeDto(
    val summaryId: String? = null,
    val meanNdvi: Double? = null,
    val baselineMeanNdvi: Double? = null,
    val changeAbs: Double? = null,
    val changePct: Double? = null,
    val periodStart: String? = null,
    val periodEnd: String? = null,
    val currentSceneId: String? = null,
    val baselineSceneId: String? = null,
    val currentAcquiredAt: String? = null,
    val coveragePct: Double = 0.0,
    val plotCount: Int = 0,
    val quality: String = "unavailable",
    val adapterMode: String = "sandbox",
    val provider: String? = null,
    val processingVersion: String? = null,
    val resultHash: String? = null,
    val computedAt: String? = null,
    val anchor: NdviChangeAnchorDto? = null,
)

data class NdviChangeAnchorDto(
    val state: String? = null,
    val chainMode: String? = null,
    val transactionHash: String? = null,
)

/**
 * One refresh job. `status` is one of queued/running/complete/failed/cancelled;
 * on `complete` the [summaryId] is populated, on `failed` the [error] carries
 * the server's stable sentence rather than a worker-specific trace.
 */
data class SatelliteRefreshDto(
    val jobId: String = "",
    val status: String = "queued",
    val summaryId: String? = null,
    val error: String? = null,
    val startedAt: String? = null,
    val finishedAt: String? = null,
)


data class WeatherDto(
    val source: String? = null,
    val temperatureC: Double? = null,
    val humidityPct: Int? = null,
    val windKph: Double? = null,
    val note: String? = null,
    val precipitationMm: Double? = null,
    val weatherCode: Int? = null,
    val weatherText: String? = null,
    val cloudCoverPct: Int? = null,
    val observedAt: String? = null,
    val weatherSummary: String? = null,
    val attribution: String? = null,
)

data class ConditionWeatherDto(
    val temperatureC: Double? = null,
    val humidityPct: Int? = null,
    val windKph: Double? = null,
    val precipitationMm: Double? = null,
    val weatherCode: Int? = null,
    val weatherText: String? = null,
    val cloudCoverPct: Int? = null,
    val pressureHpa: Double? = null,
    val observedAt: String? = null,
    val source: String? = null,
)

data class ConditionTideDto(
    val seaLevelHeightM: Double? = null,
    val waveHeightM: Double? = null,
    val seaSurfaceTempC: Double? = null,
    val state: String? = null,
    val trend: String? = null,
    val turnLabel: String? = null,
    val minutesToTurn: Int? = null,
    val observedAt: String? = null,
    val source: String? = null,
)

data class ConditionsDto(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val plotId: String? = null,
    val fetchedAt: String? = null,
    val weather: ConditionWeatherDto? = null,
    val tide: ConditionTideDto? = null,
    val weatherSummary: String? = null,
    val tideSummary: String? = null,
    val attribution: String? = null,
)

data class SalinityDto(
    val source: String? = null,
    val salinityPpt: Double? = null,
    val note: String? = null,
)



data class ProjectActivityDto(
    val id: String,
    val projectId: String,
    val plotId: String,
    val activityType: String,
    val status: String,
    val title: String? = null,
    val periodStart: String? = null,
    val periodEnd: String? = null,
    val methodologyVersion: String? = null,
)

data class ActivitiesResponse(val items: List<ProjectActivityDto> = emptyList())

data class MonitorDto(
    val id: String,
    val displayName: String,
    val email: String,
    val role: String,
    val status: String,
)

data class MonitorsResponse(val items: List<MonitorDto> = emptyList())

/**
 * Partial plot edit. Omitted keys keep their stored values; assigning
 * assignedMonitorId to "" clears the monitor. A sent boundary replaces the outline;
 * the app always offers re-draw rather than removal, since Gson cannot send an
 * explicit null to clear it.
 */
data class UpdatePlotRequest(
    val code: String? = null,
    val siteName: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val areaHectares: String? = null,
    val assignedMonitorId: String? = null,
    val boundary: GeoPolygonDto? = null,
    val gpsAccuracyM: Double? = null,
)

data class PlotResponse(
    val id: String,
    val projectId: String,
    val siteId: String,
    val code: String,
    val latitude: Double,
    val longitude: Double,
    val areaHectares: String,
    val assignedMonitorId: String? = null,
    val boundary: GeoPolygonDto? = null,
    val gpsAccuracyM: Double? = null,
)


// ── planting activity detail ──────────────────────────────────────────────

/**
 * Bundles the monitoring record, evidence manifest, and the latest provenance
 * event for one activity in a single round trip, so the mobile detail screen
 * does not chase three endpoints. `record` and `provenance` are null when the
 * activity has no synced record or is not yet anchored on-chain.
 */
data class MonitoringRecordViewDto(
    val aliveCount: Int = 0,
    val plantedCount: Int = 0,
    val averageHeightMetres: String = "",
    val species: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val gpsAccuracyMeters: Double = 0.0,
    val methodologyVersion: String = "",
    val deviceTimestamp: String? = null,
    val serverReceiptTime: String? = null,
    val observations: String? = null,
    val attestationStatement: String? = null,
    val evidence: List<EvidenceViewDto> = emptyList(),
    val id: String? = null,
    val monitorId: String? = null,
    val signed: Boolean = false,
    val lowAccuracy: Boolean = false,
    val coordinateSource: String = "unrecorded",
    val locationMocked: Boolean = false,
    val coordinateFlagLevel: String? = null,
    val plotContainment: String? = null,
    val plotContainmentBasis: String? = null,
    val distanceOutsideMeters: Double? = null,
    val coordinateFlagLabel: String? = null,
    val clientId: String? = null,
    val contentCommitment: String? = null,
    val syncStatus: String? = null,
)

data class EvidenceViewDto(
    val id: String,
    val kind: String,
    val sha256: String,
    val mediaType: String,
    val url: String? = null,
    val capturedAt: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val transcription: String? = null,
)

data class ProvViewDto(
    val status: String,
    val network: String? = null,
    val explorerUrl: String? = null,
    val objectId: String? = null,
)

data class ActivityDetailDto(
    val id: String,
    val projectId: String,
    val plotId: String,
    val activityType: String,
    val status: String,
    val title: String? = null,
    val methodologyVersion: String? = null,
    val periodStart: String? = null,
    val periodEnd: String? = null,
    val canManage: Boolean = false,
    val activityEvidence: List<ActivityEvidenceDto>? = null,
    val ndvi: ActivityNdviDto? = null,
    val record: MonitoringRecordViewDto? = null,
    val provenance: ProvViewDto? = null,
    val measurements: Map<String, String>? = null,
)

data class ActivityEvidenceDto(
    val id: String,
    val activityId: String,
    val kind: String,
    val sha256: String,
    val mediaType: String,
    val sizeBytes: Long,
    val createdAt: String,
    val capturedAt: String? = null,
)

data class ActivityEvidenceResponse(val items: List<ActivityEvidenceDto> = emptyList())

data class ActivityNdviReadingDto(
    val id: String,
    val sourceActivityId: String? = null,
    val meanNdvi: Double? = null,
    val acquiredAt: String? = null,
    val sceneId: String? = null,
    val cloudPct: Double? = null,
    val coveragePct: Double? = null,
    val quality: String,
    val adapterMode: String,
    val provider: String,
    val processingVersion: String,
    val resultHash: String,
)

data class ActivityNdviDto(
    val status: String,
    val jobId: String? = null,
    val error: String? = null,
    val centerAt: String? = null,
    val windowStart: String? = null,
    val windowEnd: String? = null,
    val observation: ActivityNdviReadingDto? = null,
    val baseline: ActivityNdviReadingDto? = null,
    val latestPass: ActivityNdviReadingDto? = null,
    val changeAbs: Double? = null,
    val changePct: Double? = null,
)

data class ActivityTitleRequest(val title: String)
data class ActivityTitleResponse(val id: String, val title: String)

interface BahariMrvApi {
    @GET("api/v1/activities/{id}/ndvi")
    suspend fun activityNdvi(@Path("id") activityId: String): ActivityNdviDto

    @POST("api/v1/activities/{id}/ndvi/recapture")
    suspend fun recaptureActivityNdvi(@Path("id") activityId: String): ActivityNdviDto

    @Multipart
    @POST("api/v1/activities/{id}/evidence")
    suspend fun uploadActivityEvidence(
        @Path("id") activityId: String,
        @Part file: MultipartBody.Part,
        @Part("kind") kind: RequestBody,
        @Part("sha256") sha256: RequestBody,
        @Part("mediaType") mediaType: RequestBody,
    ): ActivityEvidenceDto

    @GET("api/v1/activities/{id}/evidence")
    suspend fun activityEvidence(@Path("id") activityId: String): ActivityEvidenceResponse

    @Streaming
    @GET("api/v1/activities/{id}/evidence/{evidenceId}")
    suspend fun activityEvidenceMedia(@Path("id") activityId: String, @Path("evidenceId") evidenceId: String): ResponseBody

    @PATCH("api/v1/activities/{id}")
    suspend fun updateActivityTitle(
        @Path("id") activityId: String,
        @Body request: ActivityTitleRequest,
    ): ActivityTitleResponse

    @GET("api/v1/health")
    suspend fun health(): HealthDto

    @POST("api/v1/auth/login")
    suspend fun login(@Body request: LoginRequest): LoginResponse

    @POST("api/v1/auth/register")
    suspend fun register(@Body request: RegisterRequest): LoginResponse

    @POST("api/v1/auth/logout")
    suspend fun logout()

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body request: RefreshRequest): LoginResponse

    @GET("api/v1/auth/me")
    suspend fun me(): MeResponse

    @POST("api/v1/auth/step-up")
    suspend fun stepUp(@Body request: StepUpRequest): StepUpResponse

    @POST("api/v1/auth/federation/exchange")
    suspend fun exchangeFederation(@Body request: FederationExchangeRequest): LoginResponse

    @POST("api/v1/auth/federation/link")
    suspend fun linkFederation(@Body request: FederationExchangeRequest): FederationLinkResponse

    @GET("api/v1/projects")
    suspend fun projects(): ProjectsResponse
    @GET("api/v1/projects/{id}/activities")
    suspend fun activities(@Path("id") projectId: String): ActivitiesResponse
    @POST("api/v1/projects/{id}/activities")
    suspend fun createActivity(
        @Path("id") projectId: String,
        @Body request: CreateActivityRequestDto
    ): ProjectActivityDto
    @GET("api/v1/projects/{id}/weather")
    suspend fun weather(@Path("id") projectId: String): WeatherDto

    @GET("api/v1/projects/{id}/salinity")
    suspend fun salinity(@Path("id") projectId: String): SalinityDto

    @GET("api/v1/projects/{id}/conditions")
    suspend fun conditions(
        @Path("id") projectId: String,
        @Query("plotId") plotId: String? = null,
        @Query("lat") lat: Double? = null,
        @Query("lon") lon: Double? = null,
    ): ConditionsDto
    @GET("api/v1/projects/{id}/satellite/passes")
    suspend fun satellitePasses(
        @Path("id") projectId: String,
        @Query("mission") mission: String,
        @Query("from") from: String? = null,
        @Query("to") to: String? = null,
    ): SatellitePassesResponse

    @GET("api/v1/projects/{id}/satellite/latest")
    suspend fun satelliteLatest(
        @Path("id") projectId: String,
        @Query("mission") mission: String,
    ): SatelliteLatestResponse

    @GET("api/v1/projects/{id}/satellite/overlay")
    suspend fun satelliteOverlay(@Path("id") projectId: String): SatelliteOverlayDto

    @GET("api/v1/projects/{id}/satellite/change")
    suspend fun satelliteChange(@Path("id") projectId: String): NdviChangeDto

    @POST("api/v1/projects/{id}/satellite/refresh")
    suspend fun satelliteRefresh(@Path("id") projectId: String): SatelliteRefreshDto

    @GET("api/v1/projects/{id}/satellite/refreshes/{jobId}")
    suspend fun satelliteRefreshStatus(
        @Path("id") projectId: String,
        @Path("jobId") jobId: String,
    ): SatelliteRefreshDto

    @Streaming
    @GET("api/v1/projects/{id}/satellite/tiles/{z}/{x}/{y}")
    suspend fun satelliteTile(
        @Path("id") projectId: String,
        @Path("z") z: Int,
        @Path("x") x: Int,
        @Path("y") y: Int,
        @Query("layer") layer: String,
        @Query("scene") scene: String,
    ): ResponseBody





    @GET("api/v1/monitors")
    suspend fun monitors(): MonitorsResponse

    @PATCH("api/v1/projects/{id}/plots/{plotId}")
    suspend fun updatePlot(
        @Path("id") projectId: String,
        @Path("plotId") plotId: String,
        @Body request: UpdatePlotRequest,
    ): PlotResponse

    @POST("api/v1/projects/{id}/plots")
    suspend fun createPlot(
        @Path("id") projectId: String,
        @Body request: CreatePlotRequestDto,
    ): PlotResponse

    @DELETE("api/v1/projects/{id}/plots/{plotId}")
    suspend fun deletePlot(
        @Path("id") projectId: String,
        @Path("plotId") plotId: String,
    ): DeletePlotResponse


    @GET("api/v1/methodologies")
    suspend fun methodologies(): MethodologiesResponse

    @POST("api/v1/projects")
    suspend fun createProject(@Body request: CreateProjectRequest): CreateProjectResponse

    @PATCH("api/v1/projects/{id}")
    suspend fun updateProject(
        @Path("id") projectId: String,
        @Body request: UpdateProjectRequest,
    ): ProjectDetailDto

    @POST("api/v1/projects/{id}/archive")
    suspend fun archiveProject(@Path("id") projectId: String): ProjectStatusDto

    @POST("api/v1/projects/{id}/unarchive")
    suspend fun unarchiveProject(@Path("id") projectId: String): ProjectStatusDto


    @GET("api/v1/projects/{id}/dashboard")
    suspend fun dashboard(@Path("id") projectId: String): DashboardDto

    @GET("api/v1/projects/{id}/wallet")
    suspend fun wallet(@Path("id") projectId: String): WalletDto

    @GET("api/v1/projects/{id}/payouts")
    suspend fun projectPayouts(@Path("id") projectId: String): ProjectPayoutsDto

    @GET("api/v1/projects/{id}/withdrawals")
    suspend fun projectWithdrawals(@Path("id") projectId: String): WithdrawalsResponse

    @POST("api/v1/projects/{id}/withdrawals")
    suspend fun requestWithdrawal(
        @Path("id") projectId: String,
        @Body request: CreateWithdrawalRequest,
    ): WithdrawalDto

    @GET("api/v1/payouts/account")
    suspend fun payoutAccount(@Query("refresh") refresh: Boolean = false): PayoutAccountDto

    @PUT("api/v1/payouts/account")
    suspend fun updatePayoutAccount(@Body request: UpdatePayoutAccountRequest): PayoutAccountDto

    @POST("api/v1/payouts/stripe/onboard")
    suspend fun startStripeOnboarding(@Body request: StripeOnboardRequest): StripeOnboardResponse

    @GET("api/v1/marketplace/payments/{id}")
    suspend fun paymentOrder(@Path("id") id: String): PaymentOrderStatusDto

    @GET("api/v1/projects/{id}/reconciliation")
    suspend fun reconciliation(@Path("id") projectId: String): ReconciliationDto

    @GET("api/v1/projects/{id}/documents")
    suspend fun documents(@Path("id") projectId: String): DocumentsResponse

    @Streaming
    @GET("api/v1/documents/{id}")
    suspend fun downloadDocument(@Path("id") documentId: String): ResponseBody

    @POST("api/v1/sync/batch")
    suspend fun syncBatch(@Body request: SyncBatchRequest): SyncBatchResponse

    @POST("api/v1/monitoring-records/{id}/evidence")
    @Multipart
    suspend fun uploadEvidence(
        @Path("id") monitoringRecordId: String,
        @Part file: MultipartBody.Part,
        @Part("kind") kind: RequestBody,
        @Part("sha256") sha256: RequestBody,
        @Part("capturedAt") capturedAt: RequestBody? = null,
        @Part("latitude") latitude: RequestBody? = null,
        @Part("longitude") longitude: RequestBody? = null,
        @Part("transcription") transcription: RequestBody? = null,
    ): EvidenceUploadResponse

    @POST("api/v1/monitoring-records/sign-attestation")
    suspend fun signAttestation(@Body record: SyncRecordDto): SignAttestationResponse

    @GET("api/v1/activities/{id}/monitoring-records")
    suspend fun activityMonitoringRecords(@Path("id") activityId: String): List<MonitoringRecordViewDto>

    @GET("api/v1/activities/{id}/provenance")
    suspend fun provenance(@Path("id") activityId: String): ProvenanceDto

    @GET("api/v1/activities/{id}/detail")
    suspend fun activityDetail(@Path("id") activityId: String): ActivityDetailDto

    @Streaming
    @GET("api/v1/monitoring-records/evidence/{id}")
    suspend fun evidenceMedia(@Path("id") evidenceId: String): ResponseBody

    @POST("api/v1/activities/{id}/complete")
    suspend fun complete(@Path("id") activityId: String): CompleteResponse

    /**
     * Takes a provenance *event* id, not an activity id: `RetryAnchor` and the provenance timeline
     * are the app's sources for one. The body is [AnchorStatusDto], so `readback` and `network`
     * arrive instead of being inferred from a stored flag.
     */
    @GET("api/v1/anchors/{id}/status")
    suspend fun anchorStatus(@Path("id") eventId: String): AnchorStatusDto

    @POST("api/v1/activities/{id}/anchor/retry")
    suspend fun retryAnchor(@Path("id") activityId: String): AnchorRetryResponse

    @POST("api/v1/activities/{id}/dispute")
    suspend fun dispute(@Path("id") activityId: String, @Body request: DisputeRequest): DisputeDto

    @POST("api/v1/activities/{id}/submit-verification")
    suspend fun submitVerification(
        @Path("id") activityId: String,
        @Body request: AssignVerifierRequest,
    ): VerificationRequestDto

    @GET("api/v1/verification-requests")
    suspend fun verificationQueue(): VerificationQueueResponse

    @POST("api/v1/verification-requests/{id}/decision")
    suspend fun decision(
        @Path("id") requestId: String,
        @Body request: DecisionRequest,
    ): DecisionDto

    @GET("api/v1/achievements/{id}/proofs")
    suspend fun proofs(@Path("id") achievementId: String): ProofsResponse

    @POST("api/v1/achievements/{id}/proofs")
    suspend fun generateProof(
        @Path("id") achievementId: String,
        @Body request: GenerateProofRequest,
    ): ProofDto

    @Streaming
    @GET("api/v1/proofs/{id}/download")
    suspend fun downloadProof(
        @Path("id") proofId: String,
        @Query("format") format: String,
    ): ResponseBody

    @GET("api/v1/marketplace/listings")
    suspend fun listings(): ListingsResponse

    @GET("api/v1/projects/{id}/credit-batches")
    suspend fun projectCreditBatches(@Path("id") projectId: String): CreditBatchesResponse

    @POST("api/v1/projects/{id}/credit-batches")
    suspend fun createCreditBatch(
        @Path("id") projectId: String,
        @Body request: CreateCreditBatchRequest,
    ): CreditBatchDto

    @GET("api/v1/projects/{id}/marketplace/listings")
    suspend fun projectListings(@Path("id") projectId: String): ListingsResponse

    @POST("api/v1/marketplace/listings")
    suspend fun createListing(@Body request: CreateListingRequest): ListingDto

    @PATCH("api/v1/marketplace/listings/{id}")
    suspend fun updateListing(
        @Path("id") listingId: String,
        @Body request: UpdateListingRequest,
    ): ListingDto

    @GET("api/v1/marketplace/holdings")
    suspend fun holdings(): HoldingsResponse

    @GET("api/v1/marketplace/orders")
    suspend fun orders(): OrdersResponse

    @POST("api/v1/credit-batches/{id}/transfer")
    suspend fun transferCredits(
        @Path("id") creditBatchId: String,
        @Body request: TransferRequest,
    ): TransferResultDto

    @POST("api/v1/marketplace/purchases")
    suspend fun purchase(@Body request: PurchaseRequest): PurchaseResultDto

    @POST("api/v1/credit-batches/{id}/retire")
    suspend fun retire(
        @Path("id") creditBatchId: String,
        @Body request: RetirementRequest,
    ): RetirementResultDto

    /**
     * Buyer inventory with the server's own filters. Keys must be exactly `projectId`,
     * `productType`, `vintage`, `search`, `minPrice`, `maxPrice`; the server has no
     * status parameter (it returns active listings only) and no pagination, so every
     * match comes back in one response.
     */
    @GET("api/v1/marketplace/listings")
    suspend fun listings(@QueryMap params: Map<String, String>): ListingsResponse

    @GET("api/v1/marketplace/purchases/{id}/receipt")
    suspend fun purchaseReceipt(@Path("id") purchaseId: String): PurchaseReceiptDto

    @Streaming
    @GET("api/v1/marketplace/purchases/{id}/receipt")
    suspend fun purchaseReceiptPdf(
        @Path("id") purchaseId: String,
        @Query("format") format: String,
    ): ResponseBody

    @GET("api/v1/marketplace/forward-orders")
    suspend fun forwardOrders(): ForwardOrdersResponse

    @POST("api/v1/marketplace/forward-orders")
    suspend fun createForwardOrder(@Body request: CreateForwardOrderRequest): ForwardOrderDto

    /** Cancellation takes no body and no ticket; the server refuses anything not still `reserved`. */
    @POST("api/v1/marketplace/forward-orders/{id}/cancel")
    suspend fun cancelForwardOrder(@Path("id") forwardOrderId: String): ForwardOrderDto

    @GET("api/v1/marketplace/resales")
    suspend fun resaleListings(): ResalesResponse

    @GET("api/v1/users/me/identity")
    suspend fun identity(): IdentityProfileDto

    @POST("api/v1/identity/provision/retry")
    suspend fun retryIdentity(): IdentityProfileDto

    @GET("api/v1/auth/links")
    suspend fun links(): LinksResponse

    @DELETE("api/v1/auth/links/{linkId}")
    suspend fun unlinkPlatform(@Path("linkId") linkId: String): ResponseBody

    @POST("api/v1/users/me/identity/recover")
    suspend fun recoverIdentity(@Body body: Map<String, String>): JsonObject

    @POST("api/v1/auth/password")
    suspend fun setPassword(@Body request: SetPasswordRequest): SetPasswordResponse

    @Multipart
    @POST("api/v1/credit-batches/{id}/certificate")
    suspend fun uploadBatchCertificate(
        @Path("id") creditBatchId: String,
        @Part file: MultipartBody.Part,
    ): CreditBatchDto

    @Streaming
    @GET("api/v1/credit-batches/{id}/certificate")
    suspend fun downloadBatchCertificate(@Path("id") creditBatchId: String): ResponseBody

    @GET("api/v1/public/proofs/{id}")
    suspend fun publicProof(@Path("id") proofId: String): PublicProofResponse

    @POST("api/v1/public/proofs/{id}/verify")
    suspend fun verifyPublicProof(@Path("id") proofId: String): JsonElement

    @GET("api/v1/notifications")
    suspend fun listNotifications(@Query("limit") limit: Int): NotificationsResponse

    @POST("api/v1/notifications/read")
    suspend fun markNotificationsRead(@Body request: MarkNotificationsReadRequest): MarkNotificationsReadResponse
}

// ── Jahazi federation ─────────────────────────────────────────────────────

/**
 * The backend, not this device, redeems the authorization code. The issuer is sent
 * in the body and matched against the server's own trust list, so an unconfigured
 * URL can never be injected.
 */
data class FederationExchangeRequest(
    val issuer: String,
    val code: String,
    val codeVerifier: String,
    val nonce: String,
    val redirectUri: String,
)

data class FederationLinkResponse(
    val issuer: String,
    val subject: String,
    val status: String,
)
