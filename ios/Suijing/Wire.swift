import Foundation

// All multibyte fields in SJLENS08 are big endian.
extension Data {
    mutating func put(_ field: UInt32) {
        var word = field.bigEndian
        Swift.withUnsafeBytes(of: &word) { append(contentsOf: $0) }
    }

    func word(at offset: Int) -> UInt32 {
        self[offset..<(offset + 4)].reduce(UInt32(0)) { $0 << 8 | UInt32($1) }
    }
}

enum ViewMode: UInt8 {
    case cabin = 8, flight = 11, preview = 12
}

struct CameraInput {
    var mode: ViewMode = .preview
    var token: UInt32 = 0
    var angle: Float = 55
    var yaw: Float = 0
    var pitch: Float = 0
    var lift: UInt8 = 0
    var right: Float = 0
    var forward: Float = 0
    var speed: UInt8 = 0
    var seat: UInt8 = 5
    var recenter = false

    mutating func stop() {
        right = 0
        forward = 0
        lift = 0
    }

    mutating func packet(ready: Bool) -> Data {
        let enabled = mode != .preview
        let moving = ready && mode == .flight
        // JPEG compatibility transport. Leave audio flags unset.
        let flags: UInt8 = 4 | (enabled ? 1 : 0) | (recenter ? 2 : 0)
        var out = Data([flags])
        out.put(token)
        for value in [yaw, pitch, angle, Float(0)] { out.put(value.bitPattern) }
        out.append(contentsOf: [mode.rawValue, 4, 10, seat | 16, 0, moving ? lift : 0, 0, enabled ? 0xa6 : 0])
        func axis(_ x: Float) -> UInt8 {
            UInt8(bitPattern: Int8(clamping: Int((max(-1, min(1, x)) * 127).rounded())))
        }
        out.append(contentsOf: [moving ? axis(right) : 0, moving ? axis(forward) : 0, moving ? speed : 0])
        recenter = false
        return out
    }
}
