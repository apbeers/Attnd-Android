package com.arcu.attnd.domain

import kotlin.math.roundToLong

/**
 * Redaction for diagnostics records (logging spec §1, unit-tested in `LogRedactionTest`). Applied by
 * [AppLog] to every message and field before anything reaches logcat, the ring buffer or an upload:
 * - no search / Ask / plan text: call sites log [textFields] (the length; dev builds may add the text);
 * - no tokens, keys, push tokens, emails, device ids or support codes: sensitive field names are dropped,
 *   and emails, bearer tokens, JWTs, UUIDs and long token-like strings in any text are masked;
 * - URLs as path templates with ids replaced by `{id}` and no query string ([path]);
 * - coordinates rounded to 0.01° ([coordinate]), or only distances.
 */
object Redact {
    const val ID = "{id}"
    const val MAX_TEXT = 200

    /** A record's `msg` (iOS: 2,000 characters, then scrubbed). */
    private const val MAX_MESSAGE = 2_000

    /** A string field's value (as iOS `LogRedaction.clean`). */
    private const val MAX_FIELD = 500

    /** Words of a key that make it a length, not a value (`query_len`, `token_count`), as iOS and the server. */
    private val LENGTH_WORDS = setOf("len", "length", "count", "chars", "words")

    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val BEARER = Regex("""(?i)\b(bearer|token|key)([=: ]+)[A-Za-z0-9._~+/=-]{8,}""")
    private val JWT = Regex("""\beyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]*""")
    /** API-026: a preview token in a join link's query (`?preview=<token>`). */
    private val PREVIEW = Regex("""(?i)\b(preview(?:_token)?)=[^&\s"'<>#]+""")
    private val UUID = Regex("""\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b""")
    /** FCM tokens, API keys and other long opaque strings (≥ 32 characters without spaces). */
    private val LONG_TOKEN = Regex("""[A-Za-z0-9_:\-]{32,}""")

    /** A path segment that names one thing: digits, a UUID, long hex, or a code-like mixed string. */
    private val ID_SEGMENT = Regex("""^(\d+|[0-9a-fA-F-]{16,}|[A-Za-z0-9_-]*\d[A-Za-z0-9_-]*)$""")

    /**
     * `https://attnd.app/api/v2/events/5/bundle/?x=1` → `/api/v2/events/{id}/bundle/`. Keeps the API
     * version segment (`v2`); scheme, host, query and fragment are dropped. API calls log [apiPath].
     */
    fun path(url: String): String {
        var rest = url.substringBefore('#').substringBefore('?')
        val scheme = rest.indexOf("://")
        if (scheme >= 0) {
            rest = rest.substring(scheme + 3)
            rest = rest.indexOf('/').let { if (it < 0) "/" else rest.substring(it) }
        }
        if (!rest.startsWith("/")) rest = "/$rest"
        return rest.split('/').joinToString("/") { segment ->
            when {
                segment.isEmpty() -> segment
                API_VERSION_SEGMENT.matches(segment) -> segment
                ID_SEGMENT.matches(segment) -> ID
                else -> segment
            }
        }
    }

    private val API_VERSION_SEGMENT = Regex("""^v\d{1,2}$""")

    /**
     * The path template of an API call, relative to the API root as iOS logs it: `https://attnd.app/api/v2/events/5/bundle/`
     * → `events/{id}/bundle/`. A URL outside `/api/v<n>/` (`/api/app-status/`) keeps its full [path].
     */
    fun apiPath(url: String): String = path(url).let { p -> API_PREFIX.find(p)?.let { p.substring(it.range.last + 1) } ?: p }

    private val API_PREFIX = Regex("""^/api/v\d{1,2}/""")

    /**
     * A user-typed text (search, Ask, plan request) as fields: always `<name>_len`; the text itself only
     * when [allowText] (dev builds), cut to [MAX_TEXT] and still masked.
     */
    fun textFields(name: String, text: String?, allowText: Boolean): Map<String, Any?> = buildMap {
        put("${name}_len", text?.length ?: 0)
        if (allowText && text != null) put(name, message(text.take(MAX_TEXT)))
    }

    /** A latitude or longitude rounded to 0.01° (about 1 km). */
    fun coordinate(value: Double): Double = (value * 100).roundToLong() / 100.0

    /** Masks secrets and personal identifiers in free text (messages, exception messages). */
    fun message(text: String): String {
        var out = text
        out = JWT.replace(out, "[jwt]")
        out = EMAIL.replace(out, "[email]")
        out = BEARER.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}[redacted]" }
        out = PREVIEW.replace(out) { "${it.groupValues[1]}=[redacted]" }
        out = UUID.replace(out, "[uuid]")
        out = LONG_TOKEN.replace(out, "[token]")
        out = URL_IN_TEXT.replace(out) { path(it.value) }
        return if (out.length > MAX_MESSAGE) out.take(MAX_MESSAGE) + "…" else out
    }

    private val URL_IN_TEXT = Regex("""https?://[^\s"'<>]+""")

    /**
     * Keys that are boolean flags (`has_push_token`), kept although they name a secret: the catalogue's
     * `redaction.flag_prefixes` (`LogRedactionTest` checks this copy against it).
     */
    val FLAG_PREFIXES = listOf("has_")

    private fun isFlagKey(key: String) = FLAG_PREFIXES.any { key.lowercase().startsWith(it) }

    /** `pushToken` / `push_token` / `push-token` → `[push, token]` (iOS `LogRedaction.words`, the server's `_words`). */
    fun words(key: String): List<String> {
        val spaced = StringBuilder()
        var previous: Char? = null
        for (c in key) {
            if (c.isUpperCase() && previous != null && (previous.isLowerCase() || previous.isDigit())) spaced.append('_')
            spaced.append(c)
            previous = c
        }
        return spaced.toString().lowercase().split('_', '-', '.', ' ').filter { it.isNotEmpty() }
    }

    /**
     * A field key that must never be sent (as iOS `LogRedaction.isSensitiveKey` and the server's `records._sensitive`):
     * one of the catalogue's `sensitive_keys` as a word of the key (or its end), and its `text_keys` unless typed text
     * may be logged ([allowText], dev builds). Lengths (`query_len`, `token_count`) and `has_*` flags always may.
     */
    fun isSensitiveKey(key: String, allowText: Boolean = AppLog.allowText): Boolean {
        // `has_*` keys are true/false flags (has_push_token), never the value itself (catalogue flag_prefixes).
        if (isFlagKey(key)) return false
        val parts = words(key)
        if (parts.any { it in LENGTH_WORDS }) return false
        val joined = parts.joinToString("_")
        val keys = if (allowText) LogCatalogue.SENSITIVE_KEYS else LogCatalogue.SENSITIVE_KEYS + LogCatalogue.TEXT_KEYS
        return keys.any { it in parts || joined == it || joined.endsWith("_$it") }
    }

    /** Drops sensitive keys, masks string values (≤ 500 characters) and turns URL-ish values into path templates. */
    fun fields(values: Map<String, Any?>, allowText: Boolean = AppLog.allowText): Map<String, Any?> =
        values.filter { (key, value) -> !isSensitiveKey(key, allowText) && (!isFlagKey(key) || value is Boolean?) }.mapValues { (key, value) ->
            when {
                value !is String -> value
                key == "path" || key == "url" -> path(value)
                else -> message(value.take(MAX_FIELD))
            }
        }
}
