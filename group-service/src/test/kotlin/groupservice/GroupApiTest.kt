package groupservice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

/** T03(그룹 입력), T05, T06, T10: 실제 그룹 DB와 HTTP로 내부 계약을 확인한다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class GroupApiTest {

    @LocalServerPort
    private var port: Int = 0

    companion object {
        @Container
        @JvmStatic
        val postgres = groupPostgres()

        @DynamicPropertySource
        @JvmStatic
        fun datasource(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
        }
    }

    @Test
    fun `summary counts the whole group but lists only requested members`() {
        expectJson(
            get(port, "/api/groups/summary?memberIds=m001&memberIds=m003"),
            """
            {"groups":[
              {"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m001","permission":"Editor"}]},
              {"groupId":"g002","groupName":"Review","totalMemberCount":1,"members":[{"memberId":"m003","permission":"Admin"}]}
            ]}
            """,
        )
    }

    @Test
    fun `summary orders groups by id and members by id regardless of request order`() {
        expectJson(
            get(port, "/api/groups/summary?memberIds=m005&memberIds=m004&memberIds=m001"),
            """
            {"groups":[
              {"groupId":"g001","groupName":"Design","totalMemberCount":3,
               "members":[{"memberId":"m001","permission":"Editor"},{"memberId":"m004","permission":"Viewer"}]},
              {"groupId":"g003","groupName":"Sandbox","totalMemberCount":1,"members":[{"memberId":"m005","permission":"Editor"}]}
            ]}
            """,
        )
    }

    @Test
    fun `duplicate ids are looked up once and unmatched ids are dropped`() {
        expectJson(
            get(port, "/api/groups/summary?memberIds=m002&memberIds=m002&memberIds=nobody"),
            """{"groups":[{"groupId":"g001","groupName":"Design","totalMemberCount":3,"members":[{"memberId":"m002","permission":"Viewer"}]}]}""",
        )
        expectJson(get(port, "/api/groups/summary?memberIds=nobody&memberIds=ghost"), """{"groups":[]}""")
    }

    @Test
    fun `summary rejects empty, oversized, malformed and unknown input`() {
        expectProblem(get(port, "/api/groups/summary"), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/groups/summary?memberIds="), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/groups/summary?memberIds=m001,m003"), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/groups/summary?memberIds=" + "x".repeat(65)), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/groups/summary?memberIds=m001&page=0"), 400, "INVALID_REQUEST")
        val fiftyOne = (1..51).joinToString("&") { "memberIds=m%03d".format(it) }
        expectProblem(get(port, "/api/groups/summary?$fiftyOne"), 400, "INVALID_REQUEST")
        val fifty = (1..50).joinToString("&") { "memberIds=m%03d".format(it) }
        assertEquals(200, get(port, "/api/groups/summary?$fifty").status)
    }

    @Test
    fun `detail returns the membership of one member`() {
        expectJson(
            get(port, "/api/group?memberId=m001"),
            """{"memberId":"m001","groupId":"g001","groupName":"Design","registeredDate":"2026-08-16 09:30","pricing":"Premium","permission":"Editor"}""",
        )
        expectJson(
            get(port, "/api/group?memberId=m002"),
            """{"memberId":"m002","groupId":"g001","groupName":"Design","registeredDate":"2026-08-17 10:00","pricing":"Premium","permission":"Viewer"}""",
        )
    }

    @Test
    fun `detail without a membership is a group 404`() {
        expectProblem(get(port, "/api/group?memberId=unknown"), 404, "GROUP_MEMBERSHIP_NOT_FOUND")
        expectProblem(get(port, "/api/group"), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/group?memberId="), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/group?memberId=m001&memberId=m002"), 400, "INVALID_REQUEST")
        expectProblem(get(port, "/api/group?memberId=m%2001"), 400, "INVALID_REQUEST")
    }

    @Test
    fun `problem responses never echo input or internals`() {
        val problem = get(port, "/api/group?memberId=" + "z".repeat(65))
        assertEquals(400, problem.status)
        assertTrue(!problem.body.contains("zzzz"))
        assertTrue(!problem.body.contains("Exception"))
    }

    @Test
    fun `openapi document is served by this service only`() {
        val spec = get(port, "/openapi.json")
        assertEquals(200, spec.status)
        val paths = spec.node.get("paths").propertyNames().asSequence().toSet()
        assertEquals(setOf("/api/groups/summary", "/api/group"), paths)
    }

    @Test
    fun `real responses satisfy the response schemas of the served openapi document`() {
        val schema = OpenApiSchema(get(port, "/openapi.json").node)
        schema.check(get(port, "/api/groups/summary?memberIds=m001&memberIds=m003"), "/api/groups/summary", 200)
        schema.check(get(port, "/api/groups/summary?memberIds=nobody"), "/api/groups/summary", 200)
        schema.check(get(port, "/api/group?memberId=m002"), "/api/group", 200)
        schema.check(get(port, "/api/group?memberId=unknown"), "/api/group", 404)
        schema.check(get(port, "/api/groups/summary"), "/api/groups/summary", 400)
        schema.check(get(port, "/api/group?memberId="), "/api/group", 400)
    }

    @Test
    fun `readiness does not depend on anything but the own store`() {
        val health = get(port, "/actuator/health/readiness")
        assertEquals(200, health.status)
        assertEquals("UP", health.node.get("status").asString())
    }
}
