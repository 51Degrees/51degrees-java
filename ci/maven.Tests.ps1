# Pester 5 tests of Invoke-Maven, with a function in place of mvn. Each run of
# it prints the next of the answers and ends with its exit code.

BeforeAll {
    . (Join-Path $PSScriptRoot 'maven.ps1')

    $script:Missing = '[ERROR] Could not find artifact org.example:plugin:jar:1.0 in central (https://repo.example)'
    $script:Compile = '[ERROR] COMPILATION ERROR : '
    $script:Test = '[ERROR] Failed to execute goal org.example:surefire:test (default-test) on project a: There are test failures.'

    function mvn {
        $script:Calls.Add($args)
        $answer = $Answers[$script:Calls.Count - 1]
        $answer
        $global:LASTEXITCODE = [int][bool]$answer
    }
}

Describe 'Invoke-Maven' {
    BeforeEach {
        $script:Calls = [Collections.Generic.List[object]]::new()
        Mock Start-Sleep {}
    }

    It 'runs once when Maven passes' {
        $Answers = @($null)
        Invoke-Maven test '-Da=b c' 6> $null
        $Calls.Count | Should -Be 1
        $Calls[0] | Should -Be @('test', '-Da=b c')
        $LASTEXITCODE | Should -Be 0
    }

    It 'runs again with -U, after a pause, when a file could not be fetched: <Line>' -ForEach @(
        @{ Line = '[ERROR] Could not find artifact org.example:plugin:jar:1.0 in central (https://repo.example)' }
        @{ Line = '[ERROR] Failed to execute goal on project a: Could not transfer artifact org.example:b:jar:1.0 from/to central: 429' }
        @{ Line = '[ERROR] Plugin org.example:p:1.0 was not found in https://repo.example during a previous attempt.' }
        @{ Line = "`tFailed to read artifact descriptor for org.example:plugin:jar:1.0" }
    ) {
        $Answers = $Line, $Line, $null
        Invoke-Maven test 6> $null
        $Calls.Count | Should -Be 3
        $Calls[0] | Should -Be @('test')
        $Calls[1] | Should -Be @('test', '-U')
        $Calls[2] | Should -Be @('test', '-U')
        $LASTEXITCODE | Should -Be 0
        Should -Invoke Start-Sleep -Times 2 -Exactly
    }

    It 'stops after 3 tries and names the file' {
        $Answers = $Missing, $Missing, $Missing, $null
        $output = Invoke-Maven test 6>&1 | Out-String -Width 500
        $Calls.Count | Should -Be 3
        $LASTEXITCODE | Should -Be 1
        $output | Should -BeLike '*::error::Maven could not fetch a file:*org.example:plugin:jar:1.0*'
    }

    It 'never runs a <Name> again' -ForEach @(
        @{ Name = 'compile error'; Lines = 'Compile' }
        @{ Name = 'failed test'; Lines = 'Test' }
        @{ Name = 'failed test in a build that also could not fetch a file'; Lines = 'Test', 'Missing' }
    ) {
        $Answers = , @($Lines | ForEach-Object { Get-Variable $_ -ValueOnly })
        Invoke-Maven test 6> $null | Out-Null
        $Calls.Count | Should -Be 1
        $LASTEXITCODE | Should -Be 1
    }

    It 'throws after a failure only where a failed program would' {
        $Answers = $Compile, $Compile
        { Invoke-Maven test 6> $null } | Should -Not -Throw
        $PSNativeCommandUseErrorActionPreference = $true
        { Invoke-Maven test 6> $null } | Should -Throw '*exit code 1*'
    }
}

# A Maven call that skips Invoke-Maven has no retry.
Describe 'The scripts and workflows' {
    It 'run Maven through Invoke-Maven' {
        $files = @(Get-ChildItem $PSScriptRoot -Filter *.ps1 | Where-Object Name -notlike '*.Tests.ps1' |
            Where-Object Name -ne 'maven.ps1') +
            @(Get-ChildItem (Join-Path $PSScriptRoot '../.github/workflows') -Filter *.yml)
        $files | Select-String -Pattern '^\s*(run:\s*)?mvn\s+(?!-v\s*$)' |
            ForEach-Object { "$($_.Filename):$($_.LineNumber)" } | Should -BeNullOrEmpty
    }
}
