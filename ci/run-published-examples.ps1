param (
    # Every package at this version, such as 4.6.2. Empty to choose each
    # package's version as below.
    [string]$Version = '',
    # After a publish, the commit it published. A package with the tag
    # '<package>/<version>' on that commit is pinned to the version the tag
    # names, once Maven Central lists it. Any other package is pinned to the
    # latest release Maven Central lists.
    [string]$PublishedCommit = '',
    # The longest to wait for Maven Central to list a version a publish
    # tagged, and how long to wait between asking, in seconds.
    [int]$WaitSeconds = 2700,
    [int]$RetrySeconds = 30,
    # Maven Central, or a folder laid out the same way, as the tests give.
    [string]$Repository = 'https://repo1.maven.org/maven2',
    # Where the summary table is added, as GITHUB_STEP_SUMMARY names it.
    [string]$Summary = $env:GITHUB_STEP_SUMMARY
)

# Runs the examples' own tests from the repository root against the packages
# published on Maven Central, and fails unless each tree ran tests, every
# test passed or is one of the few that skip here by design, and every package
# came from Maven Central at the version chosen. Maven starts
# from an empty local repository, so nothing a build installed is used.

$ErrorActionPreference = 'Stop'
# Each tree's exit code is checked below, so one failing tree does not stop
# the other from running.
$PSNativeCommandUseErrorActionPreference = $false
. "$PSScriptRoot/packages.ps1"

$GroupPath = 'com/51degrees'
$ExampleTrees = 'examples/device-detection', 'examples/ip-intelligence'

# The tests that skip in every run of this script, each by its class and
# method, with why. Any other test that skips fails the run, because a test
# that skipped has checked nothing, and a skip here most often means a key or
# a data file is missing.
$ExpectedSkips = @{
    'fiftyone.devicedetection.examples.shared.KeyHelperTest.requireTestResourceKey_ReadsTheKeyWithEveryProperty' =
        'it checks the key lookup with no key set, and the run sets _51DEGREES_RESOURCE_KEY_BESPOKE'
    'fiftyone.ipintelligence.examples.shared.KeyHelperTest.requireTestResourceKey_ReadsTheKeyWithEveryProperty' =
        'it checks the key lookup with no key set, and the run sets _51DEGREES_RESOURCE_KEY_BESPOKE'
    'fiftyone.devicedetection.examples.console.PerformanceBenchmarkTest.benchmarkTest' =
        'it is measured only in the performance step'
    'fiftyone.ipintelligence.examples.console.PerformanceBenchmarkTest.benchmarkTest' =
        'it is measured only in the performance step'
}

# A test that asks the staging cloud skips naming one of its settings, which
# only the Cloud Human Confidence workflow is given, so such a skip is
# expected too, whichever test it is.
$StagingSettings = 'CLOUD_STAGING_ENDPOINT', 'RESOURCE_KEY_BESPOKE_STAGING'

# Why a skip is expected, or nothing when it is not.
function Get-ExpectedSkipReason($Skip) {
    if ($ExpectedSkips.ContainsKey($Skip.Name)) {
        return $ExpectedSkips[$Skip.Name]
    }
    $setting = $StagingSettings | Where-Object { "$($Skip.Reason)" -match "\b$_\b" } |
        Select-Object -First 1
    if ($setting) {
        return "it asks the staging cloud, whose $setting only the Cloud Human Confidence workflow is given"
    }
    return $null
}

# Ends the run before anything is tested, with an error GitHub shows.
function Stop-Run([string]$Title, [string]$Message) {
    Write-Output "::error title=$Title::$Message"
    exit 1
}

# A file from the repository, or nothing when it is not there.
function Get-RepositoryFile([string]$Path) {
    if ($Repository -match '^https?://') {
        return Get-MavenFile "$Repository/$Path"
    }
    $file = Join-Path $Repository $Path
    if (Test-Path -LiteralPath $file -PathType Leaf) {
        return Get-Content -Raw -LiteralPath $file
    }
    return $null
}

# Whether the repository has a version's pom, which Maven reads first.
function Test-Published([string]$Artifact, [string]$PackageVersion) {
    return $null -ne (Get-RepositoryFile "$GroupPath/$Artifact/$PackageVersion/$Artifact-$PackageVersion.pom")
}

# The latest release the repository lists for an artifact.
function Get-LatestRelease([string]$Artifact) {
    $metadata = Get-RepositoryFile "$GroupPath/$Artifact/maven-metadata.xml"
    if ($null -eq $metadata) {
        Stop-Run 'Not on Maven Central' "Maven Central lists no versions of $Artifact."
    }
    return ([xml]$metadata).metadata.versioning.release
}

if ($Version -and $Version -notmatch '^\d+\.\d+\.\d+$') {
    Stop-Run 'Not a version' "'$Version' is not a version such as 4.6.2."
}

# The version of each package the publish released, read from the tags on
# the published commit. An annotated tag is listed twice, the second time
# with the commit it points at.
$tagged = @{}
if (-not $Version -and $PublishedCommit) {
    foreach ($line in (git ls-remote --tags origin)) {
        $sha, $ref = $line -split "`t", 2
        $tag = $ref -replace '^refs/tags/' -replace '\^\{\}$'
        # A commit can hold two tags of one package, such as when a publish
        # was made again, and the later version is the one it released.
        if ($sha -eq $PublishedCommit -and $tag -match '^(?<name>[\w.-]+)/(?<version>\d+\.\d+\.\d+)$' -and
                (-not $tagged.ContainsKey($Matches.name) -or [version]$Matches.version -gt [version]$tagged[$Matches.name])) {
            $tagged[$Matches.name] = $Matches.version
        }
    }
    if ($LASTEXITCODE -ne 0) {
        Stop-Run 'No tags' 'The tags on origin could not be listed.'
    }
}

# One deadline for every tagged package, so the wait is never longer than
# WaitSeconds in all.
$deadline = (Get-Date).AddSeconds($WaitSeconds)
$pins = [ordered]@{}
foreach ($property in $ExampleVersionProperties.Keys | Sort-Object) {
    $artifact = $ExampleVersionProperties[$property]
    if ($Version) {
        $pinned = $Version
        if (-not (Test-Published $artifact $pinned)) {
            Stop-Run 'Not on Maven Central' "Maven Central has no $artifact $pinned."
        }
    } elseif ($tagged.ContainsKey($artifact)) {
        $pinned = $tagged[$artifact]
        while ($true) {
            # Maven Central can refuse for longer than Get-MavenFile asks, so
            # that counts as not listed yet, until the deadline.
            $refusal = ''
            try {
                if (Test-Published $artifact $pinned) { break }
            } catch {
                $refusal = " $($_.Exception.Message)"
            }
            if ((Get-Date) -ge $deadline) {
                Stop-Run 'Not on Maven Central' "The publish tagged $artifact $pinned, which Maven Central did not list within $WaitSeconds seconds.$refusal"
            }
            Start-Sleep -Seconds $RetrySeconds
        }
    } else {
        $pinned = Get-LatestRelease $artifact
    }
    $pins[$artifact] = $pinned
    Write-Output "$artifact $pinned"
}
[string[]]$versionArgs = foreach ($property in $ExampleVersionProperties.Keys | Sort-Object) {
    "-D$property=$($pins[$ExampleVersionProperties[$property]])"
}

$localRepository = Join-Path ([IO.Path]::GetTempPath()) "examples-published-$([Guid]::NewGuid())"
New-Item -ItemType Directory $localRepository | Out-Null
try {
    $failed = @()
    $rows = @()
    $skipped = @()
    foreach ($tree in $ExampleTrees) {
        Write-Output "::group::$tree against $($versionArgs -join ' ')"
        Push-Location $tree
        try {
            # --fail-at-end runs every module's tests after one fails.
            Invoke-Maven clean test @MavenOptions --fail-at-end "-Dmaven.repo.local=$localRepository" @versionArgs
            $code = $LASTEXITCODE
        } finally {
            Pop-Location
        }
        Write-Output '::endgroup::'
        $counts = @{ tests = 0; failures = 0; errors = 0; skipped = 0 }
        $skips = @()
        foreach ($report in Get-ChildItem $tree -Recurse -Filter 'TEST-*.xml' |
                Where-Object { $_.Directory.Name -eq 'surefire-reports' }) {
            $suite = ([xml](Get-Content -Raw -LiteralPath $report.FullName)).testsuite
            foreach ($name in @($counts.Keys)) {
                $counts[$name] += [int]$suite.$name
            }
            foreach ($case in $suite.SelectNodes("testcase[skipped]")) {
                $skips += [pscustomobject]@{
                    Name = "$($case.classname).$($case.name)"
                    Reason = $case.skipped.message
                }
            }
        }
        $rows += "| $tree | $($counts.tests) | $($counts.failures) | $($counts.errors) | $($counts.skipped) |"
        if ($code -ne 0) {
            Write-Output "::error title=Examples failed::$tree exited with code $code."
            $failed += $tree
        } elseif ($counts.tests -eq 0) {
            Write-Output "::error title=No tests ran::$tree ran no tests, so nothing was checked."
            $failed += $tree
        }
        foreach ($skip in $skips) {
            $expected = Get-ExpectedSkipReason $skip
            if ($expected) {
                Write-Output "::warning title=Test skipped::$($skip.Name) skipped, as expected, because $expected."
            } else {
                Write-Output "::error title=Test skipped::$($skip.Name) skipped: $($skip.Reason)"
                $failed += $skip.Name
            }
        }
        $skipped += $skips
    }

    # Maven records where it downloaded each artifact from, by repository id, in
    # _remote.repositories beside it.
    foreach ($artifact in $pins.Keys) {
        $record = Join-Path $localRepository "$GroupPath/$artifact/$($pins[$artifact])/_remote.repositories"
        if (-not (Test-Path -LiteralPath $record) -or
                -not (Select-String -LiteralPath $record -Pattern '^[^#].*>central=$' -Quiet)) {
            Write-Output "::error title=Not from Maven Central::$artifact $($pins[$artifact]) was not downloaded from Maven Central."
            $failed += $artifact
        }
    }
} finally {
    Remove-Item -Recurse -Force -LiteralPath $localRepository
}

if ($Summary) {
    @('| Package | Version |', '| --- | --- |') +
        ($pins.Keys | ForEach-Object { "| $_ | $($pins[$_]) |" }) +
        @('', '| Examples | Tests | Failed | Errors | Skipped |', '| --- | --- | --- | --- | --- |') +
        $rows +
        @(if ($skipped) { @('', 'Skipped:', '') + ($skipped | ForEach-Object { "- $($_.Name): $($_.Reason)" }) }) |
        Add-Content -LiteralPath $Summary
}
if ($failed) {
    exit 1
}
