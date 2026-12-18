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
import javafx.scene.input.*;
import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

/// Resource-pack identity and version-only compatibility, plus saved customizable composer shortcuts.
@NotNullByDefault
final class AiV9Test {
    /// Official resource-pack links parse without rejecting texture-packs.
    @Test void parsesCurseForgeResourcePackLink() throws Exception {
        assertEquals("xekr-redstone-display", AiCurseForge.reference("https://www.curseforge.com/minecraft/texture-packs/xekr-redstone-display"));
        assertThrows(IOException.class, () -> AiCurseForge.reference("https://curseforge.com.evil.test/minecraft/texture-packs/xekr-redstone-display"));
    }

    /// Search uses the resource-pack category and preserves exact identity instead of finding decoration mods.
    @Test void searchesCorrectCurseForgeCategory() throws Exception {
        AiCurseForge resolver = new AiCurseForge(path -> {
            assertTrue(path.contains("classId=12")); assertTrue(path.contains("slug=xekr-redstone-display"));
            return JsonParser.parseString("{\"data\":[" + project() + "]}");
        });
        JsonObject found = resolver.search("https://www.curseforge.com/minecraft/texture-packs/xekr-redstone-display", "resourcepack");
        assertTrue(found.get("may_install").getAsBoolean());
        assertEquals("cf-310448", found.getAsJsonArray("projects").get(0).getAsJsonObject().get("project_id").getAsString());
        assertThrows(IOException.class, () -> resolver.search("https://www.curseforge.com/minecraft/texture-packs/xekr-redstone-display", "mod"));
    }

    /// Resource files contain no loader tags and must be selectable for every loader and vanilla.
    @Test void curseForgeIgnoresLoadersForResourcePacks() throws Exception {
        AiCurseForge repository = new AiCurseForge(path -> {
            assertFalse(path.contains("modLoaderType"));
            if (path.contains("/files")) { assertTrue(path.contains("gameVersion=26.2")); return JsonParser.parseString("{\"data\":[" + file("26.2") + "]}"); }
            return JsonParser.parseString("{\"data\":" + project() + "}");
        });
        for (String loader : List.of("fabric", "forge", "neoforge", ""))
            assertEquals("cf-8774972", repository.select("cf-310448", "resourcepack", "26.2", loader).get("id").getAsString());
    }

    /// Ignoring loaders never permits a file published only for another Minecraft version.
    @Test void resourcePacksStillRequireGameVersion() {
        AiCurseForge repository = new AiCurseForge(path -> JsonParser.parseString(path.contains("/files") ? "{\"data\":[" + file("1.21.1") + "]}" : "{\"data\":" + project() + "}"));
        assertThrows(IOException.class, () -> repository.select("cf-310448", "resourcepack", "26.2", "fabric"));
    }

    /// Modrinth selection must not read a resource pack's optional loader field at all.
    @Test void modrinthResourcesIgnoreLoaders() throws Exception {
        JsonObject version = JsonParser.parseString("{\"version_type\":\"release\",\"game_versions\":[\"26.2\"]}").getAsJsonObject();
        JsonArray versions = new JsonArray(); versions.add(version);
        JsonObject project = JsonParser.parseString("{\"id\":\"pack\",\"project_type\":\"resourcepack\"}").getAsJsonObject();
        for (String loader : List.of("fabric", "forge", "neoforge", "")) assertSame(version, AiReleaseSelector.choose(versions, project, "resourcepack", "26.2", loader, new AiConsent()));
        assertThrows(IOException.class, () -> AiReleaseSelector.choose(versions, project, "resourcepack", "1.21.1", "fabric", new AiConsent()));
    }

    /// Modrinth resource links retain their project type and are not searched under mods.
    @Test void resolvesModrinthResourceType() throws Exception {
        AiProjectResolver resolver = new AiProjectResolver(path -> JsonParser.parseString("{\"id\":\"pack\",\"slug\":\"redstone\",\"title\":\"Redstone\",\"project_type\":\"resourcepack\"}"));
        JsonObject result = resolver.search("https://modrinth.com/resourcepack/redstone", "resourcepack");
        assertTrue(result.get("may_install").getAsBoolean());
        assertThrows(IOException.class, () -> resolver.search("https://modrinth.com/resourcepack/redstone", "mod"));
    }

    /// Tools expose a real resourcepack type and direct its files to resourcepacks rather than shaderpacks.
    @Test void schemasAndDestinationIncludeResourcePacks() throws Exception {
        int count = 0;
        for (JsonElement entry : AiTools.schemas()) {
            JsonObject function = entry.getAsJsonObject().getAsJsonObject("function");
            if (!List.of("search_content", "install_content").contains(function.get("name").getAsString())) continue;
            assertTrue(function.getAsJsonObject("parameters").getAsJsonObject("properties").getAsJsonObject("type").getAsJsonArray("enum").contains(new JsonPrimitive("resourcepack"))); count++;
        }
        assertEquals(2, count); assertEquals("resourcepacks", AiTools.contentDirectory("resourcepack"));
        assertEquals("mods", AiTools.contentDirectory("mod")); assertEquals("shaderpacks", AiTools.contentDirectory("shader"));
    }

    /// Valid root metadata needs no mod metadata, while malformed and nested-only archives are refused.
    @Test void verifiesResourceArchiveWithoutModMetadata(@TempDir Path directory) throws Exception {
        Path valid = zip(directory.resolve("valid.zip"), "pack.mcmeta", "{\"pack\":{\"pack_format\":75,\"description\":\"test\"}}");
        AiResourcePack.verify(valid);
        assertThrows(IOException.class, () -> AiResourcePack.verify(zip(directory.resolve("nested.zip"), "folder/pack.mcmeta", "{}")));
        assertThrows(IOException.class, () -> AiResourcePack.verify(zip(directory.resolve("broken.zip"), "pack.mcmeta", "bad-json")));
    }

    /// Default keyboard behavior is Enter-to-send with both modifier combinations inserting line breaks.
    @Test void defaultsToEnterSendAndModifiedNewlines() {
        AiInputBindings keys = AiInputBindings.from(new AiConfig());
        assertEquals(AiInputBindings.Action.SEND, keys.action(key(KeyCode.ENTER, false, false)));
        assertEquals(AiInputBindings.Action.NEWLINE, keys.action(key(KeyCode.ENTER, true, false)));
        assertEquals(AiInputBindings.Action.NEWLINE, keys.action(key(KeyCode.ENTER, false, true)));
        assertEquals(AiInputBindings.Action.NONE, keys.action(key(KeyCode.A, false, false)));
    }

    /// Custom shortcuts survive reload without resetting other AI preferences.
    @Test void persistsCustomKeysAndMigratesLegacy(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("config.json"); Files.writeString(file, "{\"apiKey\":\"test-secret\"}");
        AiConfig config = AiConfig.load(file); assertEquals("Enter", config.sendShortcut);
        config.sendShortcut = "Ctrl+Enter"; config.newlineShortcut = "Enter"; config.alternateNewlineShortcut = "Shift+Enter"; config.allowPreviewReleases = true; config.save(file);
        AiConfig saved = AiConfig.load(file); AiInputBindings keys = AiInputBindings.from(saved);
        assertTrue(saved.allowPreviewReleases); assertEquals("test-secret", saved.apiKey);
        assertEquals(AiInputBindings.Action.SEND, keys.action(key(KeyCode.ENTER, false, true)));
        assertEquals(AiInputBindings.Action.NEWLINE, keys.action(key(KeyCode.ENTER, false, false)));
    }

    /// Duplicate combinations and modifier-only or wildcard bindings cannot be saved as valid shortcuts.
    @Test void rejectsConflictingAndInvalidBindings() {
        AiConfig config = new AiConfig(); config.sendShortcut = "Shift+Enter";
        assertThrows(IllegalArgumentException.class, () -> AiInputBindings.from(config));
        config.sendShortcut = "Ctrl"; assertThrows(IllegalArgumentException.class, () -> AiInputBindings.from(config));
        config.sendShortcut = "Ignore Shift+Enter"; assertThrows(IllegalArgumentException.class, () -> AiInputBindings.from(config));
    }

    /// Capture stores modifier states, and function keys can be used for sending without capturing normal text.
    @Test void capturesCustomFunctionKeys() {
        AiConfig config = new AiConfig(); config.sendShortcut = AiInputBindings.capture(key(KeyCode.F6, false, true));
        assertEquals(AiInputBindings.Action.SEND, AiInputBindings.from(config).action(key(KeyCode.F6, false, true)));
        assertEquals(AiInputBindings.Action.NONE, AiInputBindings.from(config).action(key(KeyCode.F6, false, false)));
    }

    /// Builds one concrete keyboard event for exact matching.
    private static KeyEvent key(KeyCode code, boolean shift, boolean control) { return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, control, false, false); }

    /// Uses the verified official project identity and resource-pack class.
    private static JsonObject project() { return JsonParser.parseString("{\"id\":310448,\"gameId\":432,\"classId\":12,\"name\":\"XeKr redstone display\",\"slug\":\"xekr-redstone-display\",\"allowModDistribution\":true,\"links\":{\"websiteUrl\":\"https://www.curseforge.com/minecraft/texture-packs/xekr-redstone-display\"}}").getAsJsonObject(); }

    /// Creates a resource ZIP file fixture without Forge or Fabric tags.
    private static JsonObject file(String minecraft) { return JsonParser.parseString("{\"id\":8774972,\"modId\":310448,\"isAvailable\":true,\"releaseType\":1,\"displayName\":\"XKRD\",\"fileName\":\"XKRD.zip\",\"fileLength\":100,\"downloadUrl\":\"https://edge.forgecdn.net/files/1/XKRD.zip\",\"hashes\":[{\"algo\":1,\"value\":\"" + "a".repeat(40) + "\"}],\"gameVersions\":[\"" + minecraft + "\"],\"dependencies\":[]}").getAsJsonObject(); }

    /// Writes metadata-only archives without extracting any path to disk.
    private static Path zip(Path file, String entry, String text) throws IOException { try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) { zip.putNextEntry(new ZipEntry(entry)); zip.write(text.getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); } return file; }
}
