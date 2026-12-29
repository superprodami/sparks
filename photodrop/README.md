# 发到电脑（PhotoDrop）

在手机相册选中图片，点「分享 → 发到电脑」，回到电脑直接 `Ctrl+V`。

- 手机记住电脑最近用过的地址，分享时直接走局域网 Wi‑Fi 或手机热点。
- 电脑换了 IP 时自动通过蓝牙查到新地址，不用重新设置。网络不通时直接用蓝牙传。
- 不经过云端，手机端不常驻后台，也不依赖 LocalSend。
- 传输内容用配对时生成的密钥加密（AES-GCM）。

## 环境

- Windows 11，带蓝牙。
- Android 12 或更高版本。
- 双方蓝牙保持开启，首次使用和换 IP 后要靠它找电脑。
- 如果 Windows 防火墙询问，允许 `PhotoDrop.exe` 接收连接（TCP 53462）。

在 Windows 11 和小米 14（Android 15）上使用。

## 安装

1. 从 [Releases](https://github.com/superprodami/sparks/releases/tag/photodrop-v1.1) 下载 `PhotoDrop-1.1.zip` 并解压。
2. 准备好 [adb](https://developer.android.com/tools/releases/platform-tools)，手机打开 USB 调试并连接电脑。
3. 在解压后的目录运行：

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

脚本会安装两端、生成配对密钥，并让接收端在登录时自动启动。数据线只在安装时使用。首次分享时允许「附近的设备」权限。

- `-InstallDir`：接收端的安装目录，默认 `%LOCALAPPDATA%\PhotoDrop`。
- `-Adb`：`adb.exe` 的路径，默认从 `PATH` 查找。
- `-SkipPhone`：只更新电脑端。

相册的分享栏里应用较多时，「发到电脑」第一次可能排在后面，向左滑动就能找到。
## 说明

- 单张图片可以直接粘贴到聊天窗口或文档，也可以粘贴成文件。多张图片以文件列表的形式粘贴。
- JPEG 照片会按拍摄方向转正后写入剪贴板，保存的原图不变。
- 一次最多分享 100 张、共 100 MB。走蓝牙时大图较慢，超过 4 分钟会中断。
- 收到的原图保存在安装目录的 `Images` 中，不会自动清理。
- 传输失败时查看安装目录的 `status.log`。
- `pair.bin` 是配对密钥，由当前 Windows 账户加密，不要分享。

## 卸载

在手机上卸载「发到电脑」。在电脑上结束 `PhotoDrop.exe`，删除安装目录和「启动」文件夹（`shell:startup`）中的 `PhotoDrop.lnk`。

## 构建

需要 JDK 17 或更高版本、Android SDK 35、Build Tools 35.0.0，以及 .NET Framework 4.5.1 或更高版本的 Developer Pack。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后，在本目录用 Windows PowerShell 运行：

```powershell
.\windows\build.ps1
.\android\build.ps1
```

首次构建电脑端时会从 NuGet 下载 Windows SDK Contracts。

构建完成后，在本目录运行 `install.ps1` 即可安装。
