package groupservice.api

import groupservice.query.GroupQueries
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class GroupController(private val queries: GroupQueries) {

    @GetMapping("/api/groups/summary")
    fun summaries(@RequestParam params: MultiValueMap<String, String>): GroupSummariesResponse {
        val memberIds = QueryParameters(params, setOf("memberIds")).idList("memberIds", maxSize = 50)
        return GroupSummariesResponse(queries.summaries(memberIds).map(GroupSummaryResponse::from))
    }

    @GetMapping("/api/group")
    fun detail(@RequestParam params: MultiValueMap<String, String>): GroupDetailResponse {
        val memberId = QueryParameters(params, setOf("memberId")).requiredId("memberId")
        return GroupDetailResponse.from(queries.membership(memberId))
    }
}
