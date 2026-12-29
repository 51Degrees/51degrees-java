# Human Confidence example

Human Confidence says how likely it is that a person is looking at a web
page. This folder holds a small web server and one page that show it working,
the way a publisher's website would use it. It's a web demo rather than a
console program, because the browser tests only run in a browser.

| Example | Description |
| --- | --- |
| `HumanConfidence` | A demo web server that serves `page.html` and reads `HumanConfidence` and `HumanConfidenceSource` from a 51Degrees Pipeline, for the passive step and again for the sealed value the page sends. It uses the JDK's own HTTP server, the Cloud Request Engine and the Human Confidence element from `pipeline.cloudrequestengine`, and `org.json`. |

## The flow

The page shows three rows, one for each step.

1. **Passive.** The server processes the visitor's request headers and IP
   address with the Pipeline, and reads the two properties. It adds the
   headers the cloud lists in its `evidencekeys` to the Evidence. It also
   adds all the headers as one value, `server.http-request`, for the Cloud
   Request Engine to take the listed ones from where the list arrives after
   the request. An engine of version 4.6.2 or earlier doesn't look there. That
   value is never sent, so headers such as `Authorization` stay on the server.
   The Cloud Request Engine names `HumanConfidence` and
   `HumanConfidenceSource`, so the answer carries both whatever properties the
   Resource Key was saved with.
   `HumanConfidenceSource` is `Passive` and `HumanConfidence` is a plain
   level, `High`, `Medium`, or `Low`. The server reads it rather than
   reading it from the page, because a level sent by a browser can be
   forged.
2. **In the page.** The page loads the 51Degrees client script from the
   address the package gives the page, which carries a transaction the
   package keeps for that page. It runs the
   browser tests, which take a few seconds. Through the browser
   `HumanConfidence` is always a sealed value, whether the tests ran or
   not. The browser can't read it or change it.
3. **Redeemed by the server.** The page always sends the sealed value to
   the server as `humanconfidence`, with the page id the package gave it as
   `humanconfidencepage`. It never reads `HumanConfidenceSource` to decide.
   The server adds both to the Evidence as query
   values and processes the request with the Pipeline,
   then reads the same two properties. The example never redeems the
   sealed value itself. The Pipeline's Cloud Request Engine redeems it
   through its normal call to
   the cloud, with the account's License Key and the page's transaction,
   and never caches that call.
   `HumanConfidence` is the level the sealed value redeemed to, and
   `HumanConfidenceSource` is `Passive` or `Active`, as the sealed value
   carries it. A sealed value redeems once, within ten
   seconds of the tests. Where it does not redeem, `HumanConfidence` is
   `Medium` and `HumanConfidenceSource` has no value, with a message that
   says why. The page then offers to send the same value again, which
   gives `Medium`.

## The page code

These are the lines a page writes. The server puts the page id the package
gives the page in place of `PAGE`, and the client script's address, which
carries the page's transaction, in the script tag.

```js
fod.complete(function (data) {
  var value = (data.derived && data.derived.humanconfidence) || "";
  var body = new URLSearchParams();
  body.set("humanconfidence", value);
  body.set("humanconfidencepage", PAGE);
  fetch("active", { method: "POST", body: body });
});
```

The page sends the sealed value every time, and doesn't look at
`HumanConfidenceSource` first. The server reads `HumanConfidence` and
`HumanConfidenceSource` from its Pipeline.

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

A page whose policy blocks any of these runs no browser tests. It still
gets every property, with `HumanConfidenceSource` set to `Passive`.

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
  The server calls the cloud with the same key, and a call from a server has
  no `Origin` header, so a key limited to domains is refused.
- **A License Key** of the same account. The Cloud Request Engine uses it
  to redeem
  the sealed value. It never goes in the page. Without it the third row
  shows `Medium`.
- A JDK, 8 or later, and Maven or the `mvnw` wrapper at the repository root.

## Environment variables

| Variable | Meaning |
| --- | --- |
| `_51DEGREES_RESOURCE_KEY` | The Resource Key. Required. |
| `_51DEGREES_LICENSE_KEY` | A License Key of the same account. Server side only. Needed for the Cloud Request Engine to redeem the sealed value. |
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

1. The first row shows `Passive` and a level.
2. After a few seconds, the second row shows a sealed value.
3. The third row shows `Active` and the level the sealed value redeemed to,
   or `Passive` where the browser tests didn't run.
4. **Send the same value again** shows `Medium` and the reason, because a
   sealed value redeems once.

Results vary by browser and device. If the third row shows `Passive`, the
browser tests didn't run. The cloud you're using may not have the tests yet,
or the page's policy may block them. A sealed value sent more than ten
seconds after the tests gives `Medium`.

## Tests

`HumanConfidenceTest` runs the server against a fake cloud on the local
machine, so it needs no keys and no network. It runs with the other example
tests, or by itself from `examples/device-detection`.

```
../../mvnw -pl web/human-confidence -am test
```

`HumanConfidenceLiveTest` starts the server with a key and asks it for the
passive result as the page does. The production cloud does not serve
`HumanConfidenceSource` yet, so CI runs these tests against the staging
cloud, with two names that only CI sets. `CLOUD_STAGING_ENDPOINT` names the
cloud, the API base including `/api/v4/`, and `RESOURCE_KEY_BESPOKE_STAGING`
holds a Bespoke key that cloud resolves. With that key the answer must have
`HumanConfidenceSource` set to `Passive` and a plain level. The test first
asks the cloud which properties the key includes, and fails, naming the
variable and the property, when `HumanConfidence` is not one of them. It
then asks the cloud for `HumanConfidenceSource` with the key, and fails,
naming the variable, when the answer is not `Passive`. With a key whose
products don't offer the source, in `_51DEGREES_RESOURCE_KEY_BASIC`, the
cloud must answer the source as null, with the reason, and the example's
answer must have no source.

```
../../mvnw -pl web/human-confidence -am test -Dtest=HumanConfidenceLiveTest -Dsurefire.failIfNoSpecifiedTests=false
```

Each test is skipped when its key or `CLOUD_STAGING_ENDPOINT` is not set.
The `Active` source needs the client script to run in a browser, so the
tests don't check it.
[cloud-human-confidence.yml](../../../../.github/workflows/cloud-human-confidence.yml)
runs both, and fails if either is skipped.

## What a run costs

Every call to the cloud is one use against the subscription behind the keys.
A page load makes several. They are the server's passive call, the client
script's calls, and the server's call with the sealed value.

## Find out more

- [Documentation](https://51degrees.com/documentation/?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=find-out-more)
- [Pricing](https://51degrees.com/pricing?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=find-out-more)
- [Contact us](https://51degrees.com/contact-us?utm_source=github&utm_medium=readme&utm_campaign=51degrees-java&utm_content=web-human-confidence-readme.md&utm_term=find-out-more)
