param(
    [Parameter(Mandatory)][string]$StatechartScript,
    [Parameter(Mandatory)][string]$TlcJar,
    [Parameter(Mandatory)][string]$Java,
    [string]$Output = (Join-Path ([IO.Path]::GetTempPath()) ("altocumulus-recording-" + [Guid]::NewGuid()))
)

$ErrorActionPreference = 'Stop'
$env:TLA2TOOLS = (Resolve-Path -LiteralPath $TlcJar).Path
$env:JAVA = (Resolve-Path -LiteralPath $Java).Path
$chart = (Resolve-Path -LiteralPath $StatechartScript).Path
$outputPath = [IO.Path]::GetFullPath($Output)
$checks = [ordered]@{
    'Recording.cfg' = 0
    'Recording-baseline.cfg' = 1
    'Recording-write-negative.cfg' = 1
    'Recording-capture-negative.cfg' = 1
}
foreach ($config in $checks.Keys) {
    $destination = Join-Path $outputPath ([IO.Path]::GetFileNameWithoutExtension($config))
    node --disable-warning=ExperimentalWarning $chart (Join-Path $PSScriptRoot 'Recording.tla') --config (Join-Path $PSScriptRoot $config) --view (Join-Path $PSScriptRoot 'recording-view.mjs') --out $destination
    if ($LASTEXITCODE -ne $checks[$config]) {
        throw "$config expected exit $($checks[$config]), got $LASTEXITCODE"
    }
}
Write-Output "Reports under $outputPath"
