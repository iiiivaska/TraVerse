import XCTest
@testable import RideRecordingCore

final class RideRecordingCoreTests: XCTestCase {
    func testABIVersionAndH3Pin() {
        XCTAssertEqual(RideRecordingABI.version, 1)
        XCTAssertEqual(RideRecordingABI.h3MajorPin, 4)
    }

    func testBufferRoundTrip() {
        XCTAssertEqual(RideRecordingABI.allocateZeroedByteCount(64), 64)
        XCTAssertNil(RideRecordingABI.allocateZeroedByteCount(0))
    }
}
