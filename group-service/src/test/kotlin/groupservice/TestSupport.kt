package groupservice

import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** 실행과 같은 이미지 태그, 같은 인코딩과 정렬로 그룹 DB를 띄운다. */
fun groupPostgres(): PostgreSQLContainer =
    PostgreSQLContainer("postgres:17.12-bookworm")
        .withDatabaseName("group_query")
        .withUsername("group_demo")
        .withPassword("group_demo_dummy")
        .withEnv("POSTGRES_INITDB_ARGS", "--encoding=UTF8 --locale=C")

val json: JsonMapper = JsonMapper.builder().build()

class HttpResult(val status: Int, val contentType: String?, val body: String) {
    val node: JsonNode get() = json.readTree(body)
    fun code(): String = node.get("code").asString()
}

private val client: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(2))
    .followRedirects(HttpClient.Redirect.NEVER)
    .build()

fun get(port: Int, pathAndQuery: String): HttpResult {
    val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$pathAndQuery"))
        .timeout(Duration.ofSeconds(10))
        .GET()
        .build()
    val response = client.send(request, HttpResponse.BodyHandlers.ofString())
    return HttpResult(response.statusCode(), response.headers().firstValue("content-type").orElse(null), response.body())
}

fun expectProblem(result: HttpResult, status: Int, code: String) {
    check(result.status == status) { "expected $status $code but got ${result.status} ${result.body}" }
    check(result.contentType?.startsWith("application/problem+json") == true) { "not a problem response: ${result.contentType}" }
    val node = result.node
    check(node.get("status").asInt() == status) { "problem status mismatch: ${result.body}" }
    check(node.get("code").asString() == code) { "problem code mismatch: ${result.body}" }
    check(node.has("type") && node.has("title")) { "problem lacks type/title: ${result.body}" }
}

fun expectJson(result: HttpResult, expected: String) {
    check(result.status == 200) { "expected 200 but got ${result.status} ${result.body}" }
    check(result.contentType?.startsWith("application/json") == true) { "not json: ${result.contentType}" }
    val actual = result.node
    val wanted = json.readTree(expected)
    check(actual == wanted) { "body mismatch\nexpected: $wanted\nactual:   $actual" }
}
