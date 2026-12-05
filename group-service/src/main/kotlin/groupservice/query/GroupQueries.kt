package groupservice.query

import org.springframework.stereotype.Service

@Service
class GroupQueries(private val repository: GroupReadRepository) {

    fun summaries(memberIds: List<String>): List<GroupSummary> = repository.summaries(memberIds.distinct())

    fun membership(memberId: String): GroupMembership =
        repository.membership(memberId) ?: throw GroupMembershipNotFound()
}
