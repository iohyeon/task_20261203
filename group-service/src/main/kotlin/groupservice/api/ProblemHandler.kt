package groupservice.api

import groupservice.query.GroupMembershipNotFound
import groupservice.query.InvalidRequest
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.dao.RecoverableDataAccessException
import org.springframework.dao.TransientDataAccessException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import jakarta.servlet.ServletException
import org.springframework.web.ErrorResponse
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

/** 업무 오류와 저장소 오류를 code가 붙은 ProblemDetail로 바꾼다. 입력값, SQL, 예외 메시지는 응답에 넣지 않는다. */
@RestControllerAdvice
class ProblemHandler {

    private val log = LoggerFactory.getLogger(ProblemHandler::class.java)

    @ExceptionHandler(InvalidRequest::class)
    fun invalidRequest(ex: InvalidRequest): ProblemDetail =
        problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request parameters are outside the documented contract.")

    @ExceptionHandler(GroupMembershipNotFound::class)
    fun membershipNotFound(ex: GroupMembershipNotFound): ProblemDetail =
        problem(HttpStatus.NOT_FOUND, "GROUP_MEMBERSHIP_NOT_FOUND", "No group membership exists for the requested member.")

    @ExceptionHandler(DataAccessException::class)
    fun dataAccess(ex: DataAccessException): ProblemDetail {
        val unavailable = ex is DataAccessResourceFailureException ||
            ex is TransientDataAccessException ||
            ex is RecoverableDataAccessException
        return if (unavailable) {
            log.warn("group store unavailable: {}", ex.javaClass.simpleName)
            problem(HttpStatus.SERVICE_UNAVAILABLE, "DATA_STORE_UNAVAILABLE", "The group data store is not reachable.")
        } else {
            log.error("group store query failed", ex)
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
