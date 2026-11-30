import HealthKit
import OpenWearablesHealthSDK

/// What the app asks Apple Health for. These are the types an Apple Watch (or a phone
/// carried with it) writes and that the Open Wearables SDK knows how to send. Nutrition,
/// reproductive health, glucose and insulin are deliberately left out.
enum WatchTypes {
    static let sdkTypes: [HealthDataType] = [
        // Activity
        .steps, .distanceWalkingRunning, .distanceCycling, .flightsClimbed,
        .activeEnergy, .basalEnergy, .restingEnergy,
        // Heart and breathing
        .heartRate, .restingHeartRate, .heartRateVariabilitySDNN, .heartRateRecoveryOneMinute,
        .oxygenSaturation, .respiratoryRate, .vo2Max,
        // Mobility
        .walkingSpeed, .walkingStepLength, .walkingAsymmetryPercentage,
        .walkingDoubleSupportPercentage, .sixMinuteWalkTestDistance,
        // Body, sleep, workouts
        .bodyMass, .bodyTemperature, .bmi, .bodyFatPercentage, .height, .waistCircumference,
        .bloodPressureSystolic, .bloodPressureDiastolic,
        .sleep, .mindfulSession, .workout,
        .runningPower, .runningVerticalOscillation, .runningGroundContactTime,
        .cyclingPower, .cyclingCadence, .cyclingSpeed,
    ]

    /// The same types as HealthKit objects, with a label, for the on-device inventory.
    /// (The SDK keeps its own mapping internal, so this list is repeated here.)
    static let inventory: [(label: String, type: HKSampleType)] = {
        func q(_ id: HKQuantityTypeIdentifier, _ label: String) -> (String, HKSampleType)? {
            HKObjectType.quantityType(forIdentifier: id).map { (label, $0) }
        }
        var items: [(String, HKSampleType)?] = [
            q(.stepCount, "Steps"), q(.distanceWalkingRunning, "Walking + running distance"),
            q(.distanceCycling, "Cycling distance"), q(.flightsClimbed, "Flights climbed"),
            q(.activeEnergyBurned, "Active energy"), q(.basalEnergyBurned, "Resting energy"),
            q(.appleExerciseTime, "Exercise minutes (SDK cannot send)"),
            q(.appleStandTime, "Stand minutes (SDK cannot send)"),
            q(.heartRate, "Heart rate"), q(.restingHeartRate, "Resting heart rate"),
            q(.walkingHeartRateAverage, "Walking heart rate average (SDK cannot send)"),
            q(.heartRateVariabilitySDNN, "Heart rate variability (SDNN)"),
            q(.heartRateRecoveryOneMinute, "Heart rate recovery"),
            q(.oxygenSaturation, "Blood oxygen"), q(.respiratoryRate, "Respiratory rate"),
            q(.vo2Max, "VO2 max"),
            q(.walkingSpeed, "Walking speed"), q(.walkingStepLength, "Walking step length"),
            q(.walkingAsymmetryPercentage, "Walking asymmetry"),
            q(.walkingDoubleSupportPercentage, "Walking double support"),
            q(.sixMinuteWalkTestDistance, "Six-minute walk distance"),
            q(.bodyMass, "Body mass"), q(.bodyTemperature, "Body temperature"),
            q(.bodyMassIndex, "Body mass index"), q(.bodyFatPercentage, "Body fat percentage"),
            q(.height, "Height"), q(.waistCircumference, "Waist circumference"),
            q(.bloodPressureSystolic, "Blood pressure, systolic"),
            q(.bloodPressureDiastolic, "Blood pressure, diastolic"),
            q(.appleSleepingWristTemperature, "Sleeping wrist temperature (SDK cannot send)"),
            q(.environmentalAudioExposure, "Environmental sound level (SDK cannot send)"),
            q(.headphoneAudioExposure, "Headphone audio level (SDK cannot send)"),
            q(.runningPower, "Running power"), q(.runningVerticalOscillation, "Running vertical oscillation"),
            q(.runningGroundContactTime, "Running ground contact time"),
            q(.cyclingPower, "Cycling power"), q(.cyclingCadence, "Cycling cadence"),
            q(.cyclingSpeed, "Cycling speed"),
            q(.atrialFibrillationBurden, "AFib burden (SDK cannot send)"),
        ]
        if let sleep = HKObjectType.categoryType(forIdentifier: .sleepAnalysis) { items.append(("Sleep", sleep)) }
        if let mind = HKObjectType.categoryType(forIdentifier: .mindfulSession) { items.append(("Mindful sessions", mind)) }
        if let ecg = HKObjectType.electrocardiogramType() as HKSampleType? { items.append(("ECG recordings (SDK cannot send)", ecg)) }
        items.append(("Workouts", HKObjectType.workoutType()))
        return items.compactMap { $0 }.map { (label: $0.0, type: $0.1) }
    }()
}
