param(
    [Parameter(Mandatory)][string]$RepoName,
    [Parameter(Mandatory)][string]$Version,
    [string]$Name
)
$ErrorActionPreference = "Stop"
$PSNativeCommandUseErrorActionPreference = $true

. "$PSScriptRoot/release.ps1"

# Write a copy of the publishing bundle at $Source to $Destination, leaving out
# the files of the local repository that Central rejects (see common-ci's
# java/build-package.ps1), with each checksum and signature of them. The copy
# is a new archive, so every entry is written whole.
function Copy-PublishingBundle([string]$Source, [string]$Destination) {
    $localRepoFiles = 'maven-metadata-local.xml', '_remote.repositories'
    Remove-Item $Destination -ErrorAction SilentlyContinue
    $from = [IO.Compression.ZipFile]::OpenRead($Source)
    try {
        $to = [IO.Compression.ZipFile]::Open($Destination, 'Create')
        try {
            foreach ($entry in $from.Entries) {
                $parts = $entry.FullName -split '[\\/]'
                $name = $parts[-1]
                if ($parts -contains '.locks' -or
                    $localRepoFiles.Where({ $name -eq $_ -or $name.StartsWith("$_.") })) {
                    Write-Host "Leaving $($entry.FullName) out of the publishing bundle"
                    continue
                }
                $copy = $to.CreateEntry($entry.FullName, 'Optimal')
                $copy.LastWriteTime = $entry.LastWriteTime
                $in = $entry.Open()
                try {
                    $out = $copy.Open()
                    try {
                        $in.CopyTo($out)
                    } finally {
                        $out.Dispose()
                    }
                } finally {
                    $in.Dispose()
                }
            }
        } finally {
            $to.Dispose()
        }
    } finally {
        $from.Dispose()
    }
}

# Builds the packages this publish releases, each at its own version from the
# release plan (see release.ps1). $Version is common-ci's label for the run and
# is not used.
$plan = @(Get-BuildPlan $RepoName)
Write-Host "Building $($plan.Count) packages:"
$plan | Format-Table Name, Previous, Version, Reason -AutoSize | Out-String -Width 200 |
    Write-Host

# Put the native libraries built on every platform into the engine they came
# from, so each engine's jar carries all of its own and none of the other's.
foreach ($package in $NativePackages) {
    $binaries = New-Item -ItemType Directory -Path "$RepoName/$($package.Path)/target/classes" -Force
    Get-ChildItem -Path package-files -Recurse -Include "*.dll", "*.so", "*.dylib" |
        Where-Object { $_.Name -like $package.Library } |
        ForEach-Object {
            Write-Host "Adding '$($_.Name)' to '$($package.Path)'"
            Copy-Item -Path $_ -Destination $binaries
        }
}

# Every published module gets its own version, and the versions of its parent
# and of the packages it depends on, including those this publish does not
# release, which stay at their last release.
Set-PomVersions $RepoName (Get-BuildVersions $RepoName $plan)

# Only the modules in the plan are deployed, so the one publishing bundle holds
# only them. A package they depend on that is not released is taken from Maven
# Central at its last release, the version their poms now require.
$modules = @($plan | ForEach-Object { Get-ModulePath $_ })

# common-ci deploys from the root to a local staging folder with signing, and
# copies the result and the publishing bundle into the package folder. It reads
# the signing keys from the environment of the job that signs. The versions are
# already set, so it is given no folder to set them in. It compiles with the
# same JDK as every other build.
Invoke-WithJavaHome (Get-CompileJavaHome) {
    ./java/build-package.ps1 `
        -RepoName $RepoName `
        -Name $Name `
        -Version $Version `
        -VersionPaths @() `
        -ExtraArgs "-DskipNativeBuild=true", "-pl", ($modules -join ',')
}
$exitCode = $LASTEXITCODE

# common-ci copies the publishing bundle into the package folder and removes the
# local repository files Maven 3.10 adds to it, by opening it in .NET's Update
# mode. Under .NET 10, which the PowerShell of the ubuntu-26.04 runner uses,
# disposing an archive opened that way writes it again without the data
# descriptor of its last entry, though the entry's flags still say one follows.
# The Central Portal reads the bundle as a stream, so it fails on that entry
# ("Unexpected record signature"). So the bundle is rebuilt here from the one
# the publishing plugin wrote, as a new archive without those files, and is
# then read to its end as a stream.
if ($exitCode -eq 0) {
    $made = @(Get-ChildItem -Path $RepoName -Recurse -File -Filter central-bundle.zip |
        Where-Object { $_.Directory.Name -eq 'central-publishing' })
    if ($made.Count -ne 1) {
        throw "Expected one central-publishing/central-bundle.zip below '$RepoName' but found $($made.Count)"
    }
    Copy-PublishingBundle $made[0].FullName (Join-Path $PWD 'package/central-bundle.zip')
    Invoke-WithJavaHome (Get-CompileJavaHome) {
        java "$PSScriptRoot/ReadBundle.java" package/central-bundle.zip
    }
}

# Maven Central limits each organisation's release size and file count in a
# calendar month, so the log gives both for the bundle this publish uploads.
$bundle = Get-Item package/central-bundle.zip
$zip = [IO.Compression.ZipFile]::OpenRead($bundle.FullName)
try {
    $files = $zip.Entries.Count
} finally {
    $zip.Dispose()
}
Write-Host ("The publishing bundle for $($plan.Count) packages is " +
    "$($bundle.Length) bytes ({0:N1} MiB) in $files files" -f ($bundle.Length / 1MB))

exit $exitCode
