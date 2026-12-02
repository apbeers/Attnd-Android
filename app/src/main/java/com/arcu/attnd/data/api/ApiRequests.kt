package com.arcu.attnd.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Request bodies the app sends (see API_V2.md). The app writes them and never decodes them, so their required
 * fields stay required (a join without a device id is a bug here, not a lenient-decoding case); the responses in
 * ApiDtos.kt are the lenient side (arch rule `dto-fields-defaulted` reads that file, not this one).
 */

const val PLATFORM = "android"

@Serializable
data class JoinRequest(
    @SerialName("device_id") val deviceId: String,
    val platform: String = PLATFORM,
    @SerialName("push_token") val pushToken: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    /** API-026: the organizer's preview token from a "Preview on my phone" link; left out without one. Never logged. */
    @SerialName("preview_token") val previewToken: String? = null,
)

@Serializable
data class LeaveRequest(
    @SerialName("device_id") val deviceId: String,
)

@Serializable
data class DeviceRequest(
    @SerialName("device_id") val deviceId: String,
    val platform: String = PLATFORM,
    @SerialName("push_token") val pushToken: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    val subscribed: Boolean? = null,
)

/**
 * `POST events/<id>/usage/` (API-005): anonymous counts per 5-minute window. Deliberately has no device id or
 * any other identifier; `detail` is left out when absent.
 */
@Serializable
data class UsageRequest(
    val platform: String = PLATFORM,
    val events: List<UsageEntryDto> = emptyList(),
)

@Serializable
data class UsageEntryDto(
    val name: String = "",
    val detail: String? = null,
    val count: Int = 1,
    /** ISO 8601 UTC start of the 5-minute window the counts fell in. */
    val at: String? = null,
)
