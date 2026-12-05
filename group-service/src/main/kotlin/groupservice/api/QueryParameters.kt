package groupservice.api

import groupservice.query.InvalidRequest
import org.springframework.util.MultiValueMap

private val memberIdPattern = Regex("^[A-Za-z0-9_-]{1,64}$")

/** 문서화된 이름만 허용하고, 스칼라는 한 번만, 값은 비어 있지 않아야 한다. */
class QueryParameters(private val raw: MultiValueMap<String, String>, allowed: Set<String>) {

    init {
        val unknown = raw.keys - allowed
        if (unknown.isNotEmpty()) throw InvalidRequest("undocumented query parameter")
    }

    fun requiredId(name: String): String {
        val values = raw[name] ?: throw InvalidRequest("missing $name")
        if (values.size != 1) throw InvalidRequest("$name must appear once")
        return values.single().also { if (!memberIdPattern.matches(it)) throw InvalidRequest("malformed $name") }
    }

    fun idList(name: String, maxSize: Int): List<String> {
        val values = raw[name] ?: throw InvalidRequest("missing $name")
        if (values.isEmpty() || values.size > maxSize) throw InvalidRequest("$name count out of range")
        if (values.any { !memberIdPattern.matches(it) }) throw InvalidRequest("malformed $name")
        return values
    }
}
