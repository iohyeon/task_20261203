package memberservice.query

import org.springframework.stereotype.Service

@Service
class MemberQueries(
    private val members: MemberReadRepository,
    private val groups: GroupClient,
) {
    fun listMembers(page: Int, size: Int, direction: SortDirection): List<MemberSummary> = TODO("not implemented yet")

    fun getMember(id: String): MemberDetail = TODO("not implemented yet")
}
