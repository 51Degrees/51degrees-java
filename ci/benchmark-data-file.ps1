# Shows which data files a benchmark loaded, as it logged them, and checks that
# every one is one of the tiers it is given, because only those are measured for
# the published results. DataFileHelper.logDataFileInfo logs the tier and path
# of the file the engine loaded.
function Write-BenchmarkDataFile {
    param (
        [Parameter(Mandatory)][string]$OutputFile,
        # The tiers the product's published benchmark may use
        [Parameter(Mandatory)][string[]]$Tiers
    )
    $pattern = "Used a '([^']*)' data file.* from location '([^']*)'"
    $found = @()
    if (Test-Path $OutputFile) {
        $found = @(Select-String -Path $OutputFile -Pattern $pattern)
    }
    if ($found.Count -eq 0) {
        Write-Warning "No line naming the data file was found in '$OutputFile'"
        return $false
    }
    $licensed = $true
    foreach ($line in $found) {
        Write-Host $line.Line.Trim()
        # The tier is compared with its case, as the engine reports it.
        if ($line.Matches[0].Groups[1].Value -cnotin $Tiers) {
            Write-Warning "The benchmark used a '$($line.Matches[0].Groups[1].Value)' data file, and only $($Tiers -join ', ') is measured"
            $licensed = $false
        }
    }
    return $licensed
}
