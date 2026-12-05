package groupservice.adapter.jdbc

import groupservice.query.GroupMembership
import groupservice.query.GroupReadRepository
import groupservice.query.GroupSummary
import groupservice.query.Permission
import groupservice.query.Pricing
import groupservice.query.RequestedMember
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.OffsetDateTime

@Repository
class JdbcGroupReadRepository(private val jdbc: NamedParameterJdbcTemplate) : GroupReadRepository {

    private val summarySql = readSql("sql/read/group-summary.sql")
    private val detailSql = readSql("sql/read/group-detail.sql")

    override fun summaries(memberIds: Collection<String>): List<GroupSummary> {
        if (memberIds.isEmpty()) return emptyList()
        val rows = jdbc.query(summarySql, MapSqlParameterSource("memberIds", memberIds)) { rs, _ -> SummaryRow.from(rs) }
        return rows.groupBy { it.groupId }.map { (groupId, groupRows) ->
            GroupSummary(
                groupId = groupId,
                groupName = groupRows.first().groupName,
                totalMemberCount = groupRows.first().totalMemberCount,
                members = groupRows.map { RequestedMember(it.memberId, it.permission) },
            )
        }
    }

    override fun membership(memberId: String): GroupMembership? =
        jdbc.query(detailSql, MapSqlParameterSource("memberId", memberId)) { rs, _ ->
            GroupMembership(
                memberId = rs.getString("member_id"),
                groupId = rs.getString("group_id"),
                groupName = rs.getString("group_name"),
                joinedAt = rs.getObject("registered_date", OffsetDateTime::class.java).toInstant(),
                pricing = Pricing.valueOf(rs.getString("pricing")),
                permission = Permission.valueOf(rs.getString("permission")),
            )
        }.singleOrNull()

    private data class SummaryRow(
        val groupId: String,
        val groupName: String,
        val totalMemberCount: Long,
        val memberId: String,
        val permission: Permission,
    ) {
        companion object {
            fun from(rs: ResultSet) = SummaryRow(
                groupId = rs.getString("group_id"),
                groupName = rs.getString("group_name"),
                totalMemberCount = rs.getLong("total_member_count"),
                memberId = rs.getString("member_id"),
                permission = Permission.valueOf(rs.getString("permission")),
            )
        }
    }

    private fun readSql(path: String): String =
        ClassPathResource(path).inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
}
