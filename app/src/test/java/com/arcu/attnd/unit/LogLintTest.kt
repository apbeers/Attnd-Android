package com.arcu.attnd.unit

import com.arcu.attnd.domain.LogEvent
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source check over `src/main` (docs/shared/logging.md §3): every `AppLog` call names a generated [LogEvent] and passes
 * its event's required fields (literal keys; calls whose fields are built elsewhere are listed in [DYNAMIC_FIELDS]
 * after checking them by hand). It needs the compiled catalogue, so it stays a test.
 *
 * "No silent catch" moved to the architecture check (docs/arch.toml `no-silent-catch`, scripts/arch/check.py).
 */
class LogLintTest {

    private val sources: List<File> = File("src/main/java").walkTopDown()
        .filter { it.isFile && it.extension == "kt" && it.name != "LogCatalogue.kt" }.toList()

    /** The facade itself (its overloads and KDoc examples) isn't a call site. */
    private val callSources = sources.filter { it.name != "AppLog.kt" }

    private fun File.rel(): String = path.substringAfter("com/arcu/attnd/")

    @Test
    fun sourcesAreFound() {
        assertTrue("run from the app module", sources.size > 100)
    }

    @Test
    fun callSitesPassTheRequiredFields() {
        val call = Regex("""AppLog\.(trace|debug|info|notice|warning|error|fault|log)\(""")
        val problems = mutableListOf<String>()
        var checked = 0
        callSources.forEach { file ->
            val text = file.readText()
            call.findAll(text).forEach { m ->
                val args = args(text, m.range.last + 1) ?: return@forEach
                val at = "${file.rel()}:${line(text, m.range.first)}"
                val index = args.take(2).indexOfFirst { it.trim().startsWith("LogEvent.") }
                if (index < 0) {
                    problems += "$at: the event isn't a literal LogEvent case"
                    return@forEach
                }
                val name = args[index].trim().removePrefix("LogEvent.").takeWhile { it.isLetterOrDigit() || it == '_' }
                val event = LogEvent.entries.firstOrNull { it.name == name } ?: run {
                    problems += "$at: LogEvent.$name is not in the catalogue"
                    return@forEach
                }
                val rest = args.drop(index + 2).joinToString(",")
                if ("${event.name}@${file.name}" in DYNAMIC_FIELDS) return@forEach
                val provided = Regex(""""(\w+)"""").findAll(rest).map { it.groupValues[1] }.toSet() +
                    Regex("""Redact\.textFields\("(\w+)"""").findAll(rest).map { it.groupValues[1] + "_len" }
                val missing = event.requiredFields.filter { it !in provided }
                if (missing.isNotEmpty()) problems += "$at: ${event.key} misses $missing"
                checked++
            }
        }
        assertTrue("checked $checked", checked > 100)
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    companion object {
        /** `EVENT@File.kt` whose fields are a variable built nearby (checked by hand). */
        private val DYNAMIC_FIELDS = setOf(
            // `fields` = mode, source, items (post()).
            "LIVE_START@LiveUpdateController.kt",
        )

        private fun line(text: String, index: Int) = text.substring(0, index).count { it == '\n' } + 1

        /** The top-level arguments of the call whose `(` ends at [start], or null if unbalanced. */
        private fun args(text: String, start: Int): List<String>? {
            val out = mutableListOf<String>()
            var depth = 0
            var i = start
            var from = start
            var inString = false
            var raw = false
            while (i < text.length) {
                val c = text[i]
                if (inString) {
                    when {
                        raw && text.startsWith("\"\"\"", i) -> { inString = false; i += 3; continue }
                        !raw && c == '\\' -> { i += 2; continue }
                        !raw && c == '"' -> inString = false
                        c == '$' && text.getOrNull(i + 1) == '{' -> {
                            // A template: skip its braces.
                            var d = 1
                            i += 2
                            while (i < text.length && d > 0) {
                                if (text[i] == '{') d++ else if (text[i] == '}') d--
                                i++
                            }
                            continue
                        }
                    }
                    i++
                    continue
                }
                when {
                    text.startsWith("\"\"\"", i) -> { inString = true; raw = true; i += 3; continue }
                    c == '"' -> { inString = true; raw = false }
                    c == '\'' -> { i = text.indexOf('\'', i + if (text.getOrNull(i + 1) == '\\') 3 else 2).coerceAtLeast(i) }
                    c == '(' || c == '[' || c == '{' -> depth++
                    c == ')' || c == ']' || c == '}' -> {
                        if (depth == 0) {
                            out += text.substring(from, i)
                            return out
                        }
                        depth--
                    }
                    c == ',' && depth == 0 -> {
                        out += text.substring(from, i)
                        from = i + 1
                    }
                }
                i++
            }
            return null
        }
    }
}
