#!/usr/bin/env bash
# Copyright (c) 2026 Contributors to the Eclipse Foundation
# SPDX-License-Identifier: EPL-2.0
# Exercise the verifier on the actual generated models and deliberately broken copies.
set -euo pipefail

if [[ $# -ne 2 ]]; then
    echo 'Usage: bash tests/codegen/check-models.sh SPEC GENERATED_DIR' >&2
    exit 2
fi
root=$(cd "$(dirname "$0")/../.." && pwd)
spec=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
out=$(cd "$2" && pwd)
models="$out/src/main/java/org/eclipse/scintx/sdk/GeneratedModels.java"
[[ -f "$spec" && -f "$models" ]] || { echo 'Expected a specification and generated models' >&2; exit 2; }

jar=${OPENAPI_GENERATOR_JAR:?Set OPENAPI_GENERATOR_JAR}
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

# Compile against the same pinned generator JAR used to produce the models.
cp "$jar" "$tmp/openapi-generator-cli-7.28.0.jar"
sed 's/\r$//' "$spec" > "$tmp/scintx.openapi.yaml"
if command -v sha256sum >/dev/null; then
    (cd "$tmp" && sha256sum -c "$root/codegen/inputs.sha256")
else
    (cd "$tmp" && shasum -a 256 -c "$root/codegen/inputs.sha256")
fi
jar="$tmp/openapi-generator-cli-7.28.0.jar"
javac -encoding UTF-8 -cp "$jar" -d "$tmp" \
    "$root/codegen/CheckModels.java" "$root/tests/codegen/CheckModelsTest.java"
classpath="$tmp:$jar"
if command -v cygpath >/dev/null; then
    classpath="$(cygpath -w "$tmp");$(cygpath -w "$jar")"
fi
java -Dfile.encoding=UTF-8 -cp "$classpath" CheckModelsTest "$tmp/scintx.openapi.yaml" "$models"
