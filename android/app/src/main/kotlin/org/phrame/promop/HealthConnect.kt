package org.phrame.promop

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.feature.ExperimentalFeatureAvailabilityApi
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import kotlin.reflect.KClass

/** Reads the last days of Health Connect data the patient allowed, as Promop's record names. */
@OptIn(ExperimentalFeatureAvailabilityApi::class)
class HealthConnect(private val context: Context) {
    enum class Availability { READY, NEEDS_INSTALL, UNSUPPORTED }

    val availability: Availability
        get() = when (HealthConnectClient.getSdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> Availability.READY
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_INSTALL
            else -> Availability.UNSUPPORTED
        }

    /** Whether this phone lets an app read Health Connect while it is closed. */
    val backgroundSupported: Boolean
        get() = availability == Availability.READY && client.features.getFeatureStatus(
            HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    /** What to ask the patient for: the reads, plus background reading where the phone has it. */
    val toRequest: Set<String> get() = if (backgroundSupported) PERMISSIONS + BACKGROUND else PERMISSIONS

    suspend fun canReadInBackground() = client.permissionController.getGrantedPermissions().contains(BACKGROUND)

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun hasAllPermissions() = client.permissionController.getGrantedPermissions().containsAll(PERMISSIONS)

    class Result(val records: List<HcRecord>, val sleep: List<HcSleep>, val workouts: List<HcWorkout>)

    suspend fun read(days: Long = 30, now: Instant = Instant.now()): Result {
        val range = TimeRangeFilter.between(now.minus(Duration.ofDays(days)), now)
        val rec = mutableListOf<HcRecord>()
        suspend fun <T : Record> each(type: KClass<T>, use: (T) -> Unit) {
            var token: String? = null
            do {
                val r = client.readRecords(ReadRecordsRequest(type, range, pageSize = 1000, pageToken = token))
                r.records.forEach(use)
                token = r.pageToken?.takeIf { it.isNotEmpty() }
            } while (token != null)
        }
        each(StepsRecord::class) { rec += HcRecord("STEP_COUNT", it.metadata.id, it.startTime, it.endTime, it.count.toDouble(), "count", it.startZoneOffset, it.metadata.dataOrigin.packageName) }
        each(RestingHeartRateRecord::class) { rec += HcRecord("RESTING_HEART_RATE", it.metadata.id, it.time, null, it.beatsPerMinute.toDouble(), "bpm", it.zoneOffset, it.metadata.dataOrigin.packageName) }
        each(HeartRateVariabilityRmssdRecord::class) { rec += HcRecord("HEART_RATE_VARIABILITY", it.metadata.id, it.time, null, it.heartRateVariabilityMillis, "ms", it.zoneOffset, it.metadata.dataOrigin.packageName) }
        each(OxygenSaturationRecord::class) { rec += HcRecord("OXYGEN_SATURATION", it.metadata.id, it.time, null, it.percentage.value, "%", it.zoneOffset, it.metadata.dataOrigin.packageName) }
        each(RespiratoryRateRecord::class) { rec += HcRecord("RESPIRATORY_RATE", it.metadata.id, it.time, null, it.rate, "breaths/min", it.zoneOffset, it.metadata.dataOrigin.packageName) }
        each(Vo2MaxRecord::class) { rec += HcRecord("VO2_MAX", it.metadata.id, it.time, null, it.vo2MillilitersPerMinuteKilogram, "mL/min/kg", it.zoneOffset, it.metadata.dataOrigin.packageName) }
        each(FloorsClimbedRecord::class) { rec += HcRecord("FLOORS_CLIMBED", it.metadata.id, it.startTime, it.endTime, it.floors, "count", it.startZoneOffset, it.metadata.dataOrigin.packageName) }
        each(ActiveCaloriesBurnedRecord::class) { rec += HcRecord("ACTIVE_CALORIES_BURNED", it.metadata.id, it.startTime, it.endTime, it.energy.inKilocalories, "kcal", it.startZoneOffset, it.metadata.dataOrigin.packageName) }
        each(WeightRecord::class) { rec += HcRecord("WEIGHT", it.metadata.id, it.time, null, it.weight.inKilograms, "kg", it.zoneOffset, it.metadata.dataOrigin.packageName) }

        val sleep = mutableListOf<HcSleep>()
        each(SleepSessionRecord::class) { s ->
            if (s.stages.isEmpty()) sleep += HcSleep(s.metadata.id, "sleeping", s.startTime, s.endTime, s.startZoneOffset, s.metadata.dataOrigin.packageName)
            else s.stages.forEachIndexed { i, st ->
                sleep += HcSleep("${s.metadata.id}#$i", HealthPayload.stageName(st.stage), st.startTime, st.endTime, s.startZoneOffset, s.metadata.dataOrigin.packageName)
            }
        }
        val workouts = mutableListOf<HcWorkout>()
        each(ExerciseSessionRecord::class) { workouts += HcWorkout(it.metadata.id, it.startTime, it.endTime, it.startZoneOffset, it.metadata.dataOrigin.packageName) }
        return Result(rec, sleep, workouts)
    }

    companion object {
        const val BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        val PERMISSIONS: Set<String> = setOf(
            StepsRecord::class, RestingHeartRateRecord::class, HeartRateVariabilityRmssdRecord::class,
            OxygenSaturationRecord::class, RespiratoryRateRecord::class, Vo2MaxRecord::class,
            FloorsClimbedRecord::class, ActiveCaloriesBurnedRecord::class, WeightRecord::class,
            SleepSessionRecord::class, ExerciseSessionRecord::class,
        ).map { HealthPermission.getReadPermission(it) }.toSet()
    }
}
