package memberservice

import memberservice.adapter.http.RestClientGroupClient
import org.springframework.web.client.RestClient
import memberservice.query.GroupBadResponse
import memberservice.query.GroupMembershipMissing
import memberservice.query.GroupTimeout
import memberservice.query.GroupUnavailable
import memberservice.query.Permission
import memberservice.query.Pricing
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.ServerSocket
import java.time.Duration
import java.time.Instant

/**
 * T08: 실제 RestClient와 로컬 가짜 그룹 서버. 테스트 전용 타임아웃(연결 200ms, 응답 400ms)을 쓰고
 * 지연은 1200ms로 두어 시간 경계에서 충분히 떨어뜨린다.
 */
class GroupHttpClientTest {

    private val server = FakeGroupServer()
    private val client = RestClientGroupClient.create(
        RestClient.builder(), server.baseUrl, Duration.ofMillis(200), Duration.ofMillis(400),
    )

    @AfterEach
    fun stop() = server.close()

    @Test
    fun `summaries are requested once as repeated memberIds and parsed into the read model`() {
        val result = client.summaries(listOf("m001", "m003"))
        assertEquals(listOf("/api/groups/summary?memberIds=m001&memberIds=m003"), server.requests)
        assertEquals(listOf("g001", "g002"), result.map { it.groupId })
        assertEquals(3L, result[0].totalMemberCount)
        assertEquals(listOf("m001"), result[0].members.map { it.memberId })
        assertEquals(Permission.Admin, result[1].members.single().permission)
    }

    @Test
    fun `membership detail is parsed with the group join instant`() {
        val membership = client.membership("m001")
        assertEquals(listOf("/api/group?memberId=m001"), server.requests)
        assertEquals("Design", membership.groupName)
        assertEquals(Pricing.Premium, membership.pricing)
        assertEquals(Permission.Editor, membership.permission)
        assertEquals(Instant.parse("2026-08-16T09:30:00Z"), membership.joinedAt)
    }

    @Test
    fun `a group 404 with the documented code is a missing membership`() {
        assertThrows<GroupMembershipMissing> { client.membership("nobody") }
    }

    @Test
    fun `connection refused is unavailable`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val refused = RestClientGroupClient.create(
            RestClient.builder(), "http://127.0.0.1:$closedPort", Duration.ofMillis(200), Duration.ofMillis(400),
        )
        assertThrows<GroupUnavailable> { refused.summaries(listOf("m001")) }
        assertThrows<GroupUnavailable> { refused.membership("m001") }
    }

    @Test
    fun `a documented store outage of the group service is unavailable`() {
        server.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"))
        assertThrows<GroupUnavailable> { client.summaries(listOf("m001")) }
        assertThrows<GroupUnavailable> { client.membership("m001") }
    }

    @Test
    fun `an undocumented 503 or any other 5xx is a bad response`() {
        server.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "SOMETHING_ELSE"))
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
        server.respond(500, FakeGroupServer.problem(500, "Internal Server Error", "INTERNAL_ERROR"))
        assertThrows<GroupBadResponse> { client.membership("m001") }
        server.respond(404, FakeGroupServer.problem(404, "Not Found", "NOT_FOUND"))
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
        assertThrows<GroupBadResponse> { client.membership("m001") }
        server.respond(404, "<html>not json</html>", "text/html")
        assertThrows<GroupBadResponse> { client.membership("m001") }
    }

    @Test
    fun `header delay beyond the read timeout is a timeout`() {
        server.delayHeaders(1200)
        val started = System.nanoTime()
        assertThrows<GroupTimeout> { client.summaries(listOf("m001")) }
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMillis in 300..1100, "took $elapsedMillis ms")
    }

    @Test
    fun `body delay beyond the read timeout is a timeout too`() {
        server.delayBody(1200)
        val started = System.nanoTime()
        assertThrows<GroupTimeout> { client.summaries(listOf("m001")) }
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMillis in 300..1100, "took $elapsedMillis ms")
    }

    @Test
    fun `a body cut off before the read timeout is unavailable, not a timeout`() {
        server.truncateBody()
        val started = System.nanoTime()
        assertThrows<GroupUnavailable> { client.summaries(listOf("m001")) }
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMillis < 400, "took $elapsedMillis ms")
    }

    @Test
    fun `a calendar date that does not exist is a bad response, not silently adjusted`() {
        server.respond(200, """{"memberId":"m001","groupId":"g001","groupName":"Design","registeredDate":"2026-02-30 10:00","pricing":"Premium","permission":"Editor"}""")
        assertThrows<GroupBadResponse> { client.membership("m001") }
        server.respond(200, """{"memberId":"m001","groupId":"g001","groupName":"Design","registeredDate":"2026-04-31 00:00","pricing":"Premium","permission":"Editor"}""")
        assertThrows<GroupBadResponse> { client.membership("m001") }
        server.respond(200, """{"memberId":"m001","groupId":"g001","groupName":"Design","registeredDate":"2026-02-28 24:00","pricing":"Premium","permission":"Editor"}""")
        assertThrows<GroupBadResponse> { client.membership("m001") }
    }

    @Test
    fun `a success body with the wrong content type is a bad response`() {
        server.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m001","permission":"Editor"}]}]}""", "text/html")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
        server.respond(200, """{"memberId":"m001","groupId":"g001","groupName":"Design","registeredDate":"2026-08-16 09:30","pricing":"Premium","permission":"Editor"}""", "text/plain")
        assertThrows<GroupBadResponse> { client.membership("m001") }
    }

    @Test
    fun `a documented error code only counts when it arrives as a problem document`() {
        server.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"), "text/html")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
        server.respond(404, FakeGroupServer.problem(404, "Not Found", "GROUP_MEMBERSHIP_NOT_FOUND"), "application/json")
        assertThrows<GroupBadResponse> { client.membership("m001") }
        server.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"), "application/problem+json; charset=utf-8")
        assertThrows<GroupUnavailable> { client.summaries(listOf("m001")) }
    }

    @Test
    fun `malformed content type is classified as a bad group response`() {
        server.respond(200, """{"groups":[]}""", "not-a-media-type")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
    }

    @Test
    fun `wildcard content type cannot stand in for a specific representation`() {
        server.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"), "application/*+json")
        assertThrows<GroupBadResponse> { client.membership("m001") }
        server.respond(200, """{"groups":[]}""", "application/*")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
    }

    @Test
    fun `a body larger than the allowed size is rejected without buffering it all`() {
        server.respondOversized(RestClientGroupClient.MAX_BODY_BYTES + 4096)
        val started = System.nanoTime()
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }
        assertTrue((System.nanoTime() - started) / 1_000_000 < 400, "oversized body should fail fast")
        server.respondOversized(RestClientGroupClient.MAX_BODY_BYTES)
        assertEquals(emptyList<memberservice.query.GroupSummary>(), client.summaries(listOf("m001")))
    }

    @Test
    fun `malformed or contract-breaking bodies are bad responses`() {
        server.respond(200, """{"groups": [""")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m001","permission":"Owner"}]}]}""")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":0,"members":[{"memberId":"m001","permission":"Editor"}]}]}""")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m009","permission":"Editor"}]}]}""")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(
            200,
            """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m001","permission":"Editor"}]},""" +
                """{"groupId":"g002","groupName":"Review","totalMemberCount":1,"members":[{"memberId":"m001","permission":"Admin"}]}]}""",
        )
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[]}]}""")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(200, "")
        assertThrows<GroupBadResponse> { client.summaries(listOf("m001")) }

        server.respond(200, """{"memberId":"m002","groupId":"g001","groupName":"Design","registeredDate":"2026-08-16 09:30","pricing":"Premium","permission":"Editor"}""")
        assertThrows<GroupBadResponse> { client.membership("m001") }

        server.respond(200, """{"memberId":"m001","groupId":"g001","groupName":"Design","registeredDate":"2026-08-16T09:30:00Z","pricing":"Premium","permission":"Editor"}""")
        assertThrows<GroupBadResponse> { client.membership("m001") }
    }
}
