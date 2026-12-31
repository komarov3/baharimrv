package ke.co.baharilink.baharimrv.data.local

/** The codes in backend/internal/models/models.go. Unknown covers a blank or unrecognised session. */
enum class UserRole { Manager, Monitor, Verifier, Buyer, Finance, Admin, Unknown }

fun roleFromCode(code: String?): UserRole = when (code?.trim()?.lowercase()) {
    "project_manager" -> UserRole.Manager
    "field_monitor" -> UserRole.Monitor
    "independent_verifier" -> UserRole.Verifier
    "carbon_buyer" -> UserRole.Buyer
    "finance_operator" -> UserRole.Finance
    "platform_administrator" -> UserRole.Admin
    else -> UserRole.Unknown
}

/**
 * Client-side mirrors of the server's gates, so a control is not offered where it would be refused.
 * Hiding a control is never the authorisation, so each flag must keep a server check behind it.
 */
data class RoleCapabilities(
    val canCreateProjects: Boolean = false,
    val canCapture: Boolean = false,
    val canManageBatches: Boolean = false,
    val canBuy: Boolean = false,
    val canVerify: Boolean = false,
)

// Retirement has no flag: the server gates it on custody holdings, not on role.
fun capabilitiesFor(role: UserRole): RoleCapabilities = when (role) {
    UserRole.Manager -> RoleCapabilities(canCreateProjects = true, canCapture = true, canManageBatches = true)
    UserRole.Admin -> RoleCapabilities(canCreateProjects = true, canCapture = true, canManageBatches = true)
    UserRole.Monitor -> RoleCapabilities(canCapture = true)
    UserRole.Verifier -> RoleCapabilities(canVerify = true)
    UserRole.Buyer -> RoleCapabilities(canBuy = true)
    UserRole.Finance, UserRole.Unknown -> RoleCapabilities()
}

val SessionMetadata.userRole: UserRole get() = roleFromCode(role)

val SessionMetadata.capabilities: RoleCapabilities get() = capabilitiesFor(userRole)
