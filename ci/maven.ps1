# Dot-sourced by every script and workflow here that runs Maven or asks Maven
# Central for a file.

# What Maven prints when a file could not be fetched.
$MavenFetchFailures = 'Could not (find|transfer) artifact|Failed to read artifact descriptor|was not found in \S+ during a previous attempt'

# Runs mvn with the arguments given. When it fails because a plugin or package
# could not be fetched, it runs again after a pause, up to 5 times in all, with
# 7.5 minutes of pauses. A compile error, a failed test, or any other goal that
# fails is never run again. A file that does not exist looks the same as one
# Maven Central failed to serve, so that build also runs 5 times, and takes
# those 7.5 minutes longer to fail. -U makes Maven ask again for a file it has
# noted as missing. The output of every run is passed on.
function Invoke-Maven {
    $stop = $PSNativeCommandUseErrorActionPreference -and $ErrorActionPreference -eq 'Stop'
    $PSNativeCommandUseErrorActionPreference = $false
    $pauses = 30, 60, 120, 240
    for ($try = 0; ; $try++) {
        $again = @(if ($try) { '-U' })
        $errors = [Collections.Generic.List[string]]::new()
        mvn @args @again | ForEach-Object {
            if ("$_" -match 'ERROR|Could not|Failed to read') { $errors.Add($_) }
            $_
        }
        if ($LASTEXITCODE -eq 0) { return }
        $refused = @($errors -match $MavenFetchFailures)
        # A file that could not be fetched fails its goal on one line and
        # is named on another.
        $other = @($errors -match 'COMPILATION ERROR|Failed to execute goal|There (are|were) test failures' -notmatch "$MavenFetchFailures|Could not (resolve|collect) dependencies for project|or one of its dependencies could not be resolved")
        if (-not $refused -or $other -or $try -ge $pauses.Count) { break }
        Write-Host "::warning::Maven could not fetch a file, so it runs again in $($pauses[$try]) seconds: $($refused[0].Trim())"
        Start-Sleep -Seconds $pauses[$try]
    }
    if ($refused -and -not $other) { Write-Host "::error::Maven could not fetch a file: $($refused[0].Trim())" }
    if ($stop) { throw "Maven ended with exit code $LASTEXITCODE." }
}

# The content of a file on Maven Central, or nothing when it isn't there. When
# Maven Central refuses the request or doesn't answer, it asks again every 30
# seconds, six times in all, as .mvn/maven.config has Maven do. Then it throws
# what Maven Central said.
function Get-MavenFile([string]$Uri) {
    $tries = 6
    for ($try = 1; ; $try++) {
        try {
            return (Invoke-WebRequest -UseBasicParsing -TimeoutSec 60 -Uri $Uri).Content
        } catch {
            if ([int]$_.Exception.Response.StatusCode -eq 404) { return $null }
            if ($try -ge $tries) { throw "Could not fetch $Uri in $tries tries: $($_.Exception.Message)" }
            Write-Host "::warning::Could not fetch $Uri, so it is asked for again in 30 seconds: $($_.Exception.Message)"
            Start-Sleep -Seconds 30
        }
    }
}
