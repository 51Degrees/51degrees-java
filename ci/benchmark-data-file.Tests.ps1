BeforeAll {
    . "$PSScriptRoot/benchmark-data-file.ps1"
    function New-Output {
        param ([string[]]$Line)
        $path = Join-Path $TestDrive 'output.txt'
        Set-Content -Path $path -Value $Line
        return $path
    }
    $script:tiers = 'TAC', 'Enterprise', 'IPIV4Enterprise'
    $script:log = "10:00:00.000 [main] INFO  DataFileHelper - Used a '{0}' data file, created 2026-12-07 06:10:00, 0 days ago, from location '/data/file.hash'"
}

Describe 'Write-BenchmarkDataFile' {
    It 'accepts a TAC data file' {
        $path = New-Output ($script:log -f 'TAC')
        Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 6>$null | Should -BeTrue
    }

    It 'accepts an Enterprise data file' {
        $path = New-Output ($script:log -f 'Enterprise')
        Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 6>$null | Should -BeTrue
    }

    It 'accepts the product name of the IP Intelligence Enterprise data file' {
        $path = New-Output ($script:log -f 'IPIV4Enterprise')
        Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 6>$null | Should -BeTrue
    }

    It 'prints the line that names the data file' {
        $path = New-Output ($script:log -f 'TAC')
        $printed = Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 6>&1
        ($printed | Out-String) | Should -Match "from location '/data/file.hash'"
    }

    It 'fails a tier the product does not list' {
        $path = New-Output ($script:log -f 'TAC')
        Write-BenchmarkDataFile -OutputFile $path -Tiers 'IPIV4Enterprise', 'Enterprise' 6>$null 3>$null |
            Should -BeFalse
    }

    It 'names the tiers the product lists in its warning' {
        $path = New-Output ($script:log -f 'TAC')
        $warnings = Write-BenchmarkDataFile -OutputFile $path -Tiers 'IPIV4Enterprise', 'Enterprise' 6>$null 3>&1
        ($warnings | Out-String) | Should -Match "only IPIV4Enterprise, Enterprise is measured"
    }

    It 'fails a Lite data file' {
        $path = New-Output ($script:log -f 'Lite')
        Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 6>$null 3>$null | Should -BeFalse
    }

    It 'fails when one of several data files is Lite' {
        $path = New-Output (($script:log -f 'TAC'), ($script:log -f 'Lite'))
        Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 6>$null 3>$null | Should -BeFalse
    }

    It 'fails when no line names the data file' {
        $path = New-Output 'Overall: 1 detections'
        Write-BenchmarkDataFile -OutputFile $path -Tiers $script:tiers 3>$null | Should -BeFalse
    }

    It 'fails when the output file is missing' {
        Write-BenchmarkDataFile -OutputFile (Join-Path $TestDrive 'none.txt') -Tiers $script:tiers 3>$null |
            Should -BeFalse
    }
}
