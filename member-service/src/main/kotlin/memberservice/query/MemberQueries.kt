package memberservice.query

import org.springframework.stereotype.Service

/**
 * 읽기 유스케이스. 자기 DB에서 먼저 페이지를 정하고, 그 ID들만 한 번에 그룹 서비스에 보낸다.
 * DB 조회와 HTTP 호출은 순서대로 일어나며 네트워크 대기 중 DB 연결을 잡지 않는다.
 */
@Service
class MemberQueries(
    private val members: MemberReadRepository,
    private val groups: GroupClient,
) {
    fun listMembers(page: Int, size: Int, direction: SortDirection): List<MemberSummary> {
        val rows = members.page(direction, size, page.toLong() * size)
        if (rows.isEmpty()) return emptyList()

        val permissionByMember = HashMap<String, Pair<GroupSummary, Permission>>()
        for (group in groups.summaries(rows.map { it.id })) {
            for (member in group.members) {
                permissionByMember[member.memberId] = group to member.permission
            }
        }
        return rows.map { row ->
            val (group, permission) = permissionByMember[row.id]
                ?: throw GroupDataInconsistent("member present in member store but absent from group summary")
            MemberSummary(row.id, row.name, group.groupName, permission)
        }
    }

    fun getMember(id: String): MemberDetail {
        val member = members.find(id) ?: throw MemberNotFound()
        val membership = try {
            groups.membership(id)
        } catch (missing: GroupMembershipMissing) {
            throw GroupDataInconsistent("member present in member store but group reports no membership")
        }
        if (membership.memberId != id) throw GroupBadResponse("group detail answered for a different member")
        return MemberDetail(member, membership)
    }
}
