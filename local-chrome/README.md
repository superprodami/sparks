# 本机 Chrome · Cage 插件

适用于 Windows、Cage 0.2.9 或以上及 Google Chrome。可连接本机已打开的网页，也能开独立窗口。无需 Claude 官方 Chrome 扩展。

## 安装

在 **Windows 宿主机** 上运行。先启动过一次 Cage。需要 Node.js 20 或以上及同目录的 npm.cmd。脚本优先使用当前用户 Cage 的 REA 插件配置中的 Node.js，也支持系统 PATH 中的 Node.js。仅下载 REA 源码不会安装 Node.js。

已有 sparks 仓库时，在仓库根目录运行以下命令。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\local-chrome\install.ps1
```

只下载本插件时，在 Windows PowerShell 中运行以下命令，检查脚本后再执行安装。

```powershell
$dir = New-Item -ItemType Directory -Path "$env:TEMP\local-chrome-$([guid]::NewGuid())"
$base = 'https://raw.githubusercontent.com/superprodami/sparks/main/local-chrome'
foreach ($file in 'install.ps1','plugin.json','package.json','package-lock.json','server.mjs','approve.py','icon.svg') {
    Invoke-WebRequest -UseBasicParsing "$base/$file" -OutFile "$dir\$file" -ErrorAction Stop
}
Get-Content "$dir\install.ps1"
```

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$dir\install.ps1"
```

安装时联网下载锁定版本的 playwright-core，写入 `%USERPROFILE%\.claude-cage\plugins\local-chrome`。已有同名目录时会停止。请保留所用的 Node.js 目录。

## 使用

保存工作后重启 Cage，在插件面板确认「本机 Chrome」已启用，按需授权。

- **日常窗口**　在 Chrome 打开 `chrome://inspect/#remote-debugging`，开启远程调试。让 Claude「调用 chrome_tabs 列出已打开的网页」，在 Chrome 中确认连接。授权后插件可访问该浏览器会话中的已登录页面。用完可关闭远程调试。
- **自动确认**　同时装有 [ok-use 插件](../ok-use/) 时，插件会替你点掉自己发起连接时的 Chrome 确认窗口，首次连接需要几秒。每次连接最多点一次，但如果其他程序恰好同时请求连接，也可能被放行。不想自动确认时，删除插件目录中的 `approve.py`。
- **专用窗口**　让 Claude「调用 chrome_open，用专用窗口打开 https://example.com」。无需开启日常 Chrome 的远程调试，登录状态独立。

读取页面时会隐藏密码框的内容。截图不做遮挡，网页上点了“显示密码”时，截图仍会包含明文。

插件支持读取页面、截图、填表、处理弹窗、上传附件和保存下载。安装不会迁移其他电脑的登录状态或 Cage 授权。
