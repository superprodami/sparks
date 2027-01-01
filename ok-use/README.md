# ok-use 桌面控制 · Cage 插件

让 Cage 里的 Claude 直接使用 [ok-use](https://github.com/ok-oldking/ok-use) 操作 Windows 窗口。适用于 Windows、Cage 0.2.9 或以上，需要 Python 3.11 或以上。

本目录只包含 Cage 插件。ok-use 由 ok-oldking 开发，使用 Apache 2.0 许可证，安装时从 PyPI 下载 1.4.0。

## 安装

在 **Windows 宿主机** 上运行。先启动过一次 Cage，然后在仓库根目录执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\ok-use\install.ps1
```

- `-InstallDir`：ok-use 的 Python 环境目录，默认 `%LOCALAPPDATA%\Programs\ok-use`。已有环境时直接使用。
- `-Python`：用来创建环境的 Python，默认从 `PATH` 查找。

插件写入 `%USERPROFILE%\.claude-cage\plugins\ok-use`。已有同名目录时会停止。保存工作后重启 Cage，在插件面板启用「ok-use 桌面控制」并授权。

## 使用

直接让 Claude 操作某个窗口即可。支持读取控件、点击、输入、截图和批量操作，多数操作在后台完成，不抢鼠标和焦点。

Cage 保留了 `run_command` 这个名字，所以 ok-use 的同名工具在这里叫 `ok_use_run_command`。

## 管理员权限

在插件面板中切换，默认关闭。

- **关闭**　以普通用户身份运行，无法控制以管理员身份运行的窗口。
- **每次询问**　每条管理员命令弹一次 UAC。
- **始终授权**　不再弹 UAC，可控制管理员窗口。同一账户下的其他程序也能借此获得管理员权限。

切换时会运行 ok-use 官方的 `setup`，同步 Codex 的配置和 Skill，并保留 Codex 自带的电脑操作功能。

## 卸载

先在面板中把管理员权限设为「关闭」，再退出 Cage，删除插件目录和 `-InstallDir` 目录。
