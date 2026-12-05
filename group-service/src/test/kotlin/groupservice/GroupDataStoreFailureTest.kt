package groupservice

import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

/** 자체 저장소 장애: SQL 결함은 500, 연결 불가는 503으로 구분한다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class GroupDataStoreFailureTest(@Autowired private val jdbc: JdbcTemplate) {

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
    @Order(1)
    fun `a broken schema is an internal error, not an unavailable store`() {
        jdbc.execute("ALTER TABLE member_groups RENAME TO member_groups_broken")
        try {
            expectProblem(get(port, "/api/group?memberId=m001"), 500, "INTERNAL_ERROR")
            expectProblem(get(port, "/api/groups/summary?memberIds=m001"), 500, "INTERNAL_ERROR")
            OpenApiSchema(get(port, "/openapi.json").node).check(get(port, "/api/group?memberId=m001"), "/api/group", 500)
        } finally {
            jdbc.execute("ALTER TABLE member_groups_broken RENAME TO member_groups")
        }
        expectJson(
            get(port, "/api/group?memberId=m003"),
            """{"memberId":"m003","groupId":"g002","groupName":"Review","registeredDate":"2026-08-17 11:00","pricing":"Advanced","permission":"Admin"}""",
        )
    }

    @Test
    @Order(2)
    fun `a stopped store is reported as unavailable`() {
        postgres.stop()
        expectProblem(get(port, "/api/group?memberId=m001"), 503, "DATA_STORE_UNAVAILABLE")
        expectProblem(get(port, "/api/groups/summary?memberIds=m001"), 503, "DATA_STORE_UNAVAILABLE")
        OpenApiSchema(get(port, "/openapi.json").node).check(get(port, "/api/group?memberId=m001"), "/api/group", 503)
        val readiness = get(port, "/actuator/health/readiness")
        check(readiness.status == 503) { "readiness should report the lost store: ${readiness.status}" }
    }
}
