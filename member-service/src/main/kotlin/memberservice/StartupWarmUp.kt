package memberservice

import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.web.server.context.WebServerInitializedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * 기동 직후 자기 API를 루프백으로 한 번씩 호출해 MVC, JDBC, JSON 경로를 미리 연다.
 * 존재하지 않는 ID만 쓰므로 데이터와 무관하고, 실패해도 기동이나 readiness에 영향을 주지 않는다.
 * 첫 실제 요청의 JIT 및 초기화 지연이 그룹 응답 제한(800ms)에 가깝게 측정돼 추가했다. 그룹 서비스는 호출하지 않는다.
 */
@Component
class StartupWarmUp {
    private val log = LoggerFactory.getLogger(StartupWarmUp::class.java)

    @Volatile
    private var port: Int = 0

    @EventListener
    fun onWebServer(event: WebServerInitializedEvent) {
        port = event.webServer.port
    }

    @EventListener
    fun onReady(event: ApplicationReadyEvent) {
        if (port <= 0) return
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build()
        listOf("/api/members?page=2147483647&size=1", "/api/member?id=warm-up").forEach { path ->
            try {
                val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).timeout(Duration.ofSeconds(3)).GET().build()
                val response = client.send(request, HttpResponse.BodyHandlers.discarding())
                log.info("warm-up {} -> {}", path.substringBefore('?'), response.statusCode())
            } catch (ex: Exception) {
                log.warn("warm-up skipped for {}: {}", path.substringBefore('?'), ex.javaClass.simpleName)
            }
        }
    }
}
