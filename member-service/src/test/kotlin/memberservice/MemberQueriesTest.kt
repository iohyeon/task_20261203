package memberservice

import memberservice.query.GroupClient
import memberservice.query.GroupDataInconsistent
import memberservice.query.GroupMemberPermission
import memberservice.query.GroupMembership
import memberservice.query.GroupMembershipMissing
import memberservice.query.GroupSummary
import memberservice.query.MemberNotFound
import memberservice.query.MemberQueries
import memberservice.query.MemberReadRepository
import memberservice.query.MemberRecord
import memberservice.query.MemberRow
import memberservice.query.Permission
import memberservice.query.Pricing
import memberservice.query.SortDirection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

/** T02, T07: 조합 유스케이스. 그룹 호출 횟수와 전달 ID, 순서 복원, 누락 정책을 대역으로 확인한다. SQL과 JSON은 다른 테스트가 맡는다. */
class MemberQueriesTest {

    private class InMemoryMembers(private val rows: List<MemberRecord>) : MemberReadRepository {
        val pageCalls = mutableListOf<Triple<SortDirection, Int, Long>>()

        override fun page(direction: SortDirection, size: Int, offset: Long): List<MemberRow> {
            pageCalls += Triple(direction, size, offset)
            val sorted = rows.sortedWith(compareBy<MemberRecord> { it.name }.thenBy { it.id })
                .let { if (direction == SortDirection.DESC) it.reversed() else it }
            if (offset >= sorted.size) return emptyList()
            return sorted.drop(offset.toInt()).take(size).map { MemberRow(it.id, it.name) }
        }

        override fun find(id: String): MemberRecord? = rows.find { it.id == id }
    }

    private class ScriptedGroups(
        private val summaries: List<GroupSummary> = emptyList(),
        private val membership: GroupMembership? = null,
    ) : GroupClient {
        val summaryCalls = mutableListOf<List<String>>()
        val membershipCalls = mutableListOf<String>()

        override fun summaries(memberIds: List<String>): List<GroupSummary> {
            summaryCalls += memberIds
            return summaries
        }

        override fun membership(memberId: String): GroupMembership {
            membershipCalls += memberId
            return membership ?: throw GroupMembershipMissing()
        }
    }

    private val registered = Instant.parse("2026-08-15T13:00:00Z")
    private val members = InMemoryMembers(
        listOf(
            MemberRecord("m001", "Alex", "alex@example.invalid", "Seoul", registered),
            MemberRecord("m002", "Alex", "alex2@example.invalid", "Seoul", registered),
            MemberRecord("m003", "Jamie", "jamie@example.invalid", "Seoul", registered),
            MemberRecord("m004", "Morgan", "morgan@example.invalid", "Seoul", registered),
        ),
    )

    @Test
    fun `a page calls the group service once with exactly the page ids and keeps member order`() {
        val groups = ScriptedGroups(
            summaries = listOf(
                GroupSummary("g002", "Review", 1, listOf(GroupMemberPermission("m003", Permission.Admin))),
                GroupSummary("g001", "Design", 3, listOf(GroupMemberPermission("m002", Permission.Viewer), GroupMemberPermission("m001", Permission.Editor))),
            ),
        )
        val result = MemberQueries(members, groups).listMembers(page = 0, size = 3, direction = SortDirection.ASC)

        assertEquals(listOf(listOf("m001", "m002", "m003")), groups.summaryCalls)
        assertEquals(listOf("m001", "m002", "m003"), result.map { it.id })
        assertEquals(listOf("Design", "Design", "Review"), result.map { it.group })
        assertEquals(listOf(Permission.Editor, Permission.Viewer, Permission.Admin), result.map { it.permission })
        assertEquals(listOf(Triple(SortDirection.ASC, 3, 0L)), members.pageCalls)
    }

    @Test
    fun `an empty page never calls the group service`() {
        val groups = ScriptedGroups()
        val result = MemberQueries(members, groups).listMembers(page = 7, size = 2, direction = SortDirection.DESC)
        assertTrue(result.isEmpty())
        assertTrue(groups.summaryCalls.isEmpty())
        assertEquals(listOf(Triple(SortDirection.DESC, 2, 14L)), members.pageCalls)
    }

    @Test
    fun `the offset is computed without integer overflow`() {
        MemberQueries(members, ScriptedGroups()).listMembers(page = Int.MAX_VALUE, size = 50, direction = SortDirection.ASC)
        assertEquals(Int.MAX_VALUE.toLong() * 50, members.pageCalls.single().third)
    }

    @Test
    fun `a member missing from the group summary fails the whole page as inconsistent data`() {
        val groups = ScriptedGroups(
            summaries = listOf(GroupSummary("g001", "Design", 3, listOf(GroupMemberPermission("m001", Permission.Editor)))),
        )
        assertThrows<GroupDataInconsistent> {
            MemberQueries(members, groups).listMembers(page = 0, size = 2, direction = SortDirection.ASC)
        }
    }

    @Test
    fun `detail combines own record with the group membership and keeps the two instants apart`() {
        val joined = Instant.parse("2026-08-16T09:30:00Z")
        val groups = ScriptedGroups(membership = GroupMembership("m001", "g001", "Design", joined, Pricing.Premium, Permission.Editor))
        val detail = MemberQueries(members, groups).getMember("m001")

        assertEquals(listOf("m001"), groups.membershipCalls)
        assertEquals("alex@example.invalid", detail.member.email)
        assertEquals("Design", detail.membership.groupName)
        assertEquals(registered, detail.member.registeredAt)
        assertEquals(joined, detail.membership.joinedAt)
        assertNotEquals(detail.member.registeredAt, detail.membership.joinedAt)
    }

    @Test
    fun `an unknown member is not found and the group service is not called`() {
        val groups = ScriptedGroups()
        assertThrows<MemberNotFound> { MemberQueries(members, groups).getMember("m999") }
        assertTrue(groups.membershipCalls.isEmpty())
    }

    @Test
    fun `an existing member without a membership is inconsistent data, not not-found`() {
        val groups = ScriptedGroups(membership = null)
        assertThrows<GroupDataInconsistent> { MemberQueries(members, groups).getMember("m004") }
        assertEquals(listOf("m004"), groups.membershipCalls)
    }
}
