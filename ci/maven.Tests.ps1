# Pester 5 tests of maven.ps1. Those of Invoke-Maven have a function in place
# of mvn. Each run of it prints the next of the answers and ends with its exit
# code.

BeforeAll {
    . (Join-Path $PSScriptRoot 'maven.ps1')

    $script:Missing = '[ERROR] Could not find artifact org.example:plugin:jar:1.0 in central (https://repo.example)'
    # What Maven printed in two CI runs, 44438424410 and 47471956477.
    $script:Plugin = @(
        '[INFO] BUILD FAILURE'
        '[ERROR] Plugin org.apache.maven.plugins:maven-pmd-plugin:3.28.0 or one of its dependencies could not be resolved:'
        "[ERROR] `tCould not find artifact org.apache.maven.plugins:maven-pmd-plugin:jar:3.28.0 in central (https://repo.maven.apache.org/maven2)"
        '[ERROR] -> [Help 1]'
        '[ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.'
    )
    $script:Extension = @(
        '[ERROR] [ERROR] Some problems were encountered while processing the POMs:'
        '[ERROR] Unresolveable build extension: Plugin org.sonatype.central:central-publishing-maven-plugin:0.7.0 or one of its dependencies could not be resolved:'
        "`tCould not find artifact org.sonatype.central:central-publishing-maven-plugin:jar:0.7.0 in central (https://repo.maven.apache.org/maven2)"
        ' @ '
        '[ERROR] The build could not read 4 projects -> [Help 1]'
    )
    # What Maven 3.9.16 prints when a package is missing, on three lines.
    $script:Dependency = @(
        '[ERROR] Failed to execute goal on project a: Could not resolve dependencies for project t:a:jar:1'
        '[ERROR] dependency: com.51degrees:pipeline.core:jar:0.0.0-none (compile)'
        "[ERROR] `tCould not find artifact com.51degrees:pipeline.core:jar:0.0.0-none in central (https://repo.maven.apache.org/maven2)"
        '[ERROR] -> [Help 1]'
    )
    # What it printed in runs 50393716829 and 51127228415. The goal fails on one
    # line, and the next names the file, with no reason in the second.
    $script:Collect = @(
        '[ERROR] Failed to execute goal on project pipeline.device-detection: Could not collect dependencies for project com.51degrees:pipeline.device-detection:pom:4.5.127-SNAPSHOT'
        '[ERROR] Failed to read artifact descriptor for org.snakeyaml:snakeyaml-engine:jar:2.7'
        "[ERROR] `tCaused by: The following artifacts could not be resolved: org.snakeyaml:snakeyaml-engine:pom:2.7 (absent): Could not transfer artifact org.snakeyaml:snakeyaml-engine:pom:2.7 from/to central (https://repo.maven.apache.org/maven2): Read timed out"
        '[ERROR] -> [Help 1]'
    )
    $script:PluginGoal = @(
        '[ERROR] Failed to execute goal org.apache.maven.plugins:maven-javadoc-plugin:3.4.1:jar (attach-javadocs) on project pipeline: Execution attach-javadocs of goal org.apache.maven.plugins:maven-javadoc-plugin:3.4.1:jar failed: Plugin org.apache.maven.plugins:maven-javadoc-plugin:3.4.1 or one of its dependencies could not be resolved:'
        "[ERROR] `tFailed to read artifact descriptor for org.apache.maven:maven-archiver:jar:3.6.0"
        '[ERROR] -> [Help 1]'
    )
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
        $Answers = $Line, $Line, $Line, $Line, $null
        Invoke-Maven test 6> $null
        $Calls.Count | Should -Be 5
        $Calls[0] | Should -Be @('test')
        $Calls[1..4] | ForEach-Object { $_ | Should -Be @('test', '-U') }
        $LASTEXITCODE | Should -Be 0
        Should -Invoke Start-Sleep -Times 4 -Exactly
    }

    It 'runs again on what Maven prints: <Name>' -ForEach @(
        @{ Name = 'Plugin' }, @{ Name = 'Extension' }, @{ Name = 'Dependency' }
        @{ Name = 'Collect' }, @{ Name = 'PluginGoal' }
    ) {
        $Answers = (Get-Variable $Name -ValueOnly), $null
        Invoke-Maven test 6> $null | Out-Null
        $Calls.Count | Should -Be 2
        $LASTEXITCODE | Should -Be 0
    }

    It 'stops after 5 tries and 7.5 minutes of pauses, and names the file' {
        $Answers = $Missing, $Missing, $Missing, $Missing, $Missing, $null
        $script:Paused = 0
        Mock Start-Sleep { $script:Paused += $Seconds }
        $output = Invoke-Maven test 6>&1 | Out-String -Width 500
        $Calls.Count | Should -Be 5
        $Paused | Should -Be 450
        $LASTEXITCODE | Should -Be 1
        $output | Should -BeLike '*::error::Maven could not fetch a file:*org.example:plugin:jar:1.0*'
    }

    It 'never runs a <Name> again' -ForEach @(
        @{ Name = 'compile error'; Lines = 'Compile' }
        @{ Name = 'failed test'; Lines = 'Test' }
        @{ Name = 'failed test in a build that also could not fetch a file'; Lines = 'Test', 'Missing' }
        @{ Name = 'failed test in a build that also misses a package'; Lines = 'Test', 'Dependency' }
        @{ Name = 'failed test in a build that also misses a plugin'; Lines = 'Test', 'PluginGoal' }
    ) {
        $Answers = , @($Lines | ForEach-Object { Get-Variable $_ -ValueOnly })
        $output = Invoke-Maven test 6>&1 | Out-String -Width 500
        $Calls.Count | Should -Be 1
        $LASTEXITCODE | Should -Be 1
        $output | Should -Not -BeLike '*::error::Maven could not fetch a file*'
    }

    It 'throws after a failure only where a failed program would' {
        $Answers = $Compile, $Compile, $Compile
        $ErrorActionPreference = 'Stop'
        { Invoke-Maven test 6> $null } | Should -Not -Throw
        $PSNativeCommandUseErrorActionPreference = $true
        $ErrorActionPreference = 'Continue'
        { Invoke-Maven test 6> $null } | Should -Not -Throw
        $ErrorActionPreference = 'Stop'
        { Invoke-Maven test 6> $null } | Should -Throw '*exit code 1*'
    }
}

Describe 'Get-MavenFile' {
    BeforeAll {
        # What Invoke-WebRequest throws for an error status.
        function New-Refusal([int]$Status) {
            [Microsoft.PowerShell.Commands.HttpResponseException]::new(
                "Refused with $Status", [Net.Http.HttpResponseMessage]::new([Net.HttpStatusCode]$Status))
        }
    }

    BeforeEach {
        $script:Asked = 0
        Mock Start-Sleep {}
    }

    It 'asks again, after a pause, when Maven Central <Name>' -ForEach @(
        @{ Name = 'refuses with 429'; Status = 429 }
        @{ Name = 'answers 503'; Status = 503 }
        @{ Name = 'does not answer'; Status = 0 }
    ) {
        Mock Invoke-WebRequest {
            if (++$script:Asked -lt 6) {
                throw $(if ($Status) { New-Refusal $Status } else { [Threading.Tasks.TaskCanceledException]::new('Timed out') })
            }
            @{ Content = '<metadata/>' }
        }
        Get-MavenFile 'https://repo.example/a.xml' 6> $null | Should -Be '<metadata/>'
        Should -Invoke Start-Sleep -Times 5 -Exactly -ParameterFilter { $Seconds -eq 30 }
    }

    It 'gives nothing, and asks once, for a file that is not there' {
        Mock Invoke-WebRequest { throw (New-Refusal 404) }
        Get-MavenFile 'https://repo.example/a.xml' | Should -BeNullOrEmpty
        Should -Invoke Invoke-WebRequest -Times 1 -Exactly
        Should -Invoke Start-Sleep -Times 0 -Exactly
    }

    It 'stops after 6 tries, and says which file and why' {
        Mock Invoke-WebRequest { throw (New-Refusal 429) }
        { Get-MavenFile 'https://repo.example/a.xml' 6> $null } |
            Should -Throw 'Could not fetch https://repo.example/a.xml in 6 tries: Refused with 429'
        Should -Invoke Invoke-WebRequest -Times 6 -Exactly
    }
}

# A Maven call that skips Invoke-Maven has no retry.
Describe 'The scripts and workflows' {
    It 'run Maven through Invoke-Maven' {
        $scripts = Get-ChildItem $PSScriptRoot -Filter *.ps1 |
            Where-Object { $_.Name -notlike '*.Tests.ps1' -and $_.Name -ne 'maven.ps1' }
        $calls = foreach ($script in $scripts) {
            $ast = [Management.Automation.Language.Parser]::ParseFile($script.FullName, [ref]$null, [ref]$null)
            $ast.FindAll({
                    param($node)
                    $node -is [Management.Automation.Language.CommandAst] -and $node.GetCommandName() -in 'mvn', 'mvnw'
                }, $true) | ForEach-Object { "$($script.Name):$($_.Extent.StartLineNumber)" }
        }
        $calls | Should -BeNullOrEmpty
        # mvn -v fetches nothing.
        Get-ChildItem (Join-Path $PSScriptRoot '../.github/workflows') -Filter *.yml |
            Select-String -Pattern '^(?!\s*#).*(^\s*|run:\s*|[&|;={(]\s*)mvnw?\s+(?!-v\s*$)' |
            ForEach-Object { "$($_.Filename):$($_.LineNumber)" } | Should -BeNullOrEmpty
    }
    It 'fetch a file through Get-MavenFile' {
        Get-ChildItem $PSScriptRoot -Filter *.ps1 |
            Where-Object { $_.Name -notlike '*.Tests.ps1' -and $_.Name -ne 'maven.ps1' } |
            Select-String -Pattern '^(?!\s*#).*Invoke-WebRequest' |
            ForEach-Object { "$($_.Filename):$($_.LineNumber)" } | Should -BeNullOrEmpty
        Get-ChildItem (Join-Path $PSScriptRoot '../.github/workflows') -Filter *.yml |
            Select-String -Pattern '^(?!\s*#).*(Invoke-WebRequest|curl|wget)\b.*(repo1?\.maven|central\.sonatype)' |
            ForEach-Object { "$($_.Filename):$($_.LineNumber)" } | Should -BeNullOrEmpty
    }
}
