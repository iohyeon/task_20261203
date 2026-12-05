package memberservice.adapter.jdbc

import memberservice.query.MemberReadRepository
import memberservice.query.MemberRecord
import memberservice.query.MemberRow
import memberservice.query.SortDirection
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

@Repository
class JdbcMemberReadRepository(private val jdbc: NamedParameterJdbcTemplate) : MemberReadRepository {

    private val pageAscSql = readSql("sql/read/member-page-asc.sql")
    private val pageDescSql = readSql("sql/read/member-page-desc.sql")
    private val detailSql = readSql("sql/read/member-detail.sql")

    override fun page(direction: SortDirection, size: Int, offset: Long): List<MemberRow> {
        val sql = if (direction == SortDirection.ASC) pageAscSql else pageDescSql
        val params = MapSqlParameterSource().addValue("size", size).addValue("offset", offset)
        return jdbc.query(sql, params) { rs, _ -> MemberRow(rs.getString("id"), rs.getString("name")) }
    }

    override fun find(id: String): MemberRecord? =
        jdbc.query(detailSql, MapSqlParameterSource("memberId", id)) { rs, _ ->
            MemberRecord(
                id = rs.getString("id"),
                name = rs.getString("name"),
                email = rs.getString("email"),
                address = rs.getString("address"),
                registeredAt = rs.getObject("registered_at", OffsetDateTime::class.java).toInstant(),
            )
        }.singleOrNull()

    private fun readSql(path: String): String =
        ClassPathResource(path).inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
}
