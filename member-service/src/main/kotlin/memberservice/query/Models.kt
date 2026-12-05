package memberservice.query

import java.time.Instant

enum class Permission { Viewer, Editor, Admin }

enum class Pricing { Free, Advanced, Premium }

enum class SortDirection { ASC, DESC }

/** 목록 한 페이지에 필요한 멤버 자체 데이터. */
data class MemberRow(val id: String, val name: String)

/** 멤버 상세의 기본 정보. registeredAt은 멤버가 서비스에 등록한 시각이다. */
data class MemberRecord(
    val id: String,
    val name: String,
    val email: String,
    val address: String,
    val registeredAt: Instant,
)

interface MemberReadRepository {
    /** 이름과 ID로 완전히 정렬한 뒤 DB에서 size개만 읽는다. */
    fun page(direction: SortDirection, size: Int, offset: Long): List<MemberRow>

    fun find(id: String): MemberRecord?
}

/** 그룹 서비스가 돌려준 요약. totalMemberCount는 전체 인원, members는 요청한 ID의 소속만이다. */
data class GroupSummary(
    val groupId: String,
    val groupName: String,
    val totalMemberCount: Long,
    val members: List<GroupMemberPermission>,
)

data class GroupMemberPermission(val memberId: String, val permission: Permission)

/** 그룹 서비스의 상세. joinedAt은 그 멤버가 그룹에 가입한 시각이다. */
data class GroupMembership(
    val memberId: String,
    val groupId: String,
    val groupName: String,
    val joinedAt: Instant,
    val pricing: Pricing,
    val permission: Permission,
)

interface GroupClient {
    /** 요청한 ID 목록을 한 번의 HTTP 호출로 보낸다. 통신과 계약 실패는 QueryFailure로 던진다. */
    fun summaries(memberIds: List<String>): List<GroupSummary>

    /** 소속이 없다는 그룹 404는 GroupMembershipMissing으로 던진다. */
    fun membership(memberId: String): GroupMembership
}

data class MemberSummary(val id: String, val name: String, val group: String, val permission: Permission)

data class MemberDetail(val member: MemberRecord, val membership: GroupMembership)
