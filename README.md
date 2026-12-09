# Eclipse SCINTX Java SDK

Unreleased package scaffold for JDK 17 or later. The Maven coordinates are
`org.eclipse.scintx:scintx-sdk:0.0.1`.

## Project layout

- `pom.xml` defines the package and its build.
- The gateway client will live in [ScintxClient.java](src/main/java/org/eclipse/scintx/sdk/ScintxClient.java) and its request and response models in [Models.java](src/main/java/org/eclipse/scintx/sdk/Models.java).
- `src/test/java/org/eclipse/scintx/sdk/` checks the SDK version and Maven metadata.
- `tests/package/PackageVersion.java` loads the built JAR and checks the expected version passed on the command line.

## Build and test

Build the JAR and run the package tests with Maven.

```sh
mvn verify
```

[EPL-2.0 license](LICENSE) · [Notices](NOTICE.md)
