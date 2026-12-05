package groupservice.query

import java.time.Instant

enum class Permission { Viewer, Editor, Admin }

enum class Pricing { Free, Advanced, Premium }

/** 요청한 멤버 가운데 이 그룹에 속한 사람과 그 권한. */
data class RequestedMember(val memberId: String, val permission: Permission)

/** totalMemberCount는 그룹 전체 인원이고 members는 요청한 ID의 소속만 담는다. */
data class GroupSummary(
    val groupId: String,
    val groupName: String,
    val totalMemberCount: Long,
    val members: List<RequestedMember>,
)

data class GroupMembership(
    val memberId: String,
    val groupId: String,
    val groupName: String,
    val joinedAt: Instant,
    val pricing: Pricing,
    val permission: Permission,
)

interface GroupReadRepository {
    /** 그룹 ID, 그 안에서 멤버 ID 오름차순. 매칭이 없는 ID는 결과에 나타나지 않는다. */
    fun summaries(memberIds: Collection<String>): List<GroupSummary>

    fun membership(memberId: String): GroupMembership?
}
