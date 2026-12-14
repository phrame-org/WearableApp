package org.phrame.promop

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The three wearable clouds Promop connects to by OAuth; the same routes serve each. */
enum class Service(val slug: String, val label: String, val hasSync: Boolean, val blurb: String) {
    GARMIN("garmin", "Garmin", false, "Your Garmin Connect account sends each new day to Promop by itself after your watch syncs."),
    OURA("oura", "Oura", true, "Promop reads your sleep, readiness and activity from your Oura account."),
    WHOOP("whoop", "WHOOP", true, "Promop reads your recovery, sleep, strain and workouts from your WHOOP account."),
}

data class ConnectionStatus(val configured: Boolean = true, val connected: Boolean = false, val lastSyncAt: String? = null)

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
