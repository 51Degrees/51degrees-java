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

# Dot-sourcing the script defines its functions without generating anything,
# which is how its tests use them.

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

function Set-CheckedGetter {
    # The generator writes each getter of a base class as an unchecked
    # getAs. This writes it as the call that checks the value's type, and
    # takes away the annotation that is then not needed.
    param([Parameter(Mandatory)][AllowEmptyString()][string]$Text)

    $getter = [regex]('(?m)^[ \t]*@SuppressWarnings\("unchecked"\)\r?\n' +
        '((?:[ \t]*@\w+[^\r\n]*\r?\n)*' +
        '[ \t]*public AspectPropertyValue<[^\r\n]+> get\w+\(\) \{ return )' +
        'getAs\(("[^"\r\n]+"), AspectPropertyValue\.class, ' +
        '(List\.class, )?(IWeightedValue\.class, )?(\w+\.class)\); \}')
    $getter.Replace($Text, {
        param($match)
        $method = if ($match.Groups[4].Success) {
            'getWeightedList'
        } elseif ($match.Groups[3].Success) {
            'getList'
        } else {
            'getValue'
        }
        "$($match.Groups[1].Value)$method(" +
            "$($match.Groups[2].Value), $($match.Groups[5].Value)); }"
    })
}

function Get-GetterKey {
    # Gives the key each getter of a base class reads, by the name after
    # "get". The key is the property's name, which can hold characters a
    # getter's name can't, such as the hyphen of SetHeaderBrowserAccept-CH.
    param([Parameter(Mandatory)][AllowEmptyString()][string]$Text)

    $keys = [System.Collections.Generic.Dictionary[string, string]]::new()
    foreach ($match in [regex]::Matches($Text,
            '\bget(\w+)\(\) \{ return get\w+\("([^"\r\n]+)"')) {
        $keys[$match.Groups[1].Value] = $match.Groups[2].Value
    }
    # The comma keeps an empty dictionary from being given as nothing.
    , $keys
}

function Set-DefaultGetter {
    # The generator writes every getter of an interface with no body, so a
    # class of the user's own that implements the interface no longer
    # compiles once a property is added. This writes a getter as a default
    # method where the file being replaced has it as one, or doesn't have it.
    # It reads the value the way the getters written by hand do, with the key
    # the base class reads it by, which Get-GetterKey gives.
    param(
        [Parameter(Mandatory)][AllowEmptyString()][string]$Text,
        [Parameter(Mandatory)][AllowEmptyString()][string]$Previous,
        [Parameter(Mandatory)][AllowEmptyCollection()]
        [System.Collections.Generic.Dictionary[string, string]]$Keys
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
        $key = $Keys[$match.Groups[4].Value]
        if (-not $key) {
            throw "The base class has no getter for '$($match.Groups[4].Value)'."
        }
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

# Every file is worked out before any is written, so a run that fails leaves
# them all as they were.
$results = foreach ($accessor in $Accessors) {
    Write-Host "Generating the $($accessor.DataType) accessors"
    ./tools/ci/generate-accessors.ps1 -DataType:$($accessor.DataType) | Out-Host

    $texts = [ordered]@{}
    $keys = [System.Collections.Generic.Dictionary[string, string]]::new()
    foreach ($file in $accessor.Files) {
        $texts[$file] = [System.IO.File]::ReadAllText(
            (Resolve-Path "tools/Java/$file").Path)
        foreach ($entry in (Get-GetterKey -Text $texts[$file]).GetEnumerator()) {
            $keys[$entry.Key] = $entry.Value
        }
    }

    foreach ($file in $accessor.Files) {
        $destination = [System.IO.Path]::GetFullPath(
            (Join-Path $repoPath $accessor.Destination $file))
        $previous = if (Test-Path $destination) {
            [System.IO.File]::ReadAllText($destination)
        } else {
            ''
        }
        $text = Add-AccessorReturnTag -Text $texts[$file]
        $text = Copy-TypeComment -Text $text -Previous $previous
        $text = Set-CheckedGetter -Text $text
        $text = Set-DefaultGetter -Text $text -Previous $previous -Keys $keys
        @{ Path = $destination; Text = $text }
    }
}
foreach ($result in $results) {
    [System.IO.File]::WriteAllText($result.Path, $result.Text, $utf8)
}
