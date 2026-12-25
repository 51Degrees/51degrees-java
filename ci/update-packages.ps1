param(
    [Parameter(Mandatory)][string]$RepoName,
    [string]$Name
)
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

. "$PSScriptRoot/packages.ps1"

# Updates the dependency versions of each tree to their latest patch. The
# examples may take snapshots, as they did in their own repositories.
#
# pipeline.version and devicedetection.version are left alone. The libraries
# set pipeline.version to ${project.version} so that they build against the
# Pipeline API in this repository. The location tree sets
# devicedetection.version to ${project.version}, as Device Detection is built
# in the same reactor and released with the pipeline. Neither must be
# replaced by the latest published version.
foreach ($package in $Trees) {
    $allowSnapshots = (-not $package.Publish).ToString().ToLower()
    Write-Host "Updating dependencies of '$($package.Path)'. Patch version only. Snapshots allowed: $allowSnapshots."
    Push-Location "$RepoName/$($package.Path)"
    try {
        Invoke-Maven versions:update-properties @MavenOptions `
            "-DallowMinorUpdates=false" `
            "-DallowSnapshots=$allowSnapshots" `
            "-DexcludeProperties=pipeline.version,devicedetection.version" `
            "-DgenerateBackupPoms=false"
    } finally {
        Pop-Location
    }
}
