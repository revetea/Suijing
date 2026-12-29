# 构建与验证

从仓库根目录运行 PowerShell。工作目录 `.cache` 和输出目录 `out` 已忽略。构建不会启动游戏或接管镜头。

## Windows x64

准备 .NET Framework 4.8、Zig 0.13.0 和 CPython 3.12 x64（含 pip）。确保 `python` 和 `zig` 可以从命令行调用。

```powershell
.\build-windows.ps1
```

脚本下载固定的 HorizonLens v1.3.0 源码归档和 CPython 3.12.10 嵌入版，校验 SHA-256，再按 `camera/requirements.txt` 中锁定的版本和 SHA-256 安装 Python 依赖。采集库由 `capture/lens.c` 编译。目标文件为 `out/Suijing-PC.exe`。首次开启镜头服务需要程序所在目录可写。

离线构建可预先放置 `.cache/Source-v1.3.0.zip`、`.cache/python312-embed.zip` 和 `.cache/deps/`，然后添加 `-Offline` 参数。归档哈希不符时请检查上游版本及来源。不要跳过完整性校验。

## Android

安装 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0，设置 `JAVA_HOME` 与 `ANDROID_HOME`。

```powershell
.\build-android.ps1
```

默认生成 `out/Suijing-unsigned.apk`。安装前请签名。第一次自行构建可在仓库外创建密钥，按 keytool 提示设置口令，并将相同口令以单行文本保存在受保护的本地文件中。也可使用自己的签名流程。

```powershell
keytool -genkeypair -alias suijing -keyalg RSA -keysize 3072 -validity 10000 -storetype PKCS12 -keystore "$HOME/suijing.p12"
.\build-android.ps1 -Keystore "$HOME/suijing.p12" -PasswordFile "$HOME/suijing-pass.txt"
```

签名输出为 `out/Suijing-Android.apk`。密钥和口令文件不能提交。更新已有安装需要同一签名。自行构建的包无法覆盖其他密钥签名的版本。

## iPhone 与 iPad（实验性）

在 Mac 上用 Xcode 15 或更高版本打开 `ios/Suijing.xcodeproj`。选择自己的签名团队和唯一的 Bundle Identifier，选择 iOS 16 或更高版本的设备运行。电脑使用「FH6 · 手机选镜头」，在手机手填局域网地址。仓库不含签名证书或可安装 IPA。

苹果端只实现两种 HorizonLens 模式和仅取景。没有安卓端的音频、USB、自动发现或 2K / 4K 录制。Xcode 模拟器编译已通过，配对、转向、变焦、录像与相册写入均未做真机验证。

## 隔离测试

先构建 Windows 端，再准备上述 JDK 和 Python。测试使用本机回环地址、合成画面和模拟输入，不需要启动 FH6。两条命令请依次执行。

```powershell
.\tests\run.ps1
.\tests\run.ps1 -World
```

第一组验证安卓和 Windows 协议及模式互斥。第二组验证本机镜头服务、模拟机位判断、三轴位移、悬停、归位、FOV 请求和释放。测试版不包含原生镜头组件。

## 源码目录

| 目录 | 内容 |
| --- | --- |
| windows | 取景、配对、原声采集、按键映射及镜头控制 |
| capture | Direct3D 11 画面采集与 NVENC 编码 |
| android | 原生安卓应用 |
| ios | SwiftUI 实验客户端 |
| camera | 上游依赖打包、本地会话和机位状态 |
| tests | 协议和模拟车辆测试 |
