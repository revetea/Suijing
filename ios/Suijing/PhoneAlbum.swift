import SwiftUI
import AVFoundation
import QuartzCore
import UIKit
import Photos

final class PhoneAlbum: ObservableObject {
    @Published var notice = ""
    private var writer: AVAssetWriter?
    private var output: AVAssetWriterInput?
    private var adaptor: AVAssetWriterInputPixelBufferAdaptor?
    private var start: CFTimeInterval = 0
    private var frames = 0
    private var previous: Int64 = -1

    private func save(photo: UIImage? = nil, file: URL? = nil) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            guard status == .authorized || status == .limited else {
                if let url = file { try? FileManager.default.removeItem(at: url) }
                DispatchQueue.main.async { self.notice = "未获得添加到相册的权限" }
                return
            }
            PHPhotoLibrary.shared().performChanges({
                if let image = photo { PHAssetChangeRequest.creationRequestForAsset(from: image) }
                if let url = file { _ = PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: url) }
            }) { ok, _ in
                if let url = file { try? FileManager.default.removeItem(at: url) }
                DispatchQueue.main.async { self.notice = ok ? "已保存到相册" : "保存失败" }
            }
        }
    }

    func photo(_ source: CGImage) {
        let width = min(source.width, source.height * 9 / 16)
        let rect = CGRect(x: (source.width - width) / 2, y: 0, width: width, height: source.height)
        if let cg = source.cropping(to: rect) { save(photo: UIImage(cgImage: cg)) }
    }

    func begin() -> Bool {
        guard writer == nil else { return false }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".mp4")
        guard let file = try? AVAssetWriter(outputURL: url, fileType: .mp4) else { return false }
        let stream = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 720, AVVideoHeightKey: 1280
        ])
        stream.expectsMediaDataInRealTime = true
        let adapter = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: stream, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: 720, kCVPixelBufferHeightKey as String: 1280,
            kCVPixelBufferCGBitmapContextCompatibilityKey as String: true
        ])
        guard file.canAdd(stream) else { return false }
        file.add(stream)
        guard file.startWriting() else { try? FileManager.default.removeItem(at: url); return false }
        file.startSession(atSourceTime: .zero)
        writer = file
        output = stream
        adaptor = adapter
        previous = -1
        frames = 0
        start = 0
        notice = ""
        return true
    }

    func append(_ cg: CGImage) {
        guard let adapter = adaptor, let pool = adapter.pixelBufferPool, output?.isReadyForMoreMediaData == true else { return }
        let now = CACurrentMediaTime()
        if start == 0 { start = now }
        let tick = Int64((now - start) * 600)
        guard tick > previous else { return }
        var buffer: CVPixelBuffer?
        guard CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
              let pixel = buffer else { return }
        CVPixelBufferLockBaseAddress(pixel, [])
        let info = CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
        let context = CGContext(data: CVPixelBufferGetBaseAddress(pixel), width: 720, height: 1280,
            bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(pixel),
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: info)
        let w = CGFloat(cg.width) * 1280 / CGFloat(cg.height)
        context?.draw(cg, in: CGRect(x: (720 - w) * 0.5, y: 0, width: w, height: 1280))
        CVPixelBufferUnlockBaseAddress(pixel, [])
        guard context != nil else { return }
        if adapter.append(pixel, withPresentationTime: CMTime(value: tick, timescale: 600)) {
            previous = tick
            frames += 1
        }
    }

    func finish() {
        guard let file = writer else { return }
        let url = file.outputURL
        output?.markAsFinished()
        output = nil
        writer = nil
        adaptor = nil
        if frames == 0 {
            file.cancelWriting()
            try? FileManager.default.removeItem(at: url)
            notice = "没有可保存的画面"
            return
        }
        file.finishWriting {
            if file.status == .completed { self.save(file: url) }
            else {
                try? FileManager.default.removeItem(at: url)
                DispatchQueue.main.async { self.notice = "录像未保存" }
            }
        }
    }
}
