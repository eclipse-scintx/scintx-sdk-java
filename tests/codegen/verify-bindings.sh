#!/usr/bin/env bash
# Copyright (c) 2026 Contributors to the Eclipse Foundation
# SPDX-License-Identifier: EPL-2.0

# Exercise the real verifier on copies of the generated response models.
set -euo pipefail
spec=${1:?Expected the OpenAPI document}
models=${2:?Expected the generation directory}/src/main/java/org/eclipse/scintx/sdk/GeneratedModels.java
jar=${OPENAPI_GENERATOR_JAR:?Set OPENAPI_GENERATOR_JAR}
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

javac -encoding UTF-8 -cp "$jar" -d "$tmp" codegen/VerifyBindings.java tests/codegen/VerifyBindingsTest.java
classpath="$tmp:$jar"
if command -v cygpath >/dev/null; then
    classpath="$(cygpath -w "$tmp");$(cygpath -w "$jar")"
fi

verify() {
    java -Dfile.encoding=UTF-8 -cp "$classpath" VerifyBindings "$spec" "$1"
}

reject() {
    sed "$1" "$models" > "$tmp/Modified.java"
    if verify "$tmp/Modified.java" > "$tmp/error" 2>&1; then
        echo "Verifier accepted a broken model, expected $2" >&2
        exit 1
    fi
    grep -Fq "$2" "$tmp/error" || { cat "$tmp/error" >&2; exit 1; }
}

verify "$models"
java -Dfile.encoding=UTF-8 -cp "$classpath" VerifyBindingsTest "$spec" "$models"
reject 's/required("retryable"/optional("retryable"/' 'Requiredness mismatch'
reject 's/optional("reason"/required("reason"/' 'Requiredness mismatch'
reject '/= required("retryable"/d' 'Field count mismatch'
reject 's/required("retryable", BOOLEAN);/& extra = optional("extra", TEXT);/' 'Field count mismatch'
reject '/= required("retryable"/p' 'Duplicate field'
