# 随镜 Suijing

把手机当作《极限竞速：地平线 6》的竖屏取景器。Windows 端采集游戏画面，手机通过局域网取景、转动镜头和拍摄。配对后可在手机上切换镜头。

[**下载 Windows 电脑端（EXE）**](https://github.com/revetea/Suijing/releases/latest/download/Suijing-PC.exe) · [**下载安卓手机端（APK）**](https://github.com/revetea/Suijing/releases/latest/download/Suijing-Android.apk) · [版本说明与校验值](https://github.com/revetea/Suijing/releases/latest)

安卓 APK 已签名。Windows EXE 未做代码签名，系统可能提示发布者未知。iPhone 和 iPad 仅提供[实验性源码](ios)，未做真机验证。

## 推荐的两个 HorizonLens 模式

| 想拍什么 | 手机选择 | 镜头怎么动 |
| --- | --- | --- |
| 坐在车里拍方向盘、仪表和侧窗 | **车内变焦** | 机位跟车。转手机看四周，可选驾驶位、副驾和车窗。 |
| 从车外绕车、升高俯拍或低空掠过 | **随镜无人机** | 从驾驶画面起飞。默认在驾驶员视点后方约 5.4 米、上方约 2 米。左摇杆平移，右侧升降，松手悬停。 |

两个模式都通过 [HorizonLens 1.3.0](https://github.com/DVS-code/HorizonLens-FH6/tree/v1.3.0) 请求游戏镜头改变视野（FOV）。跟随时上滑拉近、下滑拉远，双指也能变焦。手机显示目标角度，实际画面取决于游戏和镜头组件。竖屏构图保持固定，变焦手势不会额外裁切视频。

**风险**　HorizonLens 默认关闭。开启会加载第三方游戏镜头组件，可能导致崩溃或账号处罚，单人离线也有风险。请先阅读 [Forza 行为准则](https://support.forza.net/hc/en-us/articles/360035563914-Forza-Code-of-Conduct)，仅在单人离线停车时选择是否启用。关闭会请求释放镜头，完全卸载可能需要退出游戏。

## 开始取景

1. 下载同一版本的两端程序。安卓安装 APK，电脑把 EXE 放在可写文件夹中直接运行，选择「FH6 · 手机选镜头」，点「开始等待」。需要自行编译或安装苹果端时，请看[构建说明](docs/BUILD.md)。
2. 在同一可信局域网内，安卓搜索电脑，或在手机输入电脑端显示的 IPv4 地址。核对两端六位数字，只在一致时点「允许手机控镜」。切回前台游戏。
3. 从单人驾驶画面停车，退出游戏自带的摄影或无人机模式。安卓点下方当前模式名，iPhone 点「镜头」，选择上表之一。等角度显示后再操作。无人机需额外等车外机位确认。
4. 结束时点「关闭并释放」。电脑按 **Ctrl + F8** 立即断开。

只想看画面可选「仅取景」。想用游戏自带的无人机，请先在游戏中进入无人机，再在安卓选「原生无人机」并点「接管」。这个模式使用游戏键位，Z / C 能否变焦取决于游戏，退出前先点「放开」。[全部模式和常见问题](docs/MODES.md)

## 设备与功能

| 平台 | 支持情况 |
| --- | --- |
| Windows x64 | 推荐 Windows 11。支持 NVIDIA 硬件编码和 JPEG 兼容传输。游戏原声依赖 Windows 应用音频回环。 |
| Android 10 及以上 | 面向基于 Android 的 HyperOS、ColorOS、OriginOS、One UI、MagicOS 等系统。使用同一 APK，按设备能力选择录像尺寸和帧率。支持局域网搜索、USB、照片、MP4、可选游戏原声和净屏。 |
| 能运行安卓应用的鸿蒙设备 | 可尝试安卓包，取决于设备的传感器、网络与媒体兼容性。纯鸿蒙系统不在支持范围。 |
| iPhone / iPad | **实验性源码**，iOS / iPadOS 16 起。手动输入地址，支持两个推荐模式、取景、拍照和无声录像。需用 Xcode 签名，**未做真机验证**。 |

**验证范围**　Windows 和 Android 已从公开源码重新编译。iOS 已通过 Xcode 模拟器编译。模拟测试覆盖配对、机位切换、变焦、飞行、归位与释放。模拟车辆不代表特定游戏版本、显卡和手机的实测结果。

[隐私与安全](SECURITY.md) · [第三方软件](THIRD_PARTY.md) · [GPL-3.0-only](LICENSE)

随镜是独立社区项目，与 Microsoft、Xbox Game Studios、Playground Games 及 HorizonLens 作者无官方隶属关系。
