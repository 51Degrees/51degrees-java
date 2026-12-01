param(
    [Parameter(Mandatory)][string]$RepoName,
    [string]$Name
)
$ErrorActionPreference = "Stop"

# The shared workflow exports each secret under its own name before this runs.
# The tests take the resource key that carries every property, and the data
# license.
$TestResourceKey = $env:_51DEGREES_RESOURCE_KEY_BESPOKE
$LicenseKey = $env:_51DEGREES_LICENSE_KEY

# One run of every test in the reactor that build-project.ps1 built, the
# examples included. common-ci runs Surefire from the root, copies the reports
# of every module at any depth into test-results/unit, leaving out the example
# tests the integration tests report, and logs why a forked JVM died when one
# does. The dev profile points the examples at the reactor. SuperResourceKey is
# read by the Location and Device Detection examples tests, and LicenseKey by
# the Device Detection data file update example. The IP Intelligence update
# example's test is ignored, so it does not need a key of its own.
./java/run-unit-tests.ps1 -RepoName $RepoName -Name $Name -ExtraArgs @(
    '-Pdev'
    "-DTestResourceKey=$TestResourceKey"
    "-DSuperResourceKey=$TestResourceKey"
    "-DLicenseKey=$LicenseKey"
)

exit $LASTEXITCODE
