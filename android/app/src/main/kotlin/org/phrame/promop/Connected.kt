package org.phrame.promop

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The three wearable clouds Promop connects to by OAuth; the same routes serve each. */
enum class Service(val slug: String, val label: String, val hasSync: Boolean, val blurb: String) {
    GARMIN("garmin", "Garmin", false, "Your Garmin Connect account sends each new day to Promop by itself after your watch syncs."),
    OURA("oura", "Oura", true, "Promop reads your sleep, readiness and activity from your Oura account."),
    WHOOP("whoop", "WHOOP", true, "Promop reads your recovery, sleep, strain and workouts from your WHOOP account."),
}

data class ConnectionStatus(val configured: Boolean = true, val connected: Boolean = false, val lastSyncAt: String? = null)

/** A time Promop sent ("2026-12-21T14:03:22.123456+00:00"), or null when it is not one. */
fun syncInstant(iso: String?): Instant? = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()

/** When a connected account was last read: the newest of their times, null when none has one. */
fun latestSync(statuses: Collection<ConnectionStatus>): Instant? =
    statuses.filter { it.connected }.mapNotNull { syncInstant(it.lastSyncAt) }.maxOrNull()

/**
 * The "Last sync" time of the Wearables screen: the newer of what the summary says arrived last (any
 * source, and read with the phone's own token) and the connected accounts' own times (which need the web
 * session, but move the moment a Refresh has read them).
 */
fun lastSync(summary: Summary?, statuses: Collection<ConnectionStatus>): Instant? =
    listOfNotNull(syncInstant(summary?.lastReceivedAt), latestSync(statuses)).maxOrNull()

/** A sync time as this phone writes one, in its own time zone: "21 Dec 2026, 14:03". */
fun Instant.shownAsSyncTime(zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
    atZone(zone).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))

/** An account's "Last sync" line; a time this app cannot read is shown as sent. */
fun ConnectionStatus.lastSyncLine(): String? = lastSyncAt?.let { "Last sync ${syncInstant(it)?.shownAsSyncTime() ?: it}" }

enum class ConnectOutcome {
    CONNECTED, DENIED, IN_USE, ERROR;

    fun message(s: Service) = when (this) {
        CONNECTED -> "Your ${s.label} account is connected. New data arrives here after your device next syncs with ${s.label}."
        DENIED -> "${s.label} did not connect your account: access was not approved on ${s.label}’s page."
        IN_USE -> "That ${s.label} account is already connected to another record here."
        ERROR -> "Your ${s.label} account could not be connected. Please try again."
    }

    companion object {
        /** The page Promop sends the browser back to (`/?garmin=connected`), or null for any other page. */
        fun parse(url: String, base: String, service: Service): ConnectOutcome? {
            val u = url.toHttpUrlOrNull() ?: return null
            val b = base.toHttpUrlOrNull() ?: return null
            if (u.host != b.host || (u.encodedPath != "/" && u.encodedPath.isNotEmpty())) return null
            return when (u.queryParameter(service.slug) ?: return null) {
                "connected" -> CONNECTED; "denied" -> DENIED; "in_use" -> IN_USE; else -> ERROR
            }
        }
    }
}

/** What Promop says about a saved Garmin Connect Personal API key: whether it can keep one, and does. */
data class GarminKey(val canSave: Boolean = false, val saved: Boolean = false)
