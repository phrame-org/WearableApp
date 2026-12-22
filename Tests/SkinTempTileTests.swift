import XCTest
@testable import PromopSync

/// The "Skin Temp. vs Baseline" tile (#56): the one figure whose days go below zero.
final class SkinTempTileTests: XCTestCase {
    private let field = "skin_temp_deviation_avg_30d"
    private let us = Locale(identifier: "en_US")

    private func summary(_ value: String, days: String = "[]", sources: String = "[]") throws -> Summary {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        let body = """
        {"last_sync_at":null,"coverage_ratio":null,"metrics":[
          {"field":"\(field)","metric":"skin_temperature_deviation","label":"Skin Temp. vs Baseline (\u{00B0}C)",
           "statistic":"mean","aggregate":"Mean of the nightly values","value":\(value),"days":\(days),"sources":\(sources)}]}
        """
        return try decoder.decode(Summary.self, from: Data(body.utf8))
    }

    private func day(_ date: String, _ value: String) -> String {
        #"{"date":"\#(date)","value":\#(value),"in_window":true,"counted":true,"status":"ok"}"#
    }

    func testTheTileIsLastOnTheBodyTab() throws {
        let body = tileSpecs(tab: "body")
        XCTAssertEqual(Array(body.map(\.field).suffix(2)), ["bone_mass_kg_avg_30d", field])
        let spec = try XCTUnwrap(body.last)
        XCTAssertEqual(spec.label, "Skin Temp. vs Baseline")
        XCTAssertEqual(spec.unit, "\u{00B0}C")
        XCTAssertEqual(spec.digits, 2)
        XCTAssertTrue(spec.signed)
        // No other tile is a difference from a baseline.
        let others = ["activity", "sleep", "body", "cardiovascular", "gait-mobility"].flatMap(tileSpecs(tab:))
        XCTAssertEqual(others.filter(\.signed).map(\.field), [field])
        XCTAssertTrue(tileSpecs(tab: "no-such-tab").isEmpty)
    }

    func testASignedNumberShowsWhichSideOfZeroItIsOn() {
        XCTAssertEqual(MetricValue.shown(0.3, digits: 2, signed: true, locale: us), "+0.30")
        XCTAssertEqual(MetricValue.shown(-0.12, digits: 2, signed: true, locale: us), "-0.12")
        XCTAssertEqual(MetricValue.shown(-2.5, digits: 2, signed: true, locale: us), "-2.50")
        XCTAssertEqual(MetricValue.shown(0, digits: 2, signed: true, locale: us), "0.00")
        // What rounds to zero has no sign: never "-0.00" or "+0.00".
        XCTAssertEqual(MetricValue.shown(-0.004, digits: 2, signed: true, locale: us), "0.00")
        XCTAssertEqual(MetricValue.shown(0.004, digits: 2, signed: true, locale: us), "0.00")
        XCTAssertEqual(MetricValue.number(-0.12).text(digits: 2, signed: true), MetricValue.shown(-0.12, digits: 2, signed: true))
    }

    func testOtherTilesAreShownAsBefore() {
        XCTAssertEqual(MetricValue.shown(52.4, digits: 1, locale: us), "52.4")
        XCTAssertEqual(MetricValue.shown(5178, digits: 0, locale: us), "5,178")
        // Unsigned, a number below zero still keeps its minus.
        XCTAssertEqual(MetricValue.shown(-0.12, digits: 2, locale: us), "-0.12")
        XCTAssertEqual(MetricValue.number(52.4).text(digits: 1), 52.4.formatted(.number.precision(.fractionLength(1))))
    }

    func testANegativeAverageAndItsDaysAreRead() throws {
        let days = "[\(day("2026-12-19", "0.31")),\(day("2026-12-20", "0")),\(day("2026-12-21", "-0.45"))]"
        let sources = #"[{"source":"Oura","label":"Oura Ring","value":-0.2,"days":[\#(day("2026-12-21", "-0.5"))]},"#
            + #"{"source":"Whoop","label":"WHOOP","value":0.1,"days":[\#(day("2026-12-21", "-0.4"))]}]"#
        let metric = try XCTUnwrap(summary("-0.12", days: days, sources: sources).metrics.first)
        XCTAssertEqual(metric.value?.number, -0.12)
        XCTAssertEqual(metric.days.map(\.value), [0.31, 0, -0.45])
        // The newest day is below zero and is still the day shown on the right of the tile.
        XCTAssertEqual(metric.latest?.value, -0.45)
        XCTAssertEqual(metric.sources.map { $0.value?.number }, [-0.2, 0.1])
        XCTAssertEqual(metric.sources.first?.days.first?.value, -0.5)
    }

    func testAnAverageOfZeroIsAFigureAndNullIsNoData() throws {
        let zero = try XCTUnwrap(summary("0").metrics.first)
        XCTAssertEqual(zero.value?.number, 0)
        XCTAssertEqual(zero.value?.text(digits: 2, signed: true), "0.00")
        let none = try XCTUnwrap(summary("null").metrics.first)
        XCTAssertNil(none.value)
    }
}
