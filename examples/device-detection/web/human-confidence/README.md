# Human Confidence example

Human Confidence says how likely it is that a person is looking at a web
page. This folder holds a small web server and one page that show it working,
the way a publisher's website would use it. It's a web demo rather than a
console program, because the browser tests only run in a browser.

| Example | Description |
| --- | --- |
| `HumanConfidence` | A demo web server that serves `page.html`, redeems the sealed value the page sends at the cloud's `hc/redeem`, and decides what a protected page sends. It uses the JDK's own HTTP server and `org.json`, and no 51Degrees package. |
| `HumanConfidenceGate` | A Human Confidence gate in front of product pages and a price API. An unchecked session gets a holding page that loads the 51Degrees script with the session's transaction value, and the server redeems the sealed value it posts at `hc/redeem`. One file, using the JDK's own HTTP server and `org.json`. |
| `HumanConfidenceJa4Gate` | The same gate for a host whose TLS terminator or load balancer reports the visitor's JA4 and HTTP/2 settings in request headers. There is no holding page. The server sends what it measures to the cloud's `json` endpoint and gets Human Confidence straight back. One file, using the JDK's own HTTP server and `org.json`. |

## The flow

The page shows two rows, one for each step.

1. **In the page.** The server makes a random transaction value for the
   visitor's session and keeps it in the session. The page loads the
   51Degrees script from
   `https://cloud.51degrees.com/api/v4/RESOURCE_KEY.js?transaction=VALUE`,
   with the session's value in place of `VALUE`. The page is sent with
   `Cache-Control: no-store`, so no cache gives one visitor's value to
   another. Through the browser `HumanConfidence` is always a sealed
   value, which the browser can't read or change. When the script
   completes, the page posts the sealed value once to the server's
   `/human-check` as `humanconfidence`.
2. **Redeemed and acted on by the server.** The server takes the
   transaction value out of the session, so it's used once. It posts the
   sealed value as `sealedResult`, with the transaction value as
   `transaction`, to `https://cloud.51degrees.com/api/v4/hc/redeem`, with
   the License Key in the `X-51D-License-Key` header. Only an answer whose
   `status` is `success` gives `High`, `Medium`, or `Low`. Any other
   status, an error status, or an answer that isn't JSON counts as
   `Medium`. The server keeps the answer in the session for 30 minutes and
   decides what `/protected` sends. `High` gets the page, `Medium` a
   challenge, and `Low` a page about licensing the content. Only then does
   the demo show the answer and the decision in the page. Code you copy
   keeps the answer on the server.

Human Confidence uses the JA4, HTTP/2 settings, and IP address the cloud
measures on the browser's own connection when the page runs the 51Degrees
script. The redeem carries only the sealed value and the transaction value.

The server never sends an empty value, a value larger than 16384 bytes,
or a value from a session with no transaction value. Each of those counts
as `Medium`. When the cloud can't be reached, or takes more than 2 seconds
to answer, the answer is `Medium` with no source too, and the visitor gets
the challenge.

## The page code

These are the lines a page writes. The server puts the session's
transaction value in the script address.

```html
<script src="https://cloud.51degrees.com/api/v4/RESOURCE_KEY.js?transaction=VALUE"></script>
<script>
var sent = false;
fod.complete(function (data) {
  if (sent) return;
  sent = true;
  fetch("human-check", {
    method: "POST",
    body: new URLSearchParams({ humanconfidence: data.derived.humanconfidence })
  });
});
</script>
```

## When the results complete

Naming `HumanConfidence` delays the client script's complete handlers. The
cloud gives the page the browser tests, and the client script sends their
answers with one more request. The script reports complete only after the
answer to that request. So `fod.complete` runs later, by the time the
tests take and one more request. A page can read the first answer's
properties sooner with `fod.onChange`.

## What a page's policy must allow

If a page sets a Content Security Policy, it must allow these for the
browser tests to run.

| Directive | Must allow |
| --- | --- |
| `script-src` | The cloud's host, and `'unsafe-eval'` |
| `connect-src` | The cloud's host |
| `worker-src` | `blob:` |

A page whose policy blocks any of these runs no browser tests. It
still gets a sealed value to send to the server.

## What you need

- **A Resource Key** with the properties `HumanConfidence` and
  `HumanConfidenceSource`. At startup the server checks the key. If it
  doesn't include `HumanConfidence`, the console and the page say so.
  `HumanConfidence` needs a Pro or Bespoke Resource Key, and the properties
  of a Resource Key can't be changed once it is created, so
  [create a Resource Key](https://51degrees.com/configure?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=what-you-need)
  that includes it, or
  [contact us](https://51degrees.com/contact-us?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=what-you-need)
  about which key you need.
- **Leave the Resource Key's domain list empty,** or include `localhost`.
  The server checks the key's properties with the same key, and a call
  from a server has no `Origin` header, so a key limited to domains is
  refused.
- **A License Key** valid for Human Confidence. The server uses it to
  redeem the sealed value. It goes in a request header, never in a URL or
  the page. Without it every visitor counts as `Medium`.
- A JDK, 8 or later, and Maven or the `mvnw` wrapper at the repository root.

## Environment variables

| Variable | Meaning |
| --- | --- |
| `_51DEGREES_RESOURCE_KEY` | The Resource Key. Required. |
| `_51DEGREES_LICENSE_KEY` | A License Key valid for Human Confidence. Server side only. Needed to redeem the sealed value. |
| `_51DEGREES_CLOUD_ENDPOINT` | Optional. The API base including the `/api/v4/` segment. It defaults to `https://cloud.51degrees.com/api/v4/`. |
| `_51DEGREES_EXAMPLE_HTTP_PORTS` | The port to listen on. It defaults to `5151`. If it lists several, separated by commas, the example listens on the first. |

## How to run

Build the example from `examples/device-detection`.

```
../../mvnw -pl web/human-confidence -am package
```

Then, in a bash shell:

```
export _51DEGREES_RESOURCE_KEY="your Resource Key"
export _51DEGREES_LICENSE_KEY="your License Key"
java -jar web/human-confidence/target/device-detection-java-examples.web.human-confidence-4.5.127-SNAPSHOT-jar-with-dependencies.jar
```

Or in PowerShell:

```
$env:_51DEGREES_RESOURCE_KEY = "your Resource Key"
$env:_51DEGREES_LICENSE_KEY = "your License Key"
java -jar web/human-confidence/target/device-detection-java-examples.web.human-confidence-4.5.127-SNAPSHOT-jar-with-dependencies.jar
```

Open `http://localhost:5151/` in a browser. The server runs until the
process is stopped. To use another cloud address, also set
`_51DEGREES_CLOUD_ENDPOINT` before you start it.

## What you should see

1. After a few seconds, the first row says the sealed value was sent to
   the server.
2. The second row shows the server's decision and the answer the server
   redeemed, `High`, `Medium`, or `Low`.
3. **A protected page** shows the content for `High`, and is refused for
   anything else.

Results vary by browser and device. A sealed value sent more than ten
seconds after it was made gives `Medium`.

## The two gates

`HumanConfidenceGate` and `HumanConfidenceJa4Gate` each serve
`/products/1`, a page for people, and `/api/prices/1`, a price API. `High`
gets the page and the prices, `Low` goes to `/automated-access`, and
anything else to `/challenge`, and the API refuses both. The answer is kept
for 30 minutes, for the IP address it was given for, and in the JA4 gate
also for the JA4 and HTTP/2 settings. Each call to the cloud has a 2 second
limit, and a cloud that can't be reached gives `Medium`.

`HumanConfidenceGate` needs `_51DEGREES_RESOURCE_KEY` and
`_51DEGREES_LICENSE_KEY`. With no Resource Key it says how to get one and
ends. `HumanConfidenceJa4Gate` needs
`_51DEGREES_LICENSE_KEY`, and `_51DEGREES_JA4_HEADER` and
`_51DEGREES_H2_HEADER` naming the request headers that hold the JA4 and
HTTP/2 settings. Each file runs on its own with JDK 11 or later and the
`org.json` jar, from the folder that holds them.

With `_51DEGREES_GA4_MEASUREMENT_ID`, your GA4 measurement ID, and
`_51DEGREES_GA4_API_SECRET`, a Measurement Protocol API secret for that
stream, set, `HumanConfidenceGate`'s holding page sends its GA4 client ID
and session ID with the sealed value, and the server sends the level to
GA4 as `derived_humanconfidence` on the page's `fod` event, through the
Measurement Protocol. The API secret stays on the server.
`_51DEGREES_GA4_ENDPOINT` sets GA4's collect address, which defaults to
`https://www.google-analytics.com/mp/collect`. Google's validation server,
`https://www.google-analytics.com/debug/mp/collect`, answers with what is
wrong with an event and collects nothing.

```
java -cp json-20231013.jar HumanConfidenceGate.java
java -cp json-20231013.jar HumanConfidenceJa4Gate.java
```

They are also built with this module, and run from its jar.

```
java -cp web/human-confidence/target/device-detection-java-examples.web.human-confidence-4.5.127-SNAPSHOT-jar-with-dependencies.jar fiftyone.devicedetection.examples.web.HumanConfidenceGate
```

Then open `http://localhost:5151/products/1`.

## Tests

`HumanConfidenceTest` runs the server against a fake cloud on the local
machine, so it needs no keys and no network. It checks what the server
sends to `hc/redeem`, and that a status other than `success` counts as
`Medium`. `HumanConfidenceGatesTest` starts
`HumanConfidenceGate` and `HumanConfidenceJa4Gate` each as its own process,
with `_51DEGREES_CLOUD_ENDPOINT` naming a stand-in for the cloud on the
local machine, so it also needs no keys and no network. The stand-in also
answers for GA4, with `_51DEGREES_GA4_ENDPOINT` naming it. The tests run with
the other example tests, or by themselves from `examples/device-detection`.

```
../../mvnw -pl web/human-confidence -am test
```

`HumanConfidenceLiveTest` asks the cloud for `HumanConfidence` with a
Resource Key alone, then starts the server with that key and no License
Key, loads its page, and posts the value to `/human-check` as the page
does. CI runs these tests against the staging cloud, with two names that
only CI sets. `CLOUD_STAGING_ENDPOINT` names the cloud, the API base
including `/api/v4/`, and `RESOURCE_KEY_BESPOKE_STAGING` holds a Bespoke
key that cloud resolves. With that key the cloud's answer must be a sealed
value, and the server, which has no License Key, must count it as
`Medium`. The test first asks the cloud which properties the key
includes, and fails, naming the variable and the property, when
`HumanConfidence` is not one of them. With a key whose products don't
offer the source, in `_51DEGREES_RESOURCE_KEY_BASIC`, the cloud must
answer the source as null, with the reason, and an empty value must count
as `Medium`.

```
../../mvnw -pl web/human-confidence -am test -Dtest=HumanConfidenceLiveTest -Dsurefire.failIfNoSpecifiedTests=false
```

Each test is skipped when its key or `CLOUD_STAGING_ENDPOINT` is not set.
The tests have no License Key, so they don't redeem.
[cloud-human-confidence.yml](../../../../.github/workflows/cloud-human-confidence.yml)
runs both, and fails if either is skipped.

## What a run costs

Every call to the cloud is one use against the subscription behind the keys.
A page load makes several. They are the script's calls and the server's
call to `hc/redeem`.

## Find out more

- [Documentation](https://51degrees.com/documentation/?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=find-out-more)
- [Pricing](https://51degrees.com/pricing?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=find-out-more)
- [Contact us](https://51degrees.com/contact-us?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=find-out-more)
