import XCTest
@testable import PromopSync

final class ChartZoomTests: XCTestCase {
    private func days(_ a: Double, _ b: Double) -> ClosedRange<Date> {
        Date(timeIntervalSinceReferenceDate: a * ChartZoom.day)...Date(timeIntervalSinceReferenceDate: b * ChartZoom.day)
    }

    func testPinchKeepsTheAnchoredDateInPlace() {
        XCTAssertEqual(ChartZoom.zoom(days(0, 80), by: 2, anchor: 0.25, in: days(0, 80)), days(10, 50))
    }

    func testPinchStopsAtAWeekAndAtAllTheData() {
        XCTAssertEqual(ChartZoom.zoom(days(0, 80), by: 100, anchor: 1, in: days(0, 80)), days(73, 80))
        XCTAssertNil(ChartZoom.zoom(days(10, 50), by: 0.1, anchor: 0.5, in: days(0, 80)))
    }

    func testDragMovesAlongAndStopsAtTheEnds() {
        XCTAssertEqual(ChartZoom.pan(days(20, 40), by: 0.5, in: days(0, 80)), days(10, 30))
        XCTAssertEqual(ChartZoom.pan(days(20, 40), by: 10, in: days(0, 80)), days(0, 20))
        XCTAssertEqual(ChartZoom.pan(days(20, 40), by: -10, in: days(0, 80)), days(60, 80))
    }

    func testAShortHistoryIsNeverZoomed() {
        XCTAssertNil(ChartZoom.zoom(days(0, 3), by: 4, anchor: 0.5, in: days(0, 3)))
    }
}
