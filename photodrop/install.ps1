# 安装电脑接收端并与手机配对。重复运行会沿用已有密钥。
param([string]$InstallDir="$env:LOCALAPPDATA\PhotoDrop",[string]$Adb='adb',[switch]$SkipPhone)
$ErrorActionPreference='Stop'
if($PSVersionTable.PSEdition -eq 'Core'){throw '请用 Windows PowerShell 5.1 (powershell.exe) 运行'}
$exe="$PSScriptRoot\windows\build\PhotoDrop.exe"
$apk="$PSScriptRoot\android\build\PhotoDrop.apk"
if(!(Test-Path $exe)){throw '请先运行 windows\build.ps1'}
if(!$SkipPhone){
  if(!(Test-Path $apk)){throw '请先运行 android\build.ps1'}
  if((& $Adb get-state) -ne 'device'){throw '没有检测到已授权 USB 调试的手机'}
}

# 读取本机蓝牙地址，手机用它直接找到电脑
Add-Type -AssemblyName System.Runtime.WindowsRuntime,System.Security
$null=[Windows.Devices.Bluetooth.BluetoothAdapter,Windows.Devices.Bluetooth,ContentType=WindowsRuntime]
$asTask=[WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {$_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'} | Select-Object -First 1
$adapter=$asTask.MakeGenericMethod([Windows.Devices.Bluetooth.BluetoothAdapter]).Invoke($null,@([Windows.Devices.Bluetooth.BluetoothAdapter]::GetDefaultAsync())).Result
if(!$adapter){throw '没有找到蓝牙适配器'}
$mac=($adapter.BluetoothAddress.ToString('X12') -split '(..)' | Where-Object {$_}) -join ':'

New-Item -ItemType Directory -Force $InstallDir | Out-Null
$InstallDir=(Resolve-Path $InstallDir).Path
$pair="$InstallDir\pair.bin"
if(Test-Path $pair){
  $key=[Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($pair),$null,'CurrentUser')
}else{
  $key=New-Object byte[] 32
  $rng=[Security.Cryptography.RandomNumberGenerator]::Create();$rng.GetBytes($key);$rng.Dispose()
  [IO.File]::WriteAllBytes($pair,[Security.Cryptography.ProtectedData]::Protect($key,$null,'CurrentUser'))
}

Get-Process PhotoDrop -ErrorAction SilentlyContinue | Stop-Process -Force -PassThru | Wait-Process
# 进程退出后文件可能仍被短暂占用
for($i=1;;$i++){
  try{Copy-Item $exe "$InstallDir\PhotoDrop.exe" -Force;break}
  catch{if($i -ge 20){throw};Start-Sleep -Milliseconds 500}
}
$link=(New-Object -ComObject WScript.Shell).CreateShortcut("$([Environment]::GetFolderPath('Startup'))\PhotoDrop.lnk")
$link.TargetPath="$InstallDir\PhotoDrop.exe";$link.WorkingDirectory=$InstallDir;$link.Save()
Start-Process "$InstallDir\PhotoDrop.exe" -WorkingDirectory $InstallDir
Write-Output "电脑端已安装到 $InstallDir"

if(!$SkipPhone){
  & $Adb install -r $apk
  if($LASTEXITCODE){throw '手机端安装失败'}
  & $Adb shell am start -n local.rn.photodrop/.Setup --es pair ([Convert]::ToBase64String($key)) --es mac $mac | Out-Null
  if($LASTEXITCODE){throw '配对失败'}
  Write-Output '手机端已安装并配对，可以拔掉数据线。首次分享时请允许「附近的设备」权限。'
}
