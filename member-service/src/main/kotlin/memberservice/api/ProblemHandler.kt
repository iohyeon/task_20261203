package memberservice.api

import jakarta.servlet.ServletException
import memberservice.query.GroupBadResponse
import memberservice.query.GroupDataInconsistent
import memberservice.query.GroupMembershipMissing
import memberservice.query.GroupTimeout
import memberservice.query.GroupUnavailable
import memberservice.query.InvalidRequest
import memberservice.query.MemberNotFound
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.RecoverableDataAccessException
import org.springframework.dao.TransientDataAccessException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.ErrorResponse
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

/** 업무 오류, 그룹 호출 오류, 저장소 오류를 code가 붙은 ProblemDetail로 바꾼다. 입력값과 하위 응답 본문은 넣지 않는다. */
@RestControllerAdvice
class ProblemHandler {

    private val log = LoggerFactory.getLogger(ProblemHandler::class.java)

    @ExceptionHandler(InvalidRequest::class)
    fun invalidRequest(ex: InvalidRequest): ProblemDetail =
        problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request parameters are outside the documented contract.")

    @ExceptionHandler(MemberNotFound::class)
    fun memberNotFound(ex: MemberNotFound): ProblemDetail =
        problem(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "No member exists with the requested id.")

    @ExceptionHandler(GroupDataInconsistent::class, GroupMembershipMissing::class)
    fun inconsistent(ex: RuntimeException): ProblemDetail {
        log.error("group data inconsistent with member store: {}", ex.message)
        return problem(HttpStatus.BAD_GATEWAY, "GROUP_DATA_INCONSISTENT", "The group service has no membership for an existing member.")
    }

    @ExceptionHandler(GroupBadResponse::class)
    fun badResponse(ex: GroupBadResponse): ProblemDetail =
        problem(HttpStatus.BAD_GATEWAY, "GROUP_BAD_RESPONSE", "The group service answered outside its contract.")

    @ExceptionHandler(GroupUnavailable::class)
    fun unavailable(ex: GroupUnavailable): ProblemDetail =
        problem(HttpStatus.SERVICE_UNAVAILABLE, "GROUP_UNAVAILABLE", "The group service is not reachable.")

    @ExceptionHandler(GroupTimeout::class)
    fun timeout(ex: GroupTimeout): ProblemDetail =
        problem(HttpStatus.GATEWAY_TIMEOUT, "GROUP_TIMEOUT", "The group service did not answer in time.")

    @ExceptionHandler(DataAccessException::class)
    fun dataAccess(ex: DataAccessException): ProblemDetail {
        val unavailable = ex is DataAccessResourceFailureException ||
            ex is TransientDataAccessException ||
            ex is RecoverableDataAccessException
        return if (unavailable) {
            log.warn("member store unavailable: {}", ex.javaClass.simpleName)
            problem(HttpStatus.SERVICE_UNAVAILABLE, "DATA_STORE_UNAVAILABLE", "The member data store is not reachable.")
        } else {
            log.error("member store query failed", ex)
            problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The request could not be completed.")
        }
    }

    @ExceptionHandler(ErrorResponseException::class, ServletException::class)
    fun framework(ex: Exception): ProblemDetail {
        if (ex !is ErrorResponse) return unexpected(ex)
        val status = HttpStatus.resolve(ex.statusCode.value()) ?: HttpStatus.INTERNAL_SERVER_ERROR
        val code = if (status == HttpStatus.BAD_REQUEST) "INVALID_REQUEST" else status.name
        return problem(status, code, status.reasonPhrase + ".")
    }

    @ExceptionHandler(Exception::class)
    fun unexpected(ex: Exception): ProblemDetail {
        log.error("unexpected failure", ex)
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "The request could not be completed.")
    }

    private fun problem(status: HttpStatus, code: String, detail: String): ProblemDetail =
        ProblemDetail.forStatusAndDetail(status, detail).apply {
            type = URI.create("about:blank")
            title = status.reasonPhrase
            setProperty("code", code)
        }
}
