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
    foreach ($file in 'run-published-examples.ps1', 'packages.ps1') {
        Copy-Item (Join-Path $PSScriptRoot $file) (Join-Path $Root 'ci')
    }
    foreach ($tree in 'examples/device-detection', 'examples/ip-intelligence') {
        New-Item -ItemType Directory (Join-Path $Root $tree) -Force | Out-Null
    }
    $origin = Join-Path $TestDrive 'origin.git'
    git init -q --bare $origin
    git -C $Root init -q
    git -C $Root remote add origin $origin
    git -C $Root -c user.name=test -c user.email=test@example.com commit -q --allow-empty -m published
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
$settings = Get-Content -Raw (Join-Path $PSScriptRoot 'settings.json') | ConvertFrom-Json
Add-Content (Join-Path $PSScriptRoot 'calls.txt') "$(Split-Path -Leaf $PWD) $($args -join ' ')"
$reports = New-Item -ItemType Directory -Force (Join-Path $PWD 'module/target/surefire-reports')
$skips = @($settings.Skips | ForEach-Object {
    $class, $method = $_ -split '\.(?=[^.]+$)'
    "<testcase classname=`"$class`" name=`"$method`"><skipped message=`"a key is set`" /></testcase>"
}) -join ''
Set-Content (Join-Path $reports 'TEST-Example.xml') (
    "<testsuite tests=`"$($settings.Tests)`" failures=`"0`" errors=`"0`" skipped=`"$(@($settings.Skips).Count)`">$skips</testsuite>")
$local = ($args | Where-Object { $_ -like '-Dmaven.repo.local=*' }) -replace '^-Dmaven\.repo\.local='
foreach ($argument in $args) {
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
            [int]$Exit = 0, [string]$Remote = 'central') {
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
                -Repository $Central -Summary $summary -WaitSeconds 0 -RetrySeconds 0 @Arguments 2>&1 |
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

Describe 'run-published-examples.ps1' {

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
        $expected = 'fiftyone.devicedetection.examples.web.HumanConfidenceLiveTest.bespokeKeysResourceKeyCallGetsASealedValueNotALevel'
        $run = Invoke-Script @() -Skips $expected
        $run.Code | Should -Be 0 -Because $run.Text
        $run.Text | Should -Match "::warning title=Test skipped::$([regex]::Escape($expected)) skipped, as expected, because it asks the staging cloud"
        $run.Summary | Should -Match "- $([regex]::Escape($expected)): a key is set"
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
