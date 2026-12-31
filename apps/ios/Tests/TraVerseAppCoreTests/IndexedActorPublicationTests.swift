import Foundation
import XCTest
@testable import TraVerseAppCore

final class IndexedActorPublicationTests: XCTestCase {
    private final class Fixture: @unchecked Sendable {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let cache = RoutingActorCache<CachedRoutingActor>()
        let key: RoutingActorCacheKey
        let paths: [URL]

        init() throws {
            try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
            let directory = root
            paths = ["routing.tar", "routing.tar.tvba", "routing/active.tar", "manifest.json"].map {
                directory.appendingPathComponent($0)
            }
            try FileManager.default.createDirectory(at: root.appendingPathComponent("routing"), withIntermediateDirectories: true)
            for url in paths {
                try Data([1]).write(to: url)
                try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSince1970: 1_700_000_000)], ofItemAtPath: url.path)
            }
            key = try RoutingActorCacheKey.make(packDirectory: root, graphEpochId: "epoch-A")
            try open(key)
        }

        deinit { try? FileManager.default.removeItem(at: root) }

        func open(_ key: RoutingActorCacheKey) throws {
            try cache.withActor(key: key, open: {
                CachedRoutingActor(handle: OpaquePointer(bitPattern: 7)!, combinedPath: paths[2].path)
            }, close: { _ in }) { _ in }
        }

        func state(full: Bool = false, validate: () -> Bool = { XCTFail("Unexpected native submit"); return false }) -> IndexedRouteState {
            cache.inspectCurrentActor(key: key, revision: 1, waitForActor: true) {
                $0.check(key: key, full: full, validate: validate)
            }
        }

        func prime() async -> IndexedRouteState {
            await Task.detached {
                self.state(full: true) {
                    XCTAssertFalse(Thread.isMainThread)
                    return true
                }
            }.value
        }
    }

    @MainActor
    func testIndexedSolveAndCancelledValidationCannotLeaveAStaleProof() async throws {
        let fx = try Fixture()
        let primed = await fx.prime()
        XCTAssertEqual(primed, .current)
        _ = fx.cache.inspectCurrentActor(key: fx.key, revision: 1, waitForActor: false) {
            $0.invalidateIndex()
            return .busy
        }
        XCTAssertEqual(fx.state(), .busy)
        let cancelled = await Task.detached {
            fx.state {
                withUnsafeCurrentTask { $0?.cancel() }
                return true
            }
        }.value
        XCTAssertEqual(cancelled, .busy)
        XCTAssertEqual(fx.state(), .busy)
        let renewed = await Task.detached { fx.state { true } }.value
        XCTAssertEqual(renewed, .current)
        XCTAssertEqual(fx.state(), .current)
        let failed = await Task.detached { fx.state { false } }.value
        XCTAssertEqual(failed, .changed)
        XCTAssertEqual(fx.state(), .busy)
    }

    @MainActor
    func testMainNeverSubmitsAndRejectsReplacementWithRestoredMtime() async throws {
        for index in 0..<4 {
            let fx = try Fixture()
            XCTAssertEqual(fx.state(), .busy)
            let result = await fx.prime()
            XCTAssertEqual(result, .current)
            XCTAssertEqual(fx.state(), .current)
            XCTAssertEqual(fx.state(full: true), .busy)
            let path = fx.paths[index]
            let previous = try path.resourceValues(forKeys: [.contentModificationDateKey])
            try Data([2]).write(to: path, options: .atomic)
            let stamp = try XCTUnwrap(previous.contentModificationDate)
            try FileManager.default.setAttributes([.modificationDate: stamp], ofItemAtPath: path.path)
            XCTAssertEqual(try Data(contentsOf: path).count, 1)
            XCTAssertEqual(try path.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate, stamp)
            XCTAssertEqual(fx.state(), .changed)
        }
    }

    @MainActor
    func testFileChangeWhileWorkerValidatesDoesNotPrimeMain() async throws {
        let fx = try Fixture()
        let result = try await Task.detached {
            var failure: Error?
            let state = fx.state(full: true) {
                do { try Data([2]).write(to: fx.paths[1], options: .atomic) }
                catch { failure = error }
                return true
            }
            if let failure { throw failure }
            return state
        }.value
        XCTAssertEqual(result, .changed)
        XCTAssertEqual(fx.state(), .busy)
    }

    @MainActor
    func testMainCannotPublishDuringBackgroundValidationOrAfterAnEpochSwitch() async throws {
        let fx = try Fixture()
        let primed = await fx.prime()
        XCTAssertEqual(primed, .current)
        let entered = expectation(description: "validating on worker")
        let release = DispatchSemaphore(value: 0)
        let task = Task.detached {
            fx.state {
                XCTAssertFalse(Thread.isMainThread)
                entered.fulfill()
                guard release.wait(timeout: .now() + 5) == .success else { return false }
                return true
            }
        }
        defer { release.signal() }
        await fulfillment(of: [entered], timeout: 2)
        XCTAssertEqual(fx.state(), .busy)
        XCTAssertEqual(fx.state(), .busy)
        release.signal()
        let result = await task.value
        XCTAssertEqual(result, .current)
        try fx.open(RoutingActorCacheKey.make(packDirectory: fx.root, graphEpochId: "epoch-B"))
        XCTAssertEqual(fx.state(), .changed)
    }
}
