# Dot-sourced by run-integration-tests.ps1.

# Clones the shared Selenium contract tests into selenium-api-tests in the
# current folder. After any failure git reports it tries again every 30
# seconds, six times in all, as Get-MavenFile does for a file on Maven Central,
# and then throws what git said the last time. A branch that isn't there is
# asked for once. Git ends a download slower than 1,000 bytes a second for a
# minute, and that counts as a failure. What a failed try left behind is removed,
# as git would refuse the next one for it and a later run would take it for the
# tests, so a folder that was there before is refused at the start.
function Get-SeleniumTests([string]$Ref) {
    $PSNativeCommandUseErrorActionPreference = $false
    $folder = Join-Path (Get-Location).ProviderPath 'selenium-api-tests'
    if (Test-Path -LiteralPath $folder) { throw "Could not clone the Selenium contract tests: $folder is there already" }
    $tries = 6
    for ($try = 1; ; $try++) {
        $said = @(git -c http.lowSpeedLimit=1000 -c http.lowSpeedTime=60 clone --depth 1 --branch $Ref https://github.com/51Degrees/selenium-api-tests.git 2>&1 |
            ForEach-Object { "$_" })
        $ended = $LASTEXITCODE
        $said | Out-Host
        if ($ended -eq 0) { return }
        $why = "$(@($said -match '^(fatal|error):') | Select-Object -Last 1)"
        if (-not $why) { $why = "git ended with exit code $ended" }
        Remove-FailedClone $folder
        if ($why -match 'Remote branch .* not found') { throw "Could not clone the Selenium contract tests: $why" }
        if ($try -ge $tries) { throw "Could not clone the Selenium contract tests in $tries tries: $why" }
        Write-Host "::warning::Could not clone the Selenium contract tests, so they are cloned again in 30 seconds: $why"
        Start-Sleep -Seconds 30
        Remove-FailedClone $folder
    }
}

# Removes what a failed clone left, if anything. Windows can hold a file of it a
# little longer, so a removal that fails is only a warning.
function Remove-FailedClone([string]$Folder) {
    if (-not (Test-Path -LiteralPath $Folder)) { return }
    try {
        Remove-Item -LiteralPath $Folder -Recurse -Force -ErrorAction Stop
    } catch {
        Write-Host "::warning::Could not remove what the failed clone left: $_"
    }
}
