package ke.co.baharilink.baharimrv

import ke.co.baharilink.baharimrv.domain.CreateProjectFormState
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_AREA
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_COMMUNITY_GROUP
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_LATITUDE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_LONGITUDE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_METHODOLOGY
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_PLOT_CODE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_PLOT_SITE
import ke.co.baharilink.baharimrv.domain.PROJECT_FIELD_SITES
import ke.co.baharilink.baharimrv.domain.applyConservationTypeChange
import ke.co.baharilink.baharimrv.domain.reconcileMethodologySelection
import ke.co.baharilink.baharimrv.domain.validateProjectForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectFormValidationTest {
    private fun validForm() = CreateProjectFormState(
        name = "Mikoko Restoration",
        methodologyId = "meth-1",
        conservationType = "mangrove",
        communityGroup = "Mikoko Community Group",
        species = "Rhizophora mucronata",
        communityShareBasisPoints = "6000",
        sites = "Mikoko Park, Mtwapa Creek",
        plotCode = "P-01",
        plotSite = "Mikoko Park",
        areaHectares = "2.5",
        latitude = "-4.0532",
        longitude = "39.6741",
    )

    @Test
    fun completeValidFormPassesWithLoadedMethodology() {
        val errors = validateProjectForm(validForm(), methodologyIds = listOf("meth-1", "meth-2"))
        assertTrue(errors.isEmpty())
    }

    @Test
    fun blankFieldsAreRejectedWithoutSilentDefaults() {
        val errors = validateProjectForm(CreateProjectFormState(), methodologyIds = listOf("meth-1"))
        assertTrue(errors.containsKey(PROJECT_FIELD_SITES))
        assertTrue(errors.containsKey(PROJECT_FIELD_PLOT_CODE))
        assertTrue(errors.containsKey(PROJECT_FIELD_PLOT_SITE))
        assertTrue(errors.containsKey(PROJECT_FIELD_LATITUDE))
        assertTrue(errors.containsKey(PROJECT_FIELD_LONGITUDE))
        assertTrue(errors.containsKey(PROJECT_FIELD_AREA))
        assertTrue(errors.containsKey(PROJECT_FIELD_COMMUNITY_GROUP))
        assertTrue(errors.containsKey("name"))

        val blankSites = validateProjectForm(validForm().copy(sites = " ,  "))
        assertTrue(blankSites.containsKey(PROJECT_FIELD_SITES))
    }

    @Test
    fun coordinatesMustBeExplicitFiniteAndInRange() {
        assertTrue(validateProjectForm(validForm().copy(latitude = "91.0")).containsKey(PROJECT_FIELD_LATITUDE))
        assertTrue(validateProjectForm(validForm().copy(latitude = "-90.5")).containsKey(PROJECT_FIELD_LATITUDE))
        assertTrue(validateProjectForm(validForm().copy(latitude = "NaN")).containsKey(PROJECT_FIELD_LATITUDE))
        assertTrue(validateProjectForm(validForm().copy(latitude = "abc")).containsKey(PROJECT_FIELD_LATITUDE))
        assertTrue(validateProjectForm(validForm().copy(longitude = "180.1")).containsKey(PROJECT_FIELD_LONGITUDE))
        assertTrue(validateProjectForm(validForm().copy(longitude = "-181")).containsKey(PROJECT_FIELD_LONGITUDE))
        assertTrue(validateProjectForm(validForm().copy(longitude = "")).containsKey(PROJECT_FIELD_LONGITUDE))
        // Explicitly typed equator / prime meridian coordinates are legitimate.
        assertTrue(validateProjectForm(validForm().copy(latitude = "0.0", longitude = "0.0")).isEmpty())
    }

    @Test
    fun areaMustBePositiveDecimal() {
        for (bad in listOf("", "0", "0.0", "-1.5", "abc", "NaN")) {
            assertTrue("area '$bad' should fail", validateProjectForm(validForm().copy(areaHectares = bad)).containsKey(PROJECT_FIELD_AREA))
        }
        assertTrue(validateProjectForm(validForm().copy(areaHectares = "0.25")).isEmpty())
    }

    @Test
    fun methodologyMustBePresentAndInLoadedListWhenSupplied() {
        assertTrue(validateProjectForm(validForm().copy(methodologyId = ""), listOf("meth-1")).containsKey(PROJECT_FIELD_METHODOLOGY))
        assertTrue(validateProjectForm(validForm().copy(methodologyId = "stale"), listOf("meth-1")).containsKey(PROJECT_FIELD_METHODOLOGY))
        assertTrue(validateProjectForm(validForm(), methodologyIds = emptyList()).containsKey(PROJECT_FIELD_METHODOLOGY))
    }

    @Test
    fun communityShareAndPlotSiteMembershipMatchServerRules() {
        assertTrue(validateProjectForm(validForm().copy(communityShareBasisPoints = "-1")).isNotEmpty())
        assertTrue(validateProjectForm(validForm().copy(communityShareBasisPoints = "10001")).isNotEmpty())
        assertTrue(validateProjectForm(validForm().copy(communityShareBasisPoints = "50.5")).isNotEmpty())
        assertTrue(validateProjectForm(validForm().copy(communityShareBasisPoints = "0")).isEmpty())
        assertTrue(validateProjectForm(validForm().copy(plotSite = "Unknown site")).containsKey(PROJECT_FIELD_PLOT_SITE))
        assertTrue(validateProjectForm(validForm().copy(plotSite = "mikoko park")).isEmpty())
    }

    @Test
    fun speciesIsNotOverwrittenOnInitialSelectionOfSameType() {
        val custom = validForm().copy(conservationType = "mangrove", species = "Custom mangrove mix")
        val afterInitialEffect = applyConservationTypeChange(custom, "mangrove")
        assertEquals(custom, afterInitialEffect)
        assertEquals("Custom mangrove mix", afterInitialEffect.species)
    }

    @Test
    fun customizedSpeciesSurvivesConservationTypeChanges() {
        val custom = validForm().copy(species = "Avicennia marina")
        val seagrass = applyConservationTypeChange(custom, "seagrass")
        assertEquals("seagrass", seagrass.conservationType)
        assertEquals("Avicennia marina", seagrass.species)
        val reef = applyConservationTypeChange(seagrass, "reef")
        assertEquals("Avicennia marina", reef.species)
    }

    @Test
    fun defaultOrBlankSpeciesAutoUpdatesToNewTypeDefault() {
        val fromDefault = applyConservationTypeChange(validForm(), "seagrass")
        assertEquals("Thalassia hemprichii", fromDefault.species)
        val fromReef = applyConservationTypeChange(fromDefault, "reef")
        assertEquals("Acropora spp.", fromReef.species)
        val fromBlank = applyConservationTypeChange(validForm().copy(species = "  "), "seagrass")
        assertEquals("Thalassia hemprichii", fromBlank.species)
    }

    @Test
    fun methodologyReconciliationOnlyFillsBlankOrStaleIds() {
        assertEquals("meth-2", reconcileMethodologySelection("", listOf("meth-2", "meth-3")))
        assertEquals("meth-2", reconcileMethodologySelection("removed", listOf("meth-2", "meth-3")))
        assertEquals("meth-3", reconcileMethodologySelection("meth-3", listOf("meth-2", "meth-3")))
        assertEquals("meth-3", reconcileMethodologySelection("meth-3", emptyList()))
        assertTrue(validateProjectForm(validForm()).isEmpty())
    }
}
