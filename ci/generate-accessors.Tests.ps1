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
        Set-DefaultGetter -Text $script:Generated -Previous $script:Current |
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
        $result = Set-DefaultGetter -Text $text -Previous (($before + '}') -join "`r`n")
        $result | Should -BeExactly ((@(
                $before[0]
                'import fiftyone.pipeline.engines.data.AspectPropertyValues;'
            ) + $before[1..3] + @(
                "`tdefault AspectPropertyValue<$Type> getNewOne() {"
                "`t`t// A default, so a class that implements this interface directly"
                "`t`t// still compiles without the getter."
                "`t`treturn AspectPropertyValues.$Method("
                "`t`t`t`"newone`","
                "`t`t`tget(`"newone`"),"
                "`t`t`t$Element.class);"
                "`t}"
                '}')) -join "`r`n")
    }

    It 'leaves a class, and an interface that has no earlier file' {
        $class = "public abstract class DeviceDataBase`n{`n" +
            "`tpublic AspectPropertyValue<String> getNewOne() { return null; }`n}"
        Set-DefaultGetter -Text $class -Previous "public abstract class DeviceDataBase`n{`n}" |
            Should -BeExactly $class
        Set-DefaultGetter -Text $script:Generated -Previous '' |
            Should -BeExactly $script:Generated
    }
}
