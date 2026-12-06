import XCTest
@testable import MapFogEngine

final class MapFogEngineTests: XCTestCase {
    func testABIVersionAndH3Pin() {
        XCTAssertEqual(MapFogEngineABI.version, 1)
        XCTAssertEqual(MapFogEngineABI.h3MajorPin, 4)
    }

    func testBufferRoundTrip() {
        XCTAssertEqual(MapFogEngineABI.allocateZeroedByteCount(256), 256)
        XCTAssertNil(MapFogEngineABI.allocateZeroedByteCount(0))
    }

    func testDefaultFogVisualConfig() {
        let cfg = FogVisualConfig()
        XCTAssertGreaterThanOrEqual(cfg.opacity, 0.70)
        XCTAssertLessThanOrEqual(cfg.opacity, 0.85)
    }
}
