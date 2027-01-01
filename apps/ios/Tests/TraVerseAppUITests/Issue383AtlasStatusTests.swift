import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class Issue383AtlasStatusTests: XCTestCase {
    func testAtlasStatusFollowsAuthorizationWithoutLosingCoverageOrSignalPriority() {
        var map = AtlasMapUiSnapshot.liveEmpty
        map.gpsSignalQuality = .good
        XCTAssertNil(map.atlasStatusHint)
        for access in [LocationAuthorizationStatus.denied, .restricted] {
            map.locationAuthorization = access
            XCTAssertEqual(map.atlasStatusHint, "Доступ к GPS отключён")
            map.isUserOutsideInstalledPackBounds = true
            XCTAssertEqual(map.atlasStatusHint, "Вне загруженной карты города")
            map.isUserOutsideInstalledPackBounds = false
        }
        map.locationAuthorization = .authorizedWhenInUse
        XCTAssertNil(map.atlasStatusHint)
        map.gpsSignalQuality = .weak
        XCTAssertEqual(map.atlasStatusHint, "Слабый GPS")
        map.locationAuthorization = .denied
        XCTAssertEqual(map.atlasStatusHint, "Доступ к GPS отключён")
        map.locationAuthorization = .authorizedAlways
        XCTAssertEqual(map.atlasStatusHint, "Слабый GPS")
        map.gpsSignalQuality = .poorFiltered
        XCTAssertEqual(map.atlasStatusHint, "Слабый GPS")
        map.gpsSignalQuality = .noSignal
        XCTAssertEqual(map.atlasStatusHint, "Нет GPS")
        map.gpsSignalQuality = .excellent
        XCTAssertNil(map.atlasStatusHint)
    }
}
