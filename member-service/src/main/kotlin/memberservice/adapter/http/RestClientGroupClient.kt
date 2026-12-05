package memberservice.adapter.http

import memberservice.query.GroupClient
import memberservice.query.GroupMembership
import memberservice.query.GroupSummary
import java.time.Duration

class RestClientGroupClient private constructor() : GroupClient {

    override fun summaries(memberIds: List<String>): List<GroupSummary> = TODO("not implemented yet")

    override fun membership(memberId: String): GroupMembership = TODO("not implemented yet")

    companion object {
        fun create(baseUrl: String, connectTimeout: Duration, readTimeout: Duration): RestClientGroupClient = TODO("not implemented yet")
    }
}
