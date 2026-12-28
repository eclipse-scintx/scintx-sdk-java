# Eclipse SCINTX Java SDK

## License

The Eclipse SCINTX Java SDK and all of its source code are made available
under the terms of the Eclipse Public License 2.0 (EPL-2.0), which is
available at https://www.eclipse.org/legal/epl-2.0/, or in the LICENSE file of
this repository.

SPDX-License-Identifier: EPL-2.0

## Notices

The SDK is part of Eclipse SCINTX (Supply Chain Intelligence Exchange):
https://projects.eclipse.org/projects/technology.scintx

The gateway it talks to is developed at https://github.com/eclipse-scintx/scintx.

## Third-party content

The regular JAR uses Jackson via Maven. The `all` classifier additionally
bundles the Jackson modules listed in [DEPENDENCIES](DEPENDENCIES).
Its `META-INF/LICENSE` and `META-INF/NOTICE` retain the SDK and Jackson
texts. Jackson Core includes FastDoubleParser and Schubfach. Their
license terms are in `META-INF/FastDoubleParser-LICENSE`,
`META-INF/FastDoubleParser-ThirdParty-LICENSE` and
`META-INF/Schubfach-LICENSE`.

## Development provenance

OpenAPI Generator 7.28.0 (Apache-2.0) renders the SCINTX gateway contract
using this SDK's templates. The CLI is a development tool. The input
digests are recorded in `codegen/inputs.sha256` in the source repository.
The SDK targets Eclipse SCINTX commit
`db4a774f411a93c08358ee10bc02ffe5f9503738`. Synthetic
test fixtures are in `tests/fixtures/m2`.

OpenAI Codex assisted with implementation, tests, and documentation.
