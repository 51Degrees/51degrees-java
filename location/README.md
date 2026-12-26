# 51Degrees Geo-Location for Java

![51Degrees](https://raw.githubusercontent.com/51Degrees/51degrees-java/main/.github/images/logo-160.png "Data rewards the curious") **Pipeline API**

[Developer Documentation](https://51degrees.com/documentation/_reverse_geocoding__quickstart.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=51degrees-geo-location-engines "developer documentation")

## Introduction
 
This repository contains the geo-location engines for the Java implementation of the Pipeline API.

## Dependencies

The [tested versions](https://51degrees.com/documentation/_product_summaries__tested_versions.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=dependencies) page shows 
the JDK versions that we currently test against. The software may run fine against other versions, 
but additional caution should be applied.

### Data

You will require a [resource key](https://51degrees.com/documentation/_services__cloud__resource_keys.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=data)
to use the Cloud API. You can create resource keys using our 
[configuration page](https://51degrees.com/configure/?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=data), see our 
[documentation](https://51degrees.com/documentation/_services__configurator.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=data) on how to use this.

## Installation

You can either reference the projects in this repository or you can reference the [Maven][maven] packages in your project:

### Maven

The 51Degrees Java Geo Location package is available on maven. Make sure to select
the [latest version](https://mvnrepository.com/artifact/com.51degrees/geo-location).

```xml
<!-- Make sure to select the latest version from https://mvnrepository.com/artifact/com.51degrees/pipeline.geo-location -->
<dependency>
    <groupId>com.51degrees</groupId>
    <artifactId>pipeline.geo-location</artifactId>
    <version>4.6.2</version>
    <type>pom</type>
</dependency>
```

## Packages

- **pipeline.geo-location** - Geo-location engines and related projects.
- **geo-location.core** - Shared classes used by the geo-location engines.
- **geo-location.cloud** - A Java engine which retrieves geo-location results by consuming data from the 51Degrees cloud service.
- **geo-location.digital-element** - A Java engine which retrieves geo-location results by consuming data from a DigitalElement endpoint.
- **geo-location.nominatim** - A Java engine which retrieves geo-location results by consuming data from a Nominatim endpoint.
- **geo-location** - Contains the geo-location engine builders.

The following examples are "no longer" distributed as maven jars or installed by the default build, and need to be built by you:

- **geo-location.shell.examples** - Geo location examples to be run from the command line.
- **geo-location.web.examples** - Geo location examples to be run via Tomcat, servlets etc.

## Tests

Tests can be run in the project source by calling `mvn test`

## Examples

Examples can be found in the `geo-location.shell.examples` and `geo-location.web.examples` folders. 
See below for a list of the examples available.

|Example           |Description|
|------------------|-----------|
|GettingStarted    |This example uses the 51Degrees cloud to determine the country from a longitude and latitude.|
|CombiningServices |This example uses geo-location alongside device detection to determine the country and device.|
|Servlet           |Demonstrates a simple servlet-based website that uses latitude and longitude gathered from the client device to perform a location lookup.|
|MVC               |Demonstrates a simple mvc-based website that uses latitude and longitude gathered from the client device to perform a location lookup.|

## Project documentation

For complete documentation on the Pipeline API and associated engines, see the [51Degrees documentation site][Documentation].

[Documentation]: https://51degrees.com/documentation/index.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=project-documentation
[maven]: https://central.sonatype.com/artifact/com.51degrees/geo-location

## Flow Data and threads

A Flow Data cannot be used by two threads at once. The web examples handle
each request on one thread, and read the Flow Data there. An application that
hands work from a request to another thread or task reads the values that
work needs from the Flow Data on the request's thread, into its own
variables, and passes those values, not the Flow Data. The Flow Data is
closed when the request ends, so work that outlives the request must not
keep it either. The
[pipeline README](https://github.com/51Degrees/51degrees-java/blob/main/pipeline/README.md#flow-data-and-threads)
shows such a hand-off.
