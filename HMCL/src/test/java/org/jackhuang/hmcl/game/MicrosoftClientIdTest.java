/*
 * Hello Minecraft! Launcher
 * Copyright (C) 2026 huangyuhui <huanghongxun2008@126.com> and contributors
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

import org.jackhuang.hmcl.auth.OAuth;
import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.*;

/// Offline regressions for client configuration and localized launch notices.
@NotNullByDefault
public final class MicrosoftClientIdTest {
    /// A synthetic identifier used exclusively in local tests.
    private static final String EXAMPLE = "11111111-2222-4333-8444-555555555555";

    /// Empty or malformed settings must never reach an authorization request.
    @Test
    public void validatesApplicationIds() {
        assertEquals("", MicrosoftClientId.normalize(null));
        for (String bad : List.of("  ", "a@b.example", "token=abc", "00000000-0000-0000-0000-000000000000",
                "1234", "http://localhost", EXAMPLE + "&foo=bar")) {
            assertEquals("", MicrosoftClientId.normalize(bad));
        }
        assertEquals(EXAMPLE, MicrosoftClientId.normalize(" " + EXAMPLE + " "));
    }

    /// Overrides take precedence, and malformed input does not shadow a valid build ID.
    @Test
    public void respectsDeploymentSettings() {
        assertEquals(MicrosoftClientId.AXOLOTL, MicrosoftClientId.resolve(null, MicrosoftClientId.AXOLOTL.toUpperCase(Locale.ROOT), ""));
        String legacy = "abcdef1234567890";
        assertEquals(EXAMPLE, MicrosoftClientId.resolve(EXAMPLE, legacy, legacy));
        assertEquals(EXAMPLE, MicrosoftClientId.resolve("", EXAMPLE, legacy));
        assertEquals(legacy, MicrosoftClientId.resolve(null, "invalid", legacy));
        assertEquals(MicrosoftClientId.AXOLOTL, MicrosoftClientId.resolve(null, null, ""));
    }

    /// Checks both registered redirect formats without starting a network listener.
    @Test
    public void selectsRedirect() {
        try (var axolotl = new OAuthServer(53682, true); var custom = new OAuthServer(29111, false)) {
            assertEquals("http://127.0.0.1:53682/oauth/microsoft/callback", axolotl.getRedirectURI());
            assertEquals("http://localhost:29111/auth-response", custom.getRedirectURI());
            assertNotEquals(axolotl.getState(), custom.getState());
        }
    }

    /// The registered Axolotl app uses the consumer v2 endpoints.
    @Test
    public void matchesProvider() {
        var factory = new OAuthServer.Factory();
        assertSame(MicrosoftClientId.AXOLOTL.equals(factory.getClientId())
                ? OAuth.MICROSOFT_CONSUMERS : OAuth.MICROSOFT, factory.provider());
    }

    /// Both original notices and the new feedback link are available in each primary locale.
    @Test
    public void loadsNotice() {
        for (Locale locale : List.of(Locale.ROOT, Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE)) {
            var resources = ResourceBundle.getBundle("assets.lang.I18N", locale);
            String credit = resources.getString("update.channel.ai.credit");
            assertTrue(credit.contains("https://space.bilibili.com/631731585?spm_id_from=333.1007.0.0"));
            assertTrue(credit.contains("system-bootmgr-L"));
            assertTrue(credit.contains("ChatGPT"));
            for (String channel : List.of("nightly", "dev")) {
                String original = resources.getString("update.channel." + channel + ".hint");
                assertFalse(original.contains("631731585"));
                assertTrue(original.contains("hmcl://settings/feedback"));
            }
            assertTrue(resources.getString("account.microsoft.app.axolotl").contains("Axolotl"));
        }
    }
}
