param(
    [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'Programs\ok-use'),
    [string]$Python = 'python'
)
$ErrorActionPreference = 'Stop'
$version = '1.4.0'
$plugins = Join-Path $env:USERPROFILE '.claude-cage\plugins'
$target = Join-Path $plugins 'ok-use'
if (Test-Path -LiteralPath $target) { throw "Already installed: $target" }

$InstallDir = [IO.Path]::GetFullPath($InstallDir)
$exe = Join-Path $InstallDir 'Scripts\python.exe'
if (Test-Path -LiteralPath $exe) {
    Write-Host "Using existing environment $InstallDir"
} else {
    if (Test-Path -LiteralPath $InstallDir) { throw "Folder exists but is not a Python environment: $InstallDir" }
    & $Python -c 'import sys; sys.exit(sys.version_info < (3, 11))'
    if ($LASTEXITCODE) { throw 'Python 3.11 or later is required' }
    & $Python -m venv $InstallDir
    if ($LASTEXITCODE) { throw 'Could not create the Python environment' }
    & $exe -m pip install --disable-pip-version-check --only-binary=:all: "ok-use==$version"
    if ($LASTEXITCODE) { throw "pip install failed in $InstallDir" }
}
& $exe -I -c 'import ok_use'
if ($LASTEXITCODE) { throw "ok-use is missing in $InstallDir" }

$stage = Join-Path $env:USERPROFILE ('.claude-cage\ok-use-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path (Join-Path $stage 'view') | Out-Null
$pythonPath = $exe.Replace('\', '/')
foreach ($file in 'plugin.json','cage_stdio.py','icon.svg','view\index.html','view\app.js') {
    $text = [IO.File]::ReadAllText((Join-Path $PSScriptRoot $file))
    [IO.File]::WriteAllText((Join-Path $stage $file), $text.Replace('OK_USE_PYTHON', $pythonPath))
}
[IO.Directory]::CreateDirectory($plugins) | Out-Null
[IO.Directory]::Move($stage, $target)
Write-Host "Installed in $target. Restart Cage and enable ok-use."
