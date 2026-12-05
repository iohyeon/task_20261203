package memberservice

import com.zaxxer.hikari.HikariDataSource
import io.micrometer.core.instrument.MeterRegistry
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import javax.sql.DataSource

/** T02, T03, T07, T10: 실제 멤버 DB, 실제 RestClient, 가짜 그룹 서버로 공개 계약을 확인한다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class MemberApiTest(
    @Autowired private val dataSource: DataSource,
    @Autowired private val meterRegistry: MeterRegistry,
) {

    @LocalServerPort
    private var port: Int = 0

    companion object {
        @Container
        @JvmStatic
        val postgres = memberPostgres()

        @JvmStatic
        val groupServer = FakeGroupServer()

        @DynamicPropertySource
        @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
            registry.add("group.base-url") { groupServer.baseUrl }
        }

        @AfterAll
        @JvmStatic
        fun shutdown() = groupServer.close()
    }

    @BeforeEach
    fun reset() {
        groupServer.script = null
        groupServer.onRequest = null
        groupServer.requests.clear()
    }

    @Test
    fun `list sorts by name and id and asks the group service once per page`() {
        expectJson(
            get(port, "/api/members?page=0&size=2&sort=asc"),
            """{"members":[{"id":"m001","name":"Alex","group":"Design","permission":"Editor"},{"id":"m002","name":"Alex","group":"Design","permission":"Viewer"}]}""",
        )
        assertEquals(listOf("/api/groups/summary?memberIds=m001&memberIds=m002"), groupServer.requests)

        groupServer.requests.clear()
        val desc = get(port, "/api/members?page=0&size=2&sort=DESC")
        assertEquals(listOf("m005", "m004"), desc.node.get("members").values().map { it.get("id").asString() })
        assertEquals(listOf("/api/groups/summary?memberIds=m005&memberIds=m004"), groupServer.requests)

        val defaults = get(port, "/api/members")
        assertEquals(5, defaults.node.get("members").size())
    }

    @Test
    fun `an empty page is 200 and never reaches the group service`() {
        expectJson(get(port, "/api/members?page=10&size=2"), """{"members":[]}""")
        assertTrue(groupServer.requests.isEmpty())
    }

    @Test
    fun `list input outside the contract is 400`() {
        listOf(
            "page=-1", "page=99999999999", "page=", "page=1.5", "size=0", "size=51", "size=abc",
            "sort=email", "sort=name,asc", "sort=", "page=0&page=1", "size=2&size=3", "sortBy=name", "foo=1",
        ).forEach { query ->
            expectProblem(get(port, "/api/members?$query"), 400, "INVALID_REQUEST")
        }
        assertTrue(groupServer.requests.isEmpty())
    }

    @Test
    fun `detail combines own data with the group membership and keeps both instants`() {
        expectJson(
            get(port, "/api/member?id=m001"),
            """{"id":"m001","name":"Alex","email":"alex@example.invalid","address":"Seoul, Demo Street","registeredDate":"2026-08-15 13:00",""" +
                """"group":{"id":"g001","name":"Design","registeredDate":"2026-08-16 09:30","pricing":"Premium","permission":"Editor"}}""",
        )
        assertEquals(listOf("/api/group?memberId=m001"), groupServer.requests)
    }

    @Test
    fun `outbound group timing is counted by route without tagging member ids`() {
        fun detailCalls() = meterRegistry.find("http.client.requests")
            .tag("uri", "/api/group").tag("status", "200").timers().sumOf { it.count() }

        val before = detailCalls()
        assertEquals(200, get(port, "/api/member?id=m001").status)
        assertEquals(listOf("/api/group?memberId=m001"), groupServer.requests)
        assertEquals(before + 1, detailCalls())
        assertTrue(
            meterRegistry.find("http.client.requests").meters().flatMap { it.id.tags }
                .none { it.value.contains("m001") },
        )
    }

    @Test
    fun `detail input outside the contract is 400 and an unknown member is 404 without a group call`() {
        listOf("", "id=", "id=m001&id=m002", "id=" + "a".repeat(65), "id=m%2001", "id=m.01", "memberId=m001", "id=m001&x=1").forEach { query ->
            expectProblem(get(port, "/api/member?$query"), 400, "INVALID_REQUEST")
        }
        expectProblem(get(port, "/api/member?id=unknown"), 404, "MEMBER_NOT_FOUND")
        assertTrue(groupServer.requests.isEmpty())
    }

    @Test
    fun `group failures map to the public codes`() {
        groupServer.respond(404, FakeGroupServer.problem(404, "Not Found", "GROUP_MEMBERSHIP_NOT_FOUND"))
        expectProblem(get(port, "/api/member?id=m001"), 502, "GROUP_DATA_INCONSISTENT")

        groupServer.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m001","permission":"Editor"}]}]}""")
        expectProblem(get(port, "/api/members?page=0&size=2"), 502, "GROUP_DATA_INCONSISTENT")

        groupServer.respond(200, """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m001","permission":"Boss"},{"memberId":"m002","permission":"Viewer"}]}]}""")
        expectProblem(get(port, "/api/members?page=0&size=2"), 502, "GROUP_BAD_RESPONSE")

        groupServer.respond(500, FakeGroupServer.problem(500, "Internal Server Error", "INTERNAL_ERROR"))
        expectProblem(get(port, "/api/member?id=m001"), 502, "GROUP_BAD_RESPONSE")

        groupServer.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"))
        expectProblem(get(port, "/api/member?id=m001"), 503, "GROUP_UNAVAILABLE")
        expectProblem(get(port, "/api/members?page=0&size=2"), 503, "GROUP_UNAVAILABLE")

        groupServer.delayHeaders(1500)
        expectProblem(get(port, "/api/members?page=0&size=1"), 504, "GROUP_TIMEOUT")
    }

    @Test
    fun `no member store connection is held while waiting for the group service`() {
        val pool = (dataSource as HikariDataSource).hikariPoolMXBean
        var activeDuringGroupCall = -1
        groupServer.onRequest = { activeDuringGroupCall = pool.activeConnections }
        expectJson(get(port, "/api/members?page=0&size=1"), """{"members":[{"id":"m001","name":"Alex","group":"Design","permission":"Editor"}]}""")
        assertEquals(0, activeDuringGroupCall)
    }

    @Test
    fun `problem responses do not leak upstream bodies or input`() {
        groupServer.respond(500, """{"secret":"upstream-stack-trace"}""")
        val problem = get(port, "/api/member?id=m001")
        assertEquals(502, problem.status)
        assertTrue(!problem.body.contains("upstream"))
        val invalid = get(port, "/api/member?id=" + "q".repeat(65))
        assertTrue(!invalid.body.contains("qqqq"))
    }

    @Test
    fun `openapi does not pin the public host port and real responses satisfy its response schemas`() {
        val spec = get(port, "/openapi.json")
        val servers = spec.node.get("servers").values().map { it.get("url").asString() }
        assertTrue(servers.none { it.contains(":8080") }, "servers must not hard-code the default port: $servers")
        assertTrue(servers.all { it.startsWith("/") }, "servers must be relative to the document location: $servers")

        val schema = OpenApiSchema(spec.node)
        schema.check(get(port, "/api/members?page=0&size=2&sort=asc"), "/api/members", 200)
        schema.check(get(port, "/api/members?page=10&size=2"), "/api/members", 200)
        schema.check(get(port, "/api/member?id=m001"), "/api/member", 200)
        schema.check(get(port, "/api/members?size=0"), "/api/members", 400)
        schema.check(get(port, "/api/member?id=unknown"), "/api/member", 404)
        groupServer.respond(404, FakeGroupServer.problem(404, "Not Found", "GROUP_MEMBERSHIP_NOT_FOUND"))
        schema.check(get(port, "/api/member?id=m001"), "/api/member", 502)
        groupServer.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"))
        schema.check(get(port, "/api/members?page=0&size=1"), "/api/members", 503)
        groupServer.delayHeaders(1500)
        schema.check(get(port, "/api/member?id=m001"), "/api/member", 504)
    }

    @Test
    fun `openapi and readiness belong to this service only`() {
        val spec = get(port, "/openapi.json")
        assertEquals(200, spec.status)
        assertEquals(setOf("/api/members", "/api/member"), spec.node.get("paths").propertyNames().asSequence().toSet())
        groupServer.respond(503, FakeGroupServer.problem(503, "Service Unavailable", "DATA_STORE_UNAVAILABLE"))
        val readiness = get(port, "/actuator/health/readiness")
        assertEquals(200, readiness.status)
        assertEquals("UP", readiness.node.get("status").asString())
    }
}
