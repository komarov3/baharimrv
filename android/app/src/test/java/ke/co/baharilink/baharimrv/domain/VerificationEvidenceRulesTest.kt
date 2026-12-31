package ke.co.baharilink.baharimrv.domain

import java.io.IOException
import ke.co.baharilink.baharimrv.R
import ke.co.baharilink.baharimrv.data.remote.ActivityEvidenceDto
import ke.co.baharilink.baharimrv.ui.UiText
import ke.co.baharilink.baharimrv.data.remote.DocumentDto
import ke.co.baharilink.baharimrv.data.remote.EvidenceViewDto
import ke.co.baharilink.baharimrv.data.remote.MonitoringRecordViewDto
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class VerificationEvidenceRulesTest {
    @Test fun `coordinate source labels are explicit and never mislabel non-satellite GPS`() {
        assertEquals(UiText(R.string.ver_coord_satellite_gps), verificationCoordinateSourceText("gps"))
        assertEquals(UiText(R.string.ver_coord_network), verificationCoordinateSourceText("network"))
        assertEquals(UiText(R.string.ver_coord_manual), verificationCoordinateSourceText("manual"))
        assertEquals(UiText(R.string.ver_coord_unrecorded), verificationCoordinateSourceText("unrecorded"))
        assertEquals(UiText(R.string.ver_coord_unrecorded), verificationCoordinateSourceText(null))
        assertTrue(coordinateSourceIsSatellite("gps"))
        assertFalse(coordinateSourceIsSatellite("network"))
        assertTrue(coordinateSourceIsNonSatellite("manual"))
    }

    @Test fun `attestation badge is driven strictly by signed flag`() {
        assertEquals(UiText(R.string.ver_badge_signed), attestationBadgeText(true))
        assertEquals(UiText(R.string.ver_badge_unsigned), attestationBadgeText(false))
    }

    @Test fun `survival percentage handles zero planted without dividing by zero`() {
        assertEquals("75.0%", survivalPercentLabel(150, 200))
        assertEquals("0.0%", survivalPercentLabel(0, 100))
        assertEquals("—", survivalPercentLabel(10, 0))
        assertEquals("—", survivalPercentLabel(0, 0))
    }

    @Test fun `sha256 verification distinguishes matched mismatch and unrecorded`() {
        val bytes = "abc".toByteArray()
        val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(hash, sha256Hex(bytes))
        assertEquals(HashVerification.MATCHED, sha256Verification(bytes, hash.uppercase()))
        assertEquals(HashVerification.MISMATCH, sha256Verification(bytes, "0".repeat(64)))
        assertEquals(HashVerification.NOT_RECORDED, sha256Verification(bytes, ""))
        assertEquals(HashVerification.NOT_RECORDED, sha256Verification(bytes, null))
    }

    @Test fun `limited media reader enforces cap on declared and streamed length`() {
        val small = "hello photo".toResponseBody("image/jpeg".toMediaType())
        assertEquals("hello photo", readResponseBytesLimited(small, 1024).decodeToString())

        val declaredTooBig = "0123456789".toResponseBody("image/jpeg".toMediaType())
        try {
            readResponseBytesLimited(declaredTooBig, 5)
            fail("Expected size cap failure")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("limit"))
        }

        val unknownLengthBody = object : ResponseBody() {
            override fun contentType(): okhttp3.MediaType? = null
            override fun contentLength(): Long = -1L
            override fun source(): okio.BufferedSource = okio.Buffer().write(ByteArray(4096) { 1 })
        }
        try {
            readResponseBytesLimited(unknownLengthBody, 1024)
            fail("Expected streamed size cap failure")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("limit"))
        }
    }

    @Test fun `filename and MIME helpers sanitize names and pick stable types`() {
        assertEquals("proof-v3-abc_1.pdf", proofSuggestedFileName("abc/1", 3, "PDF"))
        assertEquals("application/pdf", proofMimeType("pdf"))
        assertEquals("application/json", proofMimeType("JSON"))
        assertEquals("application/zip", proofMimeType("zip"))
        assertEquals("PDD_Report.pdf", documentSuggestedFileName("PDD Report", "application/pdf"))
        assertEquals("report.pdf", documentSuggestedFileName("report.pdf", "application/pdf"))
        assertEquals("application/pdf", documentMimeType("report.pdf"))
        assertEquals("application/pdf", documentMimeType("no-extension", "application/pdf; charset=utf-8"))
        assertEquals("text/csv", documentMimeType("table.csv"))
        assertTrue(isReportDocumentKind("pdd"))
        assertTrue(isReportDocumentKind("monitoring_report"))
        assertFalse(isReportDocumentKind("invoice"))
        assertFalse(isReportDocumentKind(null))
    }

    @Test fun `document merge deduplicates by id in server order`() {
        val a = DocumentDto(id = "d1", kind = "pdd", name = "PDD", status = "published")
        val b = DocumentDto(id = "d2", kind = "monitoring_report", name = "MR", status = "published")
        val merged = mergeDocuments(listOf(b, a), listOf(a, DocumentDto(id = "d3", name = "Other", status = "draft")))
        assertEquals(listOf("d2", "d1", "d3"), merged.map { it.id })
    }

    @Test fun `stage evidence references resolve to real targets or stay non-clickable`() {
        val doc = DocumentDto(id = "doc-1", name = "PDD.pdf", status = "published")
        val evidence = EvidenceViewDto(id = "ev-1", kind = "photo", sha256 = "h", mediaType = "image/jpeg")
        val record = MonitoringRecordViewDto(id = "rec-1", evidence = listOf(evidence))
        val activityPhoto = ActivityEvidenceDto(
            id = "act-ev-1", activityId = "act-1", kind = "photo", sha256 = "h",
            mediaType = "image/jpeg", sizeBytes = 12L, createdAt = "2026-12-01T00:00:00Z",
        )

        assertTrue(resolveStageEvidenceReference("doc-1", listOf(doc), listOf(record)) is EvidenceReferenceTarget.DocumentTarget)
        val recordTarget = resolveStageEvidenceReference("rec-1", listOf(doc), listOf(record))
        assertTrue(recordTarget is EvidenceReferenceTarget.RecordTarget)
        val mediaTarget = resolveStageEvidenceReference("ev-1", listOf(doc), listOf(record))
        assertTrue(mediaTarget is EvidenceReferenceTarget.MediaTarget)
        assertFalse((mediaTarget as EvidenceReferenceTarget.MediaTarget).isActivityEvidence)
        assertTrue(resolveStageEvidenceReference("act-ev-1", listOf(doc), listOf(record), listOf(activityPhoto)) is EvidenceReferenceTarget.MediaTarget)

        val hashRef = "a".repeat(64)
        val unlinked = resolveStageEvidenceReference(hashRef, listOf(doc), listOf(record))
        assertTrue(unlinked is EvidenceReferenceTarget.UnlinkedTarget)
        assertEquals(
            UiText(R.string.ver_ref_hash_label, listOf("a".repeat(12))),
            (unlinked as EvidenceReferenceTarget.UnlinkedTarget).label,
        )
    }

    @Test fun `HttpException error bodies surface server codes and messages cleanly`() {
        fun httpError(code: Int, body: String) = HttpException(
            Response.error<Any>(code, body.toResponseBody("application/json".toMediaType())),
        )

        val stepUpFailed = httpError(
            403,
            """{"error":{"code":"step_up_failed","message":"Your password did not match. Recent confirmation is required for this action."},"requestId":"r1"}""",
        )
        val details = stepUpFailed.apiErrorDetails()
        assertEquals(403, details.httpCode)
        assertEquals("step_up_failed", details.code)
        assertTrue(details.isStepUpError)
        assertEquals(
            UiText(R.string.ver_err_step_up_detail, listOf(details.serverMessage!!.trim())),
            formatApiErrorMessageText(details),
        )
        assertTrue(stepUpFailed.isStepUpFailureForTest())

        val stepUpRequired = httpError(403, """{"error":{"code":"step_up_required","message":"Recent password confirmation is required to sign a decision."}}""")
        assertTrue(stepUpRequired.apiErrorDetails().isStepUpError)

        val already = httpError(409, """{"error":{"code":"already_decided","message":"Request already has a final decision"}}""")
        assertFalse(already.apiErrorDetails().isStepUpError)
        assertEquals(
            UiText(R.string.ver_err_server_http, listOf("Request already has a final decision", 409)),
            formatApiErrorMessageText(already.apiErrorDetails()),
        )

        val notes = httpError(422, """{"error":{"code":"invalid_request","message":"a written rationale is required with every decision"}}""")
        assertEquals(
            UiText(
                R.string.ver_err_server_http,
                listOf("a written rationale is required with every decision", 422),
            ),
            formatApiErrorMessageText(notes.apiErrorDetails()),
        )

        val plainError = httpError(500, "Internal Server Error")
        assertEquals(
            UiText(R.string.ver_err_server_http, listOf("Internal Server Error", 500)),
            formatApiErrorMessageText(plainError.apiErrorDetails()),
        )

        val notFound = httpError(404, "")
        assertEquals(R.string.ver_err_not_found, formatApiErrorMessageText(notFound.apiErrorDetails()).id)
        assertEquals(
            UiText(R.string.ver_err_no_connection),
            IOException("reset").verificationErrorMessageText(),
        )
    }

    private fun Throwable.isStepUpFailureForTest(): Boolean = apiErrorDetails().isStepUpError
}
