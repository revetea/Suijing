# 许可与致谢

随镜原创源码按 GNU GPL v3.0（SPDX `GPL-3.0-only`）发布，见 [LICENSE](LICENSE)。下列依赖保留原作者声明和各自许可。

| 组件 | 来源与处理 |
| --- | --- |
| HorizonLens-FH6 | DVS-code 的 [v1.3.0](https://github.com/DVS-code/HorizonLens-FH6/tree/v1.3.0)，提交 `e29612f77065edcceb1f178c8432f290ac68a92e`。[GPL v3](https://github.com/DVS-code/HorizonLens-FH6/blob/v1.3.0/LICENSE) · [上游第三方说明](https://github.com/DVS-code/HorizonLens-FH6/blob/v1.3.0/packaging/THIRD-PARTY-NOTICES.txt) |
| NVIDIA NVENC | [nvEncodeAPI.h](capture/nvEncodeAPI.h) 保留 NVIDIA 的版权和许可文本。编码功能在运行时使用系统图形驱动。 |
| CPython | [3.12.10 Windows 嵌入版](https://www.python.org/downloads/release/python-31210/)，保留发行包中的 LICENSE.txt。 |
| Python 运行依赖 | 见 [requirements.txt](camera/requirements.txt)，构建时从各自的 wheel 复制许可文件。 |
| Apple 和 Android 平台 SDK、JDK、Zig | 构建工具另行安装，仓库不包含 SDK 或签名凭据。 |

## HorizonLens 集成

随镜使用上游的手机姿态协议、镜头服务和原版相机组件。项目实现自己的手机界面、采集、编码、配对、机位确认和录像。上游关于 RealCam 和其他贡献者的致谢见 [原项目说明](https://github.com/DVS-code/HorizonLens-FH6/tree/v1.3.0#credits)。

构建时 [package_core.py](camera/package_core.py) 对上游 Python 应用层做本地集成。改动包含限制服务监听地址和接口、强制 HTTPS、按需启动镜头、关闭无关功能，并添加只读机位状态字段。原版游戏镜头组件保持不变。仓库不提交第三方预编译程序。

继续分发构建产物时，请同时提供对应版本的完整源码、修改说明、构建脚本和必要许可，包含相关上游代码及许可证。请核对 [GNU GPL v3](https://www.gnu.org/licenses/gpl-3.0.html) 和各依赖的实际分发条款。
