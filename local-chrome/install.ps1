$ErrorActionPreference = 'Stop'
$plugins = Join-Path $env:USERPROFILE '.claude-cage\plugins'
$target = Join-Path $plugins 'local-chrome'
if (Test-Path -LiteralPath $target) { throw "Already installed: $target" }

$rea = Join-Path $plugins 'rea\plugin.json'
$node = 'node'
if (Test-Path -LiteralPath $rea) {
    $manifest = Get-Content -LiteralPath $rea -Raw -Encoding UTF8 | ConvertFrom-Json
    $server = $manifest.contributes.mcpServers | Where-Object { $_.id -eq 'rea' }
    if ($server -and ($server.command[0] -match '(^|[\\/])node(\.exe)?$')) {
        $node = $server.command[0]
    }
}
$node = (Get-Command $node -CommandType Application).Source
$npm = Join-Path (Split-Path $node) 'npm.cmd'
Write-Host "Using $node"
$stage = Join-Path $env:USERPROFILE ('.claude-cage\local-chrome-' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $stage | Out-Null
foreach ($file in 'package.json','package-lock.json','server.mjs','approve.py','icon.svg') {
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot $file) -Destination $stage
}
Push-Location $stage
try {
    & $npm ci --ignore-scripts --engine-strict --no-audit --no-fund
    if ($LASTEXITCODE) { throw "npm ci failed in $stage" }
    $plugin = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'plugin.json') -Raw -Encoding UTF8 | ConvertFrom-Json
    $plugin.contributes.mcpServers[0].command[0] = $node.Replace('\','/')
    [IO.File]::WriteAllText((Join-Path $stage 'plugin.json'), ($plugin | ConvertTo-Json -Depth 10))
} finally {
    Pop-Location
}
[IO.Directory]::CreateDirectory($plugins) | Out-Null
[IO.Directory]::Move($stage, $target)
Write-Host "Installed in $target. Restart Cage and enable local-chrome."
