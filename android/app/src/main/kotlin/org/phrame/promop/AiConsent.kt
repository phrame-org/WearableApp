package org.phrame.promop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import kotlin.coroutines.cancellation.CancellationException

/**
 * The member's choice about the AI-written summaries and workout tips, as `sdk/users/<id>/ai-consent/`
 * answers it. Off until the member turns it on: while not granted, Promop sends nothing to Anthropic.
 * [available]: whether this server can write them at all.
 */
data class AiConsent(val available: Boolean, val granted: Boolean)

/** One read of the choice. */
sealed interface AiConsentRead {
    data class Answered(val consent: AiConsent) : AiConsentRead
    /** An older server without the route (404): there is no switch, and nothing is asked for. */
    data object Unsupported : AiConsentRead
    /** No usable answer (no network, a refusal, a body that cannot be read): what was known stays. */
    data object Failed : AiConsentRead

    companion object {
        fun from(code: Int, body: String): AiConsentRead {
            if (code == 404) return Unsupported
            if (code != 200) return Failed
            return try {
                val j = JSONObject(body)
                val available = j.opt("available") as? Boolean
                val granted = j.opt("granted") as? Boolean
                if (available == null || granted == null) Failed else Answered(AiConsent(available, granted))
            } catch (_: Exception) { Failed }
        }
    }
}

/**
 * The choice as the screens see it. Summaries and tips are asked for and shown only while [granted]
 * is true, so not knowing counts as off. [account] is the record signed in right now, null when none.
 */
class AiConsentModel(
    private val account: () -> String?,
    private val read: suspend () -> AiConsentRead,
    private val write: suspend (Boolean) -> AiConsent,
) {
    var consent by mutableStateOf<AiConsent?>(null); private set
    var saving by mutableStateOf(false); private set
    var error by mutableStateOf(""); private set

    val available get() = consent?.available == true
    val granted get() = available && consent?.granted == true

    /** Whose choice [consent] is. */
    private var owner: String? = null
    /** Counts the member's own changes, so a read that began before one is dropped. */
    private var changes = 0

    suspend fun refresh() {
        val who = account()
        if (who != owner) { reset(); owner = who }
        if (who == null || saving) return
        val before = changes
        val answer = read()
        if (account() != who || owner != who || changes != before) return
        when (answer) {
            is AiConsentRead.Answered -> consent = answer.consent
            AiConsentRead.Unsupported -> consent = null
            AiConsentRead.Failed -> Unit
        }
    }

    /**
     * Saves the choice. Off takes effect at once, before Promop answers; on only when Promop has
     * saved it. A save that fails puts back what was there and says so.
     */
    suspend fun set(granted: Boolean) {
        if (!available || saving) return
        val who = account()
        val before = consent
        saving = true; error = ""; changes++
        if (!granted) consent = AiConsent(available = true, granted = false)
        try {
            val saved = write(granted)
            if (account() == who && owner == who) consent = saved
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (account() == who && owner == who) {
                consent = before
                error = "Your choice was not saved. Check your connection and try again."
            }
        } finally {
            saving = false
        }
    }

    /** Signed out, or another account: nothing known carries over. */
    fun reset() {
        consent = null; error = ""; owner = null
        changes++
    }
}

/**
 * What the member reads before turning the feature on. It states what Promop's
 * `wearable_section_summary` and `workout_insights` services send; change it with them,
 * with docs/privacy-policy.md and with the iOS app's copy (`AIConsent.swift`).
 */
object AiDisclosure {
    const val TITLE = "AI summaries and workout tips"
    const val PRIVACY_POLICY = "https://github.com/phrame-org/WearableApp/blob/main/docs/privacy-policy.md"
    const val INTRO = "If you turn this on, Promop, the server that holds your record, sends the figures below to Anthropic, whose AI model Claude writes a short summary and suggestions for each Wearables section, and tips about your workouts."
    val SENT = listOf(
        "Your 30-day figures in each section: activity and energy; sleep; body, such as weight, BMI and body fat; heart and breathing, such as heart rate, blood pressure and oxygen levels; and walking.",
        "For those figures, the values of your newest three days with data and how many days ago each was, and how the last 7 days compare with the days before.",
        "Your workouts of the last 30 days, added up by week and by type of activity (such as Running): numbers of workouts and days, minutes, distance and heart rates.",
        "Up to 12 workouts from the last three days: how many days ago, the time of day (such as morning), type of activity, minutes, distance, heart rates and active energy.",
        "With the workouts: your resting heart rate, heart rate variability and sleep duration.",
    )
    const val NOT_SENT = "Not sent: your name, email address, account or record number, dates, diagnoses, device names, or the titles of your workouts."
    const val INSTRUCTIONS = "Each request also carries instructions, the same for everyone, saying that many people who use this record are living with cancer or are in treatment. Your own diagnosis is not sent."
    const val WHY = "The figures are used only to write these summaries and tips. Anthropic processes them on PHRAME's behalf and does not use them to train its models. What it writes can be wrong and is not medical advice. You can turn this off at any time."
}
