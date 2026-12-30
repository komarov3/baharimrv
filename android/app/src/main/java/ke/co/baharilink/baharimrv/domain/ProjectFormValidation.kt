package ke.co.baharilink.baharimrv.domain

/**
 * Form state for project creation, kept free of Android types so validation rules
 * can be exercised by plain JVM unit tests and survive configuration changes in
 * the ViewModel.
 */
data class CreateProjectFormState(
    val name: String = "",
    val methodologyId: String = "",
    val conservationType: String = "mangrove",
    val communityGroup: String = "",
    val county: String = "",
    val region: String = "",
    val species: String = defaultSpeciesForConservationType("mangrove"),
    val communityShareBasisPoints: String = "6000",
    val sites: String = "",
    val plotCode: String = "",
    val plotSite: String = "",
    val areaHectares: String = "",
    val latitude: String = "",
    val longitude: String = "",
)

const val PROJECT_FIELD_NAME = "name"
const val PROJECT_FIELD_METHODOLOGY = "methodologyId"
const val PROJECT_FIELD_CONSERVATION_TYPE = "conservationType"
const val PROJECT_FIELD_COMMUNITY_GROUP = "communityGroup"
const val PROJECT_FIELD_SPECIES = "species"
const val PROJECT_FIELD_COMMUNITY_SHARE = "communityShareBasisPoints"
const val PROJECT_FIELD_SITES = "sites"
const val PROJECT_FIELD_PLOT_SITE = "plotSite"
const val PROJECT_FIELD_PLOT_CODE = "plotCode"
const val PROJECT_FIELD_AREA = "areaHectares"
const val PROJECT_FIELD_LATITUDE = "latitude"
const val PROJECT_FIELD_LONGITUDE = "longitude"

fun defaultSpeciesForConservationType(type: String): String = when (type.trim().lowercase()) {
    "seagrass" -> "Thalassia hemprichii"
    "reef", "coral", "coral_reef", "coral reef" -> "Acropora spp."
    else -> "Rhizophora mucronata"
}

fun parseProjectSiteNames(raw: String): List<String> =
    raw.split(',').map { it.trim() }.filter { it.isNotBlank() }

/**
 * Applies an actual conservation-type change. Auto-default species text follows
 * the new type, but species text the user customised is never overwritten, and
 * re-selecting the existing type is a no-op (so initial composition is safe).
 */
fun applyConservationTypeChange(
    form: CreateProjectFormState,
    newType: String,
): CreateProjectFormState {
    if (newType == form.conservationType) return form
    val previousDefault = defaultSpeciesForConservationType(form.conservationType)
    val nextSpecies = if (form.species.isBlank() || form.species.trim() == previousDefault) {
        defaultSpeciesForConservationType(newType)
    } else {
        form.species
    }
    return form.copy(conservationType = newType, species = nextSpecies)
}

/**
 * Selects a fallback methodology only when the current selection is blank or no
 * longer exists in the loaded list. Never replaces a still-valid user selection.
 */
fun reconcileMethodologySelection(currentId: String, methodologyIds: List<String>): String {
    if (methodologyIds.isEmpty()) return currentId
    return if (currentId.isBlank() || currentId !in methodologyIds) methodologyIds.first() else currentId
}

/**
 * Client-side mirror of backend project/plot creation rules. When [methodologyIds]
 * is null the caller has not supplied a methodology catalogue, so only non-blank
 * methodologyId is checked; pass the loaded catalogue list (including an empty
 * list) to enforce availability.
 */
fun validateProjectForm(
    form: CreateProjectFormState,
    methodologyIds: List<String>? = null,
): Map<String, String> {
    val errors = linkedMapOf<String, String>()
    val siteNames = parseProjectSiteNames(form.sites)

    if (form.name.isBlank()) errors[PROJECT_FIELD_NAME] = "Project name is required."

    if (form.methodologyId.isBlank()) {
        errors[PROJECT_FIELD_METHODOLOGY] = "Select a methodology."
    } else if (methodologyIds != null && form.methodologyId !in methodologyIds) {
        errors[PROJECT_FIELD_METHODOLOGY] = if (methodologyIds.isEmpty()) {
            "No methodology is available on the server yet."
        } else {
            "Selected methodology is not in the loaded methodologies list."
        }
    }

    if (form.conservationType.isBlank() || form.conservationType !in setOf("mangrove", "seagrass", "reef")) {
        errors[PROJECT_FIELD_CONSERVATION_TYPE] = "Choose a conservation type (mangrove, seagrass or reef)."
    }
    if (form.communityGroup.isBlank()) {
        errors[PROJECT_FIELD_COMMUNITY_GROUP] = "Community group is required."
    }
    if (form.species.isBlank()) {
        errors[PROJECT_FIELD_SPECIES] = "Species is required."
    }

    val share = form.communityShareBasisPoints.trim().toIntOrNull()
    if (share == null || share !in 0..10_000) {
        errors[PROJECT_FIELD_COMMUNITY_SHARE] = "Community share must be a whole number from 0 to 10000 basis points."
    }

    if (siteNames.isEmpty()) {
        errors[PROJECT_FIELD_SITES] = "Enter at least one site name (comma separated)."
    }
    if (form.plotSite.isBlank()) {
        errors[PROJECT_FIELD_PLOT_SITE] = "First plot site name is required."
    } else if (siteNames.isNotEmpty() && siteNames.none { it.equals(form.plotSite.trim(), ignoreCase = true) }) {
        errors[PROJECT_FIELD_PLOT_SITE] = "Plot site must match one of the site names listed above."
    }
    if (form.plotCode.isBlank()) {
        errors[PROJECT_FIELD_PLOT_CODE] = "First plot code is required."
    }

    val area = form.areaHectares.trim().toBigDecimalOrNull()
    if (form.areaHectares.isBlank() || area == null || area.signum() <= 0) {
        errors[PROJECT_FIELD_AREA] = "Area must be a positive number of hectares (greater than 0)."
    }

    val latitude = form.latitude.trim().toDoubleOrNull()
    if (form.latitude.isBlank() || latitude == null || !latitude.isFinite() || latitude !in -90.0..90.0) {
        errors[PROJECT_FIELD_LATITUDE] = "Latitude is required and must be a number from -90 to 90."
    }

    val longitude = form.longitude.trim().toDoubleOrNull()
    if (form.longitude.isBlank() || longitude == null || !longitude.isFinite() || longitude !in -180.0..180.0) {
        errors[PROJECT_FIELD_LONGITUDE] = "Longitude is required and must be a number from -180 to 180."
    }

    return errors
}
