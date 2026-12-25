package com.pdfsigner.engine

/**
 * Minimal JSON reader for the golden parity files — the engine has no JSON
 * dependency (and adding one just for tests was rejected in the plan).
 * Supports objects, arrays, strings (incl. \uXXXX escapes), doubles,
 * booleans and null: everything dump_golden.py emits.
 */
internal sealed class JValue {
    object JNull : JValue()
    data class JBool(val v: Boolean) : JValue()
    data class JNum(val v: Double) : JValue()
    data class JStr(val v: String) : JValue()
    data class JArr(val v: List<JValue>) : JValue()
    data class JObj(val v: Map<String, JValue>) : JValue()

    operator fun get(key: String): JValue = (this as JObj).v.getValue(key)
    fun arr(): List<JValue> = (this as JArr).v
    fun str(): String = (this as JStr).v
    fun num(): Double = (this as JNum).numOrThrow()
    fun isNull(): Boolean = this is JNull

    private fun JNum.numOrThrow(): Double = v

    fun optNum(): Float? = if (isNull()) null else (this as JNum).v.toFloat()
    fun optStr(): String? = if (isNull()) null else str()

    /** [x0, y0, x1, y1] or null. */
    fun optRect(): PdfRect? {
        if (isNull()) return null
        val a = arr()
        return PdfRect(
            a[0].num().toFloat(), a[1].num().toFloat(),
            a[2].num().toFloat(), a[3].num().toFloat(),
        )
    }

    fun rectList(): List<PdfRect> = arr().map { it.optRect()!! }
}

internal object Json {

    fun parse(text: String): JValue = Parser(text).parseValue()

    private class Parser(private val s: String) {
        private var i = 0

        fun parseValue(): JValue {
            skipWs()
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JValue.JStr(parseString())
                't' -> literal("true", JValue.JBool(true))
                'f' -> literal("false", JValue.JBool(false))
                'n' -> literal("null", JValue.JNull)
                else -> JValue.JNum(parseNumber())
            }
        }

        private fun parseNumber(): Double {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length &&
                (s[i].isDigit() || s[i] == '.' || s[i] == 'e' || s[i] == 'E' ||
                    s[i] == '+' || s[i] == '-')
            ) i++
            return s.substring(start, i).toDouble()
        }

        private fun parseObject(): JValue {
            expect('{')
            val map = LinkedHashMap<String, JValue>()
            skipWs()
            if (s[i] == '}') { i++; return JValue.JObj(map) }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs(); expect(':')
                map[key] = parseValue()
                skipWs()
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return JValue.JObj(map) }
                    else -> fail("object")
                }
            }
        }

        private fun parseArray(): JValue {
            expect('[')
            val list = mutableListOf<JValue>()
            skipWs()
            if (s[i] == ']') { i++; return JValue.JArr(list) }
            while (true) {
                list += parseValue()
                skipWs()
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return JValue.JArr(list) }
                    else -> fail("array")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                when (val c = s[i++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> fail("escape")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun literal(word: String, value: JValue): JValue {
            if (!s.startsWith(word, i)) fail(word)
            i += word.length
            return value
        }

        private fun expect(c: Char) {
            if (s[i] != c) fail(c.toString())
            i++
        }

        private fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun fail(what: String): Nothing =
            throw IllegalArgumentException("bad JSON at $i: expected $what")
    }
}
