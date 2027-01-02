# Tests for ci/check-pmd.ps1.

Describe 'check-pmd.ps1' {

    BeforeAll {
        $script:Check = Join-Path $PSScriptRoot 'check-pmd.ps1'
        $script:Saved = @{}
        foreach ($name in 'JAVA_HOME_17_X64', 'JAVA_HOME_17_arm64') {
            $script:Saved[$name] = [Environment]::GetEnvironmentVariable($name)
            [Environment]::SetEnvironmentVariable($name, $PSScriptRoot)
        }
        # Stands in for git and Maven, and notes what each is given.
        function global:git { $global:GitCalls += , "$args"; $global:GitAnswer }
        function global:mvn {
            $global:MavenCalls += , "$args"
            $global:LASTEXITCODE = $global:MavenExit
        }
    }

    BeforeEach {
        $global:GitCalls = @()
        $global:MavenCalls = @()
        $global:GitAnswer = ' 6ddc5da pipeline/derived-properties'
        $global:MavenExit = 0
    }

    AfterAll {
        Remove-Item Function:/git, Function:/mvn
        Remove-Variable GitCalls, MavenCalls, GitAnswer, MavenExit -Scope Global
        foreach ($name in $script:Saved.Keys) {
            [Environment]::SetEnvironmentVariable($name, $script:Saved[$name])
        }
    }

    It 'compiles the tests, and builds no native library' {
        & $script:Check | Should -Contain 'PMD finds nothing.'
        $global:MavenCalls.Count | Should -Be 1
        $global:MavenCalls[0] | Should -Match '^process-test-classes '
        $global:MavenCalls[0] | Should -Match ' -Pdev -DskipNativeBuild=true$'
        $env:_51DEGREES_WARNINGS_AS_ERRORS | Should -Be 'true'
    }

    It 'fails when Maven does' {
        $global:MavenExit = 1
        { & $script:Check } | Should -Throw 'Maven ended with exit code 1.'
    }

    It 'fetches the submodules only when one is missing' {
        & $script:Check
        $global:GitCalls | Should -Not -Match 'update'
        $global:GitAnswer = '-6ddc5da pipeline/derived-properties'
        & $script:Check
        $global:GitCalls | Should -Contain 'submodule update --init --depth 1 pipeline'
    }
}

Describe 'The check of every pull request' {

    It 'runs check-pmd.ps1' {
        $workflow = Get-Content -Raw (Join-Path $PSScriptRoot '../.github/workflows/root-locale.yml')
        $workflow | Should -Match '(?m)^  pull_request:\s*$'
        $workflow | Should -Match 'run: \./ci/check-root-locale\.ps1\s*$'
        Get-Content -Raw (Join-Path $PSScriptRoot 'check-root-locale.ps1') |
            Should -Match '(?m)^\s*& "\$PSScriptRoot/check-pmd\.ps1"'
    }
}
