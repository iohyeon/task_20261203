package memberservice.query

sealed class QueryFailure(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class InvalidRequest(message: String) : QueryFailure(message)

class MemberNotFound : QueryFailure("member not found")

/** 멤버는 있는데 그룹 쪽에 소속이 없다. 공개 API에서는 502 GROUP_DATA_INCONSISTENT다. */
class GroupDataInconsistent(message: String) : QueryFailure(message)

/** 그룹 상세 API가 정의된 404 GROUP_MEMBERSHIP_NOT_FOUND를 돌려줬다. 어댑터 내부 신호다. */
class GroupMembershipMissing : QueryFailure("group reported no membership")

class GroupBadResponse(message: String, cause: Throwable? = null) : QueryFailure(message, cause)

class GroupUnavailable(message: String, cause: Throwable? = null) : QueryFailure(message, cause)

class GroupTimeout(message: String, cause: Throwable? = null) : QueryFailure(message, cause)
