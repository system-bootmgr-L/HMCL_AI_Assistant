/*
 * Hello Minecraft! Launcher
 * Copyright (C) 2021  huangyuhui <huanghongxun2008@126.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.jackhuang.hmcl.game;

import org.jackhuang.hmcl.util.io.JarUtils;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

/// Resolves public Microsoft application identifiers. Never accepts client secrets.
@NotNullByDefault
public final class MicrosoftClientId {
    /// Public desktop registration used by the supplied Axolotl and PCL builds.
    public static final String AXOLOTL = "c7104738-eff0-4fc9-a4ad-59e2c72ec691";

    /// Personal app registrations use a GUID, while older launcher builds may use a hex ID.
    private static final Pattern ID = Pattern.compile("(?i)(?:[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|[0-9a-f]{16})");

    /// Utility class.
    private MicrosoftClientId() {
    }

    /// Returns a well-formed ID or the empty string for missing or invalid input.
    public static String normalize(@Nullable String value) {
        String id = value == null ? "" : value.strip();
        if (AXOLOTL.equalsIgnoreCase(id)) return AXOLOTL;
        return ID.matcher(id).matches() && !id.replace("-", "").matches("0+") ? id : "";
    }

    /// Respects the existing deployment settings before falling back to the Axolotl app.
    static String resolve(@Nullable String override, @Nullable String environment, @Nullable String manifest) {
        String propertyId = normalize(override);
        if (!propertyId.isEmpty()) return propertyId;
        String environmentId = normalize(environment);
        if (!environmentId.isEmpty()) return environmentId;
        String buildId = normalize(manifest);
        return buildId.isEmpty() ? AXOLOTL : buildId;
    }

    /// Returns the configured application ID or the public Axolotl ID.
    public static String provisioned() {
        return resolve(System.getProperty("hmcl.microsoft.auth.id"), System.getenv("MICROSOFT_AUTH_ID"),
                JarUtils.getAttribute("hmcl.microsoft.auth.id", ""));
    }
}
