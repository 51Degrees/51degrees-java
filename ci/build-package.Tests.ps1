# Pester 5 tests of build-package.ps1. common-ci's build script is a stub that
# writes down what it was given, and the release plan is mocked, so each test
# reads only how the build is called.

BeforeAll {
    # common-ci runs the build from its own root, with this repository checked
    # out inside it. So the scripts are copied into a folder laid out the same
    # way, with a stub for common-ci's release plan and for its build script.
    $Root = Join-Path ([IO.Path]::GetTempPath()) "build-package-$PID"
    $null = New-Item -ItemType Directory -Force `
        (Join-Path $Root 'steps'), (Join-Path $Root 'java'),
        (Join-Path $Root 'repo'), (Join-Path $Root 'package'),
        (Join-Path $Root 'package-files')
    Copy-Item -Recurse $PSScriptRoot (Join-Path $Root 'repo' 'ci')
    $Script = Join-Path $Root 'repo' 'ci' 'build-package.ps1'
    $Given = Join-Path $Root 'given.json'
    $JavaHomeSeen = Join-Path $Root 'java-home.txt'

    # The JDK the runner has to compile with, under the name the runner gives
    # it for its architecture.
    $Arch = if ([Runtime.InteropServices.RuntimeInformation]::ProcessArchitecture -eq
        [Runtime.InteropServices.Architecture]::Arm64) { 'arm64' } else { 'X64' }
    $CompileJdkName = "JAVA_HOME_17_$Arch"
    $CompileJdk = Join-Path $Root 'jdk-17'
    [Environment]::SetEnvironmentVariable($CompileJdkName, $CompileJdk)
    Set-Content (Join-Path $Root 'steps' 'release-plan.ps1') `
        'function Get-ReleasePlan([string]$RepoPath) { }'

    # The stub takes only the parameters common-ci's script takes, and binds
    # no others, so a parameter the build should not give stops the test.
    Set-Content (Join-Path $Root 'java' 'build-package.ps1') @'
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$RepoName,
    [Parameter(Mandatory)][string]$Version,
    [string]$Name,
    [string[]]$ExtraArgs,
    [string[]]$VersionPaths = @('.')
)
$PSBoundParameters | ConvertTo-Json | Set-Content (Join-Path $PWD 'given.json')
Set-Content (Join-Path $PWD 'java-home.txt') $env:JAVA_HOME
$global:LASTEXITCODE = 0
'@

    # The publishing plugin writes its bundle below the repository, with each
    # entry followed by a data descriptor as Java's ZipOutputStream writes it,
    # and with a local repository file Central rejects. common-ci's script
    # copies it into the package folder, here as an archive the Portal cannot
    # read as a stream.
    $Made = Join-Path $Root 'repo' 'pipeline' 'target' 'central-publishing' 'central-bundle.zip'
    $null = New-Item -ItemType Directory -Force (Split-Path $Made)
    Set-Content (Join-Path $Root 'MakeBundle.java') @'
import java.io.FileOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
public class MakeBundle {
    public static void main(String[] args) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(args[0]))) {
            for (String name : new String[] {
                "com/51degrees/pipeline.core/4.5.131/pipeline.core-4.5.131.jar",
                "com/51degrees/pipeline.core/maven-metadata-local.xml",
                "com/51degrees/pipeline.core/maven-metadata-local.xml.sha1",
                "com/51degrees/pipeline.core/4.5.131/pipeline.core-4.5.131.pom" }) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(name.getBytes("UTF-8"));
                zip.closeEntry();
            }
        }
    }
}
'@
    java (Join-Path $Root 'MakeBundle.java') $Made
    $Copied = Join-Path $Root 'package' 'central-bundle.zip'
    Set-Content $Copied 'not a zip'

    # Pester mocks only a command it can find, so the functions the build
    # takes from release.ps1 are defined here as well.
    function Get-BuildPlan([string]$RepoPath) { }
    function Get-BuildVersions([string]$RepoPath, $Plan) { }
    function Set-PomVersions([string]$RepoPath, $Versions) { }

    function Invoke-Build {
        Push-Location $Root
        try {
            # The script ends with exit, so it runs as a command of its own.
            & $Script -RepoName 'repo' -Version '0' -Name 'Windows_Java_8' 6>$null
        } finally {
            Pop-Location
        }
    }
}

AfterAll {
    [Environment]::SetEnvironmentVariable($CompileJdkName, $null)
    Remove-Item -Recurse -Force $Root
}

Describe 'build-package.ps1' {
    BeforeEach {
        Remove-Item $Given -ErrorAction SilentlyContinue
        Mock Get-BuildPlan {
            [pscustomobject]@{
                Name = 'pipeline.core'; Path = 'pipeline/pipeline.core'
                Version = '4.5.131'; Previous = $null; Reason = 'changed'
            }
        }
        Mock Get-BuildVersions { @{ 'pipeline.core' = '4.5.131' } }
        Mock Set-PomVersions { }
    }

    It 'takes no keys, because the signing reads its keys from the environment' {
        (Get-Command $Script).Parameters.ContainsKey('Keys') | Should -BeFalse
    }

    It 'gives the shared build the modules of the plan and nothing to sign with' {
        Invoke-Build
        $Given | Should -Exist
        $given = Get-Content -Raw $Given | ConvertFrom-Json -AsHashtable
        $given.Keys | Sort-Object | Should -Be @(
            'ExtraArgs', 'Name', 'RepoName', 'Version', 'VersionPaths')
        $given.RepoName | Should -Be 'repo'
        $given.Name | Should -Be 'Windows_Java_8'
        $given.ExtraArgs | Should -Be @(
            '-DskipNativeBuild=true', '-pl', 'pipeline/pipeline.core')
        $given.VersionPaths | Should -BeNullOrEmpty
    }

    It 'makes the bundle again from the one the plugin wrote, without local repository files' {
        Invoke-Build
        $LASTEXITCODE | Should -Be 0
        $zip = [IO.Compression.ZipFile]::OpenRead($Copied)
        try {
            $names = @($zip.Entries.FullName)
        } finally {
            $zip.Dispose()
        }
        $names | Should -Be @(
            'com/51degrees/pipeline.core/4.5.131/pipeline.core-4.5.131.jar',
            'com/51degrees/pipeline.core/4.5.131/pipeline.core-4.5.131.pom')
    }

    It 'gives a bundle that reads to its end as a stream' {
        Invoke-Build
        java (Join-Path $Root 'repo' 'ci' 'ReadBundle.java') $Copied
        $LASTEXITCODE | Should -Be 0
    }

    It 'stops when the bundle cannot be read as a stream' {
        # An archive opened in Update mode and disposed, as common-ci's script
        # does, which under .NET 10 loses the last entry's data descriptor.
        $broken = Join-Path $Root 'broken.zip'
        Copy-Item $Made $broken
        [IO.Compression.ZipFile]::Open($broken, 'Update').Dispose()
        java (Join-Path $Root 'repo' 'ci' 'ReadBundle.java') $broken 2>$null
        if ([Environment]::Version.Major -ge 10) {
            $LASTEXITCODE | Should -Be 1
        } else {
            Set-ItResult -Skipped -Because '.NET before 10 writes the archive whole'
        }
    }

    It 'builds on JDK 17 and puts JAVA_HOME back' {
        $javaHome = $env:JAVA_HOME
        Invoke-Build
        (Get-Content $JavaHomeSeen) | Should -Be $CompileJdk
        $env:JAVA_HOME | Should -Be $javaHome
    }
}
