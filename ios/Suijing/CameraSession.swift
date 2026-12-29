import SwiftUI
import UIKit
import Network
import Security
import CryptoKit
import CoreMotion
import ImageIO

final class CameraSession: ObservableObject {
    @Published var message = "输入随镜电脑端显示的局域网地址"
    @Published var code = ""
    @Published var connected = false
    @Published var busy = false
    @Published var ready = false
    @Published var mode = ViewMode.preview
    @Published var picture: UIImage?
    @Published var angle: Float = 55
    @Published var follow = true
    @Published var recording = false

    private let motion = CMMotionManager()
    private let album = PhoneAlbum()
    private var link: NWConnection?
    private var input = CameraInput()
    private var tick: Timer?
    private var sending = false
    private var base: Float = 55
    private var lastFrame: TimeInterval = 0
    private var deadline: TimeInterval = 0
    private var peerDER: Data?
    private var now: TimeInterval { ProcessInfo.processInfo.systemUptime }

    private static func localAddress(_ text: String) -> IPv4Address? {
        guard let ip = IPv4Address(text) else { return nil }
        let p = Array(ip.rawValue)
        guard p[0] == 10 || (p[0] == 172 && (16...31).contains(p[1])) ||
              (p[0] == 192 && p[1] == 168) || (p[0] == 169 && p[1] == 254) ||
              (p[0] == 100 && (64...127).contains(p[1])) else { return nil }
        return ip
    }

    func connect(_ host: String) {
        guard !busy else { return }
        guard let addr = Self.localAddress(host.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            message = "请输入局域网 IPv4 地址"
            return
        }
        busy = true
        deadline = now + 10
        message = "正在连接"
        input = CameraInput()
        let tls = NWProtocolTLS.Options()
        let tcp = NWProtocolTCP.Options()
        tcp.noDelay = true
        // Each PC session has a fresh local certificate. Bind the code to
        // that certificate and a random nonce. Never install it as a system CA.
        sec_protocol_options_set_min_tls_protocol_version(tls.securityProtocolOptions, .TLSv12)
        sec_protocol_options_set_verify_block(tls.securityProtocolOptions, { [weak self] _, peer, done in
            let trust = sec_trust_copy_ref(peer).takeRetainedValue()
            guard let self = self,
                  let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
                  chain.count == 1, let leaf = chain.first,
                  SecTrustSetPolicies(trust, SecPolicyCreateBasicX509()) == errSecSuccess,
                  SecTrustSetAnchorCertificates(trust, chain as CFArray) == errSecSuccess,
                  SecTrustSetAnchorCertificatesOnly(trust, true) == errSecSuccess,
                  SecTrustEvaluateWithError(trust, nil) else { done(false); return }
            self.peerDER = SecCertificateCopyData(leaf) as Data
            done(true)
        }, .main)
        let connection = NWConnection(host: .ipv4(addr), port: 49832, using: NWParameters(tls: tls, tcp: tcp))
        link = connection
        connection.stateUpdateHandler = { [weak self, weak connection] state in
            guard let self = self, let connection = connection, connection === self.link else { return }
            switch state {
            case .ready: self.hello(connection)
            case .failed, .cancelled: self.close("连接已断开")
            default: break
            }
        }
        connection.start(queue: .main)
        let timer = Timer(timeInterval: 1.0 / 60, repeats: true) { [weak self] _ in
            guard let self = self else { return }
            if self.now > self.deadline { self.close("连接超时"); return }
            if self.connected { self.sendInput() }
        }
        RunLoop.main.add(timer, forMode: .common)
        tick = timer
    }

    private func receive(_ c: NWConnection, _ count: Int, _ block: @escaping (Data) -> Void) {
        c.receive(minimumIncompleteLength: count, maximumLength: count) { [weak self, weak c] bytes, _, _, error in
            guard let self = self, let c = c, self.link === c else { return }
            guard error == nil, let bytes = bytes, bytes.count == count else {
                self.close("电脑端已断开"); return
            }
            block(bytes)
        }
    }

    private func hello(_ c: NWConnection) {
        var nonce = [UInt8](repeating: 0, count: 16)
        guard let cert = peerDER, SecRandomCopyBytes(kSecRandomDefault, 16, &nonce) == errSecSuccess else {
            close("配对初始化失败"); return
        }
        let digest = Data(SHA256.hash(data: cert + Data(nonce)))
        let digits = String(format: "%06u", digest.word(at: 0) % 1_000_000)
        var start = Data("SJLENS08".utf8)
        start.append(contentsOf: nonce)
        start.put(720)
        start.put(1280)
        c.send(content: start, completion: .contentProcessed { _ in })
        receive(c, 6) { [weak self] reply in
            guard let self = self else { return }
            guard reply[0] == 10 else { self.close("请选择电脑端的 FH6 手机选镜头"); return }
            self.base = max(50, min(100, Float(reply[4])))
            self.deadline = self.now + 42
            self.message = "两端数字相同后，在电脑上允许手机控镜"
            self.code = digits
            self.receive(c, 1) { [weak self] result in
                guard let self = self else { return }
                guard result[0] == 1 else { self.close("电脑端未确认"); return }
                self.deadline = self.now + 10
                self.connected = true
                self.code = ""
                self.choose(.preview)
                self.startMotion()
                self.sendInput()
                self.readFrame(c)
            }
        }
    }

    private func sendInput() {
        guard let c = link, !sending else { return }
        sending = true
        if now - lastFrame > 0.4 { input.stop() }
        let packet = input.packet(ready: ready && now - lastFrame < 0.4)
        c.send(content: packet, completion: .contentProcessed { [weak self, weak c] error in
            guard let self = self, let c = c, self.link === c else { return }
            self.sending = false
            if error != nil { self.close("发送中断") }
        })
    }

    private func readFrame(_ c: NWConnection) {
        receive(c, 19) { [weak self] header in
            guard let self = self else { return }
            let count = Int(header.word(at: 4))
            let flags = header[8]
            let id = header.word(at: 0)
            guard count <= 4_000_000, flags & 64 == 0, id > self.input.token else {
                self.close("请更新两端版本"); return
            }
            let handle: (Data) -> Void = { [weak self] data in
                guard let self = self, self.link === c else { return }
                self.input.token = id
                self.deadline = self.now + 8
                if flags & 3 != 0 {
                    self.picture = nil
                    self.input.stop()
                    self.ready = false
                    self.message = "等待 FH6 前台画面"
                    if self.recording { self.finishRecording() }
                } else if flags & 128 == 0 {
                    guard let src = CGImageSourceCreateWithData(data as CFData, nil),
                          let props = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any],
                          let w = props[kCGImagePropertyPixelWidth] as? Int,
                          let h = props[kCGImagePropertyPixelHeight] as? Int,
                          (1...3840).contains(w), (1...2160).contains(h),
                          let image = CGImageSourceCreateImageAtIndex(src, 0, nil) else {
                        self.close("画面解码失败"); return
                    }
                    self.picture = UIImage(cgImage: image)
                    self.lastFrame = self.now
                    self.status(route: (flags >> 2) & 15, state: header[9])
                    if self.recording { self.album.append(image) }
                }
                self.readFrame(c)
            }
            if count == 0 { handle(Data()) } else { self.receive(c, count, handle) }
        }
    }

    private func status(route: UInt8, state: UInt8) {
        let selected = route == mode.rawValue
        let active = selected && state == 2 && mode != .preview
        if ready != active { ready = active }
        if !active { input.stop() }
        let text: String
        if !selected { text = state == 11 ? "释放超时，请重启游戏" : "切换中" }
        else if mode == .preview { text = "仅取景" }
        else if active { text = mode == .flight ? "随镜无人机" : "车内变焦" }
        else {
            switch state {
            case 3,4,6: text = "镜头未就绪，先释放再重试"
            case 11: text = "释放超时，请重启游戏"
            case 13: text = "正在校准"
            case 14: text = "正在切到车外"
            case 15: text = "未到车外，请释放并切到近车尾重试"
            case 16: text = "请退出原生无人机"
            default: text = "正在连接镜头"
            }
        }
        if text != message { message = text }
    }

    func choose(_ newMode: ViewMode) {
        mode = newMode
        input.mode = newMode
        ready = false
        message = "切换中"
        center()
    }

    func center() {
        input.stop()
        input.yaw = 0
        input.pitch = 0
        angle = base
        input.angle = angle
        input.recenter = true
    }

    func zoom(_ distance: Double) {
        guard ready else { return }
        let value = tan(Double(angle) * .pi / 360) * exp(2.65 * distance)
        let normal = tan(Double(base) * .pi / 360)
        angle = Float(max(10, min(120, atan(max(normal / 8, min(normal * 2, value))) * 360 / .pi)))
        input.angle = angle
    }

    private func startMotion() {
        guard motion.isGyroAvailable else { follow = false; return }
        motion.gyroUpdateInterval = 1.0 / 90
        var last: TimeInterval?
        motion.startGyroUpdates(to: .main) { [weak self] data, _ in
            guard let self = self, let sample = data else { return }
            let dt = sample.timestamp - (last ?? sample.timestamp)
            last = sample.timestamp
            if self.follow && self.ready && dt > 0 && dt < 0.08 {
                let r = sample.rotationRate
                self.turn(Float(-r.y * dt * 57.296), Float(-r.x * dt * 57.296))
            }
        }
    }

    func turn(_ dx: Float, _ dy: Float) {
        input.yaw = (input.yaw + dx).remainder(dividingBy: 360)
        input.pitch = min(79, max(-79, input.pitch + dy))
    }

    func stick(_ x: Float, _ z: Float) { input.right = x; input.forward = z }
    func lift(_ bit: UInt8) { input.lift = bit }
    func speed(_ speed: UInt8) { input.speed = speed }
    func seat(_ seat: UInt8) { input.seat = seat }
    func photo() { if let image = picture?.cgImage { album.photo(image) } }
    func startRecording() {
        guard picture != nil else { return }
        if album.begin() { recording = true } else { album.notice = "无法启动录像" }
    }
    func finishRecording() {
        recording = false
        album.finish()
    }
    func close(_ reason: String = "已断开") {
        if recording { finishRecording() }
        motion.stopGyroUpdates()
        tick?.invalidate()
        tick = nil
        let old = link
        link = nil
        old?.cancel()
        peerDER = nil
        input = CameraInput()
        sending = false
        ready = false
        mode = .preview
        code = ""
        picture = nil
        connected = false
        busy = false
        message = reason
    }
    var library: PhoneAlbum { album }
}
