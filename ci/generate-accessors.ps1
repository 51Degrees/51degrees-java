param (
    # The data file change workflow passes the tools repository here, as the
    # generator runs there. This repository is found from this script instead.
    [Parameter(Mandatory)][string]$RepoName,
    # The workflow passes one data type, but this repository holds both
    # products. The accessors of both are generated in the one run, so they
    # arrive in one pull request rather than two runs pushing to the same
    # branch. Accepted so the workflow can still pass it.
    [string]$DataType
)
$ErrorActionPreference = "Stop"

# Dot-sourcing the script defines Add-AccessorReturnTag, Copy-TypeComment,
# and Set-DefaultGetter without generating anything, which is how its tests
# use them.

function Add-AccessorReturnTag {
    # The generator documents each accessor without an @return tag, and
    # javadoc fails the build on the warning that gives. This adds
    # "@return the value of the <Name> property" to the comment above each
    # getter that has none, before the first block tag where there is one,
    # as the accessors written by hand do.
    param([Parameter(Mandatory)][AllowEmptyString()][string]$Text)

    $newLine = if ($Text.Contains("`r`n")) { "`r`n" } else { "`n" }
    $lines = [System.Collections.Generic.List[string]]::new(
        [string[]]($Text -split '\r?\n'))
    $getter = [regex]'^\s*(?:public\s+|default\s+)?[\w<>\[\], ?]+\s+get(\w+)\(\)\s*[;{]'
    $start = -1
    $end = -1
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $line = $lines[$i]
        if ($line -match '^\s*/\*\*') {
            $start = $i
            $end = -1
        }
        if ($start -ge 0 -and $end -lt 0 -and $line -match '\*/\s*$') {
            $end = $i
            continue
        }
        if ($end -lt 0 -or $line -match '^\s*@\w+') {
            continue
        }
        $match = $getter.Match($line)
        if ($match.Success) {
            # A comment on one line is opened out, so the tag goes inside it.
            $single = [regex]::Match($lines[$start],
                '^(\s*)/\*\*\s*(.*?)\s*\*/\s*$')
            if ($start -eq $end -and $single.Success) {
                $pad = $single.Groups[1].Value
                $lines.RemoveAt($start)
                $lines.InsertRange($start, [string[]]@(
                    "$pad/**", "$pad * $($single.Groups[2].Value)", "$pad */"))
                $end = $start + 2
                $i += 2
            }
            $comment = $lines.GetRange($start, $end - $start + 1)
            if (-not ($comment -match '^\s*\*\s*@return\b')) {
                $indent = ($lines[$start] -replace '/\*\*.*$', '') + ' * '
                $tag = $indent + "@return the value of the " +
                    "$($match.Groups[1].Value) property"
                $firstTag = $end
                for ($j = $start + 1; $j -lt $end; $j++) {
                    if ($lines[$j] -match '^\s*\*\s*@') {
                        $firstTag = $j
                        break
                    }
                }
                $insert = @($tag)
                if ($lines[$firstTag - 1] -notmatch '^\s*\*\s*$') {
                    $insert = @($indent.TrimEnd()) + $insert
                }
                $lines.InsertRange($firstTag, [string[]]$insert)
                $i += $insert.Count
            }
        }
        $start = -1
        $end = -1
    }
    $lines -join $newLine
}

function Copy-TypeComment {
    # The generator writes no comment above the base class, and javadoc
    # fails the build on the warning that gives. This puts back the comment
    # the class has in the file being replaced, when the generated text has
    # none.
    param(
        [Parameter(Mandatory)][AllowEmptyString()][string]$Text,
        [Parameter(Mandatory)][AllowEmptyString()][string]$Previous
    )

    $newLine = if ($Text.Contains("`r`n")) { "`r`n" } else { "`n" }
    $lines = [string[]]($Text -split '\r?\n')
    $type = [regex]'^public\s+(?:abstract\s+)?(?:class|interface)\s+(\w+)'
    for ($i = 0; $i -lt $lines.Count; $i++) {
        $match = $type.Match($lines[$i])
        if ($match.Success) {
            break
        }
    }
    if ($i -eq $lines.Count -or ($i -gt 0 -and $lines[$i - 1] -match '\*/\s*$')) {
        return $Text
    }
    $name = [regex]::Escape($match.Groups[1].Value)
    $found = [regex]::Match($Previous,
        "(?m)^/\*\*(?:(?!\*/)[\s\S])*\*/\r?\n(?=public\s+(?:abstract\s+)?(?:class|interface)\s+$name\b)")
    if (-not $found.Success) {
        return $Text
    }
    $comment = [string[]]($found.Value.TrimEnd() -split '\r?\n')
    $before = if ($i -gt 0) { $lines[0..($i - 1)] } else { @() }
    (@($before) + $comment + @($lines[$i..($lines.Count - 1)])) -join $newLine
}

function Set-DefaultGetter {
    # The generator writes every getter of an interface with no body, so a
    # class of the user's own that implements the interface no longer
    # compiles once a property is added. This writes a getter as a default
    # method where the file being replaced has it as one, or doesn't have it.
    # It reads the value the way the getters written by hand do.
    param(
        [Parameter(Mandatory)][AllowEmptyString()][string]$Text,
        [Parameter(Mandatory)][AllowEmptyString()][string]$Previous
    )

    if ($Text -notmatch '(?m)^public\s+interface\s' -or -not $Previous) {
        return $Text
    }
    $newLine = if ($Text.Contains("`r`n")) { "`r`n" } else { "`n" }
    $before = [System.Collections.Generic.HashSet[string]]::new()
    foreach ($match in [regex]::Matches($Previous,
            '(?m)^\s*AspectPropertyValue<.+>\s+get(\w+)\(\)\s*;')) {
        [void]$before.Add($match.Groups[1].Value)
    }
    $changed = $false
    $lines = foreach ($line in $Text -split '\r?\n') {
        $match = [regex]::Match($line,
            '^(\s*)(AspectPropertyValue<(.+)>\s+get(\w+)\(\))\s*;\s*$')
        if (-not $match.Success -or $before.Contains($match.Groups[4].Value)) {
            $line
            continue
        }
        $type = $match.Groups[3].Value
        $method = 'checkedValue'
        if ($type -match '^List<IWeightedValue<(\w+)>>$') {
            $method = 'checkedWeightedList'
            $type = $Matches[1]
        } elseif ($type -match '^List<(\w+)>$') {
            $method = 'checkedList'
            $type = $Matches[1]
        } elseif ($type -notmatch '^\w+$') {
            throw "No default getter can be written for the type '$type'."
        }
        $pad = $match.Groups[1].Value
        $key = $match.Groups[4].Value.ToLowerInvariant()
        $changed = $true
        "${pad}default $($match.Groups[2].Value) {"
        "$pad`t// A default, so a class that implements this interface directly"
        "$pad`t// still compiles without the getter."
        "$pad`treturn AspectPropertyValues.$method("
        "$pad`t`t`"$key`","
        "$pad`t`tget(`"$key`"),"
        "$pad`t`t$type.class);"
        "$pad}"
    }
    $result = $lines -join $newLine
    $import = 'import fiftyone.pipeline.engines.data.AspectPropertyValue'
    if ($changed -and -not $result.Contains("${import}s;")) {
        $result = $result.Replace("$import;", "$import;$newLine${import}s;")
    }
    $result
}

if ($MyInvocation.InvocationName -eq '.') {
    return
}

. "$PSScriptRoot/packages.ps1"

$repoPath = "$PSScriptRoot/.."
$utf8 = [System.Text.UTF8Encoding]::new($false)

foreach ($accessor in $Accessors) {
    Write-Host "Generating the $($accessor.DataType) accessors"
    ./tools/ci/generate-accessors.ps1 -DataType:$($accessor.DataType)

    foreach ($file in $accessor.Files) {
        $text = [System.IO.File]::ReadAllText(
            (Resolve-Path "tools/Java/$file").Path)
        $destination = [System.IO.Path]::GetFullPath(
            (Join-Path $repoPath $accessor.Destination $file))
        $previous = if (Test-Path $destination) {
            [System.IO.File]::ReadAllText($destination)
        } else {
            ''
        }
        $text = Add-AccessorReturnTag -Text $text
        $text = Copy-TypeComment -Text $text -Previous $previous
        $text = Set-DefaultGetter -Text $text -Previous $previous
        [System.IO.File]::WriteAllText($destination, $text, $utf8)
    }
}
