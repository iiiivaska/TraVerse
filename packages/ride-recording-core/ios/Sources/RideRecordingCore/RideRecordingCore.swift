import CRideRecordingCore

public enum RideRecordingABI {
    public static var version: UInt32 {
        tv_rec_abi_version()
    }

    public static var h3MajorPin: UInt32 {
        tv_rec_h3_pin_major()
    }

    public static func allocateZeroedByteCount(_ count: Int) -> Int? {
        guard count > 0 else { return nil }
        var buf = tv_rec_buffer_t(data: nil, len: 0)
        let status = tv_rec_buffer_alloc(count, &buf)
        guard status == TV_REC_OK else { return nil }
        defer { tv_rec_buffer_free(&buf) }
        return buf.len
    }
}
