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
package org.jackhuang.hmcl.ai;

import com.google.gson.*;
import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/// Saved preview switch authority, persistence, platform selection and continuation policy refresh.
@NotNullByDefault
final class AiV8Test {
    /// Missing fields in older settings default to stable-only, and both saved switch positions survive reload.
    @Test void persistsSwitchAndMigratesOlderConfig(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("settings.json");
        Files.writeString(file, "{\"initialized\":true,\"apiKey\":\"test-secret\",\"uiLanguage\":\"en\"}");
        AiConfig config = AiConfig.load(file); assertFalse(config.allowPreviewReleases);
        config.allowPreviewReleases = true; config.save(file);
        AiConfig enabled = AiConfig.load(file); assertTrue(enabled.allowPreviewReleases);
        assertTrue(enabled.initialized); assertEquals("test-secret", enabled.apiKey); assertEquals("en", enabled.uiLanguage);
        enabled.allowPreviewReleases = false; enabled.save(file); assertFalse(AiConfig.load(file).allowPreviewReleases);
    }

    /// Saved stable-only mode cannot be overridden by a textual beta request or earlier scoped grant.
    @Test void offOverridesConversationalApproval() throws Exception {
        AiConsent consent = new AiConsent(); consent.begin(new JsonObject(), "允许安装 JEI 测试版");
        consent.requestPreview(project(), "mod", "beta"); consent.apply(new JsonObject(), "JEI接受");
        consent.configurePreviews(false);
        IOException failure = assertThrows(IOException.class, () -> choose(consent, "beta"));
        assertTrue(failure.getMessage().contains("API 设置"));
        assertFalse(consent.allows(project(), "beta")); assertFalse(consent.allows("unresolved", "alpha"));
        consent.requiredDependency("jei", "library"); assertFalse(consent.allows("library", "beta"));
    }

    /// One switch enables both beta and alpha, including pinned libraries, without granting unknown channels.
    @Test void onAllowsPreviewsAndDependenciesWithoutConfirmation() throws Exception {
        AiConsent consent = new AiConsent(); consent.configurePreviews(true);
        assertEquals("beta", choose(consent, "beta").get("version_type").getAsString());
        assertEquals("alpha", choose(consent, "alpha").get("version_type").getAsString());
        assertTrue(consent.allows("required-library", "beta")); assertTrue(consent.allows("required-library", "alpha"));
        assertFalse(consent.allows("required-library", "snapshot"));
        assertTrue(consent.describe().getAsJsonArray("pending_confirmations").isEmpty());
        consent.clear(); consent.begin(new JsonObject(), "安装其他模组");
        assertTrue(consent.allows(project(), "beta"));
    }

    /// Merely enabling previews keeps stable preferred; an explicit beta request can choose beta instead.
    @Test void keepsStablePreferredUnlessPreviewRequested() throws Exception {
        AiConsent consent = new AiConsent(); consent.configurePreviews(true);
        assertEquals("release", choose(consent, "beta", "release").get("version_type").getAsString());
        consent.begin(new JsonObject(), "安装 JEI beta");
        assertEquals("beta", choose(consent, "beta", "release").get("version_type").getAsString());
        consent.configurePreviews(false);
        assertEquals("release", choose(consent, "beta", "release").get("version_type").getAsString());
    }

    /// Both platforms use the switch for beta-only files instead of relying on a host text confirmation.
    @Test void curseForgeUsesSameSwitch() throws Exception {
        AiCurseForge repository = new AiCurseForge(path -> {
            if (!path.contains("/files")) return JsonParser.parseString("{\"data\":{\"id\":42,\"gameId\":432,\"classId\":6,\"name\":\"JEI\",\"slug\":\"jei\",\"allowModDistribution\":true}}");
            return JsonParser.parseString("{\"data\":[{\"id\":5,\"modId\":42,\"isAvailable\":true,\"releaseType\":2,\"fileName\":\"jei.jar\",\"fileLength\":100,\"downloadUrl\":\"https://edge.forgecdn.net/files/1/jei.jar\",\"hashes\":[{\"algo\":1,\"value\":\"" + "a".repeat(40) + "\"}],\"gameVersions\":[\"26.2\",\"Fabric\"],\"dependencies\":[]}]}");
        });
        AiConsent consent = new AiConsent(); consent.configurePreviews(false);
        assertThrows(IOException.class, () -> repository.select("cf-42", "mod", "26.2", "fabric", consent));
        consent.configurePreviews(true);
        assertEquals("beta", repository.select("cf-42", "mod", "26.2", "fabric", consent).get("version_type").getAsString());
    }

    /// Enabling previews never bypasses exact Minecraft or loader compatibility.
    @Test void stillRejectsIncompatiblePreviews() {
        AiConsent consent = new AiConsent(); consent.configurePreviews(true);
        JsonObject version = version("beta"); version.add("game_versions", JsonParser.parseString("[\"1.21.1\"]"));
        JsonArray versions = new JsonArray(); versions.add(version);
        assertThrows(IOException.class, () -> AiReleaseSelector.choose(versions, project(), "mod", "26.2", "fabric", consent));
    }

    /// A pending task uses the newly saved switch on each turn, including switching it off again.
    @Test void refreshesPolicyOnContinuation() throws Exception {
        AtomicInteger requests = new AtomicInteger(); AtomicInteger successes = new AtomicInteger(); AtomicReference<AiConsent> bound = new AtomicReference<>();
        AiClient client = new AiClient((url, request, key) -> {
            assertTrue(request.toString().contains("allow_preview_releases"));
            if (requests.getAndIncrement() % 2 == 0) return JsonParser.parseString("{\"choices\":[{\"message\":{\"content\":null,\"tool_calls\":[{\"id\":\"install\",\"function\":{\"name\":\"install_content\",\"arguments\":\"{}\"}}]}}]}").getAsJsonObject();
            return JsonParser.parseString("{\"choices\":[{\"message\":{\"content\":\"状态已汇报\"}}]}").getAsJsonObject();
        });
        AiClient.ToolExecutor tools = new AiClient.ToolExecutor() {
            /// Captures the actual client-bound policy for the test tool.
            @Override public void bindConsent(AiConsent consent) { bound.set(consent); }

            /// Selects a beta-only required library under the host policy.
            @Override public String execute(String name, JsonObject args) throws IOException { choose(bound.get(), "beta"); successes.incrementAndGet(); return "安装完成"; }
        };
        AiConfig config = new AiConfig(); config.apiKey = "test-secret";
        client.chat(config, new JsonObject(), "安装 JEI", tools, new AtomicBoolean(), ignored -> { }); assertEquals(0, successes.get());
        config.allowPreviewReleases = true;
        client.chat(config, new JsonObject(), "继续", tools, new AtomicBoolean(), ignored -> { }); assertEquals(1, successes.get());
        config.allowPreviewReleases = false;
        client.chat(config, new JsonObject(), "继续", tools, new AtomicBoolean(), ignored -> { }); assertEquals(1, successes.get());
    }

    /// Makes a release fixture retaining exact target compatibility.
    private static JsonObject version(String channel) { return JsonParser.parseString("{\"id\":\"" + channel + "\",\"project_id\":\"jei\",\"version_type\":\"" + channel + "\",\"game_versions\":[\"26.2\"],\"loaders\":[\"fabric\"]}").getAsJsonObject(); }

    /// Uses one fixed project identity across both switch positions.
    private static JsonObject project() { return JsonParser.parseString("{\"project_id\":\"jei\",\"title\":\"JEI\",\"slug\":\"jei\"}").getAsJsonObject(); }

    /// Selects a minimal version list through the production release selector.
    private static JsonObject choose(AiConsent consent, String... channels) throws IOException { JsonArray versions = new JsonArray(); for (String channel : channels) versions.add(version(channel)); return AiReleaseSelector.choose(versions, project(), "mod", "26.2", "fabric", consent); }
}
