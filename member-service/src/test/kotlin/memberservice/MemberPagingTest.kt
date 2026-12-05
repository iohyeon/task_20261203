package memberservice

import memberservice.query.MemberReadRepository
import memberservice.query.SortDirection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant

/** T01, T11: 실제 멤버 DB에서 이름과 ID 정렬, 페이지 경계, 빈 결과를 확인한다. JVM에서 다시 자르지 않는다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = ["group.base-url=http://127.0.0.1:1"])
@ActiveProfiles("test")
class MemberPagingTest(
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val repository: MemberReadRepository,
) {
    companion object {
        @Container
        @JvmStatic
        val postgres = memberPostgres()

        @DynamicPropertySource
        @JvmStatic
        fun datasource(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
        }
    }

    @BeforeEach
    fun fixture() {
        jdbc.update("DELETE FROM members")
        listOf("m10" to "Alex", "m02" to "Alex", "m03" to "Bea", "m01" to "Cal", "m04" to "Alex").forEach { (id, name) ->
            jdbc.update(
                "INSERT INTO members (id, name, email, address, registered_at) VALUES (?, ?, ?, ?, ?)",
                id, name, "$id@example.invalid", "Demo", java.sql.Timestamp.from(Instant.parse("2026-08-15T13:00:00Z")),
            )
        }
    }

    @Test
    fun `member store owns only the members table with the name and id index`() {
        val tables = jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY table_name",
            String::class.java,
        )
        assertEquals(listOf("flyway_schema_history", "members"), tables)
        assertEquals(
            "CREATE INDEX idx_members_name_id ON public.members USING btree (name, id)",
            jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_members_name_id'", String::class.java),
        )
        assertEquals("C", jdbc.queryForObject("SELECT datcollate FROM pg_database WHERE datname = current_database()", String::class.java))
    }

    @Test
    fun `ascending orders by name then id and descending reverses both`() {
        assertEquals(listOf("m02", "m04", "m10", "m03", "m01"), repository.page(SortDirection.ASC, 50, 0).map { it.id })
        assertEquals(listOf("m01", "m03", "m10", "m04", "m02"), repository.page(SortDirection.DESC, 50, 0).map { it.id })
    }

    @Test
    fun `page boundaries split same names deterministically`() {
        assertEquals(listOf("m02"), repository.page(SortDirection.ASC, 1, 0).map { it.id })
        assertEquals(listOf("m04"), repository.page(SortDirection.ASC, 1, 1).map { it.id })
        assertEquals(listOf("m10"), repository.page(SortDirection.ASC, 1, 2).map { it.id })
        assertEquals(listOf("m10", "m03"), repository.page(SortDirection.ASC, 2, 2).map { it.id })
        assertEquals(listOf("m01"), repository.page(SortDirection.ASC, 2, 4).map { it.id })
        assertEquals(emptyList<String>(), repository.page(SortDirection.ASC, 2, 6).map { it.id })
        assertEquals(emptyList<String>(), repository.page(SortDirection.DESC, 50, 107374182350L).map { it.id })
    }

    @Test
    fun `empty store yields an empty page and a missing member yields null`() {
        jdbc.update("DELETE FROM members")
        assertEquals(emptyList<String>(), repository.page(SortDirection.ASC, 20, 0).map { it.id })
        assertNull(repository.find("m01"))
    }

    @Test
    fun `detail reads the member registration instant`() {
        val record = repository.find("m03")!!
        assertEquals("Bea", record.name)
        assertEquals("m03@example.invalid", record.email)
        assertEquals(Instant.parse("2026-08-15T13:00:00Z"), record.registeredAt)
    }
}
