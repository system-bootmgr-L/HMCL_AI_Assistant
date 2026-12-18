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
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/// Real filesystem recovery, host permission boundaries, stale targets, protocol dispatch and legacy configuration.
@NotNullByDefault
final class AiV11Test {
    /// Old settings preserve credentials and existing switches while deletion defaults off and persists explicitly.
    @Test void migratesAndPersistsDeletion(@TempDir Path root) throws Exception {
        Path file = root.resolve("config.json"); Files.writeString(file, "{\"apiKey\":\"test-secret\",\"allowPreviewReleases\":true,\"allowSkinColorEdits\":true}");
        AiConfig config = AiConfig.load(file); assertFalse(config.allowDeletion); assertTrue(config.allowPreviewReleases); assertTrue(config.allowSkinColorEdits);
        config.allowDeletion = true; config.save(file); assertTrue(AiConfig.load(file).allowDeletion);
        config.allowDeletion = false; config.save(file); assertFalse(AiConfig.load(file).allowDeletion); assertEquals("test-secret", AiConfig.load(file).apiKey);
    }

    /// Model requests and text permission cannot bypass either saved action switch.
    @Test void enforcesBothHostSwitches() {
        AiConfig config = new AiConfig(); assertThrows(IOException.class, () -> AiRemoval.authorize(config, "我同意，帮我删除 Sodium"));
        config.allowDeletion = true; assertDoesNotThrow(() -> AiRemoval.authorize(config, "帮我删除 Sodium"));
        config.allowChanges = false; assertThrows(IOException.class, () -> AiRemoval.authorize(config, "卸载 Sodium"));
    }

    /// Questions, negative requests and ordinary repairs never authorize file removal.
    @Test void rejectsAdviceAndUnrequestedRemoval() {
        AiConfig config = enabled();
        for (String request : List.of("怎么删除模组", "不要删除 Sodium", "请帮我修复游戏", "only analyze this crash", "how to remove mods", "don't uninstall Sodium", "install Iris"))
            assertThrows(IOException.class, () -> AiRemoval.authorize(config, request), request);
        for (String request : List.of("删除这个实例", "卸载 Sodium", "移除 Photon 光影", "please remove XeKr", "uninstall this mod", "delete instance Test"))
            assertDoesNotThrow(() -> AiRemoval.authorize(config, request), request);
    }

    /// Each content kind moves only the exact local item and preserves its bytes and neighboring files.
    @Test void removesAllContentKindsToRecovery(@TempDir Path root) throws Exception {
        for (String type : List.of("mod", "resourcepack", "shader")) {
            Path parent = Files.createDirectories(root.resolve(AiTools.contentDirectory(type)));
            String filename = type.equals("mod") ? "requested.jar" : "requested.zip";
            Path file = Files.writeString(parent.resolve(filename), "exact-" + type);
            Path neighbor = Files.writeString(parent.resolve("keep.txt"), "keep");
            AiRemoval removal = new AiRemoval(); JsonArray items = removal.list(root, root, "bound", type); assertEquals(1, items.size());
            AiRemoval.Entry entry = removal.get(items.get(0).getAsJsonObject().get("entry_id").getAsString(), type, "bound");
            JsonObject receipt = removal.remove(entry, new AtomicBoolean()); Path backup = Path.of(receipt.get("recovery_path").getAsString());
            assertFalse(Files.exists(file)); assertEquals("exact-" + type, Files.readString(backup)); assertEquals("keep", Files.readString(neighbor));
            assertEquals("removed", receipt.get("status").getAsString()); assertTrue(Files.exists(backup.getParent().getParent().resolve("restore-info.json")));
            assertThrows(IOException.class, () -> removal.get(entry.id()));
        }
    }

    /// Disabled JARs are selectable, while nested archives and unrelated config files are not deletion candidates.
    @Test void listsOnlyDirectSupportedFiles(@TempDir Path root) throws Exception {
        Path mods = Files.createDirectories(root.resolve("mods")); Files.writeString(mods.resolve("old.jar.disabled"), "old");
        Files.writeString(mods.resolve("enabled.jar"), "enabled"); Files.writeString(mods.resolve("settings.json"), "keep");
        Files.writeString(Files.createDirectories(mods.resolve("nested")).resolve("nested.jar"), "keep");
        assertEquals(2, new AiRemoval().list(root, root, "instance", "mod").size());
    }

    /// Unpacked resource and shader folders move intact, without recursively operating on their children.
    @Test void preservesUnpackedPackDirectories(@TempDir Path root) throws Exception {
        for (String type : List.of("resourcepack", "shader")) {
            Path parent = Files.createDirectories(root.resolve(AiTools.contentDirectory(type)));
            Path pack = Files.createDirectory(parent.resolve("Unpacked")); Files.writeString(pack.resolve("pack.mcmeta"), "data");
            AiRemoval removal = new AiRemoval(); JsonArray items = removal.list(root, root, "instance", type);
            JsonObject result = removal.remove(removal.get(items.get(0).getAsJsonObject().get("entry_id").getAsString()), new AtomicBoolean());
            assertFalse(Files.exists(pack)); assertEquals("data", Files.readString(Path.of(result.get("recovery_path").getAsString()).resolve("pack.mcmeta")));
        }
    }

    /// Whole-instance moves retain isolated worlds while shared worlds, libraries and sibling instances remain in place.
    @Test void preservesInstanceAndSharedData(@TempDir Path root) throws Exception {
        Path instance = Files.createDirectories(root.resolve("versions/Test")); Files.writeString(instance.resolve("Test.json"), "version");
        Files.writeString(Files.createDirectories(instance.resolve("saves/World")).resolve("level.dat"), "isolated-save");
        Path shared = Files.writeString(Files.createDirectories(root.resolve("saves/Shared")).resolve("level.dat"), "shared-save");
        Path sibling = Files.writeString(Files.createDirectories(root.resolve("versions/Other")).resolve("Other.json"), "other");
        AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = removal.instance(root, instance, "Test");
        JsonObject result = removal.remove(entry, new AtomicBoolean()); Path backup = Path.of(result.get("recovery_path").getAsString());
        assertFalse(Files.exists(instance)); assertEquals("isolated-save", Files.readString(backup.resolve("saves/World/level.dat")));
        assertEquals("shared-save", Files.readString(shared)); assertEquals("other", Files.readString(sibling));
    }

    /// IDs are local capabilities, never file paths, and cannot target another instance or content category.
    @Test void rejectsForgedAndCrossInstanceIds(@TempDir Path root) throws Exception {
        Files.writeString(Files.createDirectories(root.resolve("mods")).resolve("test.jar"), "mod");
        AiRemoval removal = new AiRemoval(); JsonArray items = removal.list(root, root, "A", "mod"); String id = items.get(0).getAsJsonObject().get("entry_id").getAsString();
        assertThrows(IOException.class, () -> removal.get("../../mods/test.jar"));
        assertThrows(IOException.class, () -> new AiRemoval().get(id));
        assertThrows(IOException.class, () -> removal.get(id, "mod", "B"));
        assertThrows(IOException.class, () -> removal.get(id, "shader", "A"));
        assertThrows(IOException.class, () -> removal.instance(root, root, "root"));
    }

    /// A changed file must be listed again; the previously observed identity cannot silently select new bytes.
    @Test void refusesStaleFile(@TempDir Path root) throws Exception {
        Path file = Files.writeString(Files.createDirectories(root.resolve("mods")).resolve("test.jar"), "original");
        AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = removal.get(removal.list(root, root, "A", "mod").get(0).getAsJsonObject().get("entry_id").getAsString());
        Files.writeString(file, "different-content"); assertThrows(IOException.class, () -> removal.remove(entry, new AtomicBoolean()));
        assertEquals("different-content", Files.readString(file)); assertFalse(Files.exists(root.resolve(".hmcl-ai-trash")));
    }

    /// A stopped operation never creates a backup or moves source files.
    @Test void respectsStopBeforeMove(@TempDir Path root) throws Exception {
        Path file = Files.writeString(Files.createDirectories(root.resolve("mods")).resolve("test.jar"), "original");
        AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = removal.get(removal.list(root, root, "A", "mod").get(0).getAsJsonObject().get("entry_id").getAsString());
        assertThrows(IOException.class, () -> removal.remove(entry, new AtomicBoolean(true))); assertTrue(Files.exists(file));
        assertFalse(Files.exists(root.resolve(".hmcl-ai-trash")));
    }

    /// Separate removals of the same name never overwrite an earlier recovery copy.
    @Test void neverOverwritesEarlierRecovery(@TempDir Path root) throws Exception {
        Path file = Files.createDirectories(root.resolve("mods")).resolve("test.jar"); List<Path> backups = new ArrayList<>();
        for (String text : List.of("first", "second")) {
            Files.writeString(file, text); AiRemoval removal = new AiRemoval();
            AiRemoval.Entry entry = removal.get(removal.list(root, root, "A", "mod").get(0).getAsJsonObject().get("entry_id").getAsString());
            backups.add(Path.of(removal.remove(entry, new AtomicBoolean()).get("recovery_path").getAsString()));
        }
        assertNotEquals(backups.get(0), backups.get(1)); assertEquals("first", Files.readString(backups.get(0))); assertEquals("second", Files.readString(backups.get(1)));
    }

    /// Unix link fixtures validate traversal controls without depending on Windows symlink privileges.
    @Test void rejectsLinkedTargetsAndLinkedContentDirectory() throws Exception {
        try (var fs = Jimfs.newFileSystem(Configuration.unix())) {
            Path root = Files.createDirectories(fs.getPath("/game")), outside = Files.createDirectories(fs.getPath("/outside"));
            Files.writeString(outside.resolve("external.jar"), "keep"); Path mods = Files.createDirectory(root.resolve("mods"));
            Files.createSymbolicLink(mods.resolve("linked.jar"), outside.resolve("external.jar"));
            assertEquals(0, new AiRemoval().list(root, root, "A", "mod").size());
            Files.createSymbolicLink(root.resolve("shaderpacks"), outside);
            assertThrows(IOException.class, () -> new AiRemoval().list(root, root, "A", "shader"));
            assertEquals("keep", Files.readString(outside.resolve("external.jar")));
        }
    }

    /// A recovery-folder junction or symlink cannot redirect a removal outside the repository.
    @Test void rejectsLinkedRecoveryDirectory() throws Exception {
        try (var fs = Jimfs.newFileSystem(Configuration.unix())) {
            Path root = Files.createDirectories(fs.getPath("/game")), outside = Files.createDirectories(fs.getPath("/outside"));
            Path file = Files.writeString(Files.createDirectory(root.resolve("mods")).resolve("test.jar"), "keep");
            AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = removal.get(removal.list(root, root, "A", "mod").get(0).getAsJsonObject().get("entry_id").getAsString());
            Files.createSymbolicLink(root.resolve(".hmcl-ai-trash"), outside);
            assertThrows(IOException.class, () -> removal.remove(entry, new AtomicBoolean())); assertEquals("keep", Files.readString(file));
            try (var files = Files.list(outside)) { assertEquals(0, files.count()); }
        }
    }

    /// Renaming the observed directory and substituting a link cannot redirect a previously issued local ID.
    @Test void rejectsDirectoryReplacementAfterListing() throws Exception {
        try (var fs = Jimfs.newFileSystem(Configuration.unix())) {
            Path root = Files.createDirectories(fs.getPath("/game")), outside = Files.createDirectories(fs.getPath("/outside"));
            Path mods = Files.createDirectory(root.resolve("mods")); Files.writeString(mods.resolve("test.jar"), "original"); Files.writeString(outside.resolve("test.jar"), "outside");
            AiRemoval removal = new AiRemoval(); AiRemoval.Entry entry = removal.get(removal.list(root, root, "A", "mod").get(0).getAsJsonObject().get("entry_id").getAsString());
            Files.move(mods, root.resolve("old-mods")); Files.createSymbolicLink(mods, outside);
            assertThrows(IOException.class, () -> removal.remove(entry, new AtomicBoolean())); assertEquals("outside", Files.readString(outside.resolve("test.jar")));
        }
    }

    /// Removal is classified as a real mutation and its schema accepts no filesystem path arguments.
    @Test void advertisesFiniteRemovalTools() {
        @Nullable JsonObject definition = null;
        for (JsonElement element : AiTools.schemas()) { JsonObject function = element.getAsJsonObject().getAsJsonObject("function"); if (function.get("name").getAsString().equals("remove_local_content")) definition = function; }
        assertNotNull(definition); assertEquals(Set.of("entry_id"), definition.getAsJsonObject("parameters").getAsJsonObject("properties").keySet());
        assertTrue(AiClient.isMutation("remove_local_content")); assertFalse(AiClient.isMutation("list_local_content"));
        assertTrue(AiClient.requestsAction("帮我删除 Sodium")); assertTrue(AiClient.requestsAction("please uninstall Sodium"));
        assertFalse(AiClient.requestsAction("怎么删除模组")); assertFalse(AiClient.requestsAction("don't delete Sodium"));
    }

    /// A canceled local confirmation cannot become a completed deletion receipt on continuation.
    @Test void cancellationIsNotRememberedAsSuccessfulRemoval() {
        AiTaskMemory memory = new AiTaskMemory(); memory.begin("删除实例 Test", new JsonObject());
        memory.record("remove_local_content", new JsonObject(), "无需更改：用户取消删除实例，文件保持原样。", true);
        JsonObject snapshot = memory.describe(true); assertEquals(0, snapshot.getAsJsonArray("successful_host_operations").size());
        assertEquals("unchanged", snapshot.getAsJsonArray("recent_host_operations").get(0).getAsJsonObject().get("status").getAsString());
    }

    /// Creates explicit host permission for tests without reading the user's saved preferences.
    private static AiConfig enabled() { AiConfig config = new AiConfig(); config.allowDeletion = true; return config; }
}
