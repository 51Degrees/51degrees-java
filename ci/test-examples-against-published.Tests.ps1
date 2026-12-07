# Tests for ci/test-examples-against-published.ps1.
#
# Each case runs the script in a new pwsh process against a folder made to
# look like the checkout the workflow makes. The cases end before the script
# asks Maven Central or runs Maven, so they need neither.

BeforeAll {
    $script:Script = Join-Path $PSScriptRoot 'test-examples-against-published.ps1'
    $script:Pwsh = (Get-Process -Id $PID).Path
    $script:Assets = @(
        '51Degrees-LiteV4.1.hash'
        '20000 Evidence Records.yml'
        '51Degrees-LiteIpiV41.ipi'
        '51Degrees-IPIV4AsnIpiV41.ipi'
        'ip-intelligence-evidence.yml'
    )

    function New-Checkout([string]$Name, [string[]]$Assets) {
        $root = Join-Path $TestDrive $Name
        New-Item -ItemType Directory (Join-Path $root 'examples/device-detection') -Force | Out-Null
        $assetFolder = Join-Path $root 'assets'
        New-Item -ItemType Directory $assetFolder -Force | Out-Null
        foreach ($asset in $Assets) {
            Set-Content -LiteralPath (Join-Path $assetFolder $asset) -Value 'data'
        }
        $root
    }

    function Invoke-Script([string]$Root, [string[]]$Arguments = @()) {
        $saved = $env:_51DEGREES_RESOURCE_KEY_BESPOKE
        $env:_51DEGREES_RESOURCE_KEY_BESPOKE = $null
        try {
            $output = & $script:Pwsh -NoProfile -File $script:Script -Root $Root `
                -Assets (Join-Path $Root 'assets') @Arguments 2>&1 | ForEach-Object { "$_" }
            [pscustomobject]@{ Code = $LASTEXITCODE; Output = $output -join "`n" }
        } finally {
            $env:_51DEGREES_RESOURCE_KEY_BESPOKE = $saved
        }
    }
}

Describe 'test-examples-against-published.ps1' {

    It 'fails when the source of a package is in the checkout' {
        $root = New-Checkout 'source' $script:Assets
        New-Item -ItemType Directory (Join-Path $root 'pipeline') | Out-Null
        Set-Content (Join-Path $root 'pipeline/pom.xml') '<project/>'
        $result = Invoke-Script $root
        $result.Code | Should -Be 1
        $result.Output | Should -Match 'The source of pipeline is in the checkout'
    }

    It 'fails when a free data file was not fetched' {
        $root = New-Checkout 'no-data' ($script:Assets | Select-Object -Skip 1)
        $result = Invoke-Script $root
        $result.Code | Should -Be 1
        $result.Output | Should -Match "The free data file '51Degrees-LiteV4.1.hash' was not fetched"
    }

    It 'fails without the resource key' {
        $root = New-Checkout 'no-key' $script:Assets
        $result = Invoke-Script $root
        $result.Code | Should -Be 1
        $result.Output | Should -Match '_51DEGREES_RESOURCE_KEY_BESPOKE is not available'
    }

    It 'puts each free data file where the tests look for it' {
        $root = New-Checkout 'placed' $script:Assets
        Invoke-Script $root | Out-Null
        foreach ($path in 'cxx/data/device-detection/51Degrees-LiteV4.1.hash',
            'cxx/data/ip-intelligence/51Degrees-LiteV41.ipi',
            'cxx/data/ip-intelligence/evidence.yml') {
            Join-Path $root $path | Should -Exist
        }
    }
}
