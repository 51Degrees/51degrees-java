# 51Degrees Pipeline for Java

![51Degrees](https://raw.githubusercontent.com/51Degrees/51degrees-java/main/.github/images/logo-160.png "Data rewards the curious") **Java Pipeline**

[Developer Documentation](https://51degrees.com/documentation/_pipeline_api__concepts__pipeline_basics.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=top "developer documentation")

## Introduction
This repository contains all the projects required to build the Java implementation of the 51Degrees Pipeline API.

The [specification](https://github.com/51Degrees/specifications/blob/main/pipeline-specification/README.md)
is also available on GitHub and is recommended reading if you wish to understand
the concepts and design of this API.

Reference documentation for the Java implementation can be found on the
[Java API documentation](https://51degrees.com/documentation/apis/pipeline-java/annotated.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=introduction) page.

## Pre-requisites

The [tested versions](https://51degrees.com/documentation/_product_summaries__tested_versions.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=pre-requisites) page shows 
the JDK versions that we currently test against. The software may run fine against other versions, 
but additional caution should be applied.

## Contents
 
- pipeline.common - Some shared library classes.
- pipeline.caching - 51Degrees' caching interfaces and high-performance LRU implementation.
- pipeline.core - The core software that comprises the Pipeline API. 
- pipeline.engines - Shared functionality that is available to all 'engines' (specialized 'flow elements')
- pipeline.engines.fiftyone - Functionality that is specific to 51Degrees engines.
- pipeline.cloudrequestengine - An engine that is used to retrieve data from 51Degrees' cloud API.
- pipeline.derivedproperty - The Derived Property Element, which produces new properties from the properties other elements produce, following rules written in a script. Every Derived Property Element in a Pipeline writes into the same Element Data, so two of them must not be members of the same parallel group.
- pipeline.agentsignature - The Agent Signature Element, which checks the Web Bot Auth signature an automated agent sends with its request against the key the agent publishes. Where a gateway takes HTTPS and calls the site over HTTP, set the fixed scheme of the element to https, because a signature is checked with the scheme of the connection otherwise. Each agent card registry it is given is kept for an hour, with the cards it lists, and is then read again once a signature that names a key directory or a jwks_uri arrives. A registry or card that cannot be fetched is not tried again before that.

## Installation

Packages can be found on Maven under the group [com.51degrees](https://mvnrepository.com/artifact/com.51degrees).

Alternatively clone this git repository and in the root run `mvn install` to build and install the packages locally. 

## Native library access

`pipeline.engines.fiftyone` contains `LibLoader`, which calls `System.load` to load the
native libraries used by the on-premise engines. `System.load` is a *restricted method*
([JEP 472](https://openjdk.org/jeps/472)): Java 24 and 25 warn once per calling module,
and a later release will refuse the call and throw `IllegalCallerException`.

```
WARNING: A restricted method in java.lang.System has been called
WARNING: java.lang.System::load has been called by fiftyone.pipeline.engines.fiftyone.flowelements.interop.LibLoader in an unnamed module
WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module
WARNING: Restricted methods will be blocked in a future release unless native access is enabled
```

There are two ways to grant the permission.

### On the classpath

This is the default layout and needs no changes to how you package or deploy:

```bash
java -cp "libs/*" --enable-native-access=ALL-UNNAMED com.example.Main
```

Everything on the classpath belongs to the unnamed module, so `ALL-UNNAMED` is the only
name the JVM will accept there. This is a rule of the module system, not something these
packages can improve on.

### Naming 51Degrees code alone

If granting native access to every jar on the classpath is too broad, move
**only** `pipeline.engines.fiftyone` onto the module path and leave your application and
all other dependencies - including the other four 51Degrees jars - on the classpath:

```bash
java -cp "libs/*" --module-path mods/pipeline.engines.fiftyone-4.6.2.jar --add-modules fiftyone.pipeline.engines.fiftyone --enable-native-access=fiftyone.pipeline.engines.fiftyone com.example.Main
```

The same jar must not appear on both paths, so keep it in a directory of its own rather
than in the one the classpath wildcard covers.

All five packages carry a module name, so any of them can be moved to the module path
the same way, but only `fiftyone.pipeline.engines.fiftyone` needs to be:

| Package                   | Module name                          |
|---------------------------|--------------------------------------|
| pipeline.common           | `fiftyone.common`                    |
| pipeline.caching          | `fiftyone.caching`                   |
| pipeline.core             | `fiftyone.pipeline.core`             |
| pipeline.engines          | `fiftyone.pipeline.engines`          |
| pipeline.engines.fiftyone | `fiftyone.pipeline.engines.fiftyone` |

The names come from an `Automatic-Module-Name` manifest entry, so the jars are ordinary
non-modular jars, build identically on every JDK from 8 upwards, and impose nothing on
consumers who stay on the classpath.

Device detection users need to grant access to a second module as well. The JNI `native`
declarations live in `device-detection.hash.engine.on-premise`, and JEP 472 checks
binding them against the module that declares them - see the
[device-detection-java README](https://github.com/51Degrees/51degrees-java/blob/main/device-detection/README.md#native-library-access).

### Configuring builders from the module path

`PipelineBuilder.buildFromConfiguration` discovers element builders by scanning the
class path, which does not include the module path. When a builder ships in a jar you
have moved to the module path, name it by its fully qualified class name instead of its
short name:

```xml
<Element>
    <BuilderName>fiftyone.pipeline.engines.fiftyone.flowelements.ShareUsageBuilder</BuilderName>
</Element>
```

This affects `SequenceElementBuilder`, `SetHeadersElementBuilder` and `ShareUsageBuilder`,
which ship inside `pipeline.engines.fiftyone`. Short names continue to work for every
builder on the class path.

## Web integration

`pipeline.web` provides `PipelineFilter`, a servlet filter, and
`pipeline.web.mvc` provides `FiftyOneInterceptor`, a Spring MVC interceptor.
Each creates one Flow Data for each request, processes it, and closes it when
the request ends. Application code reads it through `FlowDataProviderCore` or
`FlowDataProvider`.

Both also serve the client-side script. Its callbacks carry a value from the
script's address, such as `?tenant=acme`, only where a Flow Element in the
Pipeline accepts its key, which is `query.tenant`. The same is true of a
`query.` value that an application adds to the Flow Data itself. The script
adds its own session id and sequence, so those are left out. So are
`query.humanconfidence`, `query.humanconfidencepage`, and the
[eight keys](https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/features/advertize-accepted-evidence.md#passing-evidence-on)
for the signature, the host, and the request line.

### Flow Data and threads

A Flow Data cannot be used by two threads at once. A servlet or a controller
handles each request on one thread, so reading the Flow Data there is safe. An
application that hands work from a request to another thread or task reads the
values that work needs from the Flow Data on the request's thread, into its
own variables, and passes those values, not the Flow Data. The Flow Data is
closed when the request ends, so work that outlives the request must not keep
it either. A Flow Data is not safe to use from several threads at once, and an
application that shares one across threads is responsible for any locking.

Keeping a reference to Element Data, such as the `DeviceData` from
`flowData.get(DeviceData.class)`, after the Flow Data that holds it is closed
is not supported. Read the values you need before the Flow Data is closed.

This controller, based on the
[clientside-element-mvc](https://github.com/51Degrees/51degrees-java/tree/main/pipeline/pipeline.developer-examples/pipeline.developer-examples.clientside-element-mvc)
example, hands a value to an executor.

```java
@RequestMapping(method = RequestMethod.GET)
public String get(ModelMap model, HttpServletRequest request) {
    FlowData data = flowDataProvider.getFlowData(request);
    // Read on the request's thread, into a variable of its own.
    String starSign = data.get(StarSignData.class).getStarSign();
    // Hand the value, not the Flow Data, to the other thread.
    executor.submit(() -> statistics.count(starSign));
    model.addAttribute("starSign", starSign);
    return "example";
}
```

### Errors and log entries

An error of an `HttpClient` you give the Cloud Request Engine is in the Flow
Data's errors as it is, as the same object. The JSON Builder writes its message
for a page with the same text left out as in a log entry.

The log entry for an error is text where the Pipeline has a Cloud Request
Engine. The License Key of each such engine, the sealed Human Confidence
result, and the transaction are left out of it, whichever element recorded the
error. The transaction is the one kept for the request's page, whether or not
it is sent, and any in the Evidence. The reason a Property has no value has the
same values left out. Where another value overlaps a License Key, the key alone
is replaced. With a `HumanConfidenceElement` and no Cloud Request Engine, the
entry is text too, with each sealed result and transaction in the Evidence left
out.

A request with a value named `humanconfidence`, `transaction`, or `challenge`,
under any prefix, is not cached. It is neither served from the results cache nor
stored in it. A blank value isn't counted. The same goes for a request with the
page id of a transaction the engine keeps.

An element of your own can change that text, and the message for a page, by
overriding `errorLogText` of `FlowElementBase`. Every element of the Pipeline
that extends it is given the text in turn, and one that throws leaves it as it
was.

## Tests

Most packages contain tests which use junit and mockito. These tests can be run using maven by calling: `mvn test`

## Examples

There are several examples available in the `pipeline.developer-examples` folder that demonstrate 
how to make use of the Pipeline API in isolation. These are described in the table below.
If you want examples that demonstrate how to use 51Degrees products such as device detection, 
then these are available in the corresponding [repository](https://github.com/51Degrees/51degrees-java/tree/main/device-detection) 
and on our [website](https://51degrees.com/documentation/_device_detection__examples__index.html?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=readme.md&utm_term=examples).

| Example                                            | Description |
|----------------------------------------------------|-------------|
| pipeline.developer-examples.flowelement            | Shows how to create a custom flow element that returns star sign based on a supplied date of birth. |
| pipeline.developer-examples.onpremise-engine       | Shows how to modify SimpleFlowElement to make use of the 'engine' functionality and use a custom data file to map dates to star signs rather than relying on hard coded data. |
| pipeline.developer-examples.clientside-element     | Shows how to modify SimpleFlowElement to request the data of birth from the user using client-side JavaScript. |
| pipeline.developer-examples.clientside-element-mvc | An example project showing how to use the code from SimpleClientSideElement in a Java web application using the Model-View-Controller Pattern. |
| pipeline.developer-examples.cloud-engine           | Shows how to modify SimpleFlowElement to perform the star sign lookup via a cloud service rather than locally. The endpoint and resource key come from `_51DEGREES_CLOUD_ENDPOINT` and `_51DEGREES_RESOURCE_KEY` when set, otherwise the star sign service the example was written for. |
| pipeline.developer-examples.usage-sharing          | Shows how to share usage with 51Degrees. This helps us to keep our products up to date and accurate. |
| pipeline.developer-examples.fodid                  | Shows how to read a 51Did, and, in a web demo, how a browser creates and verifies one against the 51Degrees cloud and the server redeems the encrypted result, so that the creator context proves the identifier is being presented by the browser it was created on. The module README describes the flow, the environment variables, what a run costs and the redeem call to copy into your own server. |

### Pointing the cloud examples at another host

Every example that calls the 51Degrees cloud takes its endpoint from the `_51DEGREES_CLOUD_ENDPOINT` environment variable, which is the cloud API base including the `/api/v4/` segment and defaults to `https://cloud.51degrees.com/api/v4/` (the cloud-engine example defaults to the star sign service it was written for, as its row above says). This is the same variable the cloud request engine in this repository honours, so setting it once points every example, and any pipeline built with the engine, at the same place. The resource key comes from `_51DEGREES_RESOURCE_KEY`.

A host other than cloud.51degrees.com would be used to (a) use an on premise web server, or (b) use a privately hosted version of the 51Degrees cloud for performance reasons. This is the private hosting option of the cloud service. Both run the same service, so the examples work unchanged.





