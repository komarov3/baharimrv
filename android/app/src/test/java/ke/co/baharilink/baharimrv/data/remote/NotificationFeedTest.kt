package ke.co.baharilink.baharimrv.data.remote

import com.google.gson.Gson
import com.google.gson.JsonParser
import ke.co.baharilink.baharimrv.data.repository.NotificationRepository
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

/**
 * The wire contract for the in-app feed, read against the shapes `internal/api/notifications.go`
 * actually answers with: `data` is a JSON document the server marshalled into a *string*, the unread
 * count rides beside the rows, and one mark-read route answers two different bodies.
 */
class NotificationFeedTest {
    private val gson = Gson()

    private fun api(server: MockWebServer): BahariMrvApi = Retrofit.Builder()
        .baseUrl(server.url("/"))
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(BahariMrvApi::class.java)

    @Test
    fun aFeedRowKeepsItsPayloadAsTheStringTheServerWrote() {
        val page = gson.fromJson(
            """
            {"items":[{"id":"n-1","userId":"usr-7","title":"✅ Verification Approved","body":"…",
             "type":"verification_decision","data":"{\"activityId\":\"act-4\",\"decision\":\"approved\"}",
             "isRead":false,"createdAt":"2026-12-31T12:00:00Z"}],"unread":3,"limit":20}
            """.trimIndent(),
            NotificationsResponse::class.java,
        )
        assertEquals(3, page.unread)
        assertEquals(20, page.limit)
        val row = page.items.single()
        assertEquals("verification_decision", row.type)
        assertFalse(row.isRead)
        // Not an object: a nested document this client hands to the feature that owns its keys.
        assertEquals("""{"activityId":"act-4","decision":"approved"}""", row.data)
        assertEquals("2026-12-31T12:00:00Z", row.createdAt)
    }

    @Test
    fun anEmptyPayloadAndZeroCountsParseWithoutLosingTheRow() {
        val page = gson.fromJson("""{"items":[{"id":"n-2","title":"t","body":"b","type":"x","isRead":true}]}""", NotificationsResponse::class.java)
        val row = page.items.single()
        assertNull(row.data)
        assertNull(row.userId)
        assertNull(row.createdAt)
        assertTrue(row.isRead)
        assertEquals(0, page.unread)
    }

    @Test
    fun theFeedAndTheBadgeBothReadTheSameRouteWithTheLimitApplied() = runBlocking {
        val server = MockWebServer()
        try {
            val repository = NotificationRepository(api(server))
            server.enqueue(MockResponse().setBody("""{"items":[],"unread":2,"limit":50}"""))
            assertEquals(2, repository.feed(limit = 50).unread)
            val feed = server.takeRequest()
            assertEquals("GET", feed.method)
            assertEquals("/api/v1/notifications?limit=50", feed.path)

            // The badge needs the count only, so one row crosses the field connection.
            server.enqueue(MockResponse().setBody("""{"items":[{"id":"n","title":"t","body":"b","type":"x"}],"unread":2,"limit":1}"""))
            assertEquals(2, repository.unreadCount())
            assertEquals("/api/v1/notifications?limit=1", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun anOutOfRangeLimitIsClampedToTheWindowTheServerHonours() = runBlocking {
        val server = MockWebServer()
        try {
            val repository = NotificationRepository(api(server))
            repeat(3) { server.enqueue(MockResponse().setBody("""{"items":[],"unread":0,"limit":1}""")) }
            repository.feed(limit = 0)
            assertEquals("/api/v1/notifications?limit=1", server.takeRequest().path)
            repository.feed(limit = 5_000)
            assertEquals("/api/v1/notifications?limit=100", server.takeRequest().path)
            repository.feed()
            assertEquals("/api/v1/notifications?limit=20", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun markingIdsSendsIdsAndMarkingAllSendsOnlyTheAllFlag() = runBlocking {
        val server = MockWebServer()
        try {
            val repository = NotificationRepository(api(server))
            server.enqueue(MockResponse().setBody("""{"marked":["n-1"],"unread":1}"""))
            val marked = repository.markRead(listOf("n-1", "  "))
            assertEquals(listOf("n-1"), marked.marked)
            assertEquals(1, marked.unread)
            assertNull(marked.updated)
            val body = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertEquals(listOf("n-1"), body.getAsJsonArray("ids").map { it.asString })
            assertTrue(body.get("all").asBoolean.not())

            server.enqueue(MockResponse().setBody("""{"updated":4}"""))
            val all = repository.markAllRead()
            assertEquals(4, all.updated)
            assertNull(all.marked)
            val allBody = JsonParser.parseString(server.takeRequest().body.readUtf8()).asJsonObject
            assertTrue(allBody.get("all").asBoolean)
            // `ids` is dropped rather than sent empty: the server checks `all` first, and an empty
            // list would answer 422 ids_required on a client that meant no such thing.
            assertTrue(allBody.get("ids") == null)
        } finally {
            server.shutdown()
        }
    }

    /** A mark-read with nothing to mark is refused before the network, so the 422 never happens. */
    @Test
    fun anEmptyIdListNeverReachesTheServer() = runBlocking {
        val server = MockWebServer()
        try {
            val repository = NotificationRepository(api(server))
            val failure = runCatching { repository.markRead(listOf("", "  ")) }.exceptionOrNull()
            assertTrue(failure is Exception)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
