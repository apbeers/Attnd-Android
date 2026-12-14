package com.arcu.attnd.domain

import java.security.MessageDigest

/*
 * API-036: links for everyone involved (places, performers, the organizer and sponsors) and link taps.
 * Contract: attnd-web `API_V2.md` → Context (Links for everyone involved) and `usage/` (`link_tap`);
 * spec: `docs/shared/screens.md` (Links for everyone involved).
 */

/** What a link is, from its host (the server derives it); unknown or missing → [WEBSITE]. */
enum class LinkKind(val key: String, val label: String) {
    WEBSITE("website", "Website"),
    INSTAGRAM("instagram", "Instagram"),
    FACEBOOK("facebook", "Facebook"),
    TIKTOK("tiktok", "TikTok"),
    X("x", "X"),
    YOUTUBE("youtube", "YouTube"),
    SPOTIFY("spotify", "Spotify"),
    APPLE_MUSIC("apple_music", "Apple Music"),
    BANDCAMP("bandcamp", "Bandcamp"),
    SOUNDCLOUD("soundcloud", "SoundCloud"),
    LINKEDIN("linkedin", "LinkedIn"),
    THREADS("threads", "Threads"),
    BLUESKY("bluesky", "Bluesky"),
    LINKTREE("linktree", "Linktree"),
    TICKETS("tickets", "Tickets"),
    ;

    companion object {
        /** Case-insensitive; anything unknown (or missing, from older servers) is [WEBSITE]. */
        fun of(key: String?): LinkKind = entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: WEBSITE
    }
}

/** `event.context.involved[].role`; unknown → [OTHER]. */
enum class InvolvedRole(val key: String, val label: String) {
    ORGANIZER("organizer", "Organizer"),
    SPONSOR("sponsor", "Sponsor"),
    PARTNER("partner", "Partner"),
    PRESENTER("presenter", "Presenter"),
    VENDOR("vendor", "Vendor"),
    OTHER("other", ""),
    ;

    companion object {
        fun of(key: String?): InvolvedRole = entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: OTHER
    }
}

/** One of the people or organisations behind the event (`event.context.involved`, ≤ 20). */
data class InvolvedParty(
    val name: String,
    val role: InvolvedRole = InvolvedRole.OTHER,
    val note: String = "",
    val links: List<ContextLink> = emptyList(),
)

/** Who a tapped link belongs to: the usage target (`e` / `l<id>` / `s<id>`) and the log's `target`. */
enum class LinkTarget(val logName: String) {
    EVENT("event"),
    INVOLVED("involved"),
    LOCATION("location"),
    SCHEDULE_ITEM("schedule_item"),
    PERFORMER("performer"),
}

/**
 * One tap on a link: [id] is the location id ([LinkTarget.LOCATION]) or the schedule item id
 * ([LinkTarget.SCHEDULE_ITEM], [LinkTarget.PERFORMER]); null for the event's links and `involved`.
 * [url] exactly as the bundle sent it.
 */
data class LinkTap(val target: LinkTarget, val id: Int?, val url: String, val kind: LinkKind) {

    /** The usage `link_tap` detail: `e.1a2b3c4d`, `l42.1a2b3c4d`, `s7.1a2b3c4d`; null without the id it needs. */
    val usageDetail: String?
        get() {
            val prefix = when (target) {
                LinkTarget.EVENT, LinkTarget.INVOLVED -> "e"
                LinkTarget.LOCATION -> "l${id ?: return null}"
                LinkTarget.SCHEDULE_ITEM, LinkTarget.PERFORMER -> "s${id ?: return null}"
            }
            return "$prefix.${LinkTaps.hash(url)}"
        }
}

object LinkTaps {
    const val METRIC = "link_tap"

    /** The first 8 lower-case hex characters of the SHA-256 of [url] (UTF-8, as sent). */
    fun hash(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .take(4).joinToString("") { "%02x".format(it) }
}

/** The "Organizer & sponsors" list's words. */
object InvolvedText {
    const val TITLE = "Organizer & sponsors"
}
