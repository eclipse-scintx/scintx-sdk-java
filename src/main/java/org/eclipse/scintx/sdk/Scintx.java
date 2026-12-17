// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/** Facts about this SDK build. */
public final class Scintx {

    /** The SDK version, taken from the Maven project version at build time. */
    public static final String VERSION = loadVersion();

    private Scintx() {
    }

    private static String loadVersion() {
        Properties properties = new Properties();
        try (InputStream in = Scintx.class.getResourceAsStream("version.properties")) {
            if (in == null) {
                throw new IllegalStateException("version.properties is missing from the SDK jar");
            }
            properties.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties.getProperty("version");
    }
}
