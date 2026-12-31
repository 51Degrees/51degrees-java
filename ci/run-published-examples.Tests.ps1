# Tests for ci/run-published-examples.ps1.
#
# Each case runs the script in a new pwsh process, in a folder that is a git
# repository whose origin holds the tags a publish pushes, with a folder laid
# out as Maven Central is in place of Maven Central, and a stand-in for mvn
# first on the PATH. The stand-in records each call, writes a surefire report
# with the counts the case asks for, and records each pinned package in the
# local repository as downloaded from the repository the case names.

BeforeAll {
    $script:Script = Join-Path $PSScriptRoot 'run-published-examples.ps1'
    $script:Pwsh = (Get-Process -Id $PID).Path
    $script:Artifacts = 'device-detection', 'ip-intelligence',
        'pipeline.cloudrequestengine', 'pipeline.jsonbuilder'

    # The repository, with the script and the file it loads, the two example
    # trees and a commit with one package's tag on it in origin.
    $script:Root = Join-Path $TestDrive 'repository'
    New-Item -ItemType Directory (Join-Path $Root 'ci') -Force | Out-Null
    foreach ($file in 'run-published-examples.ps1', 'packages.ps1', 'maven.ps1') {
        Copy-Item (Join-Path $PSScriptRoot $file) (Join-Path $Root 'ci')
    }
    foreach ($tree in 'examples/device-detection', 'examples/ip-intelligence') {
        New-Item -ItemType Directory (Join-Path $Root $tree) -Force | Out-Null
    }
    $origin = Join-Path $TestDrive 'origin.git'
    git init -q --bare $origin
    git -C $Root init -q
    # A runner has no git identity, and the annotated tag below needs one as
    # much as the commit does.
    git -C $Root config user.name test
    git -C $Root config user.email test@example.com
    git -C $Root remote add origin $origin
    git -C $Root commit -q --allow-empty -m published
    $script:Commit = git -C $Root rev-parse HEAD
    git -C $Root tag pipeline.jsonbuilder/4.6.3
    git -C $Root tag -a -m 'annotated' device-detection/4.6.3
    git -C $Root tag ip-intelligence/4.6.9
    git -C $Root tag ip-intelligence/4.6.10
    git -C $Root push -q origin --tags

    # Maven Central, with 4.6.2 as every package's latest release and 4.6.3
    # of the packages tagged above, as Maven Central lists a version once it
    # has its pom.
    $script:Central = Join-Path $TestDrive 'central'
    function Add-Pom([string]$Artifact, [string]$Version) {
        $folder = Join-Path $Central "com/51degrees/$Artifact/$Version"
        New-Item -ItemType Directory $folder -Force | Out-Null
        Set-Content (Join-Path $folder "$Artifact-$Version.pom") '<project />'
    }
    foreach ($artifact in $Artifacts) {
        $folder = Join-Path $Central "com/51degrees/$artifact"
        New-Item -ItemType Directory $folder -Force | Out-Null
        Set-Content (Join-Path $folder 'maven-metadata.xml') (
            "<metadata><versioning><release>4.6.2</release></versioning></metadata>")
        Add-Pom $artifact '4.6.2'
    }

    # The stand-in for mvn. The case's settings file gives the counts for the
    # surefire report, the exit code, and the repository id the packages are
    # recorded as downloaded from.
    $script:Bin = Join-Path $TestDrive 'bin'
    New-Item -ItemType Directory $Bin | Out-Null
    $script:Calls = Join-Path $Bin 'calls.txt'
    $script:Settings = Join-Path $Bin 'settings.json'
    # Not named mvn.ps1, which pwsh on Windows would run in place of mvn.cmd.
    $standIn = Join-Path $Bin 'mvn-stand-in.ps1'
    Set-Content $standIn @'
# pwsh -File splits an argument such as -Dmaven.repo.local=C:\path at its
# colon, so the arguments are read as the process was given them.
$all = [Environment]::GetCommandLineArgs()
# The arguments mvn was given follow -File and the script path. Without a -File,
# the skip below would instead keep -NoProfile and -File as if they were mvn's
# arguments, and the tests would fail for an unclear reason, so stop with why.
$fileIndex = [Array]::IndexOf($all, '-File')
if ($fileIndex -lt 0) {
    throw "The mvn stand-in reads its arguments after '-File' and the script path, but '-File' is not in its command line: $($all -join ' ')"
}
$arguments = @($all | Select-Object -Skip ($fileIndex + 2))
$settings = Get-Content -Raw (Join-Path $PSScriptRoot 'settings.json') | ConvertFrom-Json
Add-Content (Join-Path $PSScriptRoot 'calls.txt') "$(Split-Path -Leaf $PWD) $($arguments -join ' ')"
$reports = New-Item -ItemType Directory -Force (Join-Path $PWD 'module/target/surefire-reports')
# Each skip is the test's class and method, with the reason after a | when
# it is not 'a key is set'.
$skips = @($settings.Skips | ForEach-Object {
    $test, $reason = $_ -split '\|', 2
    if (-not $reason) { $reason = 'a key is set' }
    $class, $method = $test -split '\.(?=[^.]+$)'
    "<testcase classname=`"$class`" name=`"$method`"><skipped message=`"$reason`" /></testcase>"
}) -join ''
Set-Content (Join-Path $reports 'TEST-Example.xml') (
    "<testsuite tests=`"$($settings.Tests)`" failures=`"0`" errors=`"0`" skipped=`"$(@($settings.Skips).Count)`">$skips</testsuite>")
$local = ($arguments | Where-Object { $_ -like '-Dmaven.repo.local=*' }) -replace '^-Dmaven\.repo\.local='
foreach ($argument in $arguments) {
    if ($argument -notmatch '^-D(?<artifact>.+)\.version=(?<version>.+)$') {
        continue
    }
    $folder = New-Item -ItemType Directory -Force (Join-Path $local "com/51degrees/$($Matches.artifact)/$($Matches.version)")
    Set-Content (Join-Path $folder '_remote.repositories') (
        "#NOTE: This is a Maven Resolver internal implementation file`n" +
        "$($Matches.artifact)-$($Matches.version).pom>$($settings.Remote)=")
}
exit $settings.Exit
'@
    if ($IsWindows) {
        Set-Content (Join-Path $Bin 'mvn.cmd') "@`"$Pwsh`" -NoProfile -File `"$standIn`" %*"
    } else {
        $mvn = Join-Path $Bin 'mvn'
        Set-Content $mvn "#!/bin/sh`nexec `"$Pwsh`" -NoProfile -File `"$standIn`" `"`$@`""
        chmod +x $mvn
    }

    # Runs the script with the arguments in the repository folder, with the
    # stand-in first on the PATH, and returns the exit code, the output and
    # the stand-in's calls.
    function Invoke-Script([string[]]$Arguments, [int]$Tests = 3, [string[]]$Skips = @(),
            [int]$Exit = 0, [string]$Remote = 'central', [string]$Repository = $Central,
            [int]$WaitSeconds = 0) {
        @{ Tests = $Tests; Skips = $Skips; Exit = $Exit; Remote = $Remote } |
            ConvertTo-Json | Set-Content $Settings
        Remove-Item $Calls -ErrorAction SilentlyContinue
        $summary = Join-Path $TestDrive 'summary.md'
        Remove-Item $summary -ErrorAction SilentlyContinue
        $path = $env:PATH
        Push-Location $Root
        try {
            $env:PATH = $Bin + [IO.Path]::PathSeparator + $path
            $output = & $Pwsh -NoProfile -NonInteractive -File (Join-Path $Root 'ci/run-published-examples.ps1') `
                -Repository $Repository -Summary $summary -WaitSeconds $WaitSeconds -RetrySeconds 0 @Arguments 2>&1 |
                ForEach-Object { "$_" }
            [pscustomobject]@{
                Code = $LASTEXITCODE
                Text = $output -join "`n"
                Calls = @(if (Test-Path $Calls) { Get-Content $Calls })
                Summary = if (Test-Path $summary) { Get-Content -Raw $summary } else { '' }
            }
        } finally {
            $env:PATH = $path
            Pop-Location
        }
    }
}

# git writes its objects read-only on Windows, and Pester can't delete those
# when it removes TestDrive, so the repositories are removed here first.
AfterAll {
    Get-ChildItem $TestDrive -Directory | Remove-Item -Recurse -Force
}

Describe 'run-published-examples.ps1' {
    # Maven Central refusing the first requests for a tagged package, each
    # after all the tries of Get-MavenFile, and then answering.
    Context 'when Maven Central refuses' {
        BeforeAll {
            $script:MavenScript = Join-Path $Root 'ci/maven.ps1'
            $script:MavenText = Get-Content -Raw $MavenScript
            function Set-Refusals([int]$Count) {
                Set-Content -LiteralPath $MavenScript -Value ($MavenText + @"

`$script:Refusals = $Count
function Get-MavenFile([string]`$Uri) {
    if (`$Uri -like '*/4.6.3/*' -and `$script:Refusals-- -gt 0) { throw "Could not fetch `$Uri in 6 tries: Refused with 429" }
    `$file = `$Uri.Replace('https://repo.example', '$Central')
    if (Test-Path -LiteralPath `$file) { Get-Content -Raw -LiteralPath `$file }
}
"@)
            }
            Add-Pom 'device-detection' '4.6.3'
            Add-Pom 'pipeline.jsonbuilder' '4.6.3'
            Add-Pom 'ip-intelligence' '4.6.10'
        }

        AfterAll {
            Set-Content -LiteralPath $MavenScript -Value $MavenText -NoNewline
        }

        It 'waits for a tagged version until Maven Central answers' {
            Set-Refusals 3
            $run = Invoke-Script @('-PublishedCommit', $Commit) -Repository 'https://repo.example' -WaitSeconds 2700
            $run.Code | Should -Be 0 -Because $run.Text
            $run.Calls[0] | Should -BeLike '*-Ddevice-detection.version=4.6.3*'
        }

        It 'says what Maven Central answered when the wait is over' {
            Set-Refusals 1000
            $run = Invoke-Script @('-PublishedCommit', $Commit) -Repository 'https://repo.example'
            $run.Code | Should -Not -Be 0
            $run.Text | Should -Match 'did not list within 0 seconds\. Could not fetch \S+ in 6 tries: Refused with 429'
            $run.Calls.Count | Should -Be 0
        }
    }


    It 'pins every package to the latest release on Maven Central and tests both trees' {
        $run = Invoke-Script @()
        $run.Code | Should -Be 0 -Because $run.Text
        $run.Calls.Count | Should -Be 2
        $run.Calls[0] | Should -BeLike 'device-detection clean test *'
        $run.Calls[1] | Should -BeLike 'ip-intelligence clean test *'
        $run.Text | Should -Not -Match '::(warning|error)'
        foreach ($artifact in $Artifacts) {
            $run.Calls | Should -BeLike "*-D$artifact.version=4.6.2*"
            $run.Summary | Should -Match "\| $([regex]::Escape($artifact)) \| 4\.6\.2 \|"
        }
    }

    It 'pins every package to the version given' {
        foreach ($artifact in $Artifacts) {
            Add-Pom $artifact '4.6.1'
        }
        $run = Invoke-Script @('-Version', '4.6.1')
        $run.Code | Should -Be 0
        foreach ($artifact in $Artifacts) {
            $run.Calls[0] | Should -BeLike "*-D$artifact.version=4.6.1*"
        }
    }

    It 'fails before testing when Maven Central has no package at the version given' {
        $run = Invoke-Script @('-Version', '4.6.9')
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match 'Maven Central has no device-detection 4\.6\.9'
        $run.Calls.Count | Should -Be 0
    }

    It 'refuses a version that is not one' {
        $run = Invoke-Script @('-Version', '4.6')
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match "'4\.6' is not a version"
    }

    It 'pins each package the publish tagged to its tag, lightweight or annotated, the highest of two, and the rest to the latest' {
        Add-Pom 'device-detection' '4.6.3'
        Add-Pom 'pipeline.jsonbuilder' '4.6.3'
        Add-Pom 'ip-intelligence' '4.6.10'
        $run = Invoke-Script @('-PublishedCommit', $Commit)
        $run.Code | Should -Be 0 -Because $run.Text
        $run.Calls[0] | Should -BeLike '*-Ddevice-detection.version=4.6.3*'
        $run.Calls[0] | Should -BeLike '*-Dpipeline.jsonbuilder.version=4.6.3*'
        $run.Calls[0] | Should -BeLike '*-Dip-intelligence.version=4.6.10*'
        $run.Calls[0] | Should -BeLike '*-Dpipeline.cloudrequestengine.version=4.6.2*'
    }

    It 'fails when Maven Central does not list a tagged version in time' {
        Add-Pom 'device-detection' '4.6.3'
        Remove-Item -Recurse -ErrorAction SilentlyContinue (Join-Path $Central 'com/51degrees/pipeline.jsonbuilder/4.6.3')
        $run = Invoke-Script @('-PublishedCommit', $Commit)
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match 'tagged pipeline\.jsonbuilder 4\.6\.3, which Maven Central did not list'
        $run.Calls.Count | Should -Be 0
    }

    It 'fails when a tree fails, and still tests the other' {
        $run = Invoke-Script @() -Exit 1
        $run.Code | Should -Not -Be 0
        $run.Calls.Count | Should -Be 2
        $run.Text | Should -Match 'examples/device-detection exited with code 1'
    }

    It 'passes, with a warning, when only a test that skips by design skipped' {
        $expected = 'fiftyone.ipintelligence.examples.shared.KeyHelperTest.requireTestResourceKey_ReadsTheKeyWithEveryProperty'
        $run = Invoke-Script @() -Skips $expected
        $run.Code | Should -Be 0 -Because $run.Text
        $run.Text | Should -Match "::warning title=Test skipped::$([regex]::Escape($expected)) skipped, as expected, because it checks the key lookup"
        $run.Summary | Should -Match "- $([regex]::Escape($expected)): a key is set"
    }

    It 'passes, with a warning, when the benchmarks skip outside the performance step' {
        $run = Invoke-Script @() -Skips @(
            'fiftyone.devicedetection.examples.console.PerformanceBenchmarkTest.benchmarkTest|Skipping test, _51DEGREES_PERFORMANCE_RUN is not true'
            'fiftyone.ipintelligence.examples.console.PerformanceBenchmarkTest.benchmarkTest|Skipping test, _51DEGREES_PERFORMANCE_RUN is not true')
        $run.Code | Should -Be 0 -Because $run.Text
        $run.Text | Should -Match 'benchmarkTest skipped, as expected, because it is measured only in the performance step'
    }

    It 'passes, with a warning, when a test skips naming a setting of the staging cloud, whichever test it is' {
        $run = Invoke-Script @() -Skips @(
            'example.LiveTest.basicKeysPassiveAnswerCarriesNoSource|CLOUD_STAGING_ENDPOINT is not set, so this live cloud test is skipped.'
            'example.LiveTest.bespokeKeys|RESOURCE_KEY_BESPOKE_STAGING is not set, so this live cloud test is skipped.')
        $run.Code | Should -Be 0 -Because $run.Text
        $run.Text | Should -Match 'basicKeysPassiveAnswerCarriesNoSource skipped, as expected, because it asks the staging cloud, whose CLOUD_STAGING_ENDPOINT'
        $run.Text | Should -Match 'bespokeKeys skipped, as expected, because it asks the staging cloud, whose RESOURCE_KEY_BESPOKE_STAGING'
    }

    It 'fails when a live test skips for a key the run should have' {
        $run = Invoke-Script @() -Skips 'example.LiveTest.basicKeys|_51DEGREES_RESOURCE_KEY_BASIC is not set, so this live cloud test is skipped.'
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match '::error title=Test skipped::example\.LiveTest\.basicKeys skipped: _51DEGREES_RESOURCE_KEY_BASIC is not set'
    }

    It 'fails when any other test skipped, naming it and its reason' {
        $run = Invoke-Script @() -Skips 'example.ConsoleTest.runsOnPremise'
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match '::error title=Test skipped::example\.ConsoleTest\.runsOnPremise skipped: a key is set'
    }

    It 'fails when a tree ran no tests' {
        $run = Invoke-Script @() -Tests 0
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match 'examples/ip-intelligence ran no tests'
    }

    It 'fails when a package did not come from Maven Central' {
        $run = Invoke-Script @() -Remote 'local'
        $run.Code | Should -Not -Be 0
        $run.Text | Should -Match 'device-detection 4\.6\.2 was not downloaded from Maven Central'
    }
}
