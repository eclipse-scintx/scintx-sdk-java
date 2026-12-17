// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class VersionTest {

    @Test
    void versionMatchesTheMavenProject() {
        assertEquals(System.getProperty("scintx.expectedVersion"), Scintx.VERSION);
    }
}
