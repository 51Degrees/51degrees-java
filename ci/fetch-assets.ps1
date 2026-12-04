$ErrorActionPreference = "Stop"

# In GitHub Actions common-ci's step restores every data file, the licensed
# ones included, from the one shared copy that its Nightly Shared Assets
# workflow downloads each day, and fails on a file that is not there. On a
# developer's machine it downloads a missing file, the licensed ones with the
# license key in _51DEGREES_LICENSE_KEY.

# Tests and examples find data files by searching below the repository root,
# so every asset is linked into the folders of the data repository, which is
# the data submodule of cxx.
$data = "$PSScriptRoot/../cxx/data"
$deviceDetectionData = "$data/device-detection"
$ipIntelligenceData = "$data/ip-intelligence"

$deviceDetectionAssets = 'TAC-HashV41.hash', '51Degrees-LiteV4.1.hash', '20000 Evidence Records.yml'
./steps/fetch-assets.ps1 -Assets $deviceDetectionAssets
foreach ($asset in $deviceDetectionAssets) {
    New-Item -ItemType SymbolicLink -Force -Target "$PWD/assets/$asset" -Path "$deviceDetectionData/$asset"
}

./steps/fetch-assets.ps1 -Assets '51Degrees-EnterpriseIpiV41.ipi', '51Degrees-LiteIpiV41.ipi', '51Degrees-IPIV4AsnIpiV41.ipi'
New-Item -ItemType SymbolicLink -Force -Target "$PWD/assets/51Degrees-EnterpriseIpiV41.ipi" -Path "$ipIntelligenceData/51Degrees-EnterpriseIpiV41.ipi"
# The asset is fetched under the blob name, but the tests, DataFileHelper and
# the data repository scripts use the unpacked name 51Degrees-LiteV41.ipi, so
# link it as that.
New-Item -ItemType SymbolicLink -Force -Target "$PWD/assets/51Degrees-LiteIpiV41.ipi" -Path "$ipIntelligenceData/51Degrees-LiteV41.ipi"

# The Asn file the IP Intelligence tests use. Every data file is an asset, so
# a test job restores it from the run's cache rather than downloading it.
Copy-Item "assets/51Degrees-IPIV4AsnIpiV41.ipi" $ipIntelligenceData

Write-Host "Assets hashes:"
Get-FileHash -Algorithm MD5 -Path assets/*

# Generate the evidence file used by the IP Intelligence tests and examples.
Push-Location $ipIntelligenceData
try {
    ./evidence-gen.ps1 -v4 10000 -v6 10000
} finally {
    Pop-Location
}
