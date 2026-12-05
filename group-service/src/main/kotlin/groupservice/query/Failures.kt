package groupservice.query

sealed class QueryFailure(message: String) : RuntimeException(message)

class InvalidRequest(message: String) : QueryFailure(message)

class GroupMembershipNotFound : QueryFailure("no membership for the requested member")
