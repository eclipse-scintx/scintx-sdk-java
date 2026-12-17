# Eclipse SCINTX Java SDK

Submit artifacts to the SCINTX gateway, read submission status and provider
results, and retrieve the gateway's policy report.

SDK version `0.0.1` requires JDK 17 or later and Maven 3.9.

## Build and test

```sh
mvn verify
mvn install
```

The local Maven coordinates are `org.eclipse.scintx:scintx-sdk:0.0.1`.
Use the regular JAR with its Maven dependencies. The supported Jackson
baseline is 2.18.3, the version this SDK builds and tests with. Keep
`jackson-databind`, `jackson-core` and `jackson-annotations` aligned when
managing versions in your application. The `all` JAR bundles Jackson
under its original package names for standalone classpath use. Avoid
mixing that JAR with another copy of Jackson.

The SDK uses a private JSON mapper for all gateway communication.
Each call to `ScintxClient.jsonMapper()` returns an independent copy.
Keep the copy for reuse when reading saved snapshots.

## Resume a submission

A creation receipt must contain `submission-` followed by 32 lowercase
hexadecimal digits. Treat an invalid receipt as an uncertain outcome and
reconcile it before submitting again.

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

## Verify the generated client

The generated client and models are included in the SDK. Only contributors
regenerating them need Bash, JDK 17, and the
[OpenAPI Generator CLI 7.28.0 JAR](https://repo.maven.apache.org/maven2/org/openapitools/openapi-generator-cli/7.28.0/openapi-generator-cli-7.28.0.jar).

Export `OPENAPI_GENERATOR_JAR` with the path to the downloaded JAR.
This checkout includes an [offline copy](codegen/scintx.openapi.yaml) of the
[gateway OpenAPI document](https://github.com/eclipse-scintx/scintx/blob/9b540673d9b9d8d069ba841a85b24f0a90b28551/openapi/scintx.openapi.yaml)
under EPL-2.0. The integration baseline predates that document.

```sh
bash scripts/generate.sh --spec codegen/scintx.openapi.yaml --check
bash tests/codegen/check-models.sh codegen/scintx.openapi.yaml .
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

[Eclipse contribution guide](CONTRIBUTING.md) | [EPL-2.0 license](LICENSE)
