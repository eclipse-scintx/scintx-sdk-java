/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * SPDX-License-Identifier: EPL-2.0
 */
import org.eclipse.scintx.sdk.Scintx;

class PackageVersion {
    public static void main(String[] args) {
        String expected = args[0];
        if (!expected.equals(Scintx.VERSION)) {
            throw new AssertionError("expected " + expected + ", got " + Scintx.VERSION);
        }
        System.out.println(Scintx.VERSION);
    }
}
