package ke.co.baharilink.baharimrv.domain
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.R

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
): Map<String, UiText> {
    val errors = linkedMapOf<String, UiText>()
    val siteNames = parseProjectSiteNames(form.sites)

    if (form.name.isBlank()) errors[PROJECT_FIELD_NAME] = UiText(R.string.pf_err_name_required)

    if (form.methodologyId.isBlank()) {
        errors[PROJECT_FIELD_METHODOLOGY] = UiText(R.string.pf_err_methodology_select)
    } else if (methodologyIds != null && form.methodologyId !in methodologyIds) {
        errors[PROJECT_FIELD_METHODOLOGY] = if (methodologyIds.isEmpty()) {
            UiText(R.string.pf_err_methodology_none)
        } else {
            UiText(R.string.pf_err_methodology_not_listed)
        }
    }

    if (form.conservationType.isBlank() || form.conservationType !in setOf("mangrove", "seagrass", "reef")) {
        errors[PROJECT_FIELD_CONSERVATION_TYPE] = UiText(R.string.pf_err_conservation_type)
    }
    if (form.communityGroup.isBlank()) {
        errors[PROJECT_FIELD_COMMUNITY_GROUP] = UiText(R.string.pf_err_community_group_required)
    }
    if (form.species.isBlank()) {
        errors[PROJECT_FIELD_SPECIES] = UiText(R.string.pf_err_species_required)
    }

    val share = form.communityShareBasisPoints.trim().toIntOrNull()
    if (share == null || share !in 0..10_000) {
        errors[PROJECT_FIELD_COMMUNITY_SHARE] = UiText(R.string.pf_err_community_share_range)
    }

    if (siteNames.isEmpty()) {
        errors[PROJECT_FIELD_SITES] = UiText(R.string.pf_err_sites_required)
    }
    if (form.plotSite.isBlank()) {
        errors[PROJECT_FIELD_PLOT_SITE] = UiText(R.string.pf_err_plot_site_required)
    } else if (siteNames.isNotEmpty() && siteNames.none { it.equals(form.plotSite.trim(), ignoreCase = true) }) {
        errors[PROJECT_FIELD_PLOT_SITE] = UiText(R.string.pf_err_plot_site_match)
    }
    if (form.plotCode.isBlank()) {
        errors[PROJECT_FIELD_PLOT_CODE] = UiText(R.string.pf_err_plot_code_required)
    }

    val area = form.areaHectares.trim().toBigDecimalOrNull()
    if (form.areaHectares.isBlank() || area == null || area.signum() <= 0) {
        errors[PROJECT_FIELD_AREA] = UiText(R.string.pf_err_area_positive)
    }

    val latitude = form.latitude.trim().toDoubleOrNull()
    if (form.latitude.isBlank() || latitude == null || !latitude.isFinite() || latitude !in -90.0..90.0) {
        errors[PROJECT_FIELD_LATITUDE] = UiText(R.string.pf_err_latitude_range)
    }

    val longitude = form.longitude.trim().toDoubleOrNull()
    if (form.longitude.isBlank() || longitude == null || !longitude.isFinite() || longitude !in -180.0..180.0) {
        errors[PROJECT_FIELD_LONGITUDE] = UiText(R.string.pf_err_longitude_range)
    }

    return errors
}
