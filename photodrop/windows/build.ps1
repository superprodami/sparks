$ErrorActionPreference='Stop'
Push-Location $PSScriptRoot
try{
  $version='10.0.22621.2428'
  $names='Windows.WinMD','Windows.Foundation.FoundationContract.winmd','Windows.Foundation.UniversalApiContract.winmd'
  New-Item -ItemType Directory -Force ref,build | Out-Null
  if($names | Where-Object {!(Test-Path "ref\$_")}){
    [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12
    $zip=Join-Path $PSScriptRoot 'build\contracts.zip'
    Invoke-WebRequest -UseBasicParsing "https://api.nuget.org/v3-flatcontainer/microsoft.windows.sdk.contracts/$version/microsoft.windows.sdk.contracts.$version.nupkg" -OutFile $zip
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive=[IO.Compression.ZipFile]::OpenRead($zip)
    try{
      foreach($name in $names){
        $entry=$archive.Entries | Where-Object {$_.FullName -eq "ref/netstandard2.0/$name"}
        if(!$entry){throw "SDK 包中缺少 $name"}
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,(Join-Path $PSScriptRoot "ref\$name"),$true)
      }
    }finally{$archive.Dispose()}
  }
  $f="$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319"
  $facades=Get-ChildItem "${env:ProgramFiles(x86)}\Reference Assemblies\Microsoft\Framework\.NETFramework\v4.*\Facades" -Directory | Sort-Object FullName | Select-Object -First 1
  if(!$facades){throw '请先安装 .NET Framework 4.5.1 或更高版本的 Developer Pack'}
  $refs=@("/r:$f\System.Runtime.WindowsRuntime.dll","/r:$f\WPF\WindowsBase.dll","/r:$f\WPF\PresentationCore.dll","/r:$f\WPF\PresentationFramework.dll",'/r:System.Xaml.dll','/r:System.Security.dll')
  $refs+=$names | ForEach-Object {"/r:ref\$_"}
  $refs+=Get-ChildItem "$($facades.FullName)\*.dll" | ForEach-Object {"/r:$($_.FullName)"}
  & "$f\csc.exe" /nologo @refs /target:winexe /out:build\PhotoDrop.exe Receiver.cs
  if($LASTEXITCODE){throw '电脑端编译失败'}
}finally{Pop-Location}
