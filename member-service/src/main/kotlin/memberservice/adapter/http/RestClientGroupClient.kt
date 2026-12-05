package memberservice.adapter.http

import memberservice.query.GroupBadResponse
import memberservice.query.GroupClient
import memberservice.query.GroupMemberPermission
import memberservice.query.GroupMembership
import memberservice.query.GroupMembershipMissing
import memberservice.query.GroupSummary
import memberservice.query.GroupTimeout
import memberservice.query.GroupUnavailable
import memberservice.query.Permission
import memberservice.query.Pricing
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.InvalidMediaTypeException
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.io.UncheckedIOException
import java.net.SocketTimeoutException
import java.net.http.HttpClient
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.concurrent.TimeoutException

/**
 * 그룹 내부 HTTP 계약을 읽기 모델로 바꾼다. 재시도, 리다이렉트, 캐시는 없다.
 * 통신 실패는 503 또는 504 계열, 계약과 다른 응답은 502 계열 예외로 분류한다.
 */
class RestClientGroupClient private constructor(
    private val restClient: RestClient,
    private val readTimeout: Duration,
    private val json: JsonMapper,
) : GroupClient {

    private val log = LoggerFactory.getLogger(RestClientGroupClient::class.java)

    override fun summaries(memberIds: List<String>): List<GroupSummary> {
        val response = exchange("/api/groups/summary") { it.queryParam("memberIds", *memberIds.toTypedArray()).build() }
        return when (response.status) {
            200 -> if (response.isJson()) parseSummaries(response.json(), memberIds.toSet()) else bad("success body is not application/json")
            503 -> storeOutage(response)
            else -> unexpected(response)
        }
    }

    override fun membership(memberId: String): GroupMembership {
        val response = exchange("/api/group") { it.queryParam("memberId", memberId).build() }
        return when (response.status) {
            200 -> if (response.isJson()) parseMembership(response.json(), memberId) else bad("success body is not application/json")
            404 -> if (response.problemCode() == "GROUP_MEMBERSHIP_NOT_FOUND") throw GroupMembershipMissing() else unexpected(response)
            503 -> storeOutage(response)
            else -> unexpected(response)
        }
    }

    private class RawResponse(val status: Int, val contentType: MediaType?, val body: ByteArray, private val json: JsonMapper) {
        fun json(): JsonNode = try {
            if (body.isEmpty()) throw GroupBadResponse("empty body")
            json.readTree(body)
        } catch (ex: GroupBadResponse) {
            throw ex
        } catch (ex: RuntimeException) {
            throw GroupBadResponse("unparseable JSON from group service", ex)
        }

        private fun hasType(expected: MediaType): Boolean =
            contentType != null && contentType.type.equals(expected.type, ignoreCase = true) &&
                contentType.subtype.equals(expected.subtype, ignoreCase = true)

        fun isJson(): Boolean = hasType(MediaType.APPLICATION_JSON)

        /** 문서화된 오류 계약은 application/problem+json으로만 인정한다. */
        fun problemCode(): String? = if (!hasType(MediaType.APPLICATION_PROBLEM_JSON)) null else try {
            json.readTree(body).get("code")?.takeIf { it.isString }?.asString()
        } catch (ex: RuntimeException) {
            null
        }
    }

    /** 허용 크기까지만 읽고 그보다 길면 본문을 더 받지 않는다. */
    private class BodyTooLarge : RuntimeException("group response body exceeds $MAX_BODY_BYTES bytes")

    private fun readBounded(stream: java.io.InputStream): ByteArray {
        val bytes = stream.readNBytes(MAX_BODY_BYTES + 1)
        if (bytes.size > MAX_BODY_BYTES) throw BodyTooLarge()
        return bytes
    }

    private fun exchange(path: String, uri: (org.springframework.web.util.UriBuilder) -> java.net.URI): RawResponse {
        val started = System.nanoTime()
        var headersReceived = false
        try {
            return restClient.get()
                .uri(path) { builder -> uri(builder) }
                .header(HttpHeaders.ACCEPT, "application/json, application/problem+json")
                .exchange { _, response ->
                    headersReceived = true
                    RawResponse(response.statusCode.value(), response.headers.contentType, readBounded(response.body), json)
                }
        } catch (ex: ResourceAccessException) {
            throw classifyIo(ex, headersReceived, Duration.ofNanos(System.nanoTime() - started))
        } catch (ex: UncheckedIOException) {
            throw classifyIo(ex, headersReceived, Duration.ofNanos(System.nanoTime() - started))
        } catch (ex: BodyTooLarge) {
            log.warn("group response exceeded {} bytes", MAX_BODY_BYTES)
            throw GroupBadResponse(ex.message ?: "group response too large", ex)
        } catch (ex: InvalidMediaTypeException) {
            log.warn("group response has an invalid Content-Type")
            throw GroupBadResponse("invalid Content-Type from group service", ex)
        } catch (ex: RestClientException) {
            throw GroupBadResponse("group call failed before a response was read", ex)
        }
    }

    /**
     * 연결과 헤더 단계의 시간 초과는 JDK HttpClient가 HttpTimeoutException으로 알린다.
     * 본문 단계에서는 Spring의 JdkClientHttpRequest가 읽기 시간을 넘기면 스트림을 닫아 IOException("closed")만 남으므로,
     * 헤더를 받은 뒤 읽기 제한 시간 이상 지나서 난 I/O 실패를 응답 대기 시간 초과로 본다.
     * 그보다 일찍 끊긴 본문과 헤더 전의 실패는 연결 불가 또는 연결 중단이다.
     */
    private fun classifyIo(ex: Exception, headersReceived: Boolean, elapsed: Duration): RuntimeException {
        val chain = generateSequence<Throwable>(ex) { it.cause }.toList()
        val timedOut = (headersReceived && elapsed >= readTimeout) ||
            chain.any { it is HttpTimeoutException || it is SocketTimeoutException || it is TimeoutException }
        return if (timedOut) {
            log.warn("group call timed out: {}", chain.last().javaClass.simpleName)
            GroupTimeout("group service did not answer in time", ex)
        } else {
            log.warn("group service unreachable: {}", chain.last().javaClass.simpleName)
            GroupUnavailable("group service unreachable", ex)
        }
    }

    private fun storeOutage(response: RawResponse): Nothing {
        if (response.problemCode() == "DATA_STORE_UNAVAILABLE") {
            log.warn("group service reported its store unavailable")
            throw GroupUnavailable("group service store unavailable")
        }
        unexpected(response)
    }

    private fun unexpected(response: RawResponse): Nothing {
        log.warn("unexpected group response status {}", response.status)
        throw GroupBadResponse("unexpected group response status ${response.status}")
    }

    private fun parseSummaries(root: JsonNode, requested: Set<String>): List<GroupSummary> {
        val groups = root.get("groups")?.takeIf { it.isArray } ?: bad("groups array missing")
        val seenGroups = HashSet<String>()
        val seenMembers = HashSet<String>()
        return groups.values().map { node ->
            val groupId = node.text("groupId").also { if (it.length > 64 || !seenGroups.add(it)) bad("group id invalid or repeated") }
            val groupName = node.text("groupName")
            val total = node.get("totalMemberCount")?.takeIf { it.isIntegralNumber }?.asLong() ?: bad("totalMemberCount missing")
            val members = node.get("members")?.takeIf { it.isArray && !it.isEmpty } ?: bad("members missing")
            val parsed = members.values().map { member ->
                val memberId = member.text("memberId")
                if (memberId !in requested || !seenMembers.add(memberId)) bad("member not requested or repeated")
                GroupMemberPermission(memberId, member.enum("permission", Permission.entries))
            }
            if (total < parsed.size) bad("totalMemberCount below returned members")
            GroupSummary(groupId, groupName, total, parsed)
        }
    }

    private fun parseMembership(node: JsonNode, requestedMemberId: String): GroupMembership {
        val memberId = node.text("memberId")
        if (memberId != requestedMemberId) bad("detail answered for another member")
        val registered = node.text("registeredDate")
        val joinedAt = try {
            LocalDateTime.parse(registered, apiTime).toInstant(ZoneOffset.UTC)
        } catch (ex: DateTimeParseException) {
            bad("registeredDate format")
        }
        return GroupMembership(
            memberId = memberId,
            groupId = node.text("groupId").also { if (it.length > 64) bad("group id too long") },
            groupName = node.text("groupName"),
            joinedAt = joinedAt,
            pricing = node.enum("pricing", Pricing.entries),
            permission = node.enum("permission", Permission.entries),
        )
    }

    private fun JsonNode.text(field: String): String =
        get(field)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotBlank() } ?: bad("$field missing")

    private fun <E : Enum<E>> JsonNode.enum(field: String, values: List<E>): E {
        val raw = text(field)
        return values.firstOrNull { it.name == raw } ?: bad("$field outside the contract")
    }

    private fun bad(reason: String): Nothing {
        log.warn("group response violates the contract: {}", reason)
        throw GroupBadResponse(reason)
    }

    companion object {
        /** 그룹 응답 본문 허용 크기. 50개 그룹 요약도 수 KB이므로 넉넉한 상한이다. */
        const val MAX_BODY_BYTES: Int = 256 * 1024

        private val apiTime: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

        fun create(
            builder: RestClient.Builder,
            baseUrl: String,
            connectTimeout: Duration,
            readTimeout: Duration,
        ): RestClientGroupClient {
            val httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()
            val factory = JdkClientHttpRequestFactory(httpClient).apply { setReadTimeout(readTimeout) }
            val restClient = builder.baseUrl(baseUrl).requestFactory(factory).build()
            return RestClientGroupClient(restClient, readTimeout, JsonMapper.builder().build())
        }
    }
}
