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

Use Bash, JDK 17, and the
[OpenAPI Generator CLI 7.28.0 JAR](https://repo.maven.apache.org/maven2/org/openapitools/openapi-generator-cli/7.28.0/openapi-generator-cli-7.28.0.jar).

Export `OPENAPI_GENERATOR_JAR` with the path to the downloaded JAR.
This checkout includes an [offline copy](codegen/scintx.openapi.yaml) of the
[gateway OpenAPI document](https://github.com/eclipse-scintx/scintx/blob/9b540673d9b9d8d069ba841a85b24f0a90b28551/openapi/scintx.openapi.yaml)
under EPL-2.0.

Generate into a temporary directory and compare the output with a fresh run.
The bindings depend on the SDK client runtime. Keep these preview files
outside the package build.

```sh
out=$(mktemp -d)
bash scripts/generate.sh --spec codegen/scintx.openapi.yaml --output-dir "$out"
bash scripts/generate.sh --spec codegen/scintx.openapi.yaml --output-dir "$out" --check
bash tests/codegen/check-models.sh codegen/scintx.openapi.yaml "$out"
```

The last command tests the model checker against the generated output.
The generator verifies [both checksums](codegen/inputs.sha256) and runs the
[configured generator](openapi-generator.json) with the SDK's
[templates](codegen/).

[Eclipse contribution guide](CONTRIBUTING.md) | [EPL-2.0 license](LICENSE)
