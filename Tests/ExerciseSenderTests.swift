import HealthKit
import XCTest
@testable import PromopSync

/// Apple Exercise Time records carry the SDK's `source` object, and the last 30 days are sent
/// again once after the update that added it (#61).
final class ExerciseSenderTests: XCTestCase {
    private let os = OperatingSystemVersion(majorVersion: 26, minorVersion: 2, patchVersion: 1)

    private func source(appId: String = "com.apple.health.0A1B2C3D", name: String = "A Watch",
                        productType: String? = nil, deviceName: String? = nil,
                        manufacturer: String? = nil, hardware: String? = nil,
                        software: String? = nil) -> [String: Any] {
        ExerciseSender.source(bundleIdentifier: appId, name: name, productType: productType,
                              deviceName: deviceName, deviceManufacturer: manufacturer,
                              deviceHardwareVersion: hardware, deviceSoftwareVersion: software,
                              operatingSystemVersion: os)
    }

    // MARK: Source

    func testAWatchProductTypeIsAWatchAndTheModelIsSentAsGiven() {
        let s = source(productType: "Watch7,3", deviceName: "Apple Watch", manufacturer: "Apple Inc.",
                       hardware: "Watch7,3", software: "26.2")
        XCTAssertEqual(s["appId"] as? String, "com.apple.health.0A1B2C3D")
        XCTAssertEqual(s["name"] as? String, "A Watch")
        XCTAssertEqual(s["deviceType"] as? String, "watch")
        XCTAssertEqual(s["deviceModel"] as? String, "Watch7,3")
        XCTAssertEqual(s["deviceName"] as? String, "Apple Watch")
        XCTAssertEqual(s["deviceManufacturer"] as? String, "Apple Inc.")
        XCTAssertEqual(s["deviceHardwareVersion"] as? String, "Watch7,3")
        XCTAssertEqual(s["deviceSoftwareVersion"] as? String, "26.2")
        XCTAssertTrue(s["deviceId"] is NSNull)
        XCTAssertTrue(s["recordingMethod"] is NSNull)
        XCTAssertEqual(s["operatingSystemVersion"] as? [String: Int],
                       ["majorVersion": 26, "minorVersion": 2, "patchVersion": 1])
    }

    func testAnIPhoneOrIPadProductTypeIsAPhone() {
        XCTAssertEqual(source(productType: "iPhone16,1")["deviceType"] as? String, "phone")
        XCTAssertEqual(source(productType: "iPad14,3")["deviceType"] as? String, "phone")
        XCTAssertEqual(source(productType: "iPhone16,1")["deviceModel"] as? String, "iPhone16,1")
    }

    func testTheProductTypeDecidesBeforeTheDeviceName() {
        XCTAssertEqual(source(productType: "iPhone16,1", deviceName: "Apple Watch")["deviceType"] as? String,
                       "phone")
    }

    func testWithoutAProductTypeTheDeviceNameDecides() {
        let watch = source(deviceName: "Apple Watch")
        XCTAssertEqual(watch["deviceType"] as? String, "watch")
        XCTAssertTrue(watch["deviceModel"] is NSNull)
        XCTAssertEqual(source(deviceName: "iPhone")["deviceType"] as? String, "phone")
        // A product type that names neither falls back to the name too.
        XCTAssertEqual(source(productType: "Mac15,6", deviceName: "Apple Watch")["deviceType"] as? String,
                       "watch")
    }

    func testAnUnknownDeviceHasANullType() {
        XCTAssertTrue(source()["deviceType"] is NSNull)
        XCTAssertTrue(source(productType: "Mac15,6", deviceName: "A ring")["deviceType"] is NSNull)
        // As in the SDK, an iPad is told by its product type only.
        XCTAssertTrue(source(deviceName: "iPad")["deviceType"] is NSNull)
        XCTAssertNil(ExerciseSender.deviceType(productType: nil, deviceName: nil))
    }

    func testUnknownValuesAreJSONNullsAndTheVersionKeysAreLeftOut() throws {
        let s = source()
        XCTAssertEqual(Set(s.keys), ["appId", "name", "deviceId", "deviceName", "deviceManufacturer",
                                     "deviceModel", "deviceType", "recordingMethod",
                                     "operatingSystemVersion"])
        for key in ["deviceId", "deviceName", "deviceManufacturer", "deviceModel", "deviceType",
                    "recordingMethod"] {
            XCTAssertTrue(s[key] is NSNull, key)
        }
        let json = String(decoding: try JSONSerialization.data(withJSONObject: s, options: [.sortedKeys]),
                          as: UTF8.self)
        XCTAssertTrue(json.contains(#""deviceType":null"#), json)
        XCTAssertTrue(json.contains(#""deviceModel":null"#), json)
    }

    func testARecordKeepsItsKeysAndGainsTheSource() throws {
        let type = try XCTUnwrap(HKObjectType.quantityType(forIdentifier: .appleExerciseTime))
        let start = Date(timeIntervalSince1970: 1_797_000_000)
        let device = HKDevice(name: "Apple Watch", manufacturer: "Apple Inc.", model: "Watch",
                              hardwareVersion: "Watch7,3", firmwareVersion: nil, softwareVersion: "26.2",
                              localIdentifier: nil, udiDeviceIdentifier: nil)
        let sample = HKQuantitySample(type: type, quantity: HKQuantity(unit: .minute(), doubleValue: 3),
                                      start: start, end: start.addingTimeInterval(180),
                                      device: device, metadata: nil)
        let formatter = ISO8601DateFormatter()
        let r = ExerciseSender.record(sample, formatter)

        XCTAssertEqual(r["id"] as? String, sample.uuid.uuidString)
        XCTAssertEqual(r["type"] as? String, "HKQuantityTypeIdentifierAppleExerciseTime")
        XCTAssertEqual(r["startDate"] as? String, formatter.string(from: start))
        XCTAssertEqual(r["endDate"] as? String, formatter.string(from: start.addingTimeInterval(180)))
        XCTAssertNotNil(r["zoneOffset"] as? String)
        XCTAssertEqual(r["value"] as? Double, 3)
        XCTAssertEqual(r["unit"] as? String, "min")
        XCTAssertEqual(Set(r.keys), ["id", "type", "startDate", "endDate", "zoneOffset", "source",
                                     "value", "unit"])

        let s = try XCTUnwrap(r["source"] as? [String: Any])
        XCTAssertEqual(s["deviceName"] as? String, "Apple Watch")
        XCTAssertEqual(s["deviceManufacturer"] as? String, "Apple Inc.")
        XCTAssertEqual(s["deviceHardwareVersion"] as? String, "Watch7,3")
        XCTAssertEqual(s["deviceSoftwareVersion"] as? String, "26.2")
        XCTAssertNotNil(s["appId"] as? String)
        XCTAssertNotNil(s["operatingSystemVersion"] as? [String: Int])
        XCTAssertTrue(JSONSerialization.isValidJSONObject(r))
    }

    // MARK: The one resend

    private func emptyDefaults() throws -> UserDefaults {
        let name = "ExerciseSenderTests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        addTeardownBlock { defaults.removePersistentDomain(forName: name) }
        return defaults
    }

    private func archived(_ anchor: HKQueryAnchor) throws -> Data {
        try NSKeyedArchiver.archivedData(withRootObject: anchor, requiringSecureCoding: true)
    }

    /// The state an install is in before the update: a saved place and no mark.
    private func defaultsFromBeforeTheUpdate(anchor: HKQueryAnchor) throws -> UserDefaults {
        let defaults = try emptyDefaults()
        defaults.set(try archived(anchor), forKey: ExerciseSender.anchorKey)
        return defaults
    }

    func testTheFirstSendAfterTheUpdatePassesOverTheSavedPlace() throws {
        let old = HKQueryAnchor(fromValue: 41)
        let defaults = try defaultsFromBeforeTheUpdate(anchor: old)
        XCTAssertNil(ExerciseSender.savedAnchor(in: defaults))       // so it reads the last 30 days
    }

    func testASendThatFailsLeavesThePlaceAndTheResendDue() throws {
        let old = HKQueryAnchor(fromValue: 41)
        let defaults = try defaultsFromBeforeTheUpdate(anchor: old)
        // A send that fails reads the place and never saves: nothing is written.
        XCTAssertNil(ExerciseSender.savedAnchor(in: defaults))
        XCTAssertEqual(defaults.data(forKey: ExerciseSender.anchorKey), try archived(old))
        XCTAssertNil(defaults.object(forKey: ExerciseSender.resendKey))
        XCTAssertNil(ExerciseSender.savedAnchor(in: defaults))       // the next send tries the 30 days again
    }

    func testTheResendHappensOnce() throws {
        let defaults = try defaultsFromBeforeTheUpdate(anchor: HKQueryAnchor(fromValue: 41))
        XCTAssertNil(ExerciseSender.savedAnchor(in: defaults))
        let new = HKQueryAnchor(fromValue: 57)
        ExerciseSender.save(new, in: defaults)                       // every batch was accepted

        XCTAssertEqual(defaults.integer(forKey: ExerciseSender.resendKey), ExerciseSender.resendVersion)
        XCTAssertEqual(defaults.data(forKey: ExerciseSender.anchorKey), try archived(new))
        // Every later send, and every later launch, goes on from the saved place.
        XCTAssertNotNil(ExerciseSender.savedAnchor(in: defaults))
        let later = HKQueryAnchor(fromValue: 63)
        ExerciseSender.save(later, in: defaults)
        XCTAssertNotNil(ExerciseSender.savedAnchor(in: defaults))
        XCTAssertEqual(defaults.data(forKey: ExerciseSender.anchorKey), try archived(later))
    }

    func testSavingNoAnchorChangesNothing() throws {
        let old = HKQueryAnchor(fromValue: 41)
        let defaults = try defaultsFromBeforeTheUpdate(anchor: old)
        ExerciseSender.save(nil, in: defaults)
        XCTAssertEqual(defaults.data(forKey: ExerciseSender.anchorKey), try archived(old))
        XCTAssertNil(ExerciseSender.savedAnchor(in: defaults))       // still due
    }

    func testANewInstallReadsThirtyDaysOnceAndIsNotAskedAgain() throws {
        let defaults = try emptyDefaults()
        XCTAssertNil(ExerciseSender.savedAnchor(in: defaults))
        ExerciseSender.save(HKQueryAnchor(fromValue: 5), in: defaults)
        XCTAssertNotNil(ExerciseSender.savedAnchor(in: defaults))
    }

    func testResetForgetsThePlaceBeforeAndAfterTheResend() throws {
        // On disconnect before the resend happened: the next send reads 30 days either way.
        let before = try defaultsFromBeforeTheUpdate(anchor: HKQueryAnchor(fromValue: 41))
        ExerciseSender.reset(in: before)
        XCTAssertNil(before.data(forKey: ExerciseSender.anchorKey))
        XCTAssertNil(ExerciseSender.savedAnchor(in: before))

        // After it: the place is gone, the next send reads 30 days and saves its place again.
        let after = try emptyDefaults()
        ExerciseSender.save(HKQueryAnchor(fromValue: 57), in: after)
        ExerciseSender.reset(in: after)
        XCTAssertNil(after.data(forKey: ExerciseSender.anchorKey))
        XCTAssertNil(ExerciseSender.savedAnchor(in: after))
        ExerciseSender.save(HKQueryAnchor(fromValue: 60), in: after)
        XCTAssertNotNil(ExerciseSender.savedAnchor(in: after))
    }
}
