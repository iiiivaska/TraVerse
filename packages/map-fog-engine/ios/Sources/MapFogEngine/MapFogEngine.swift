import CFogPrep

public enum RenderBudgetMode: Sendable, Equatable {
    case interactive60FPS
    case hudCruise20FPS
    case background0FPS
}

public struct FogVisualConfig: Sendable, Equatable {
    public let opacity: Double
    public let edgeSoftness: Double
    public let shimmerEnabled: Bool

    public init(opacity: Double = 0.78, edgeSoftness: Double = 0.25, shimmerEnabled: Bool = false) {
        self.opacity = opacity
        self.edgeSoftness = edgeSoftness
        self.shimmerEnabled = shimmerEnabled
    }
}

public enum MapFogEngineABI {
    public static var version: UInt32 {
        tv_fog_abi_version()
    }

    public static var h3MajorPin: UInt32 {
        tv_fog_h3_pin_major()
    }

    public static func allocateZeroedByteCount(_ count: Int) -> Int? {
        guard count > 0 else { return nil }
        var buf = tv_fog_buffer_t(data: nil, len: 0)
        let status = tv_fog_buffer_alloc(count, &buf)
        guard status == TV_FOG_OK else { return nil }
        defer { tv_fog_buffer_free(&buf) }
        return buf.len
    }
}
