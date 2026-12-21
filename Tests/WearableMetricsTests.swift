import XCTest
@testable import PromopSync

final class WearableMetricsTests: XCTestCase {
    private func day(_ n: Int) -> Date { Date(timeIntervalSince1970: Double(n) * 86_400) }

    func testTotalEnergyIsActivePlusBasalForDaysWithBoth() {
        let active = [day(1): 500.0, day(2): 600, day(3): 700]
        let basal = [day(1): 1700.0, day(2): 1800]
        XCTAssertEqual(WearableMetrics.totalEnergyPerDay(active: active, basal: basal).sorted(), [2200, 2400])
    }

    func testTotalEnergyIsNothingWhenEitherSideIsMissing() {
        XCTAssertTrue(WearableMetrics.totalEnergyPerDay(active: [day(1): 500], basal: [:]).isEmpty)
        XCTAssertTrue(WearableMetrics.totalEnergyPerDay(active: [:], basal: [day(1): 1700]).isEmpty)
        XCTAssertNil(WearableMetrics.mean(WearableMetrics.totalEnergyPerDay(active: [:], basal: [:])))
    }
}
