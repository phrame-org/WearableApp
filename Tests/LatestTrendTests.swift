import XCTest
@testable import PromopSync

final class LatestTrendTests: XCTestCase {
    private func metric(_ field: String, _ values: [Double]) throws -> SummaryMetric {
        let days = values.enumerated().map {
            #"{"date":"2026-12-\#(10 + $0.offset)","value":\#($0.element),"in_window":true,"counted":true,"status":"ok"}"#
        }.joined(separator: ",")
        let json = #"{"field":"\#(field)","label":"l","statistic":"s","aggregate":"a","value":1,"days":[\#(days)],"sources":[]}"#
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        return try decoder.decode(SummaryMetric.self, from: Data(json.utf8))
    }

    func testAJumpInStepsIsGoodAndADropInDeepSleepIsBad() throws {
        XCTAssertEqual(try metric("median_daily_steps_30d", [100, 100, 100, 150]).trend(today: "2026-12-14"), .good)
        XCTAssertEqual(try metric("deep_sleep_hours_avg_30d", [2, 2, 2, 1.5]).trend(today: "2026-12-14"), .bad)
        XCTAssertEqual(try metric("resting_heart_rate_avg_30d", [60, 60, 60, 70]).trend(today: "2026-12-14"), .bad)
    }

    func testSmallChangesAndUndirectedMetricsAreNeutral() throws {
        XCTAssertEqual(try metric("median_daily_steps_30d", [100, 100, 100, 110]).trend(today: "2026-12-14"), .neutral)
        XCTAssertEqual(try metric("body_mass_avg_30d", [70, 70, 70, 90]).trend(today: "2026-12-14"), .neutral)
        XCTAssertEqual(try metric("median_daily_steps_30d", [100, 100, 150]).trend(today: "2026-12-14"), .neutral)
    }

    func testTheArrowFollowsTheValueWhetherOrNotItIsGoodNews() throws {
        XCTAssertEqual(try metric("body_mass_avg_30d", [70, 70, 70, 90]).movement(today: "2026-12-14"), .up)
        XCTAssertEqual(try metric("resting_heart_rate_avg_30d", [60, 60, 60, 50]).movement(today: "2026-12-14"), .down)
        XCTAssertEqual(try metric("median_daily_steps_30d", [100, 100, 100, 110]).movement(today: "2026-12-14"), .flat)
        XCTAssertEqual(try metric("skin_temp_deviation_avg_30d", [0, 0, 0, 0.1]).movement(today: "2026-12-14"), .flat)
        XCTAssertNil(try metric("median_daily_steps_30d", [100, 100, 150]).movement(today: "2026-12-14"))
    }

    func testTodaysSleepIsLastNightAndIsUsed() throws {
        for field in ["deep_sleep_hours_avg_30d", "awake_hours_avg_30d"] {
            XCTAssertEqual(try metric(field, [2, 2, 2, 2, 1]).latest(today: "2026-12-14")?.value, 1)
        }
        XCTAssertEqual(try metric("deep_sleep_hours_avg_30d", [2, 2, 2, 2, 1]).trend(today: "2026-12-14"), .bad)
    }

    func testTodaysWeighInIsUsed() throws {
        let m = try metric("body_mass_avg_30d", [70, 70, 70, 70, 90])
        XCTAssertEqual(m.latest(today: "2026-12-14")?.value, 90)
        XCTAssertEqual(m.movement(today: "2026-12-14"), .up)
    }

    func testTodayIsLeftOut() throws {
        let m = try metric("median_daily_steps_30d", [100, 100, 100, 150, 5])
        XCTAssertEqual(m.latest(today: "2026-12-14")?.value, 150)
        XCTAssertEqual(m.trend(today: "2026-12-14"), .good)
    }
}
