package groupservice.api

import groupservice.query.GroupMembership
import groupservice.query.GroupSummary
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private val apiTime: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC)

fun formatApiTime(instant: Instant): String = apiTime.format(instant)

data class GroupSummariesResponse(val groups: List<GroupSummaryResponse>)

data class GroupSummaryResponse(
    val groupId: String,
    val groupName: String,
    val totalMemberCount: Long,
    val members: List<RequestedMemberResponse>,
) {
    companion object {
        fun from(summary: GroupSummary) = GroupSummaryResponse(
            groupId = summary.groupId,
            groupName = summary.groupName,
            totalMemberCount = summary.totalMemberCount,
            members = summary.members.map { RequestedMemberResponse(it.memberId, it.permission.name) },
        )
    }
}

data class RequestedMemberResponse(val memberId: String, val permission: String)

data class GroupDetailResponse(
    val memberId: String,
    val groupId: String,
    val groupName: String,
    val registeredDate: String,
    val pricing: String,
    val permission: String,
) {
    companion object {
        fun from(membership: GroupMembership) = GroupDetailResponse(
            memberId = membership.memberId,
            groupId = membership.groupId,
            groupName = membership.groupName,
            registeredDate = formatApiTime(membership.joinedAt),
            pricing = membership.pricing.name,
            permission = membership.permission.name,
        )
    }
}
