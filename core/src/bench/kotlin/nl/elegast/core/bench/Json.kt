package nl.elegast.core.bench

/** A small JSON writer for the bench export, so the export needs no library and its text can be checked on the JVM. */
internal object Json {
    /** Writes maps, lists, strings, numbers, booleans and null. A number that is not finite is written as null. */
    fun write(value: Any?, indent: String = ""): String = StringBuilder().also { append(it, value, indent) }.toString()

    private fun append(out: StringBuilder, value: Any?, indent: String) {
        when (value) {
            null -> out.append("null")
            is String -> quote(out, value)
            is Boolean -> out.append(value)
            is Float -> out.append(if (value.isFinite()) number(value.toString().toDouble()) else "null")
            is Double -> out.append(if (value.isFinite()) number(value) else "null")
            is Number -> out.append(value)
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    out.append("{}")
                    return
                }
                val inner = "$indent  "
                out.append("{\n")
                var first = true
                for ((key, item) in value) {
                    if (!first) out.append(",\n")
                    first = false
                    out.append(inner)
                    quote(out, key.toString())
                    out.append(": ")
                    append(out, item, inner)
                }
                out.append('\n').append(indent).append('}')
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) {
                    out.append("[]")
                    return
                }
                val inner = "$indent  "
                out.append("[\n")
                items.forEachIndexed { i, item ->
                    if (i > 0) out.append(",\n")
                    out.append(inner)
                    append(out, item, inner)
                }
                out.append('\n').append(indent).append(']')
            }
            else -> quote(out, value.toString())
        }
    }

    private fun number(value: Double): String =
        if (value == Math.rint(value) && Math.abs(value) < 1e15) value.toLong().toString() else value.toString()

    private fun quote(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
