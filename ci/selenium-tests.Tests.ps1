# Pester 5 tests of selenium-tests.ps1, with a function in place of git. Each
# run of it says the next of the answers, and fails unless the answer is empty.
# It speaks on stderr, as git does, under the script's own error preference.

BeforeAll {
    $ErrorActionPreference = 'Stop' # as run-integration-tests.ps1 sets it
    . (Join-Path $PSScriptRoot 'selenium-tests.ps1')

    # What git said in
    # https://github.com/51Degrees/51degrees-java/actions/runs/47156954654
    $script:NoHost = "fatal: unable to access 'https://github.com/51Degrees/selenium-api-tests.git/': Could not resolve host: github.com"

    # Only a program's stderr comes back as git's does, so git itself says it,
    # through an alias, and ends with the exit code given.
    $script:Git = @(Get-Command git -CommandType Application)[0].Source
    function Write-AsGit([string]$Said, [int]$ExitCode) {
        $env:GIT_SAYS = $Said
        & $Git -c "alias.say=!echo `"`$GIT_SAYS`" >&2; exit $ExitCode" say
        $env:GIT_SAYS = $null
    }

    function git {
        $script:Calls.Add("$args")
        $answer = $script:Answers[[Math]::Min($script:Calls.Count, $script:Answers.Count) - 1]
        Write-AsGit "Cloning into 'selenium-api-tests'...`n$answer" ($answer ? 128 : 0)
    }
}

Describe 'Get-SeleniumTests' {
    BeforeEach {
        $script:Calls = [Collections.Generic.List[string]]::new()
        Mock Start-Sleep {}
        Mock Out-Host {}
    }

    It 'clones the branch given, once, when that works' {
        $script:Answers = @('')
        Get-SeleniumTests 'rc'
        $script:Calls | Should -Be '-c http.lowSpeedLimit=1000 -c http.lowSpeedTime=60 clone --depth 1 --branch rc https://github.com/51Degrees/selenium-api-tests.git'
        Should -Invoke Start-Sleep -Times 0 -Exactly
    }

    It 'clones again, after a pause, when GitHub is not found' {
        $script:Answers = @($NoHost, $NoHost, '')
        Get-SeleniumTests 'main' 6> $null
        $script:Calls.Count | Should -Be 3
        Should -Invoke Start-Sleep -Times 2 -Exactly -ParameterFilter { $Seconds -eq 30 }
    }

    It 'stops after 6 tries, and says why' {
        $script:Answers = @($NoHost)
        { Get-SeleniumTests 'main' 6> $null } |
            Should -Throw "Could not clone the Selenium contract tests in 6 tries: $NoHost"
        $script:Calls.Count | Should -Be 6
        Should -Invoke Start-Sleep -Times 5 -Exactly
    }

    It 'removes what a failed try left behind, and nothing else' {
        # As git does, this refuses a folder that holds something.
        function git {
            $script:Calls.Add("$args")
            if (Test-Path selenium-api-tests/.git) {
                Write-AsGit "fatal: destination path 'selenium-api-tests' already exists and is not an empty directory." 128
                return
            }
            New-Item -ItemType Directory selenium-api-tests/.git | Out-Null
            Write-AsGit $NoHost 128
        }
        New-Item -ItemType File -Force "$TestDrive/left/selenium-api-tests-2/kept" | Out-Null
        Push-Location "$TestDrive/left"
        try {
            { Get-SeleniumTests 'main' 6> $null } | Should -Throw "*in 6 tries: $NoHost"
            'selenium-api-tests' | Should -Not -Exist
            'selenium-api-tests-2/kept' | Should -Exist
        } finally {
            Pop-Location
        }
        $script:Calls.Count | Should -Be 6
    }

    It 'clones again when what a failed try left cannot be removed at first' {
        # The first try leaves a folder, and git refuses the next if it's there.
        function git {
            $script:Calls.Add("$args")
            if (Test-Path selenium-api-tests/.git) {
                Write-AsGit "fatal: destination path 'selenium-api-tests' already exists and is not an empty directory." 128
            } elseif ($script:Calls.Count -eq 1) {
                New-Item -ItemType Directory selenium-api-tests/.git | Out-Null
                Write-AsGit $NoHost 128
            } else {
                Write-AsGit "Cloning into 'selenium-api-tests'..." 0
            }
        }
        # As Windows does while a program still has a file of it open.
        $script:Removals = 0
        Mock Remove-Item {
            $script:Removals++
            if ($script:Removals -eq 1) { throw 'The process cannot access the file' }
            [IO.Directory]::Delete($LiteralPath, $true)
        }
        New-Item -ItemType Directory "$TestDrive/held" | Out-Null
        Push-Location "$TestDrive/held"
        try {
            $said = Get-SeleniumTests 'main' 6>&1 | ForEach-Object { "$_" }
        } finally {
            Pop-Location
        }
        $script:Calls.Count | Should -Be 2
        $said | Should -Contain '::warning::Could not remove what the failed clone left: The process cannot access the file'
        $said | Should -Contain "::warning::Could not clone the Selenium contract tests, so they are cloned again in 30 seconds: $NoHost"
    }

    It 'refuses a folder that was there before, and leaves it' {
        $script:Answers = @('')
        New-Item -ItemType File -Force "$TestDrive/before/selenium-api-tests/kept" | Out-Null
        Push-Location "$TestDrive/before"
        try {
            { Get-SeleniumTests 'main' } | Should -Throw '*selenium-api-tests is there already'
            'selenium-api-tests/kept' | Should -Exist
        } finally {
            Pop-Location
        }
        $script:Calls.Count | Should -Be 0
    }

    It 'asks once for a branch that is not there' {
        $script:Answers = @('fatal: Remote branch none not found in upstream origin')
        { Get-SeleniumTests 'none' } | Should -Throw '*Remote branch none not found in upstream origin'
        $script:Calls.Count | Should -Be 1
    }
}

Describe 'run-integration-tests.ps1' {
    BeforeAll {
        $file = Join-Path $PSScriptRoot 'run-integration-tests.ps1'
        $script:Ast = [Management.Automation.Language.Parser]::ParseFile($file, [ref]$null, [ref]$null)
    }

    # A clone that skips Get-SeleniumTests has no retry.
    It 'clones the Selenium contract tests through Get-SeleniumTests alone' {
        $calls = @($Ast.FindAll({
                    param($node)
                    $node -is [Management.Automation.Language.CommandAst] -and $node.GetCommandName() -in 'git', 'Get-SeleniumTests'
                }, $true) | ForEach-Object { $_.Extent.Text })
        $calls | Should -Be 'Get-SeleniumTests $SeleniumTestsRef'
    }

    # Runs the script's Selenium part, from its group to the end, where an
    # example has already failed and the clone fails. ARM64 Linux skips it.
    It 'fails that part, and runs no contract test, when the clone fails' -Skip:($IsLinux -and [Runtime.InteropServices.RuntimeInformation]::ProcessArchitecture -eq 'Arm64') {
        $text = $Ast.Extent.Text
        $part = $text.Substring($text.IndexOf('Write-Host "::group::Selenium contract tests"'))
        $SeleniumContract = $true
        $SeleniumTestsRef = 'main'
        $failed = @('an example')
        $script:Calls = [Collections.Generic.List[string]]::new()
        $script:Answers = @($NoHost)
        $script:Contracts = 0
        function Invoke-ContractTests { $script:Contracts++ }
        Mock Start-Sleep {}
        Mock Out-Host {}
        $key = $env:_51DEGREES_RESOURCE_KEY_BESPOKE
        $env:_51DEGREES_RESOURCE_KEY_BESPOKE = 'made-up'
        Push-Location $TestDrive
        try {
            # exit would end Pester.
            $said = . ([scriptblock]::Create(($part -replace '(?m)^(\s*)exit (\d)', '$1return "exit $2"'))) 6>&1 | ForEach-Object { "$_" }
        } finally {
            Pop-Location
            $env:_51DEGREES_RESOURCE_KEY_BESPOKE = $key
        }
        $script:Contracts | Should -Be 0
        $said | Should -Contain "::error title=Selenium contract failed::Could not clone the Selenium contract tests in 6 tries: $NoHost"
        $said | Should -Contain 'Failed: an example, Selenium contract tests, cloning them'
        $said | Select-Object -Last 1 | Should -Be 'exit 1'
    }
}
