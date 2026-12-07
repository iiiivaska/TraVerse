import Foundation
#if canImport(Darwin)
import Darwin
#elseif canImport(Glibc)
import Glibc
#endif

public struct NativeCoreABISnapshot: Equatable, Sendable {
    public let recAbiVersion: UInt32
    public let recH3PinMajor: UInt32
    public let routeAbiVersion: UInt32
    public let fogAbiVersion: UInt32
    public let fogH3PinMajor: UInt32

    public static let expectedRecAbiVersion: UInt32 = 1
    public static let expectedRouteAbiVersion: UInt32 = 1
    public static let expectedFogAbiVersion: UInt32 = 1
    public static let expectedH3PinMajor: UInt32 = 4

    public init(
        recAbiVersion: UInt32,
        recH3PinMajor: UInt32,
        routeAbiVersion: UInt32,
        fogAbiVersion: UInt32,
        fogH3PinMajor: UInt32
    ) {
        self.recAbiVersion = recAbiVersion
        self.recH3PinMajor = recH3PinMajor
        self.routeAbiVersion = routeAbiVersion
        self.fogAbiVersion = fogAbiVersion
        self.fogH3PinMajor = fogH3PinMajor
    }

    public var isCompatible: Bool {
        recAbiVersion == Self.expectedRecAbiVersion &&
            routeAbiVersion == Self.expectedRouteAbiVersion &&
            fogAbiVersion == Self.expectedFogAbiVersion &&
            recH3PinMajor == Self.expectedH3PinMajor &&
            fogH3PinMajor == Self.expectedH3PinMajor
    }
}

public enum NativeCoreBridgeError: Error, Equatable, Sendable {
    case libraryOpenFailed(String)
    case missingSymbol(String)
    case incompatibleABI(NativeCoreABISnapshot)
    case bridgeClosed
}

public protocol NativeCoreBridging: Sendable {
    func abiSnapshot() throws -> NativeCoreABISnapshot
    func close()
}

public final class InMemoryNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
    private let lock = NSLock()
    private let snapshot: NativeCoreABISnapshot
    private var closed: Bool = false

    public init(
        snapshot: NativeCoreABISnapshot = NativeCoreABISnapshot(
            recAbiVersion: NativeCoreABISnapshot.expectedRecAbiVersion,
            recH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor,
            routeAbiVersion: NativeCoreABISnapshot.expectedRouteAbiVersion,
            fogAbiVersion: NativeCoreABISnapshot.expectedFogAbiVersion,
            fogH3PinMajor: NativeCoreABISnapshot.expectedH3PinMajor
        )
    ) {
        self.snapshot = snapshot
    }

    public var isClosed: Bool {
        lock.lock()
        defer { lock.unlock() }
        return closed
    }

    public func abiSnapshot() throws -> NativeCoreABISnapshot {
        lock.lock()
        defer { lock.unlock() }
        if closed {
            throw NativeCoreBridgeError.bridgeClosed
        }
        return snapshot
    }

    public func close() {
        lock.lock()
        closed = true
        lock.unlock()
    }
}

public final class DlopenNativeCoreBridge: NativeCoreBridging, @unchecked Sendable {
    private typealias Uint32Fn = @convention(c) () -> UInt32

    private let lock = NSLock()
    private var handle: UnsafeMutableRawPointer?

    public init(libraryPath: String) throws {
        guard !libraryPath.isEmpty else {
            throw NativeCoreBridgeError.libraryOpenFailed("Empty library path")
        }
        guard let opened = dlopen(libraryPath, RTLD_NOW | RTLD_LOCAL) else {
            let reason = dlerror().map { String(cString: $0) } ?? "unknown dlopen error"
            throw NativeCoreBridgeError.libraryOpenFailed(reason)
        }
        self.handle = opened
        do {
            let snap = try abiSnapshot()
            if !snap.isCompatible {
                close()
                throw NativeCoreBridgeError.incompatibleABI(snap)
            }
        } catch {
            close()
            throw error
        }
    }

    deinit {
        close()
    }

    public func abiSnapshot() throws -> NativeCoreABISnapshot {
        lock.lock()
        defer { lock.unlock() }
        guard let lib = handle else {
            throw NativeCoreBridgeError.bridgeClosed
        }
        let recAbi = try resolveUint32(lib, symbol: "tv_rec_abi_version")
        let recH3 = try resolveUint32(lib, symbol: "tv_rec_h3_pin_major")
        let routeAbi = try resolveUint32(lib, symbol: "tv_route_abi_version")
        let fogAbi = try resolveUint32(lib, symbol: "tv_fog_abi_version")
        let fogH3 = try resolveUint32(lib, symbol: "tv_fog_h3_pin_major")
        return NativeCoreABISnapshot(
            recAbiVersion: recAbi,
            recH3PinMajor: recH3,
            routeAbiVersion: routeAbi,
            fogAbiVersion: fogAbi,
            fogH3PinMajor: fogH3
        )
    }

    public func close() {
        lock.lock()
        let current = handle
        handle = nil
        lock.unlock()
        if let current {
            dlclose(current)
        }
    }

    private func resolveUint32(_ lib: UnsafeMutableRawPointer, symbol: String) throws -> UInt32 {
        guard let rawSym = dlsym(lib, symbol) else {
            throw NativeCoreBridgeError.missingSymbol(symbol)
        }
        let fn = unsafeBitCast(rawSym, to: Uint32Fn.self)
        return fn()
    }
}
