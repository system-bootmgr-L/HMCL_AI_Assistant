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
import com.google.common.jimfs.Configuration;
import com.google.common.jimfs.Jimfs;
import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

/// Reversible activation, native suffixes, directory exclusion, restart discovery and protected local targets.
@NotNullByDefault
final class AiV12Test {
    /// The existing saved permission is shared without resetting an upgraded user's choice.
    @Test void retainsV11PermissionAcrossUpgrade(@TempDir Path root) throws Exception {
        Path file = root.resolve("config.json"); Files.writeString(file, "{\"apiKey\":\"test-secret\",\"allowDeletion\":true}");
        AiConfig config = AiConfig.load(file); assertTrue(config.allowDeletion); config.save(file);
        assertDoesNotThrow(() -> AiRemoval.authorizeActivation(AiConfig.load(file), "禁用 Sodium", false));
        assertFalse(new AiConfig().allowDeletion);
    }

    /// Both switches apply to disabling and restoring; conversational permission cannot change them.
    @Test void enforcesSharedPermissionForBothDirections() {
        AiConfig config = new AiConfig(); assertThrows(IOException.class, () -> AiRemoval.authorizeActivation(config, "我同意禁用模组", false));
        assertThrows(IOException.class, () -> AiRemoval.authorizeActivation(config, "重新启用 Sodium", true));
        config.allowDeletion = true; config.allowChanges = false;
        assertThrows(IOException.class, () -> AiRemoval.authorizeActivation(config, "disable Sodium", false));
        assertThrows(IOException.class, () -> AiRemoval.authorizeActivation(config, "enable Sodium", true));
    }

    /// A delete or repair request cannot become a disable request, nor can the opposite direction be substituted.
    @Test void requiresTheRequestedDirection() {
        AiConfig config = allowed();
        for (String text : List.of("禁用 Sodium", "停用这个资源包", "disable Photon", "turn off this shader")) assertDoesNotThrow(() -> AiRemoval.authorizeActivation(config, text, false));
        for (String text : List.of("重新启用实例 Test", "启用 Sodium", "enable this mod", "reactivate this resource pack")) assertDoesNotThrow(() -> AiRemoval.authorizeActivation(config, text, true));
        for (String text : List.of("删除 Sodium", "修复崩溃", "启用 Sodium", "不要禁用 Sodium", "how to disable mods", "怎么禁用模组")) assertThrows(IOException.class, () -> AiRemoval.authorizeActivation(config, text, false), text);
        for (String text : List.of("禁用 Sodium", "不要启用 Sodium", "don't enable it", "repair this instance")) assertThrows(IOException.class, () -> AiRemoval.authorizeActivation(config, text, true), text);
        assertDoesNotThrow(() -> AiRemoval.authorizeActivation(config, "不要删除，只禁用 Sodium", false));
        assertThrows(IOException.class, () -> AiRemoval.authorize(config, "禁用 Sodium"));
    }

    /// HMCL's standard disabled suffix removes a JAR from active dependency scans and preserves every byte.
    @Test void disablesAndRestoresMods(@TempDir Path root) throws Exception {
        Path file = Files.write(Files.createDirectories(root.resolve("mods")).resolve("sodium.jar"), new byte[]{1, 2, 3, 4});
        AiRemoval removal = new AiRemoval(); AiRemoval.Entry original = content(removal, root, "mod", "sodium.jar");
        assertTrue(original.enabled()); JsonObject disabled = removal.setEnabled(original, false, new AtomicBoolean());
        assertTrue(disabled.get("changed").getAsBoolean()); assertFalse(Files.exists(file));
        assertArrayEquals(new byte[]{1, 2, 3, 4}, Files.readAllBytes(file.resolveSibling("sodium.jar.disabled")));
        assertEquals(0, AiModDependencies.enabledJars(root.resolve("mods")).size());
        AiRemoval restarted = new AiRemoval(); AiRemoval.Entry inactive = content(restarted, root, "mod", "sodium.jar.disabled");
        assertFalse(inactive.enabled()); assertEquals("sodium.jar", inactive.describe().get("active_filename").getAsString());
        restarted.setEnabled(inactive, true, new AtomicBoolean()); assertTrue(Files.exists(file)); assertEquals(1, AiModDependencies.enabledJars(root.resolve("mods")).size());
        assertFalse(Files.exists(root.resolve(".hmcl-ai-trash")));
    }

    /// Both ZIP-based pack types leave the discoverable extension and can return after a new registry is constructed.
    @Test void disablesAndRestoresPackArchives(@TempDir Path root) throws Exception {
        for (String type : List.of("shader", "resourcepack")) {
            Path file = Files.writeString(Files.createDirectories(root.resolve(AiTools.contentDirectory(type))).resolve("requested.zip"), "pack-" + type);
            AiRemoval removal = new AiRemoval(); removal.setEnabled(content(removal, root, type, "requested.zip"), false, new AtomicBoolean());
            assertFalse(Files.exists(file)); assertEquals("pack-" + type, Files.readString(file.resolveSibling("requested.zip.disabled")));
            AiRemoval restarted = new AiRemoval(); restarted.setEnabled(content(restarted, root, type, "requested.zip.disabled"), true, new AtomicBoolean());
            assertEquals("pack-" + type, Files.readString(file));
        }
    }

    /// Folder packs must leave the active directory; merely adding a suffix would not exclude them from Minecraft.
    @Test void movesUnpackedPacksOutsideDiscovery(@TempDir Path root) throws Exception {
        for (String type : List.of("shader", "resourcepack")) {
            Path active = Files.createDirectories(root.resolve(AiTools.contentDirectory(type))); Path pack = Files.createDirectory(active.resolve("Pack.disabled"));
            Files.writeString(pack.resolve("pack.mcmeta"), "metadata"); Files.writeString(Files.createDirectory(pack.resolve("shaders")).resolve("main.fsh"), "shader");
            AiRemoval removal = new AiRemoval(); AiRemoval.Entry source = content(removal, root, type, "Pack.disabled"); assertTrue(source.enabled());
            removal.setEnabled(source, false, new AtomicBoolean()); assertFalse(Files.exists(pack));
            Path stored = root.resolve(".hmcl-ai-disabled").resolve(active.getFileName()).resolve("Pack.disabled");
            assertEquals("metadata", Files.readString(stored.resolve("pack.mcmeta")));
            AiRemoval restarted = new AiRemoval(); AiRemoval.Entry disabled = content(restarted, root, type, "Pack.disabled"); assertFalse(disabled.enabled());
            restarted.setEnabled(disabled, true, new AtomicBoolean()); assertEquals("shader", Files.readString(pack.resolve("shaders/main.fsh")));
        }
    }

    /// An inactive unpacked pack remains discoverable even if its now-empty active folder was removed.
    @Test void restoresMissingActivePackDirectory(@TempDir Path root) throws Exception {
        Path active = Files.createDirectories(root.resolve("resourcepacks")); Files.createDirectory(active.resolve("Pack"));
        AiRemoval removal = new AiRemoval(); removal.setEnabled(content(removal, root, "resourcepack", "Pack"), false, new AtomicBoolean()); Files.delete(active);
        AiRemoval restarted = new AiRemoval(); restarted.setEnabled(content(restarted, root, "resourcepack", "Pack"), true, new AtomicBoolean());
        assertTrue(Files.isDirectory(active.resolve("Pack")));
    }

    /// Whole-instance cycles preserve isolated worlds and metadata without moving shared worlds or siblings.
    @Test void disablesAndRestoresAnEntireInstance(@TempDir Path root) throws Exception {
        Path source = instance(root, "Test"); Files.writeString(Files.createDirectories(source.resolve("saves/World")).resolve("level.dat"), "world");
        Path sibling = instance(root, "Keep"); Path shared = Files.writeString(Files.createDirectories(root.resolve("saves/Shared")).resolve("level.dat"), "shared");
        AiRemoval removal = new AiRemoval(); removal.setEnabled(removal.instance(root, source, "Test"), false, new AtomicBoolean());
        assertFalse(Files.exists(source)); assertTrue(Files.exists(sibling)); assertEquals("shared", Files.readString(shared));
        AiRemoval restarted = new AiRemoval(); JsonArray list = restarted.disabledInstances(root); assertEquals(1, list.size());
        AiRemoval.Entry disabled = restarted.get(list.get(0).getAsJsonObject().get("entry_id").getAsString()); assertFalse(disabled.enabled());
        restarted.setEnabled(disabled, true, new AtomicBoolean()); assertEquals("world", Files.readString(source.resolve("saves/World/level.dat")));
        assertEquals(0, new AiRemoval().disabledInstances(root).size());
    }

    /// Repeated requests for the actual state are no-ops without duplicate suffixes or additional moves.
    @Test void leavesAlreadyRequestedStateUnchanged(@TempDir Path root) throws Exception {
        Path file = Files.writeString(Files.createDirectories(root.resolve("mods")).resolve("test.jar"), "original");
        AiRemoval removal = new AiRemoval(); assertFalse(removal.setEnabled(content(removal, root, "mod", "test.jar"), true, new AtomicBoolean()).get("changed").getAsBoolean());
        removal.setEnabled(content(removal, root, "mod", "test.jar"), false, new AtomicBoolean());
        assertFalse(removal.setEnabled(content(removal, root, "mod", "test.jar.disabled"), false, new AtomicBoolean()).get("changed").getAsBoolean());
        assertTrue(Files.exists(file.resolveSibling("test.jar.disabled"))); assertFalse(Files.exists(file.resolveSibling("test.jar.disabled.disabled")));
    }

    /// Existing active files are never overwritten when an older disabled copy is restored.
    @Test void refusesExistingActiveFile(@TempDir Path root) throws Exception {
        Path mods = Files.createDirectories(root.resolve("mods")); Files.writeString(mods.resolve("test.jar.disabled"), "disabled"); Files.writeString(mods.resolve("test.jar"), "active");
        AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = content(removal, root, "mod", "test.jar.disabled");
        assertThrows(IOException.class, () -> removal.setEnabled(entry, true, new AtomicBoolean()));
        assertEquals("active", Files.readString(mods.resolve("test.jar"))); assertEquals("disabled", Files.readString(mods.resolve("test.jar.disabled")));
    }

    /// Disabling a replacement cannot overwrite an earlier disabled file or directory with the same name.
    @Test void refusesExistingInactiveTarget(@TempDir Path root) throws Exception {
        Path mods = Files.createDirectories(root.resolve("mods")); Files.writeString(mods.resolve("test.jar"), "active"); Files.writeString(mods.resolve("test.jar.disabled"), "inactive");
        AiRemoval removal = new AiRemoval(); assertThrows(IOException.class, () -> removal.setEnabled(content(removal, root, "mod", "test.jar"), false, new AtomicBoolean()));
        Path first = instance(root, "Test"); removal.setEnabled(removal.instance(root, first, "Test"), false, new AtomicBoolean()); Path second = instance(root, "Test");
        assertThrows(IOException.class, () -> removal.setEnabled(removal.instance(root, second, "Test"), false, new AtomicBoolean())); assertTrue(Files.exists(second.resolve("Test.json")));
    }

    /// A newly created instance with the same ID prevents restoring an older disabled instance over it.
    @Test void refusesExistingActiveInstance(@TempDir Path root) throws Exception {
        Path original = instance(root, "Test"); AiRemoval removal = new AiRemoval(); removal.setEnabled(removal.instance(root, original, "Test"), false, new AtomicBoolean());
        Path replacement = instance(root, "Test"); Files.writeString(replacement.resolve("replacement.txt"), "keep");
        AiRemoval restarted = new AiRemoval(); AiRemoval.Entry disabled = restarted.get(restarted.disabledInstances(root).get(0).getAsJsonObject().get("entry_id").getAsString());
        assertThrows(IOException.class, () -> restarted.setEnabled(disabled, true, new AtomicBoolean())); assertEquals("keep", Files.readString(replacement.resolve("replacement.txt")));
    }

    /// Manually created singular suffixes can be enabled without ever being treated as active JARs.
    @Test void recognizesManualDisableSuffix(@TempDir Path root) throws Exception {
        Path file = Files.writeString(Files.createDirectories(root.resolve("mods")).resolve("legacy.jar.disable"), "legacy");
        AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = content(removal, root, "mod", "legacy.jar.disable"); assertFalse(entry.enabled());
        removal.setEnabled(entry, true, new AtomicBoolean()); assertFalse(Files.exists(file)); assertEquals("legacy", Files.readString(file.resolveSibling("legacy.jar")));
    }

    /// Inactive folders still participate in the existing recoverable deletion workflow.
    @Test void deletesDisabledPackAndInstanceToRecovery(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("resourcepacks/Pack")); AiRemoval removal = new AiRemoval(); removal.setEnabled(content(removal, root, "resourcepack", "Pack"), false, new AtomicBoolean());
        JsonObject removed = removal.remove(content(removal, root, "resourcepack", "Pack"), new AtomicBoolean()); assertTrue(Files.isDirectory(Path.of(removed.get("recovery_path").getAsString())));
        Path version = instance(root, "Test"); removal.setEnabled(removal.instance(root, version, "Test"), false, new AtomicBoolean());
        AiRemoval.Entry entry = removal.get(removal.disabledInstances(root).get(0).getAsJsonObject().get("entry_id").getAsString());
        assertTrue(Files.exists(Path.of(removal.remove(entry, new AtomicBoolean()).get("recovery_path").getAsString()).resolve("Test.json")));
    }

    /// Changed identities and stopped operations cannot move active content into storage.
    @Test void refusesStaleAndStoppedActivation(@TempDir Path root) throws Exception {
        Path file = Files.writeString(Files.createDirectories(root.resolve("mods")).resolve("test.jar"), "original"); AiRemoval removal = new AiRemoval();
        AiRemoval.Entry entry = content(removal, root, "mod", "test.jar"); assertThrows(IOException.class, () -> removal.setEnabled(entry, false, new AtomicBoolean(true)));
        Files.writeString(file, "changed bytes"); assertThrows(IOException.class, () -> removal.setEnabled(entry, false, new AtomicBoolean())); assertTrue(Files.exists(file));
    }

    /// Disabled storage cannot be redirected through symbolic links, including during list discovery.
    @Test void rejectsLinkedDisabledStorage() throws Exception {
        try (var fs = Jimfs.newFileSystem(Configuration.unix())) {
            Path root = Files.createDirectories(fs.getPath("/game")), outside = Files.createDirectories(fs.getPath("/outside"));
            Path pack = Files.createDirectories(root.resolve("resourcepacks/Pack")); AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = content(removal, root, "resourcepack", "Pack");
            Files.createSymbolicLink(root.resolve(".hmcl-ai-disabled"), outside);
            assertThrows(IOException.class, () -> removal.setEnabled(entry, false, new AtomicBoolean())); assertTrue(Files.exists(pack));
            assertThrows(IOException.class, () -> removal.disabledInstances(root));
            try (var paths = Files.list(outside)) { assertEquals(0, paths.count()); }
        }
    }

    /// Restoring a folder cannot follow a newly substituted active-directory link.
    @Test void rejectsLinkedRestorationTarget() throws Exception {
        try (var fs = Jimfs.newFileSystem(Configuration.unix())) {
            Path root = Files.createDirectories(fs.getPath("/game")), outside = Files.createDirectories(fs.getPath("/outside"));
            Path active = Files.createDirectories(root.resolve("shaderpacks")); Files.createDirectory(active.resolve("Pack")); AiRemoval removal = new AiRemoval();
            removal.setEnabled(content(removal, root, "shader", "Pack"), false, new AtomicBoolean()); AiRemoval.Entry entry = content(removal, root, "shader", "Pack");
            Files.delete(active); Files.createSymbolicLink(active, outside);
            assertThrows(IOException.class, () -> removal.setEnabled(entry, true, new AtomicBoolean())); assertFalse(Files.exists(outside.resolve("Pack")));
        }
    }

    /// Instance metadata replaced by a link after discovery must be rejected before the launcher reads it.
    @Test void rejectsLinkedInstanceDescriptorAfterListing() throws Exception {
        try (var fs = Jimfs.newFileSystem(Configuration.unix())) {
            Path root = Files.createDirectories(fs.getPath("/game")), outside = Files.writeString(fs.getPath("/private.json"), "private-data");
            Path source = instance(root, "Test"); AiRemoval removal = new AiRemoval(); removal.setEnabled(removal.instance(root, source, "Test"), false, new AtomicBoolean());
            AiRemoval.Entry entry = removal.get(removal.disabledInstances(root).get(0).getAsJsonObject().get("entry_id").getAsString());
            Path json = entry.source().resolve("Test.json"); Files.delete(json); Files.createSymbolicLink(json, outside);
            assertThrows(IOException.class, () -> removal.instanceDescriptor(entry)); assertEquals("private-data", Files.readString(outside));
        }
    }

    /// The model receives a typed activation flag and no filesystem destination; negative requests stay conversational.
    @Test void exposesActivationSchemaAndIntent() {
        boolean found = false;
        for (JsonElement item : AiTools.schemas()) {
            JsonObject tool = item.getAsJsonObject().getAsJsonObject("function"); if (!tool.get("name").getAsString().equals("set_local_content_enabled")) continue;
            found = true; JsonObject parameters = tool.getAsJsonObject("parameters"); assertEquals(Set.of("entry_id", "enabled"), parameters.getAsJsonObject("properties").keySet());
            assertEquals("boolean", parameters.getAsJsonObject("properties").getAsJsonObject("enabled").get("type").getAsString()); assertEquals(2, parameters.getAsJsonArray("required").size());
        }
        assertTrue(found); assertTrue(AiClient.isMutation("set_local_content_enabled")); assertTrue(AiClient.requestsAction("禁用 Sodium")); assertTrue(AiClient.requestsAction("重新启用资源包"));
        assertFalse(AiClient.requestsAction("不要禁用 Sodium")); assertFalse(AiClient.requestsAction("don't enable it"));
    }

    /// Supplies a host opt-in without reading private user configuration.
    private static AiConfig allowed() { AiConfig config = new AiConfig(); config.allowDeletion = true; return config; }

    /// Resolves a specific actual file from a fresh listing, rejecting ambiguous duplicate names in fixtures.
    private static AiRemoval.Entry content(AiRemoval removal, Path root, String type, String filename) throws Exception {
        for (JsonElement item : removal.list(root, root, "Test", type)) {
            JsonObject object = item.getAsJsonObject(); if (object.get("filename").getAsString().equals(filename)) return removal.get(object.get("entry_id").getAsString());
        }
        throw new IOException("Test target not found: " + filename);
    }

    /// Writes an ordinary instance descriptor so disabled-directory discovery matches production layout.
    private static Path instance(Path root, String id) throws Exception {
        Path directory = Files.createDirectories(root.resolve("versions").resolve(id)); Files.writeString(directory.resolve(id + ".json"), "{\"id\":\"" + id + "\",\"libraries\":[]}"); return directory;
    }
}
