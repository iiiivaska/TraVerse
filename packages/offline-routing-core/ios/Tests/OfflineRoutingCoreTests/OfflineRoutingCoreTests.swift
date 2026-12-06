import XCTest
@testable import OfflineRoutingCore

final class OfflineRoutingCoreTests: XCTestCase {
    func testABIVersion() {
        XCTAssertEqual(OfflineRoutingABI.version, 1)
    }

    func testBufferRoundTrip() {
        XCTAssertEqual(OfflineRoutingABI.allocateZeroedByteCount(32), 32)
        XCTAssertNil(OfflineRoutingABI.allocateZeroedByteCount(0))
    }
}
