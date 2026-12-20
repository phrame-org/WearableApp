import XCTest
@testable import PromopSync

final class WorkoutsTests: XCTestCase {
    func testDecodesWorkoutsWithAndWithoutOptionalFields() throws {
        let json = """
        {"workouts": [
          {"id": "a1", "source": "garmin", "source_label": "Garmin", "activity_type": "running",
           "activity_label": "Running", "title": "Morning run", "start": "2026-12-18T07:00:00Z",
           "end": "2026-12-18T07:45:30.500Z", "duration_minutes": 45.5, "distance_km": 8.2,
           "active_energy_kcal": 510, "avg_heart_rate": 152, "max_heart_rate": 178},
          {"id": "b2", "source": "apple", "source_label": "Apple Health", "activity_type": "yoga",
           "activity_label": "Yoga", "title": null, "start": "2026-12-17T18:00:00Z",
           "end": "2026-12-17T18:30:00Z", "duration_minutes": 30, "distance_km": null,
           "active_energy_kcal": null, "avg_heart_rate": null, "max_heart_rate": null}]}
        """.data(using: .utf8)!
        let list = try Workout.decodeList(json)
        XCTAssertEqual(list.map(\.id), ["a1", "b2"])
        XCTAssertEqual(list[0].sourceLabel, "Garmin")
        XCTAssertEqual(list[0].distanceKm, 8.2)
        XCTAssertEqual(list[0].maxHeartRate, 178)
        XCTAssertNil(list[1].title)
        XCTAssertNil(list[1].avgHeartRate)
        XCTAssertEqual(list[1].durationMinutes, 30)
    }

    func testAWorkoutFromSeveralDevicesNamesThemAll() throws {
        let json = """
        {"workouts": [
          {"id": "Garmin:1", "source": "Garmin", "source_label": "Garmin", "activity_type": "running",
           "activity_label": "Running", "title": null, "start": "2026-12-18T07:00:00Z", "end": "2026-12-18T07:45:00Z",
           "duration_minutes": 45, "distance_km": 8.2, "active_energy_kcal": null, "avg_heart_rate": null,
           "max_heart_rate": null,
           "sources": [{"source": "Garmin", "source_label": "Garmin"}, {"source": "Apple", "source_label": "Apple Health"}]},
          {"id": "o", "source": "Oura", "source_label": "Oura Ring", "activity_type": "yoga", "activity_label": "Yoga",
           "title": null, "start": "2026-12-17T18:00:00Z", "end": "2026-12-17T18:30:00Z", "duration_minutes": 30,
           "distance_km": null, "active_energy_kcal": null, "avg_heart_rate": null, "max_heart_rate": null}]}
        """.data(using: .utf8)!
        let list = try Workout.decodeList(json)
        XCTAssertEqual(list[0].deviceLabels, "Garmin + Apple Health")
        XCTAssertEqual(list[0].devices.map(\.source), ["Garmin", "Apple"])
        // An older server sends no list: the one device.
        XCTAssertEqual(list[1].deviceLabels, "Oura Ring")
    }

    func testABadSourcesEntryNeverDropsTheWorkout() throws {
        let json = """
        {"workouts": [
          {"id": "a", "source": "Garmin", "source_label": "Garmin", "activity_type": "running", "activity_label": "Running",
           "title": null, "start": "2026-12-18T07:00:00Z", "end": "2026-12-18T07:45:00Z", "duration_minutes": 45,
           "distance_km": null, "active_energy_kcal": null, "avg_heart_rate": null, "max_heart_rate": null,
           "sources": [5, {"source": null}, {"source": "Garmin"}, {"source": "Garmin", "source_label": "Garmin"},
                       {"source": "Apple", "source_label": null}]},
          {"id": "b", "source": "Oura", "source_label": "Oura Ring", "activity_type": "yoga", "activity_label": "Yoga",
           "title": null, "start": "2026-12-17T18:00:00Z", "end": "2026-12-17T18:30:00Z", "duration_minutes": 30,
           "distance_km": null, "active_energy_kcal": null, "avg_heart_rate": null, "max_heart_rate": null,
           "sources": "nope"}]}
        """.data(using: .utf8)!
        let list = try Workout.decodeList(json)
        XCTAssertEqual(list.map(\.id), ["a", "b"])
        XCTAssertEqual(list[0].deviceLabels, "Garmin + Apple")
        XCTAssertEqual(list[1].deviceLabels, "Oura Ring")
    }

    func testOneUnreadableItemDoesNotDropTheRest() throws {
        let json = """
        {"workouts": [
          {"id": "bad"},
          {"id": "ok", "source": "oura", "source_label": "Oura", "activity_type": "yoga", "activity_label": "Yoga",
           "title": null, "start": "2026-12-17T18:00:00Z", "end": "2026-12-17T18:30:00Z", "duration_minutes": 30,
           "distance_km": null, "active_energy_kcal": null, "avg_heart_rate": null, "max_heart_rate": null}]}
        """.data(using: .utf8)!
        XCTAssertEqual(try Workout.decodeList(json).map(\.id), ["ok"])
    }

    func testABodyThatIsNotAWorkoutsListStillThrows() {
        XCTAssertThrowsError(try Workout.decodeList(Data("{}".utf8)))
    }
}
