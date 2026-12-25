# Dot-sourced by every script and workflow here that runs Maven.

# What Maven prints when a file could not be fetched.
$MavenFetchFailures = 'Could not (find|transfer) artifact|Failed to read artifact descriptor|was not found in \S+ during a previous attempt'

# Runs mvn with the arguments given. When it fails only because a plugin or
# package could not be fetched, it runs again after a pause, up to 3 times in
# all. Any other failure, such as a compile error or a failed test, is never
# run again. -U makes Maven ask again for a file it has noted as missing.
function Invoke-Maven {
    $stop = $PSNativeCommandUseErrorActionPreference
    $PSNativeCommandUseErrorActionPreference = $false
    $pauses = 30, 60
    for ($try = 0; ; $try++) {
        $again = @(if ($try) { '-U' })
        $errors = [Collections.Generic.List[string]]::new()
        mvn @args @again | ForEach-Object {
            if ("$_" -match 'ERROR|Could not|Failed to read') { $errors.Add($_) }
            $_
        }
        if ($LASTEXITCODE -eq 0) { return }
        $refused = @($errors -match $MavenFetchFailures)
        $other = @($errors -match 'COMPILATION ERROR|Failed to execute goal|There (are|were) test failures' -notmatch $MavenFetchFailures)
        if (-not $refused -or $other -or $try -ge $pauses.Count) { break }
        Write-Host "::warning::Maven could not fetch a file, so it runs again in $($pauses[$try]) seconds: $($refused[0].Trim())"
        Start-Sleep -Seconds $pauses[$try]
    }
    if ($refused) { Write-Host "::error::Maven could not fetch a file: $($refused[0].Trim())" }
    if ($stop) { throw "Maven ended with exit code $LASTEXITCODE." }
}
