# Eclipse SCINTX Java SDK

Submit artifacts to the SCINTX gateway, read submission status and provider
results, and retrieve the gateway's policy report.

SDK version `0.0.1` requires JDK 17 or later and Maven 3.9.
The standalone reference tests use the gateway's [`milestone-2` branch at `db4a774`](https://github.com/eclipse-scintx/scintx/tree/db4a774f411a93c08358ee10bc02ffe5f9503738),
which stores a policy verdict and its evidence for each terminal submission.
The `native-reference` CI job runs them. The `official-compose` job runs the
packaged example against the gateway's Compose environment at [`e3398d1`](https://github.com/eclipse-scintx/scintx/tree/e3398d1c2e1c63c383c04cc4ae1d3cf8ebcf0a3c),
whose OpenAPI document is the one this SDK is generated from.
Each registry maps the verdict, evidence status and rule IDs to its own
publication procedure.

See [SDK versioning and compatibility](VERSIONING.md) for upgrade guidance.

## Build and test

```sh
mvn verify
mvn install
```

The local Maven coordinates are `org.eclipse.scintx:scintx-sdk:0.0.1`.
Use the regular JAR with its Maven dependencies. The supported Jackson
baseline is 2.18.13, the version this SDK builds and tests with. Keep
`jackson-databind`, `jackson-core` and `jackson-annotations` aligned when
managing versions in your application. The `all` JAR bundles Jackson
under its original package names for standalone classpath use. Avoid
mixing that JAR with another copy of Jackson.

The SDK uses a private JSON mapper for all gateway communication.
Each call to `ScintxClient.jsonMapper()` returns an independent copy.
Keep the copy for reuse when reading saved snapshots.

## Evaluate a package

Set `SCINTX_BASE_URL` to your gateway URL. If the gateway requires authentication,
set `SCINTX_TOKEN` to its bearer token. The example submits a package URL, waits
for a terminal state and fetches the stored policy report.

Bearer tokens require HTTPS by default, including on loopback. For a
local test with a synthetic token and a trusted HTTP endpoint, the
example opts in only when `SCINTX_ALLOW_INSECURE_HTTP=true`. This sends
the token in cleartext. Keep the option disabled for real credentials.
For an unauthenticated gateway, unset `SCINTX_TOKEN`. An empty token is invalid.

Run this example after building the SDK with
`java -cp target/scintx-sdk-0.0.1-all.jar examples/Assess.java`.

```java
import java.util.TreeMap;
import org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import org.eclipse.scintx.sdk.Config;
import org.eclipse.scintx.sdk.ScintxClient;

class Assess {
    public static void main(String[] args) throws Exception {
        var config = Config.builder(System.getenv("SCINTX_BASE_URL"))
                .token(System.getenv("SCINTX_TOKEN")).allowInsecureHttp(
                        Boolean.parseBoolean(System.getenv("SCINTX_ALLOW_INSECURE_HTTP")))
                .build();
        try (var client = new ScintxClient(config)) {
            var result = client.assessments().evaluate(new PurlArtifact("pkg:npm/lodash@4.17.20"));
            System.out.println(result.submission().id() + " " + result.submission().status());
            for (var report : result.submission().reports()) {
                for (var capability : new TreeMap<>(report.capabilities()).entrySet()) {
                    for (var check : new TreeMap<>(capability.getValue().checks()).entrySet()) {
                        var findings = check.getValue().findings();
                        System.out.println(report.provider() + " " + capability.getKey() + "/"
                                + check.getKey() + " " + check.getValue().statusText() + " "
                                + findings.size());
                        for (var finding : findings) {
                            System.out.println("  " + finding.id() + " " + finding.severity());
                        }
                    }
                }
            }
            System.out.println(result.verdict() + " " + result.policyReport().evidenceStatus());
        }
    }
}
```

For each check, the example prints its status and number of findings,
followed by the ID and severity of each finding. With the gateway's
recorded provider responses, the output ends with:

```text
osv threats/malware evaluated 0
osv vulnerabilities/known-vulnerabilities evaluated 1
  GHSA-35jh-r3h4-6jhm high
ossindex vulnerabilities/known-vulnerabilities evaluated 1
  CVE-2021-23337 high
SATISFIED COMPLETE
```

Read the status and verdict separately. A completed scan can violate policy.
The reference providers accept package URLs. A digest or file upload can reach
a failed terminal state with unavailable evidence when no adapter supports it.

The gateway at the [integration baseline](VERSIONING.md) records a policy ID
and version at acceptance. A catalog change before a restart or an exhausted
attempt limit can lead to evaluation with different rules. Preserve the
returned report for auditing and keep policy definitions stable while jobs
are queued. The recorded reference alone cannot prove which rules ran.

A failed submission can contain error reports for providers that could
not evaluate the artifact. Inspect the processing reason, check outcomes,
evidence status and policy verdict separately. Run durations at this
baseline include queue and retry time. Upload filenames can occupy up to
255 UTF-8 bytes after escaping. Media types can occupy up to 128 bytes.

## Resume a submission

A creation receipt must contain `submission-` followed by 32 lowercase
hexadecimal digits. Treat an invalid receipt as an uncertain outcome and
reconcile it before submitting again.

To separate submission from polling, save the ID returned by
`client.submissions().create(new PurlArtifact("pkg:npm/left-pad@1.3.0")).id()`.
After a restart, use a configured client and the saved ID (`savedId`) to
read the existing job. The aggregate report records provider selection, runs
and normalized results. The policy report explains the verdict.

```java
var job = client.submissions().get(savedId);
var snapshot = job.waitForCompletion();
var evidence = job.fetchAggregateReport();
var policy = job.fetchPolicyReport();
System.out.println(snapshot.id() + " " + evidence.providerReports().size()
        + " " + policy.policyVerdict());
```

Each explicit create sends one POST. The SDK accepts only HTTP 202 with
a valid submission body. It uses the body's ID for all later requests.
`job.location()` exposes the first raw `Location` header, if present,
as metadata only. The SDK ignores it even when it conflicts with the body
and never follows redirects.

Connection refusal, DNS failure and TLS handshake failure before sending
raise `TransportException`. A confirmed connection timeout raises
`RequestTimeoutException`. If the assessment deadline expires first,
`PollTimeoutException` can have no submission ID. A completed, valid response
wins a race with interruption. The handle remains available and the thread
stays interrupted. A lost or malformed response, an unexpected 2xx status,
interruption before the response completes, or HTTP 500, 502 or 504 can
mean the gateway already accepted the job.
`AmbiguousSubmissionException` preserves the cause
without exposing a submission ID. Submitting again creates a separate job.

When the creation receipt already has a terminal status, the original
handle checks the stored policy report against the receipt's summary and
any embedded report. A conflict raises a protocol error. A handle rebuilt
from the ID alone has no receipt to compare.

The SDK uses the gateway's default policy. When fetching an aggregate report
before completion, expect HTTP 409. An unknown submission returns HTTP 404.
A pending policy read raises `PolicyReportPendingException`. The retry
delay defaults to one second when the gateway provides no usable hint.

For a saved JSON tree, use `Submission.parse(tree)`,
`AggregateReport.parse(tree, savedId)` or `PolicyReport.parse(tree, savedId)`.
Import `Submission`, `Reports.AggregateReport` and `Policy.PolicyReport` from
`org.eclipse.scintx.sdk`. A submission's `artifact()` returns the observed
`Artifact`. Each `Evidence.AttributedFinding` in `findings()` pairs a
`finding()` with its `check()`, including the provider and run ID.

Import exceptions from `org.eclipse.scintx.sdk`. `HttpStatusException` keeps the HTTP
status and problem. `TransportException` identifies a network failure and
`RequestTimeoutException` identifies an expired request budget. These types
also apply to `health()` and `ready()`.

The three `Artifact.ArtifactInput` types are `PurlArtifact`, `DigestArtifact` and
`ContentArtifact`. Use `DigestArtifact.fromHex(text)` for a SHA-256, SHA-384
or SHA-512 digest and `ContentArtifact.fromFile(path)` for an upload.

Parsers copy saved JSON, including nested extension fields. Editing the
original input cannot change a validated submission or report.
Use the report types' `parse` factories to validate saved trees.

A failure reading the upload stream raises `UploadSource.UploadSourceException`.
Catch it separately from `GatewayException` and inspect `getCause()` for
the original failure. The SDK never replays the upload.

The JDK may report a connect timeout or only that the request expired.
A confirmed connect timeout uses `RequestTimeoutException` for the request.
If the transport cannot tell whether a POST was sent, expect
`AmbiguousSubmissionException` even if the connection appeared to stall.
When both budgets expire, the earlier deadline applies, including time
spent preparing an upload. The assessment deadline wins an exact tie.

## Recover from a failed assessment

Handle `AmbiguousSubmissionException` first. The gateway may have
accepted the job, so never resubmit automatically. Catch `GatewayException`
for HTTP rejections, connection failures, protocol errors, unsupported states,
uncertain submissions, polling deadlines and pending policy reports.
Handle `RequestTimeoutException` and caller cancellation separately.

After acceptance, `GatewayException` and its subtypes expose `submissionId`
and the last validated `submission`, when available. So do
`RequestTimeoutException` (a Java HTTP timeout) and
`PollInterruptedException` (a thread interruption). Resume from the
known ID with `get`. A local wait ending leaves the gateway job running.
`evaluate` reads the stored policy report and rejects a mismatch with
the embedded report.
Consumer callback exceptions pass through unchanged.

## Request limits

`Config.local(url)` uses a 10-second request timeout and up to two GET
retries for transport failures or HTTP 429, 502, 503 and 504. Retries
share the request budget. The SDK honors numeric and HTTP-date
`Retry-After` hints. Pending policy reads use a one-second fallback.
Use `Config.builder(url).uploadTimeout(Duration.ofSeconds(60)).build()`
for longer uploads. The upload timeout defaults to the request timeout.
The client closes its own HTTP client where supported (JDK 21 and later).
A supplied HTTP client always remains the caller's responsibility.

Assessments use a single 30-second deadline by default across submission,
polling and the final policy read. Set `WaitOptions` to accommodate a slow
upload. Polling starts at 150 ms and backs off to two seconds.
`PollTimeoutException` identifies an expired wait. A shorter request
budget can expire first. Interrupt the calling thread to cancel a wait.
If the deadline wins after a terminal read, the timeout carries the last
validated submission and the completion callback does not run.
An interrupted in-flight POST restores the thread's interrupt flag.

Successful responses are limited to 16 MiB. Malformed or oversized error
bodies (over 8 KiB) yield a synthetic `http_error` with the HTTP status.
The SDK keeps the caller's upload stream open. Use a fresh stream for
each intentional submission. Content filenames use `%22` for quotes.

Use the gateway verdict and evidence status when making a decision.
Severity filters count recognized levels only. Inspect `wire()` for
unfamiliar values before treating an empty result as evidence of safety.

### Reader and recovery guarantees

Polling starts at 150 ms and backs off to a maximum of 2 seconds.
The default request timeout is 10 seconds, including up to two GET retries.
Uploads inherit that timeout. The default assessment deadline is 30 seconds.
A retry hint must be one to six decimal digits or a canonical GMT date
such as `Sun, 06 Nov 1994 08:49:37 GMT`. If the next delay cannot fit,
the original GET failure is returned. Creation is never retried.

A failed wait preserves the known submission ID even before the first read.
After a successful observation, the last validated snapshot is also available.
An error without a usable problem title receives `http_error` and the HTTP
status. Nonempty UTF-8 text up to 8 KiB is retained as `detail`. Treat it as
untrusted and potentially sensitive. Oversized diagnostics are discarded.

Responses must contain valid UTF-8 JSON and the required fields. Health
requires string values for `status`, `instanceId` and `version`. Readiness
requires the first two. Active submissions cannot carry terminal fields.
New fields and unfamiliar enum values are preserved. Individual checks
retain their reported findings. Only evaluated checks contribute to
aggregate findings and severity counts.

Edits to a returned snapshot cannot change subsequent SDK decisions.
Java returns defensive copies. The JSON tree retains wide integers.
An exact conversion outside a typed accessor's range can throw.

## Verify the generated client

The generated client and models are included in the SDK. Only contributors
regenerating them need Bash, JDK 17, and the
[OpenAPI Generator CLI 7.28.0 JAR](https://repo.maven.apache.org/maven2/org/openapitools/openapi-generator-cli/7.28.0/openapi-generator-cli-7.28.0.jar).

Export `OPENAPI_GENERATOR_JAR` with the path to the downloaded JAR.
This checkout includes an [offline copy](codegen/scintx.openapi.json) of the
[gateway OpenAPI document](https://github.com/eclipse-scintx/scintx/blob/d0db614dd5c40ddfadb150d195b8b35d024b30c2/openapi/scintx.openapi.json)
under EPL-2.0. The integration baseline predates that document.

```sh
bash scripts/generate.sh --spec codegen/scintx.openapi.json --check
bash tests/codegen/check-models.sh codegen/scintx.openapi.json .
```

The last command tests the model checker against the generated output.
The generator verifies [both checksums](codegen/inputs.sha256) and runs the
[configured generator](openapi-generator.json) with the SDK's
[templates](codegen/). Omit `--check` to update the generated sources.
Use `--output-dir DIR` to write or check a separate tree. Edit the templates
or contract to change generated code.

The last command checks that the verifier rejects changes to required and
optional fields, including missing, extra and duplicate decoder calls. It
also checks that each versioned model requires the string constant `"1"`
whether or not the schema specifies `type: string`. The health and readiness
checks require both GET operations and verify their JSON response models
for HTTP 200.

Generation checks each response model and field against the emitted Java
decoder before installing files. A newly pinned schema with an unsupported
field type or an unselected model stops generation. Submission request bodies
and HTTP problem handling remain handwritten. At runtime the SDK keeps
additional response fields in `wire()` and preserves unfamiliar enum text.
An unsupported lifecycle state stops polling and returns the snapshot in
`UnsupportedStateException`.

## Reference integration

Run `bash tests/reference/run-integration.sh` to build the pinned gateway with
Go and exercise the packaged SDK against recorded provider responses. The
script requires Git, Python and the SDK build tools. An external Maven
consumer resolves the regular JAR and its dependencies in isolation.

[Eclipse contribution guide](CONTRIBUTING.md) | [EPL-2.0 license](LICENSE)
