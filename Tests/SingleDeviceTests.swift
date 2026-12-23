import SwiftUI
import XCTest
@testable import PromopSync

/// Which device a metric comes from (#58): named when exactly one device feeds it, as before for none or several.
final class SingleDeviceTests: XCTestCase {
    private func summary(field: String = "skin_temp_deviation_avg_30d", value: String = "-0.12",
                         days: String = "[]", sources: String) throws -> Summary {
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        let body = """
        {"last_sync_at":null,"coverage_ratio":null,"metrics":[
          {"field":"\(field)","label":"A metric","statistic":"mean","aggregate":"Mean of the daily values",
           "value":\(value),"days":\(days),"sources":\(sources)}]}
        """
        return try decoder.decode(Summary.self, from: Data(body.utf8))
    }

    private func metric(value: String = "-0.12", days: String = "[]", sources: String) throws -> SummaryMetric {
        try XCTUnwrap(summary(value: value, days: days, sources: sources).metrics.first)
    }

    private func day(_ date: String, _ value: String, inWindow: Bool = true) -> String {
        #"{"date":"\#(date)","value":\#(value),"in_window":\#(inWindow),"counted":true,"status":"ok"}"#
    }

    private func source(_ key: String, _ label: String, _ value: String, _ days: String = "[]") -> String {
        #"{"source":"\#(key)","label":"\#(label)","value":\#(value),"days":\#(days)}"#
    }

    func testOneDeviceIsReadAndNamed() throws {
        let nights = "[\(day("2026-12-20", "0.31")),\(day("2026-12-21", "-0.45"))]"
        let m = try metric(days: nights, sources: "[\(source("Oura", "Oura Ring", "-0.12", nights))]")
        XCTAssertEqual(m.sources.map(\.source), ["Oura"])
        XCTAssertEqual(m.sources.first?.label, "Oura Ring")
        XCTAssertEqual(m.sources.first?.value?.number, -0.12)
        XCTAssertEqual(m.sources.first?.days.map(\.value), [0.31, -0.45])
        // The tile names the device and the detail says where the values come from.
        XCTAssertEqual(m.tileSources.map(\.label), ["Oura Ring"])
        XCTAssertEqual(m.soleSource?.label, "Oura Ring")
        // The signed figure and its newest day are still the tile's own.
        XCTAssertEqual(m.value?.text(digits: 2, signed: true), MetricValue.shown(-0.12, digits: 2, signed: true))
        XCTAssertEqual(m.latest?.value, -0.45)
    }

    func testNoDeviceNamesNothing() throws {
        // What a server without the change sends for a metric one device feeds, and any server for a metric
        // with no device rows.
        let m = try metric(days: "[\(day("2026-12-21", "-0.45"))]", sources: "[]")
        XCTAssertTrue(m.sources.isEmpty)
        XCTAssertTrue(m.tileSources.isEmpty)
        XCTAssertNil(m.soleSource)
        XCTAssertEqual(m.latest?.value, -0.45)
    }

    func testSeveralDevicesAreComparedAsBefore() throws {
        let m = try metric(sources: "[\(source("Oura", "Oura Ring", "-0.2", "[\(day("2026-12-21", "-0.5"))]")),"
                                  + "\(source("Whoop", "WHOOP", "0.1", "[\(day("2026-12-21", "-0.4"))]"))]")
        XCTAssertEqual(m.tileSources.map(\.source), ["Oura", "Whoop"])
        // Several devices: the detail has its switch and list, not the one-device line.
        XCTAssertNil(m.soleSource)
    }

    func testADeviceWithNothingInTheWindowIsNotNamedOnTheTile() throws {
        // Its only day is outside the 30 days and it has no figure, so the tile's value owes it nothing.
        let old = source("Garmin", "Garmin", "null", "[\(day("2026-10-01", "0.2", inWindow: false))]")
        let alone = try metric(value: "null", sources: "[\(old)]")
        XCTAssertTrue(alone.tileSources.isEmpty)
        // The detail still says whose the faded days are.
        XCTAssertEqual(alone.soleSource?.label, "Garmin")
        // Next to a device that does feed the figure, only that one is named.
        let both = try metric(sources: "[\(source("Oura", "Oura Ring", "-0.12", "[\(day("2026-12-21", "-0.45"))]")),\(old)]")
        XCTAssertEqual(both.tileSources.map(\.label), ["Oura Ring"])
        XCTAssertNil(both.soleSource)
    }

    func testADeviceWithAFigureButNoDaysIsStillNamed() throws {
        let m = try metric(sources: "[\(source("Whoop", "WHOOP", "0.1"))]")
        XCTAssertEqual(m.tileSources.map(\.label), ["WHOOP"])
    }

    func testEachDeviceHasItsOwnColour() {
        let keys = ["Oura", "Whoop", "Garmin", "Apple", "something-else"]
        XCTAssertEqual(Set(keys.map { SourceColor.of($0) }).count, keys.count)
        XCTAssertEqual(SourceColor.of("OURA"), SourceColor.of("oura"))
    }
}
