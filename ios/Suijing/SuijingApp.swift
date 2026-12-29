import SwiftUI
import UIKit

@main
struct SuijingApp: App {
    @StateObject private var session = CameraSession()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            Group {
                if session.connected { Finder(session: session, album: session.library) }
                else { Connect(session: session) }
            }
            .preferredColorScheme(.dark)
            .tint(Color(red: 0.77, green: 0.98, blue: 0.45))
            .onChange(of: phase) { state in
                if state == .background { session.close() }
                if state != .active { session.stick(0, 0); session.lift(0) }
                UIApplication.shared.isIdleTimerDisabled = state == .active && session.connected
            }
            .onChange(of: session.connected) { UIApplication.shared.isIdleTimerDisabled = $0 }
        }
    }
}

struct Connect: View {
    @ObservedObject var session: CameraSession
    @State private var host = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
            Image(systemName: "viewfinder").font(.largeTitle).foregroundColor(.accentColor)
            Text("随镜").font(.largeTitle.bold())
            Text(session.message).foregroundColor(.secondary)
            if session.busy {
                if !session.code.isEmpty {
                    Text(session.code).font(.system(size: 46, weight: .bold, design: .monospaced))
                } else { ProgressView() }
                Button("取消连接") { session.close() }
            } else {
                TextField("电脑 IP", text: $host)
                    .keyboardType(.decimalPad).textFieldStyle(.roundedBorder)
                Button("连接电脑") { session.connect(host) }
                    .buttonStyle(.borderedProminent).foregroundColor(.black)
            }
        }.padding(28).frame(maxWidth: 460)
    }
}

struct Finder: View {
    @ObservedObject var session: CameraSession
    @ObservedObject var album: PhoneAlbum
    @State private var choice = ViewMode.preview
    @State private var confirm = false
    @State private var clean = false
    @State private var last = CGSize.zero
    @State private var mag: CGFloat = 1
    @State private var stick = CGSize.zero
    @State private var speed: UInt8 = 0

    private func select(_ mode: ViewMode) {
        session.stick(0, 0)
        session.lift(0)
        stick = .zero
        if mode != .preview && session.mode == .preview { choice = mode; confirm = true }
        else { session.choose(mode) }
    }

    var modes: some View {
        Menu {
            Section("HorizonLens · 推荐") {
                Button("车内变焦") { select(.cabin) }
                Button("随镜无人机") { select(.flight) }
                Button("关闭并释放") { select(.preview) }
            }
            if session.mode == .cabin {
                Button("驾驶位") { session.seat(5) }
                Button("副驾") { session.seat(1) }
                Button("车窗") { session.seat(2) }
            }
            Button(session.follow ? "改用手动转向" : "使用陀螺仪") { session.follow.toggle() }
            Button("断开连接", role: .destructive) { session.close() }
        } label: {
            Label("镜头", systemImage: "camera.aperture").padding(10).background(.ultraThinMaterial, in: Capsule())
        }
    }

    private func liftButton(_ name: String, mask: UInt8) -> some View {
        Text(name).frame(width: 62, height: 46).background(.ultraThinMaterial, in: Capsule())
            .gesture(DragGesture(minimumDistance: 0).onChanged { _ in session.lift(mask) }
                .onEnded { _ in session.lift(0) })
    }

    var flight: some View {
        HStack {
            ZStack {
                Circle().fill(.ultraThinMaterial)
                Circle().stroke(.white.opacity(0.4))
                Circle().fill(Color.accentColor).frame(width: 34, height: 34).offset(stick)
            }.frame(width: 116, height: 116).contentShape(Circle())
             .gesture(DragGesture(minimumDistance: 0).onChanged { event in
                 let x = event.location.x - 58, y = event.location.y - 58
                 let r = max(40, hypot(x, y))
                 stick = CGSize(width: 40 * x / r, height: 40 * y / r)
                 session.stick(Float(x / r), Float(-y / r))
             }.onEnded { _ in stick = .zero; session.stick(0, 0) })
            Spacer()
            VStack {
                liftButton("上升", mask: 16)
                liftButton("下降", mask: 32)
                Button(["标准","慢飞","快飞"][Int(speed)]) {
                    speed = (speed + 1) % 3
                    session.speed(speed)
                }.buttonStyle(.bordered)
            }
        }.onDisappear { session.stick(0,0); session.lift(0); stick = .zero }
    }

    var body: some View {
        GeometryReader { area in
            ZStack {
                Color.black
                if let image = session.picture {
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: min(area.size.width, area.size.height * 9 / 16),
                               height: min(area.size.height, area.size.width * 16 / 9))
                        .clipped().contentShape(Rectangle())
                        .gesture(DragGesture(minimumDistance: 5).onChanged { v in
                            let dx = v.translation.width - last.width
                            let dy = v.translation.height - last.height
                            last = v.translation
                            if !session.follow { session.turn(Float(dx) * 0.2, Float(dy) * 0.2) }
                            else if abs(dy) > abs(dx) { session.zoom(Double(dy / max(1, area.size.height))) }
                        }.onEnded { _ in last = .zero })
                        .simultaneousGesture(MagnificationGesture().onChanged { value in
                            session.zoom(-log(Double(value / max(0.01, mag))) / 2.65)
                            mag = value
                        }.onEnded { _ in mag = 1 })
                        .onTapGesture { clean = false }
                }
                VStack(spacing: 16) {
                    if !clean {
                        HStack {
                            modes
                            Spacer()
                            Text(session.message).font(.subheadline.bold()).shadow(radius: 3)
                            Spacer()
                            Button("净屏") { clean = true }.buttonStyle(.bordered)
                        }
                        if session.ready {
                            Button(String(format: "%.1f° · 归位", session.angle)) { session.center() }
                                .buttonStyle(.bordered)
                        }
                    }
                    Spacer()
                    if !clean && session.ready && session.mode == .flight { flight }
                    HStack(spacing: 22) {
                        if !clean { Button("拍照") { session.photo() } }
                        Button(session.recording ? "停止录像" : "无声录像") {
                            if session.recording { session.finishRecording() } else { session.startRecording() }
                        }.tint(session.recording ? .red : Color.accentColor)
                        if clean { Button("显示") { clean = false } }
                    }.buttonStyle(.borderedProminent).foregroundColor(.black)
                    if !album.notice.isEmpty && !clean { Text(album.notice).font(.caption) }
                }.padding(15)
            }
        }
        .alert("开启 HorizonLens？", isPresented: $confirm) {
            Button("取消",role: .cancel) {}
            Button("已停车，同意开启") { session.choose(choice) }
        } message: {
            Text("请退出原生无人机和摄影模式，在单人离线驾驶中停车。第三方镜头可能造成游戏崩溃或账号处罚。完全卸载可能需要退出游戏。")
        }
    }
}
