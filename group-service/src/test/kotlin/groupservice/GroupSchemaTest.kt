package groupservice

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.SQLException

/** T04, T11: 실제 PostgreSQL 17.12에서 Flyway가 만든 스키마가 ERD의 키, 제약, 인덱스와 같은지 확인한다. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class GroupSchemaTest(@Autowired private val jdbc: JdbcTemplate) {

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

    private fun sqlState(block: () -> Unit): String {
        val failure = assertThrows<DataAccessException> { block() }
        val cause = generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<SQLException>().first()
        return cause.sqlState
    }

    @Test
    fun `group store owns only group tables`() {
        val tables = jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY table_name",
            String::class.java,
        )
        assertEquals(listOf("flyway_schema_history", "group_memberships", "member_groups"), tables)
        assertFalse(tables.contains("members"))
        val collation = jdbc.queryForObject("SELECT datcollate FROM pg_database WHERE datname = current_database()", String::class.java)
        assertEquals("C", collation)
        assertEquals("PostgreSQL 17.12", jdbc.queryForObject("SELECT version()", String::class.java)!!.substringBefore(" ("))
    }

    @Test
    fun `constraints and index match the ERD`() {
        val constraints = jdbc.queryForList(
            """
            SELECT tc.constraint_name, tc.constraint_type, tc.table_name
            FROM information_schema.table_constraints tc
            WHERE tc.table_schema = 'public' AND tc.constraint_type IN ('PRIMARY KEY','FOREIGN KEY','CHECK')
              AND tc.constraint_name NOT LIKE '%not_null%'
            ORDER BY tc.constraint_name
            """.trimIndent(),
        ).map { Triple(it["constraint_name"], it["constraint_type"], it["table_name"]) }
        assertTrue(Triple("member_groups_pkey", "PRIMARY KEY", "member_groups") in constraints)
        assertTrue(Triple("group_memberships_pkey", "PRIMARY KEY", "group_memberships") in constraints)
        assertTrue(Triple("fk_group_memberships_group", "FOREIGN KEY", "group_memberships") in constraints)
        assertTrue(Triple("ck_member_groups_pricing", "CHECK", "member_groups") in constraints)
        assertTrue(Triple("ck_group_memberships_permission", "CHECK", "group_memberships") in constraints)

        val pk = jdbc.queryForList(
            "SELECT column_name FROM information_schema.key_column_usage WHERE constraint_name = 'group_memberships_pkey'",
            String::class.java,
        )
        assertEquals(listOf("member_id"), pk)
        val index = jdbc.queryForObject(
            "SELECT indexdef FROM pg_indexes WHERE indexname = 'idx_group_memberships_group_id'",
            String::class.java,
        )
        assertEquals("CREATE INDEX idx_group_memberships_group_id ON public.group_memberships USING btree (group_id)", index)
    }

    @Test
    fun `a member cannot belong to two groups`() {
        val state = sqlState {
            jdbc.update(
                "INSERT INTO group_memberships (member_id, group_id, permission, joined_at) VALUES ('m001', 'g002', 'Viewer', now())",
            )
        }
        assertEquals("23505", state)
    }

    @Test
    fun `a membership must reference an existing group`() {
        val state = sqlState {
            jdbc.update(
                "INSERT INTO group_memberships (member_id, group_id, permission, joined_at) VALUES ('m900', 'g999', 'Viewer', now())",
            )
        }
        assertEquals("23503", state)
    }

    @Test
    fun `undefined permission and pricing are rejected`() {
        assertEquals("23514", sqlState {
            jdbc.update(
                "INSERT INTO group_memberships (member_id, group_id, permission, joined_at) VALUES ('m901', 'g001', 'Owner', now())",
            )
        })
        assertEquals("23514", sqlState {
            jdbc.update("INSERT INTO member_groups (id, name, pricing) VALUES ('g900', 'Bad', 'Gold')")
        })
    }

    @Test
    fun `demo seed is idempotent`() {
        val before = jdbc.queryForObject("SELECT count(*) FROM group_memberships", Long::class.java)
        jdbc.execute(
            javaClass.getResource("/db/demo/R__group_demo.sql")!!.readText(),
        )
        val after = jdbc.queryForObject("SELECT count(*) FROM group_memberships", Long::class.java)
        assertEquals(before, after)
        assertEquals(5L, after)
    }
}
