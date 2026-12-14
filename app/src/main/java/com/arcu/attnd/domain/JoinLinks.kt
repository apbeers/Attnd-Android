package com.arcu.attnd.domain

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Parsing of the ways an event code reaches the app: App Links, QR codes and the Play install referrer. */
object JoinLinks {

    /**
     * Extracts the event code from `https://attnd.app/join/<code>/` or the dev server's
     * `https://dev.attnd.app/join/<code>/` ([PlanShare.LINK_HOSTS], with or without `www.`, trailing slash,
     * query or fragment): a dev event's QR codes and links name the dev server, as on iOS. The scheme, host and
     * `join` segment are read in any case (an all-caps QR code, or a link typed into the code field, which
     * capitalises); the code is kept as written (the server looks it up in any case). A bare code (no scheme, no
     * slash) is returned trimmed. Returns null for any other URL.
     */
    fun parseJoinCode(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (!value.contains("/") && !value.contains(":")) return value

        val uri = try {
            URI(if (value.contains("://")) value else "https://$value")
        } catch (_: Exception) {
            return null // Not logged: text that isn't a link (a typed code, a stray QR code) is no join link.
        }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        if (host !in PlanShare.LINK_HOSTS) return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        if (segments.size < 2 || !segments[0].equals("join", ignoreCase = true)) return null
        // URI.path is already percent-decoded.
        return segments[1].trim().takeIf { it.isNotEmpty() }
    }

    /**
     * API-026: the organizer's preview token of a join link (`https://attnd.app/join/<code>/?preview=<token>`,
     * an App Link, a scanned QR or a pasted link): only plain token characters (ASCII letters, digits,
     * `-_.:`), at most 512; null for anything else (also a bare code or a non-join URL). Never log or show it.
     */
    fun previewToken(raw: String?): String? {
        val token = joinQuery(raw, "preview") ?: return null
        if (token.isEmpty() || token.length > MAX_PREVIEW_TOKEN) return null
        return token.takeIf { t -> t.all { it.isAsciiLetterOrDigit() || it in "-_.:" } }
    }

    /**
     * An attended customer-journey run's attend token in a join link (`…/join/<code>/?journey=<token>`, attnd-web
     * docs/system/journey.md → Attended runs): 24 hex characters, lowercased; null for anything else. Only dev and
     * debug builds off production act on it (`AppGraph.journeyMark`).
     */
    fun journeyToken(raw: String?): String? =
        joinQuery(raw, JOURNEY_PARAMETER)?.lowercase()?.takeIf { t -> t.length == 24 && t.all { it in '0'..'9' || it in 'a'..'f' } }

    const val JOURNEY_PARAMETER = "journey"

    /** The value of query parameter [name] of a join link, trimmed; null without one (or for a bare code). */
    private fun joinQuery(raw: String?, name: String): String? {
        val value = raw?.trim().orEmpty()
        if (parseJoinCode(value) == null || !value.contains("/")) return null
        val uri = try {
            URI(if (value.contains("://")) value else "https://$value")
        } catch (_: Exception) {
            return null // Not logged: text that isn't a link (a typed code, a stray QR code) is no join link.
        }
        return uri.rawQuery.orEmpty().split('&')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && decode(it[0]) == name }
            ?.let { decode(it[1]).trim() }
    }

    private const val MAX_PREVIEW_TOKEN = 512

    private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

    /** A shared plan / item link (API-015): the event code and the still-encoded payload ([PlanShare.decode]). */
    data class ShareLink(val eventCode: String, val payload: String)

    /**
     * `https://attnd.app/p/<code>/<payload>` or `https://dev.attnd.app/p/…` ([PlanShare.LINK_HOSTS], with or without
     * `www.`, a trailing slash, query or fragment) → its code and payload; null for anything else (also `/p/<code>/<payload>/qr.svg`).
     */
    fun parseShareLink(raw: String?): ShareLink? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val uri = try {
            URI(if (value.contains("://")) value else "https://$value")
        } catch (_: Exception) {
            return null // Not logged: text that isn't a link (a typed code, a stray QR code) is no join link.
        }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        if (host !in PlanShare.LINK_HOSTS) return null
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        if (segments.size != 3 || segments[0] != "p") return null
        val code = decode(segments[1]).trim()
        val payload = segments[2].trim()
        if (code.isEmpty() || payload.isEmpty()) return null
        return ShareLink(code, payload)
    }

    /**
     * Extracts `event_code` from a Play install referrer string such as `event_code=FWFM2026`
     * (the server links to the Play Store with `referrer=event_code%3D<code>`).
     * Handles extra parameters and a still-encoded referrer.
     */
    fun parseReferrerEventCode(referrer: String?): String? {
        var value = referrer?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (!value.contains('=') && value.contains("%3D", ignoreCase = true)) value = decode(value)
        return value.split('&')
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && decode(it[0]) == "event_code" }
            ?.let { decode(it[1]).trim() }
            ?.takeIf { it.isNotEmpty() }
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8)
    } catch (_: Exception) {
        value // Not logged: a value that isn't URL-encoded is used as it is.
    }
}
