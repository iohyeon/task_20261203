package memberservice

import tools.jackson.databind.JsonNode

/**
 * 서비스가 노출하는 openapi.json의 응답 스키마에 실제 응답을 대조한다.
 * 지원 범위: $ref(#/components/schemas), type, required, properties, enum, pattern,
 * minimum, maximum, minLength, maxLength, items, minItems, maxItems. 경로 이름 비교와는 별개다.
 */
class OpenApiSchema(private val document: JsonNode) {

    fun responseSchema(path: String, status: Int, contentType: String): JsonNode {
        val response = document.path("paths").path(path).path("get").path("responses").path(status.toString())
        check(!response.isMissingNode) { "openapi has no $status response for GET $path" }
        val media = response.path("content").path(contentType)
        check(!media.isMissingNode) { "openapi $status response for GET $path lacks $contentType" }
        return media.path("schema")
    }

    fun check(result: HttpResult, path: String, status: Int) {
        val contentType = result.contentType?.substringBefore(";")?.trim() ?: error("no content type")
        val problems = mutableListOf<String>()
        validate(result.node, responseSchema(path, status, contentType), "$", problems)
        check(problems.isEmpty()) { "response of GET $path ($status) violates openapi:\n" + problems.joinToString("\n") }
    }

    private fun resolve(schema: JsonNode): JsonNode {
        val ref = schema.path("\$ref").takeIf { it.isString }?.asString() ?: return schema
        require(ref.startsWith("#/components/schemas/")) { "unsupported ref $ref" }
        return document.path("components").path("schemas").path(ref.removePrefix("#/components/schemas/"))
    }

    private fun validate(node: JsonNode, rawSchema: JsonNode, where: String, problems: MutableList<String>) {
        val schema = resolve(rawSchema)
        when (schema.path("type").asString()) {
            "object" -> {
                if (!node.isObject) return problems.add("$where: expected object").let { }
                schema.path("required").values().forEach { if (!node.has(it.asString())) problems.add("$where.${it.asString()}: required") }
                val properties = schema.path("properties")
                node.propertyNames().asSequence().forEach { name ->
                    val propertySchema = properties.path(name)
                    if (propertySchema.isMissingNode) {
                        if (schema.path("additionalProperties").let { it.isBoolean && !it.asBoolean() }) problems.add("$where.$name: not documented")
                    } else {
                        validate(node.get(name), propertySchema, "$where.$name", problems)
                    }
                }
            }
            "array" -> {
                if (!node.isArray) return problems.add("$where: expected array").let { }
                schema.path("minItems").takeIf { it.isNumber }?.let { if (node.size() < it.asInt()) problems.add("$where: fewer than ${it.asInt()} items") }
                schema.path("maxItems").takeIf { it.isNumber }?.let { if (node.size() > it.asInt()) problems.add("$where: more than ${it.asInt()} items") }
                node.values().forEachIndexed { index, item -> validate(item, schema.path("items"), "$where[$index]", problems) }
            }
            "string" -> {
                if (!node.isString) return problems.add("$where: expected string").let { }
                val text = node.asString()
                schema.path("minLength").takeIf { it.isNumber }?.let { if (text.length < it.asInt()) problems.add("$where: shorter than ${it.asInt()}") }
                schema.path("maxLength").takeIf { it.isNumber }?.let { if (text.length > it.asInt()) problems.add("$where: longer than ${it.asInt()}") }
                schema.path("pattern").takeIf { it.isString }?.let { if (!Regex(it.asString()).containsMatchIn(text)) problems.add("$where: pattern mismatch") }
                schema.path("enum").takeIf { it.isArray }?.let { allowed -> if (allowed.values().none { it.asString() == text }) problems.add("$where: value outside enum") }
            }
            "integer" -> {
                if (!node.isIntegralNumber) return problems.add("$where: expected integer").let { }
                schema.path("minimum").takeIf { it.isNumber }?.let { if (node.asLong() < it.asLong()) problems.add("$where: below minimum") }
                schema.path("maximum").takeIf { it.isNumber }?.let { if (node.asLong() > it.asLong()) problems.add("$where: above maximum") }
            }
            "number" -> if (!node.isNumber) problems.add("$where: expected number")
            "boolean" -> if (!node.isBoolean) problems.add("$where: expected boolean")
            else -> problems.add("$where: unsupported schema type ${schema.path("type")}")
        }
    }
}
