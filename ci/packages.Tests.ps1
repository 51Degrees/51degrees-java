# Pester 5 tests of the packages.json check in packages.ps1 and of
# Set-PomVersions in release.ps1, on a small published tree that holds an
# unpublished examples module, and of the check on this repository.

BeforeAll {
    # release.ps1 finds common-ci's release plan two folders up, so the
    # scripts are copied into a folder laid out that way, with a stub plan.
    $Root = Join-Path ([IO.Path]::GetTempPath()) "packages-$PID"
    $null = New-Item -ItemType Directory -Force (Join-Path $Root 'steps')
    Copy-Item -Recurse $PSScriptRoot (Join-Path $Root 'scripts' 'ci')
    Set-Content (Join-Path $Root 'steps' 'release-plan.ps1') `
        'function Get-ReleasePlan([string]$RepoPath) { }'
    . (Join-Path $Root 'scripts' 'ci' 'release.ps1')

    $Development = '1.0.0-SNAPSHOT'

    function New-Pom([string]$ArtifactId, [string]$Parent, [string[]]$Modules,
            [string[]]$Dependencies) {
        $lines = @(
            '<?xml version="1.0" encoding="UTF-8"?>'
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            '    <modelVersion>4.0.0</modelVersion>')
        if ($Parent) {
            $lines += @(
                '    <parent>'
                '        <groupId>com.51degrees</groupId>'
                "        <artifactId>$Parent</artifactId>"
                "        <version>$Development</version>"
                '    </parent>')
        } else {
            $lines += '    <groupId>com.51degrees</groupId>'
        }
        $lines += "    <artifactId>$ArtifactId</artifactId>"
        if (-not $Parent) {
            $lines += "    <version>$Development</version>"
        }
        if ($Modules) {
            $lines += '    <packaging>pom</packaging>'
            $lines += '    <modules>'
            $lines += @($Modules | ForEach-Object { "        <module>$_</module>" })
            $lines += '    </modules>'
        }
        if ($Dependencies) {
            $lines += '    <dependencies>'
            foreach ($dependency in $Dependencies) {
                $lines += @(
                    '        <dependency>'
                    '            <groupId>com.51degrees</groupId>'
                    "            <artifactId>$dependency</artifactId>"
                    '            <version>${project.version}</version>'
                    '        </dependency>')
            }
            $lines += '    </dependencies>'
        }
        $lines += '</project>'
        return $lines -join "`n"
    }

    # A published tree with a published library, and an unpublished examples
    # parent whose example uses the library. $LibraryUses makes the library
    # refer to another module, and $Leave drops an entry from packages.json.
    function New-Repo([string]$LibraryUses, [string]$Leave) {
        $repo = Join-Path $TestDrive ([Guid]::NewGuid().ToString('N'))
        $poms = [ordered]@{
            'tree/pom.xml' = New-Pom 'tree' -Modules 'lib', 'examples'
            'tree/lib/pom.xml' = New-Pom 'lib' 'tree' -Dependencies $LibraryUses
            'tree/examples/pom.xml' = New-Pom 'examples' 'tree' -Modules 'example'
            'tree/examples/example/pom.xml' = New-Pom 'example' 'examples' -Dependencies 'lib'
        }
        foreach ($path in $poms.Keys) {
            $file = Join-Path $repo $path
            $null = New-Item -ItemType Directory -Force (Split-Path $file)
            Set-Content -LiteralPath $file -Value $poms[$path] -NoNewline
        }
        $libraryDependsOn = @('tree') + @($LibraryUses | Where-Object { $_ })
        $entries = @(
            [ordered]@{ Name = 'tree'; Path = 'tree/pom.xml'; DependsOn = @(); Publish = $true }
            [ordered]@{ Name = 'lib'; Path = 'tree/lib'; DependsOn = $libraryDependsOn; Publish = $true }
            [ordered]@{ Name = 'examples'; Path = 'tree/examples/pom.xml'; Publish = $false }
            [ordered]@{ Name = 'example'; Path = 'tree/examples/example'; Publish = $false }
        ) | Where-Object { $_.Name -ne $Leave }
        $null = New-Item -ItemType Directory -Force (Join-Path $repo 'ci')
        ConvertTo-Json -InputObject @($entries) -Depth 4 |
            Set-Content (Join-Path $repo 'ci' 'packages.json')
        return $repo
    }

    function Get-Version([string]$Repo, [string]$Path, [string]$XPath) {
        $pom = Read-Pom (Join-Path $Repo $Path)
        return $pom.Xml.SelectSingleNode($XPath, $pom.Ns).InnerText
    }

    $RealTrees = $Trees
    $Trees = @(@{ Path = 'tree'; Publish = $true })
}

AfterAll {
    Remove-Item -Recurse -Force $Root
}

Describe 'Get-PackagesJsonGaps' {
    It 'accepts unpublished modules in a published tree' {
        Get-PackagesJsonGaps (New-Repo) | Should -BeNullOrEmpty
    }

    It 'names a published module that refers to an unpublished one' {
        $gaps = @(Get-PackagesJsonGaps (New-Repo -LibraryUses 'example'))
        $gaps | Should -Be @(
            'tree/lib/pom.xml refers to example, which ci/packages.json does not publish')
    }

    It 'names a module of a published tree with no entry' {
        $gaps = @(Get-PackagesJsonGaps (New-Repo -Leave 'example'))
        $gaps | Should -Be @(
            'tree/examples/example/pom.xml is a module of a published tree with no entry in ci/packages.json')
    }

    It 'finds nothing missing in this repository, whose examples are not published' {
        $Trees = $RealTrees
        $repo = Join-Path $PSScriptRoot '..'
        Get-PackagesJsonGaps $repo | Should -BeNullOrEmpty
        $examples = @(Get-PackageEntries $repo | Where-Object { $_.Path -match 'example' })
        $examples.Count | Should -BeGreaterThan 0
        $examples | Where-Object { $_.Publish -eq $true } | Should -BeNullOrEmpty
    }
}

Describe 'Set-PomVersions' {
    BeforeAll {
        $repo = New-Repo
        Set-PomVersions $repo @{ tree = '4.6.2'; lib = '4.6.2' }
    }

    It 'gives each published module its version and its parent''s' {
        Get-Version $repo 'tree/pom.xml' '/m:project/m:version' | Should -Be '4.6.2'
        Get-Version $repo 'tree/lib/pom.xml' '/m:project/m:version' | Should -Be '4.6.2'
        Get-Version $repo 'tree/lib/pom.xml' '/m:project/m:parent/m:version' | Should -Be '4.6.2'
    }

    It 'gives an unpublished module its published parent''s version and keeps its own' {
        Get-Version $repo 'tree/examples/pom.xml' '/m:project/m:parent/m:version' | Should -Be '4.6.2'
        Get-Version $repo 'tree/examples/pom.xml' '/m:project/m:version' | Should -Be $Development
    }

    It 'leaves an unpublished parent''s version for its modules, and gives them the published versions they use' {
        $path = 'tree/examples/example/pom.xml'
        Get-Version $repo $path '/m:project/m:parent/m:version' | Should -Be $Development
        Get-Version $repo $path '/m:project/m:version' | Should -Be $Development
        Get-Version $repo $path '//m:dependency/m:version' | Should -Be '4.6.2'
    }
}
