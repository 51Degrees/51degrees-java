# Tests for the functions in ci/generate-accessors.ps1.

BeforeAll {
    . (Join-Path $PSScriptRoot 'generate-accessors.ps1') -RepoName tools
}

Describe 'Add-AccessorReturnTag' {

    It 'adds the tag after the description of an interface getter' {
        $text = @(
            "{"
            "`t/**"
            "`t * Indicates what ajax request format should be used."
            "`t */"
            "`tAspectPropertyValue<String> getAjaxRequestType();"
            "}"
            "") -join "`n"
        Add-AccessorReturnTag -Text $text | Should -Be (@(
            "{"
            "`t/**"
            "`t * Indicates what ajax request format should be used."
            "`t *"
            "`t * @return the value of the AjaxRequestType property"
            "`t */"
            "`tAspectPropertyValue<String> getAjaxRequestType();"
            "}"
            "") -join "`n")
    }

    It 'adds the tag before @see, past the annotations of a class getter' {
        $text = @(
            "`t/**"
            "`t * Indicates if the browser supports animation timing."
            "`t *"
            "`t * @see <a href=`"http://www.w3.org/TR/animation-timing/`">More information</a>"
            "`t */"
            "`t@SuppressWarnings(`"unchecked`")"
            "`t@Override"
            "`tpublic AspectPropertyValue<Boolean> getAnimationTiming() { return getAs(`"animationtiming`", AspectPropertyValue.class, Boolean.class); }"
            ) -join "`n"
        Add-AccessorReturnTag -Text $text | Should -Be (@(
            "`t/**"
            "`t * Indicates if the browser supports animation timing."
            "`t *"
            "`t * @return the value of the AnimationTiming property"
            "`t * @see <a href=`"http://www.w3.org/TR/animation-timing/`">More information</a>"
            "`t */"
            "`t@SuppressWarnings(`"unchecked`")"
            "`t@Override"
            "`tpublic AspectPropertyValue<Boolean> getAnimationTiming() { return getAs(`"animationtiming`", AspectPropertyValue.class, Boolean.class); }"
            ) -join "`n")
    }

    It 'adds the tag to every getter of a list type, and keeps CRLF' {
        $text = @(
            "`t/**"
            "`t * One."
            "`t */"
            "`tAspectPropertyValue<List<String>> getOne();"
            "`t/**"
            "`t * Two."
            "`t */"
            "`tAspectPropertyValue<List<IWeightedValue<String>>> getTwo();"
            ) -join "`r`n"
        $result = Add-AccessorReturnTag -Text $text
        $result | Should -Not -Match '[^\r]\n'
        ($result -split "`r`n") -match '@return' | Should -Be @(
            "`t * @return the value of the One property"
            "`t * @return the value of the Two property")
    }

    It 'opens out a comment on one line and adds the tag inside it' {
        $text = @(
            "`t/** Indicates the vendor. */"
            "`tAspectPropertyValue<String> getVendor();"
            ) -join "`n"
        Add-AccessorReturnTag -Text $text | Should -Be (@(
            "`t/**"
            "`t * Indicates the vendor."
            "`t *"
            "`t * @return the value of the Vendor property"
            "`t */"
            "`tAspectPropertyValue<String> getVendor();"
            ) -join "`n")
    }

    It 'leaves a comment that has a tag, and a method that is not a getter' {
        $text = @(
            "/**"
            " * Constructor."
            " * @param logger used for logging"
            " */"
            "protected DeviceDataBase(Logger logger) {"
            "}"
            "/**"
            " * Read it."
            " *"
            " * @return the value of the Done property"
            " */"
            "AspectPropertyValue<String> getDone();"
            ) -join "`n"
        Add-AccessorReturnTag -Text $text | Should -Be $text
    }
}

Describe 'Copy-TypeComment' {

    BeforeAll {
        $script:Previous = @(
            "import java.util.List;"
            "/**"
            " * Abstract base class for properties relating to a device."
            " */"
            "public abstract class DeviceDataBase extends AspectDataBase implements DeviceData"
            "{"
            "}"
            "") -join "`n"
    }

    It 'puts back the comment the class had' {
        $text = @(
            "import java.util.List;"
            "public abstract class DeviceDataBase extends AspectDataBase implements DeviceData"
            "{"
            "`tint a;"
            "}"
            "") -join "`n"
        Copy-TypeComment -Text $text -Previous $script:Previous |
            Should -Be (@(
                "import java.util.List;"
                "/**"
                " * Abstract base class for properties relating to a device."
                " */"
                "public abstract class DeviceDataBase extends AspectDataBase implements DeviceData"
                "{"
                "`tint a;"
                "}"
                "") -join "`n")
    }

    It 'leaves a class that has a comment' {
        $text = @(
            "/**"
            " * Written by the generator."
            " */"
            "public abstract class DeviceDataBase extends AspectDataBase implements DeviceData"
            "{"
            "}") -join "`n"
        Copy-TypeComment -Text $text -Previous $script:Previous |
            Should -Be $text
    }

    It 'leaves the text when the previous file has no comment for the class' {
        $text = "public abstract class Other`n{`n}`n"
        Copy-TypeComment -Text $text -Previous $script:Previous |
            Should -Be $text
        Copy-TypeComment -Text $text -Previous '' | Should -Be $text
    }
}

Describe 'Set-DefaultGetter' {

    BeforeAll {
        # The interface as this repository has it, and as the generator
        # writes it, which is with no body for any getter.
        $script:Current = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot (
            '../device-detection/device-detection.shared/src/main/java/' +
            'fiftyone/devicedetection/shared/DeviceData.java')))
        $script:Generated = [regex]::Replace($script:Current,
            '(?s)default (AspectPropertyValue<[^\r\n]+\(\)) \{.*?\r?\n\t\}', '$1;').Replace(
            "import fiftyone.pipeline.engines.data.AspectPropertyValues;`n", '').Replace(
            "import fiftyone.pipeline.engines.data.AspectPropertyValues;`r`n", '')
    }

    It 'gives the interface as it was, from one with no bodies' {
        $script:Generated | Should -Not -Match '(?m)^\s*default '
        $script:Generated | Should -Not -Match 'AspectPropertyValues;'
        $base = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot (
            '../device-detection/device-detection.shared/src/main/java/' +
            'fiftyone/devicedetection/shared/DeviceDataBase.java')))
        Set-DefaultGetter -Text $script:Generated -Previous $script:Current `
            -Keys (Get-GetterKey -Text $base) |
            Should -BeExactly $script:Current
    }

    It 'gives a new <Type> property a default getter' -ForEach @(
        @{ Type = 'Boolean'; Method = 'checkedValue'; Element = 'Boolean' }
        @{ Type = 'List<String>'; Method = 'checkedList'; Element = 'String' }
        @{ Type = 'List<IWeightedValue<String>>'
            Method = 'checkedWeightedList'; Element = 'String' }
    ) {
        $before = @(
            'import fiftyone.pipeline.engines.data.AspectPropertyValue;'
            'public interface DeviceData extends AspectData'
            '{'
            "`tAspectPropertyValue<String> getOld();")
        $text = ($before + "`tAspectPropertyValue<$Type> getNewOne();" + '}') -join "`r`n"
        $keys = [System.Collections.Generic.Dictionary[string, string]]::new()
        $keys['NewOne'] = 'new-one'
        $result = Set-DefaultGetter -Text $text -Keys $keys `
            -Previous (($before + '}') -join "`r`n")
        $result | Should -BeExactly ((@(
                $before[0]
                'import fiftyone.pipeline.engines.data.AspectPropertyValues;'
            ) + $before[1..3] + @(
                "`tdefault AspectPropertyValue<$Type> getNewOne() {"
                "`t`t// A default, so a class that implements this interface directly"
                "`t`t// still compiles without the getter."
                "`t`treturn AspectPropertyValues.$Method("
                "`t`t`t`"new-one`","
                "`t`t`tget(`"new-one`"),"
                "`t`t`t$Element.class);"
                "`t}"
                '}')) -join "`r`n")
    }

    It 'leaves a class, and an interface that has no earlier file' {
        $class = "public abstract class DeviceDataBase`n{`n" +
            "`tpublic AspectPropertyValue<String> getNewOne() { return null; }`n}"
        $keys = [System.Collections.Generic.Dictionary[string, string]]::new()
        Set-DefaultGetter -Text $class -Keys $keys `
            -Previous "public abstract class DeviceDataBase`n{`n}" |
            Should -BeExactly $class
        Set-DefaultGetter -Text $script:Generated -Previous '' -Keys $keys |
            Should -BeExactly $script:Generated
    }
}

Describe 'Set-CheckedGetter' {

    It 'gives <Name> as it was, from the unchecked form' -ForEach @(
        @{ Name = 'DeviceDataBase'; Folder = 'device-detection/device-detection.shared/src/main/java/fiftyone/devicedetection/shared' }
        @{ Name = 'IPIntelligenceDataBase'; Folder = 'ip-intelligence/ip-intelligence.shared/src/main/java/fiftyone/ipintelligence/shared' }
    ) {
        $current = [System.IO.File]::ReadAllText(
            (Join-Path $PSScriptRoot "../$Folder/$Name.java"))
        # As the generator writes it.
        $generated = [regex]::Replace($current,
            '(?m)^([ \t]*)(@Override\r?\n[^\r\n]*return )get(Value|List|WeightedList)\(("[^"]+"), ',
            {
                param($match)
                $list = @{ Value = ''; List = 'List.class, '
                    WeightedList = 'List.class, IWeightedValue.class, ' }
                "$($match.Groups[1].Value)@SuppressWarnings(`"unchecked`")`n" +
                    "$($match.Groups[1].Value)$($match.Groups[2].Value)getAs(" +
                    "$($match.Groups[4].Value), AspectPropertyValue.class, " +
                    $list[$match.Groups[3].Value]
            })
        $generated | Should -Match 'getAs\('
        $generated | Should -Not -Match 'return get(Value|List|WeightedList)\('
        Set-CheckedGetter -Text $generated | Should -BeExactly $current
    }
}

Describe 'generate-accessors.ps1' {

    BeforeEach {
        # A copy of the script beside a list with one product, with a
        # stand-in for the tools repository, whose generator is given the
        # files it writes.
        $script:Root = Join-Path $TestDrive ([guid]::NewGuid())
        New-Item -ItemType Directory -Path "$Root/repo/ci", "$Root/repo/shared",
            "$Root/tools/ci", "$Root/tools/Java" | Out-Null
        Copy-Item "$PSScriptRoot/generate-accessors.ps1" "$Root/repo/ci"
        Set-Content "$Root/repo/ci/packages.ps1" (
            "`$Accessors = @(@{ DataType = 'Test'; Destination = 'shared'; " +
            "Files = 'ThingBase.java', 'Thing.java' })")
        Set-Content "$Root/tools/ci/generate-accessors.ps1" 'param($DataType)'
        $script:Import = 'import fiftyone.pipeline.engines.data.AspectPropertyValue;'
        Set-Content "$Root/repo/shared/ThingBase.java" 'before'
        Set-Content "$Root/repo/shared/Thing.java" @(
            $Import, 'public interface Thing', '{', '}')
    }

    It 'gives a getter with the same key in both files' {
        Set-Content "$Root/tools/Java/ThingBase.java" @(
            'public abstract class ThingBase implements Thing', '{'
            "`t@SuppressWarnings(`"unchecked`")", "`t@Override"
            "`tpublic AspectPropertyValue<String> getAcceptCH() { return getAs(`"accept-ch`", AspectPropertyValue.class, String.class); }"
            '}')
        Set-Content "$Root/tools/Java/Thing.java" @(
            $Import, 'public interface Thing', '{'
            "`tAspectPropertyValue<String> getAcceptCH();", '}')
        Push-Location $Root
        try {
            ./repo/ci/generate-accessors.ps1 -RepoName repo
        } finally {
            Pop-Location
        }
        $base = Get-Content -Raw "$Root/repo/shared/ThingBase.java"
        $base | Should -Match 'return getValue\("accept-ch", String\.class\);'
        $base | Should -Not -Match 'SuppressWarnings'
        $interface = Get-Content -Raw "$Root/repo/shared/Thing.java"
        $interface | Should -Match 'default AspectPropertyValue<String> getAcceptCH\(\) \{'
        $interface | Should -Match 'get\("accept-ch"\)'
    }

    It 'changes no file when it does not know a type' {
        Set-Content "$Root/tools/Java/ThingBase.java" @(
            'public abstract class ThingBase implements Thing', '{'
            "`tpublic AspectPropertyValue<Map<String, String>> getOther() { return getAs(`"other`"); }"
            '}')
        Set-Content "$Root/tools/Java/Thing.java" @(
            $Import, 'public interface Thing', '{'
            "`tAspectPropertyValue<Map<String, String>> getOther();", '}')
        $before = Get-Content -Raw "$Root/repo/shared/*.java"
        Push-Location $Root
        try {
            { ./repo/ci/generate-accessors.ps1 -RepoName repo } |
                Should -Throw "*type 'Map<String, String>'*"
        } finally {
            Pop-Location
        }
        Get-Content -Raw "$Root/repo/shared/*.java" | Should -Be $before
    }
}
