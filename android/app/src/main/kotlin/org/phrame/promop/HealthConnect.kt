package org.phrame.promop

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.feature.ExperimentalFeatureAvailabilityApi
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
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
    val toRequest: Set<String> get() = if (backgroundSupported) PERMISSIONS + OPTIONAL_PERMISSIONS + BACKGROUND else PERMISSIONS + OPTIONAL_PERMISSIONS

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
        val sessions = mutableListOf<ExerciseSessionRecord>()
        each(ExerciseSessionRecord::class) { sessions += it }
        for (x in sessions) {
            val origin = x.metadata.dataOrigin
            // What the session held, as the same app recorded it. Each read stands alone: distance and
            // heart rate need their own permissions, which the patient may not have given.
            val energy = aggregateOf(x, origin, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
            val distance = aggregateOf(x, origin, DistanceRecord.DISTANCE_TOTAL)
            val avgHr = aggregateOf(x, origin, HeartRateRecord.BPM_AVG)
            val maxHr = aggregateOf(x, origin, HeartRateRecord.BPM_MAX)
            workouts += HcWorkout(x.metadata.id, x.startTime, x.endTime, x.startZoneOffset, origin.packageName,
                type = exerciseTypeName(x.exerciseType), title = x.title?.takeIf { it.isNotBlank() },
                distanceMeters = distance?.inMeters, activeEnergyKcal = energy?.inKilocalories,
                averageHeartRate = avgHr?.toDouble(), maxHeartRate = maxHr?.toDouble())
        }
        return Result(rec, sleep, workouts)
    }

    /** One aggregate over a session by the app that wrote it; null when there is none or it may not be read. */
    private suspend fun <T : Any> aggregateOf(x: ExerciseSessionRecord, origin: DataOrigin,
                                               metric: AggregateMetric<T>): T? = try {
        client.aggregate(AggregateRequest(setOf(metric), TimeRangeFilter.between(x.startTime, x.endTime), setOf(origin)))[metric]
    } catch (_: Exception) { null }

    companion object {
        /** Asked for, but not needed: a workout is sent without its distance or heart rate when they are refused. */
        val OPTIONAL_PERMISSIONS: Set<String> = setOf(DistanceRecord::class, HeartRateRecord::class)
            .map { HealthPermission.getReadPermission(it) }.toSet()

        const val BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        val PERMISSIONS: Set<String> = setOf(
            StepsRecord::class, RestingHeartRateRecord::class, HeartRateVariabilityRmssdRecord::class,
            OxygenSaturationRecord::class, RespiratoryRateRecord::class, Vo2MaxRecord::class,
            FloorsClimbedRecord::class, ActiveCaloriesBurnedRecord::class, WeightRecord::class,
            SleepSessionRecord::class, ExerciseSessionRecord::class,
        ).map { HealthPermission.getReadPermission(it) }.toSet()
    }
}

/** Health Connect's exercise type number as a readable lower-case name. */
fun exerciseTypeName(type: Int): String = when (type) {
    ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "running"
    ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walking"
    ExerciseSessionRecord.EXERCISE_TYPE_BIKING, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "cycling"
    ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking"
    ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "swimming"
    ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "yoga"
    ExerciseSessionRecord.EXERCISE_TYPE_PILATES -> "pilates"
    ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING -> "strength_training"
    ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "hiit"
    ExerciseSessionRecord.EXERCISE_TYPE_ROWING, ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "rowing"
    ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "elliptical"
    ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "dancing"
    ExerciseSessionRecord.EXERCISE_TYPE_GOLF -> "golf"
    ExerciseSessionRecord.EXERCISE_TYPE_TENNIS -> "tennis"
    ExerciseSessionRecord.EXERCISE_TYPE_SKIING, ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING -> "skiing"
    ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING -> "stair_climbing"
    ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS -> "calisthenics"
    ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING -> "stretching"
    else -> "other"
}
