# Runs PMD over the whole repository, as the full build does, so a pull
# request shows what PMD finds before it is merged. PMD needs the classes the
# tests declare, so this compiles everything. It runs no test and builds no
# native library, and takes about a minute.
#
# check-root-locale.ps1 runs this in every pull request's check. To run it
# here, set JAVA_HOME_17_X64, or JAVA_HOME_17_arm64, to a JDK 17.

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true

. "$PSScriptRoot/packages.ps1"

Push-Location (Join-Path $PSScriptRoot '..')
try {
    # The submodules under pipeline hold source the build reads. PMD doesn't
    # need the cxx one.
    if (@(git submodule status pipeline) -match '^-') {
        git submodule update --init --depth 1 pipeline
    }
    Invoke-WithJavaHome (Get-CompileJavaHome) {
        Invoke-Maven process-test-classes @MavenOptions --threads 1C `
            --fail-at-end -Pdev -DskipNativeBuild=true
    }
} finally {
    Pop-Location
}
Write-Output 'PMD finds nothing.'
