# Eclipse SCINTX Java SDK

This module builds the Java SDK artifacts and checks the gateway binding
generator. It exposes the Maven project version as `Scintx.VERSION`.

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

## Verify binding generation

Use Bash, JDK 17 and the
[OpenAPI Generator CLI 7.28.0 JAR](https://repo.maven.apache.org/maven2/org/openapitools/openapi-generator-cli/7.28.0/openapi-generator-cli-7.28.0.jar).

From this checkout, set `SCINTX_SPEC` to the matching gateway
`openapi/scintx.openapi.yaml` file and `OPENAPI_GENERATOR_JAR` to the
downloaded JAR.

Generate into a temporary directory. The bindings use the client runtime,
which is separate from the generator and its schema checks.

```sh
out=$(mktemp -d)
bash scripts/generate.sh --spec "$SCINTX_SPEC" --output-dir "$out"
bash scripts/generate.sh --spec "$SCINTX_SPEC" --output-dir "$out" --check
bash tests/codegen/verify-bindings.sh "$SCINTX_SPEC" "$out"
```

The script verifies [both checksums](codegen/inputs.sha256) and runs the
[configured generator](openapi-generator.json) with the SDK's
[templates](codegen/). It checks each generated response decoder against
the pinned schema. The second command compares a fresh run with the first.
The last command checks that the verifier rejects changes to required and
optional fields, including missing, extra and duplicate decoder calls. It
also checks that each versioned model requires the string constant `"1"`
whether or not the schema specifies `type: string`. The health and readiness
checks require both GET operations and verify their JSON response models
for HTTP 200.

[Eclipse contribution guide](CONTRIBUTING.md) · [EPL-2.0 license](LICENSE)
