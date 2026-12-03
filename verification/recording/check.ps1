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
    'Recording.cfg' = @()
    'Recording-baseline.cfg' = @('NoCrossCapture', 'NoCrossWriteFailure', 'NoUnobservedTime')
    'Recording-write-negative.cfg' = @('CommittedOnly')
    'Recording-capture-negative.cfg' = @('NoCrossWriteFailure')
}
foreach ($config in $checks.Keys) {
    $destination = Join-Path $outputPath ([IO.Path]::GetFileNameWithoutExtension($config))
    $expected = $checks[$config]
    $expectedExitCode = [int]($expected.Count -gt 0)
    node --disable-warning=ExperimentalWarning $chart (Join-Path $PSScriptRoot 'Recording.tla') --config (Join-Path $PSScriptRoot $config) --view (Join-Path $PSScriptRoot 'recording-view.mjs') --out $destination
    if ($LASTEXITCODE -ne $expectedExitCode) {
        throw "$config expected exit $expectedExitCode, got $LASTEXITCODE"
    }
    $actual = Select-String -LiteralPath (Join-Path $destination 'report.md') -Pattern '^## (\w+) breaks$' |
        ForEach-Object { $_.Matches[0].Groups[1].Value }
    if ((($actual | Sort-Object) -join ',') -ne (($expected | Sort-Object) -join ',')) {
        throw "$config expected counterexamples [$($expected -join ', ')], got [$($actual -join ', ')]"
    }
}
Write-Output "Reports under $outputPath"
