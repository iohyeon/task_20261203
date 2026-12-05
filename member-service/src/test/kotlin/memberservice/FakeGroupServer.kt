package memberservice

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 멤버 서비스가 호출하는 그룹 HTTP를 흉내 내는 로컬 서버.
 * 기본 동작은 데모 데이터와 같은 응답이고, 테스트가 응답이나 지연을 바꿔 끼울 수 있다.
 */
class FakeGroupServer : AutoCloseable {
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val requests = CopyOnWriteArrayList<String>()

    /** 요약과 상세 모두에 적용되는 응답 정책. null이면 데모 응답. */
    @Volatile
    var script: ((HttpExchange) -> Unit)? = null

    /** 요청을 받은 뒤 응답 전에 실행한다. 연결 반환 확인 같은 관찰에 쓴다. */
    @Volatile
    var onRequest: (() -> Unit)? = null

    init {
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { exchange ->
            requests.add(exchange.requestURI.toString())
            onRequest?.invoke()
            val handler = script ?: ::demo
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"
    val port: Int get() = server.address.port

    override fun close() = server.stop(0)

    fun respond(status: Int, body: String, contentType: String = if (status == 200) "application/json" else "application/problem+json") {
        script = { exchange -> write(exchange, status, body, contentType) }
    }

    fun delayHeaders(millis: Long) {
        script = { exchange ->
            Thread.sleep(millis)
            write(exchange, 200, """{"groups":[]}""", "application/json")
        }
    }

    fun delayBody(millis: Long) {
        script = { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.write("""{"groups":""".toByteArray())
            exchange.responseBody.flush()
            Thread.sleep(millis)
            exchange.responseBody.write("[]}".toByteArray())
        }
    }

    /** 허용 크기를 넘는 본문을 보낸다. 공백을 채운 뒤 올바른 JSON으로 끝난다. */
    fun respondOversized(totalBytes: Int) {
        script = { exchange ->
            val tail = """{"groups":[]}"""
            val padding = " ".repeat(totalBytes - tail.length)
            write(exchange, 200, padding + tail, "application/json")
        }
    }

    /** 헤더와 본문 일부만 보내고 연결을 끊는다. 시간 초과가 아닌 연결 중단이다. */
    fun truncateBody() {
        script = { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 200)
            exchange.responseBody.write("""{"groups":[""".toByteArray())
            exchange.responseBody.flush()
        }
    }

    private fun write(exchange: HttpExchange, status: Int, body: String, contentType: String) {
        val bytes = body.toByteArray()
        exchange.responseHeaders.add("Content-Type", contentType)
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    private fun demo(exchange: HttpExchange) {
        val params = query(exchange)
        val path = exchange.requestURI.path
        if (path == "/api/groups/summary") {
            val ids = params["memberIds"].orEmpty().distinct()
            val groups = demoMemberships.filterKeys { it in ids }.entries
                .groupBy { it.value.groupId }
                .toSortedMap()
                .map { (groupId, entries) ->
                    val group = demoGroups.getValue(groupId)
                    val total = demoMemberships.values.count { it.groupId == groupId }
                    val members = entries.sortedBy { it.key }.joinToString(",") {
                        """{"memberId":"${it.key}","permission":"${it.value.permission}"}"""
                    }
                    """{"groupId":"$groupId","groupName":"${group.first}","totalMemberCount":$total,"members":[$members]}"""
                }
            write(exchange, 200, """{"groups":[${groups.joinToString(",")}]}""", "application/json")
        } else if (path == "/api/group") {
            val id = params["memberId"]?.single()
            val membership = demoMemberships[id]
            if (membership == null) {
                write(exchange, 404, problem(404, "Not Found", "GROUP_MEMBERSHIP_NOT_FOUND"), "application/problem+json")
            } else {
                val group = demoGroups.getValue(membership.groupId)
                write(
                    exchange, 200,
                    """{"memberId":"$id","groupId":"${membership.groupId}","groupName":"${group.first}",""" +
                        """"registeredDate":"${membership.joined}","pricing":"${group.second}","permission":"${membership.permission}"}""",
                    "application/json",
                )
            }
        } else {
            write(exchange, 404, problem(404, "Not Found", "NOT_FOUND"), "application/problem+json")
        }
    }

    private fun query(exchange: HttpExchange): Map<String, List<String>> =
        (exchange.requestURI.rawQuery ?: "").split("&").filter { it.isNotEmpty() }
            .map { it.split("=", limit = 2) }
            .groupBy({ URLDecoder.decode(it[0], "UTF-8") }, { URLDecoder.decode(it.getOrElse(1) { "" }, "UTF-8") })

    data class Membership(val groupId: String, val permission: String, val joined: String)

    companion object {
        fun problem(status: Int, title: String, code: String) =
            """{"type":"about:blank","title":"$title","status":$status,"code":"$code"}"""

        val demoGroups = mapOf(
            "g001" to ("Design" to "Premium"),
            "g002" to ("Review" to "Advanced"),
            "g003" to ("Sandbox" to "Free"),
        )
        val demoMemberships = mapOf(
            "m001" to Membership("g001", "Editor", "2026-08-16 09:30"),
            "m002" to Membership("g001", "Viewer", "2026-08-17 10:00"),
            "m003" to Membership("g002", "Admin", "2026-08-17 11:00"),
            "m004" to Membership("g001", "Viewer", "2026-08-17 12:00"),
            "m005" to Membership("g003", "Editor", "2026-08-17 13:00"),
        )
    }
}
