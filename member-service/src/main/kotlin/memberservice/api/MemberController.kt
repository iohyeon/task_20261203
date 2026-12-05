package memberservice.api

import memberservice.query.MemberQueries
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class MemberController(private val queries: MemberQueries) {

    @GetMapping("/api/members")
    fun list(@RequestParam params: MultiValueMap<String, String>): MemberPageResponse {
        val query = QueryParameters(params, setOf("page", "size", "sort"))
        val page = query.int("page", default = 0, min = 0, max = Int.MAX_VALUE)
        val size = query.int("size", default = 20, min = 1, max = 50)
        val direction = query.sort("sort")
        return MemberPageResponse(queries.listMembers(page, size, direction).map(MemberSummaryResponse::from))
    }

    @GetMapping("/api/member")
    fun detail(@RequestParam params: MultiValueMap<String, String>): MemberDetailResponse {
        val id = QueryParameters(params, setOf("id")).requiredId("id")
        return MemberDetailResponse.from(queries.getMember(id))
    }
}
