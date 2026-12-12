# Contributing to the Eclipse SCINTX Java SDK

This SDK follows the contribution rules of the gateway repository. Read
[CONTRIBUTING.md in eclipse-scintx/scintx](https://github.com/eclipse-scintx/scintx/blob/main/CONTRIBUTING.md)
first: it covers the Eclipse Contributor Agreement, AI disclosure, IP due
diligence and pull request review. Report issues in the
[gateway issue tracker](https://github.com/eclipse-scintx/scintx/issues).

## In this repository

- Start source and test files with the following two lines. Use `#` in shell and Python files.
  Keep any shebang first. Preserve generation notices below the header.

  ```text
  // Copyright (c) 2026 Contributors to the Eclipse Foundation
  // SPDX-License-Identifier: EPL-2.0
  ```

- List each dependency and its license in [DEPENDENCIES](DEPENDENCIES) in the
  same change that adds it to `pom.xml`.
- Keep each commit focused, with a short imperative
  [Conventional Commit](https://www.conventionalcommits.org/) subject.
- Sign off every commit (`git commit -s`) and sign commits that target `main`
  (`-S`).
- Update [CHANGELOG.md](CHANGELOG.md), the README and the tests when the
  public API changes.

## Local checks

```sh
mvn verify
```

Before contributing, review the generated diff against the pinned gateway
contract and identify any copied or generated content. Record AI assistance
and confirm sign-off and Eclipse Contributor Agreement status. Review the
resolved dependency graph, including transitive and bundled code, using
Eclipse Dash and the current project IP process. Inspect both JARs for
their licenses and notices. Record any required project content review
and resolve outstanding findings before release.
