package memberservice.api

import memberservice.query.InvalidRequest
import memberservice.query.SortDirection
import org.springframework.util.MultiValueMap

private val memberIdPattern = Regex("^[A-Za-z0-9_-]{1,64}$")

/** 문서화된 이름만 허용하고, 스칼라는 한 번만, 값은 비어 있지 않아야 한다. 파싱 실패는 400이다. */
class QueryParameters(private val raw: MultiValueMap<String, String>, allowed: Set<String>) {

    init {
        val unknown = raw.keys - allowed
        if (unknown.isNotEmpty()) throw InvalidRequest("undocumented query parameter")
    }

    private fun optionalSingle(name: String): String? {
        val values = raw[name] ?: return null
        if (values.size != 1) throw InvalidRequest("$name must appear once")
        return values.single().also { if (it.isEmpty()) throw InvalidRequest("$name is empty") }
    }

    fun int(name: String, default: Int, min: Int, max: Int): Int {
        val value = optionalSingle(name)?.toIntOrNull() ?: return if (raw.containsKey(name)) throw InvalidRequest("$name not an int") else default
        if (value < min || value > max) throw InvalidRequest("$name out of range")
        return value
    }

    fun sort(name: String): SortDirection = when (optionalSingle(name)?.lowercase()) {
        null, "asc" -> SortDirection.ASC
        "desc" -> SortDirection.DESC
        else -> throw InvalidRequest("$name must be asc or desc")
    }

    fun requiredId(name: String): String {
        val value = optionalSingle(name) ?: throw InvalidRequest("missing $name")
        if (!memberIdPattern.matches(value)) throw InvalidRequest("malformed $name")
        return value
    }
}
