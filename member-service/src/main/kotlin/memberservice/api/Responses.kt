package memberservice.api

import memberservice.query.MemberDetail
import memberservice.query.MemberSummary
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val apiTime: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC)

fun formatApiTime(instant: Instant): String = apiTime.format(instant)

data class MemberPageResponse(val members: List<MemberSummaryResponse>)

data class MemberSummaryResponse(val id: String, val name: String, val group: String, val permission: String) {
    companion object {
        fun from(summary: MemberSummary) = MemberSummaryResponse(summary.id, summary.name, summary.group, summary.permission.name)
    }
}

data class MemberDetailResponse(
    val id: String,
    val name: String,
    val email: String,
    val address: String,
    val registeredDate: String,
    val group: MemberGroupResponse,
) {
    companion object {
        fun from(detail: MemberDetail) = MemberDetailResponse(
            id = detail.member.id,
            name = detail.member.name,
            email = detail.member.email,
            address = detail.member.address,
            registeredDate = formatApiTime(detail.member.registeredAt),
            group = MemberGroupResponse(
                id = detail.membership.groupId,
                name = detail.membership.groupName,
                registeredDate = formatApiTime(detail.membership.joinedAt),
                pricing = detail.membership.pricing.name,
                permission = detail.membership.permission.name,
            ),
        )
    }
}

/** registeredDate는 이 멤버가 그룹에 가입한 시각이다. 멤버 자체의 등록 시각과 다른 사건이다. */
data class MemberGroupResponse(
    val id: String,
    val name: String,
    val registeredDate: String,
    val pricing: String,
    val permission: String,
)
