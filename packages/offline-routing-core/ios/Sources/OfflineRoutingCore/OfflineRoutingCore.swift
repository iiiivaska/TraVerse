import COfflineRoutingCore

public enum OfflineRoutingABI {
    public static var version: UInt32 {
        tv_route_abi_version()
    }

    public static func allocateZeroedByteCount(_ count: Int) -> Int? {
        guard count > 0 else { return nil }
        var buf = tv_route_buffer_t(data: nil, len: 0)
        let status = tv_route_buffer_alloc(count, &buf)
        guard status == TV_ROUTE_OK else { return nil }
        defer { tv_route_buffer_free(&buf) }
        return buf.len
    }
}
