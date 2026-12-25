param(
    # The folder holding the examples, ci, .mvn and logback.xml, and none of
    # the packages' own source.
    [string]$Root = (Join-Path $PSScriptRoot '..'),
    # The folder the free data files were fetched into.
    [string]$Assets = 'assets',
    # An empty Maven repository for this run, so nothing a build installed
    # earlier on this machine can be used.
    [string]$LocalRepository = (Join-Path ([IO.Path]::GetTempPath()) "examples-published-m2-$PID"),
    # Lets the run go on without _51DEGREES_RESOURCE_KEY_BESPOKE, as for a pull
    # request from a fork, which has no secrets. The cloud tests then skip.
    [switch]$AllowMissingKey,
    [string[]]$Products = @('device-detection', 'ip-intelligence')
)

# Builds and tests every example module of each product against the latest
# release of the packages on Maven Central, as a project of your own would
# use them. It fails when the packages' source is present, when a free data
# file or the resource key is missing, when a 51Degrees artifact comes from
# anywhere but Maven Central or is a snapshot, when a test fails, and when no
# test runs.

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
. "$PSScriptRoot/maven.ps1"

$Central = 'https://repo1.maven.org/maven2'

# The version property each product's examples read, with the artifact on
# Maven Central whose latest release it takes.
$Packages = [ordered]@{
    'device-detection.version' = 'device-detection'
    'ip-intelligence.version' = 'ip-intelligence'
}

# Each free data file, by the name the fetch gives it, and where the tests
# look for it below the root.
$DataFiles = [ordered]@{
    '51Degrees-LiteV4.1.hash' = 'cxx/data/device-detection/51Degrees-LiteV4.1.hash'
    '20000 Evidence Records.yml' = 'cxx/data/device-detection/20000 Evidence Records.yml'
    '51Degrees-LiteIpiV41.ipi' = 'cxx/data/ip-intelligence/51Degrees-LiteV41.ipi'
    '51Degrees-IPIV4AsnIpiV41.ipi' = 'cxx/data/ip-intelligence/51Degrees-IPIV4AsnIpiV41.ipi'
    'ip-intelligence-evidence.yml' = 'cxx/data/ip-intelligence/evidence.yml'
}

function Get-LatestRelease([string]$Artifact) {
    [xml]$metadata = (Invoke-WebRequest -UseBasicParsing `
        "$Central/com/51degrees/$Artifact/maven-metadata.xml").Content
    $release = "$($metadata.metadata.versioning.release)".Trim()
    if (-not $release -or $release -match 'SNAPSHOT') {
        throw "Maven Central gives no release of com.51degrees:$Artifact."
    }
    $release
}

# Every 51Degrees artifact in the local repository, with the repositories
# Maven recorded it came from. Reactor modules are never written there by
# the test phase, so each entry was downloaded.
function Get-ResolvedArtifacts([string]$Repository) {
    $group = Join-Path $Repository 'com/51degrees'
    if (-not (Test-Path -LiteralPath $group)) { return }
    foreach ($artifact in Get-ChildItem -LiteralPath $group -Directory) {
        foreach ($version in Get-ChildItem -LiteralPath $artifact.FullName -Directory) {
            $remotes = @(Get-ChildItem -LiteralPath $version.FullName -Filter '_remote.repositories' |
                Get-Content | Where-Object { $_ -match '>' } |
                ForEach-Object { ($_ -split '>', 2)[1].TrimEnd('=') } | Sort-Object -Unique)
            [pscustomobject]@{
                Artifact = $artifact.Name
                Version = $version.Name
                From = $remotes -join ','
            }
        }
    }
}

function Get-TestCounts([string]$Path) {
    $counts = [ordered]@{ Tests = 0; Skipped = 0; Failures = 0; Errors = 0 }
    $reports = Get-ChildItem -LiteralPath $Path -Recurse -Filter 'TEST-*.xml' |
        Where-Object { $_.DirectoryName -match '[\\/]surefire-reports$' }
    foreach ($report in $reports) {
        [xml]$xml = Get-Content -Raw -LiteralPath $report.FullName
        $suite = $xml.testsuite
        $counts.Tests += [int]$suite.tests
        $counts.Skipped += [int]$suite.skipped
        $counts.Failures += [int]$suite.failures
        $counts.Errors += [int]$suite.errors
    }
    [pscustomobject]$counts
}

$Root = (Resolve-Path $Root).Path
$failed = @()

# The packages' source must not be here, so the build cannot reach it.
foreach ($source in 'pipeline', 'device-detection', 'ip-intelligence') {
    if (Test-Path -LiteralPath (Join-Path $Root "$source/pom.xml")) {
        Write-Output "::error::The source of $source is in the checkout. Check out only the examples."
        exit 1
    }
}

# A missing data file would make the on-premise tests skip, so it is an error.
foreach ($asset in $DataFiles.Keys) {
    $from = Join-Path $Assets $asset
    if (-not (Test-Path -LiteralPath $from -PathType Leaf)) {
        Write-Output "::error::The free data file '$asset' was not fetched."
        exit 1
    }
    $to = Join-Path $Root $DataFiles[$asset]
    New-Item -ItemType Directory -Force (Split-Path $to) | Out-Null
    Copy-Item -LiteralPath $from -Destination $to -Force
}

# A missing key would make the cloud tests skip, so it is an error too.
if (-not $env:_51DEGREES_RESOURCE_KEY_BESPOKE) {
    if ($AllowMissingKey) {
        Write-Output '::warning::_51DEGREES_RESOURCE_KEY_BESPOKE is not set, so the cloud tests skip.'
    } else {
        Write-Output '::error::_51DEGREES_RESOURCE_KEY_BESPOKE is not available to this run.'
        exit 1
    }
}

# A workflow sets the name empty when the variable is not set, and the tests
# then ask the public cloud service only if the name is gone.
if (-not $env:_51DEGREES_CLOUD_ENDPOINT) {
    Remove-Item 'Env:_51DEGREES_CLOUD_ENDPOINT' -ErrorAction SilentlyContinue
}

$versions = [ordered]@{}
foreach ($property in $Packages.Keys) {
    $versions[$property] = Get-LatestRelease $Packages[$property]
    Write-Output "Latest release on Maven Central: com.51degrees:$($Packages[$property]) $($versions[$property])"
}
[string[]]$versionArgs = foreach ($property in $versions.Keys) { "-D$property=$($versions[$property])" }

New-Item -ItemType Directory -Force $LocalRepository | Out-Null
$totals = [ordered]@{ Tests = 0; Skipped = 0; Failures = 0; Errors = 0 }
foreach ($product in $Products) {
    $folder = Join-Path $Root "examples/$product"
    Write-Output "::group::$product examples against Maven Central"
    Push-Location $folder
    try {
        # -fae builds every module whose dependencies built, so one failing
        # module does not hide the others.
        Invoke-Maven -B --no-transfer-progress -fae test "-Dmaven.repo.local=$LocalRepository" @versionArgs
        if ($LASTEXITCODE -ne 0) { $failed += "$product examples" }
    } finally {
        Pop-Location
    }
    Write-Output '::endgroup::'
    $counts = Get-TestCounts $folder
    Write-Output ("${product}: $($counts.Tests) tests, $($counts.Skipped) skipped, " +
        "$($counts.Failures) failed, $($counts.Errors) errors")
    foreach ($key in @($totals.Keys)) { $totals[$key] += $counts.$key }
}

# Each 51Degrees artifact the build used must be a release from Maven Central.
$resolved = @(Get-ResolvedArtifacts $LocalRepository)
Write-Output '51Degrees artifacts the build took:'
$resolved | ForEach-Object { Write-Output "  $($_.Artifact) $($_.Version) from $($_.From)" }
foreach ($artifact in $resolved) {
    if ($artifact.Version -match 'SNAPSHOT') {
        Write-Output "::error::$($artifact.Artifact) $($artifact.Version) is a snapshot."
        $failed += "$($artifact.Artifact) $($artifact.Version)"
    } elseif ($artifact.From -ne 'central') {
        Write-Output "::error::$($artifact.Artifact) $($artifact.Version) came from '$($artifact.From)', not Maven Central."
        $failed += "$($artifact.Artifact) $($artifact.Version)"
    }
}
foreach ($property in $Packages.Keys) {
    $name = $Packages[$property]
    if (-not ($resolved | Where-Object { $_.Artifact -eq $name -and $_.Version -eq $versions[$property] })) {
        Write-Output "::error::com.51degrees:$name $($versions[$property]) was not taken from Maven Central."
        $failed += $name
    }
}

$run = $totals.Tests - $totals.Skipped
Write-Output ("All examples: $($totals.Tests) tests, $run run, $($totals.Skipped) skipped, " +
    "$($totals.Failures) failed, $($totals.Errors) errors")
if ($run -le 0) {
    Write-Output '::error::No example test ran.'
    $failed += 'no tests ran'
}
if ($failed) {
    Write-Output "Failed: $($failed -join ', ')"
    exit 1
}
