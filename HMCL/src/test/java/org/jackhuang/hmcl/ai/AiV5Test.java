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
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

/// Regressions for legitimate Fabric nested duplicates, selected candidate dependencies and Fabric version predicates.
@NotNullByDefault
final class AiV5Test {
    /// Isolated metadata-only mod archives.
    @TempDir Path temporary;

    /// Reproduces Fabric API, Iris and Sodium bundling the same API component alongside missing MaLiLib.
    @Test void allowsTheUsersSharedFabricApiBase() throws Exception {
        byte[] base = mod("fabric-api-base", "0.4.42+6573ed8c19", Map.of(), Map.of());
        Path api = write("fabric-api.jar", mod("fabric-api", "0.116.17+1.21.1", Map.of(), Map.of("META-INF/jars/base.jar", base)));
        Path iris = write("iris.jar", mod("iris", "1.8.14-beta.1", Map.of(), Map.of("META-INF/jars/base.jar", base)));
        Path sodium = write("sodium.jar", mod("sodium", "0.8.13", Map.of("fabric-api-base", "*"), Map.of("META-INF/jars/base.jar", base)));
        Path tweakeroo = write("tweakeroo.jar", mod("tweakeroo", "0.21.61", Map.of("malilib", ">=0.21.9-"), Map.of()));
        var checked = AiModDependencies.scan(List.of(api, iris, sodium, tweakeroo), "fabric");
        assertEquals("0.4.42+6573ed8c19", checked.provided().get("fabric-api-base"));
        assertEquals(List.of("malilib"), checked.missing().stream().map(AiModDependencies.Requirement::id).toList());
        assertTrue(checked.mismatched().isEmpty());
        assertEquals(3, checked.sharedEmbeddedLibraries().get(0).containers().size());
        assertTrue(AiModDependencies.describe(checked).has("shared_embedded_libraries"));
    }

    /// Real top-level duplicates must still fail even if they have the same version and bytes.
    @Test void rejectsTrueTopLevelDuplicatesWithFileNames() throws Exception {
        byte[] bytes = mod("fabric-api", "0.116.17", Map.of(), Map.of());
        Path first = write("FabricApi.jar", bytes), second = write("FabricApi-copy.jar", bytes);
        IOException error = assertThrows(IOException.class, () -> AiModDependencies.scan(List.of(first, second), "fabric"));
        assertTrue(error.getMessage().contains("顶层"));
        assertTrue(error.getMessage().contains("FabricApi.jar"));
        assertTrue(error.getMessage().contains("FabricApi-copy.jar"));
    }

    /// Distinct top-level versions of the same mod remain a genuine collision.
    @Test void rejectsDifferentTopLevelVersions() throws Exception {
        Path first = write("Mod-v1.jar", mod("same", "1", Map.of(), Map.of()));
        Path second = write("Mod-v2.jar", mod("same", "2", Map.of(), Map.of()));
        assertThrows(IOException.class, () -> AiModDependencies.scan(List.of(first, second), "fabric"));
    }

    /// A direct library is mandatory and can satisfy requirements instead of its nested copies.
    @Test void permitsRootLibraryAlongsideNestedCopy() throws Exception {
        byte[] library = mod("library", "2.1+root", Map.of(), Map.of());
        Path direct = write("library.jar", library);
        Path owner = write("owner.jar", mod("owner", "1", Map.of("library", ">=2"), Map.of("META-INF/jars/library.jar", library)));
        var checked = AiModDependencies.scan(List.of(direct, owner), "fabric");
        assertTrue(checked.missing().isEmpty()); assertTrue(checked.mismatched().isEmpty());
        assertEquals("2.1+root", checked.provided().get("library"));
    }

    /// Only a version satisfying all active requirements is chosen; inactive variants' requirements do not leak.
    @Test void selectsCompatibleNestedVariantAndDiscardsInactiveRequirements() throws Exception {
        Path owner = write("owner.jar", mod("owner", "1", Map.of("library", ">=1 <2"), Map.of("META-INF/jars/library.jar", mod("library", "1.5", Map.of(), Map.of()))));
        Path other = write("other.jar", mod("other", "1", Map.of(), Map.of("META-INF/jars/new-library.jar", mod("library", "2.0", Map.of("unneeded", "*"), Map.of()))));
        var checked = AiModDependencies.scan(List.of(owner, other), "fabric");
        assertEquals("1.5", checked.provided().get("library"));
        assertTrue(checked.missing().isEmpty()); assertTrue(checked.mismatched().isEmpty());
        assertEquals("1.5", AiModDependencies.scan(List.of(other, owner), "fabric").provided().get("library"));
    }

    /// Dependencies reachable exclusively through an unselected parent archive remain inactive.
    @Test void excludesChildrenOfInactiveNestedParents() throws Exception {
        byte[] old = mod("library", "1.5", Map.of(), Map.of());
        byte[] newer = mod("library", "2.0", Map.of(), Map.of("META-INF/jars/unselected-child.jar", mod("child", "1", Map.of("missing", "*"), Map.of())));
        Path owner = write("owner.jar", mod("owner", "1", Map.of("library", "<2"), Map.of("META-INF/jars/old.jar", old, "META-INF/jars/new.jar", newer)));
        var checked = AiModDependencies.scan(List.of(owner), "fabric");
        assertEquals("1.5", checked.provided().get("library"));
        assertFalse(checked.provided().containsKey("child")); assertTrue(checked.missing().isEmpty());
    }

    /// A root version that fails another mod's constraint remains a mismatch rather than a duplicate-file error.
    @Test void retainsRootRequirementFailures() throws Exception {
        Path root = write("library.jar", mod("library", "1.0", Map.of(), Map.of()));
        Path owner = write("owner.jar", mod("owner", "1", Map.of("library", ">=2"), Map.of("META-INF/jars/new.jar", mod("library", "2.0", Map.of(), Map.of()))));
        var checked = AiModDependencies.scan(List.of(root, owner), "fabric");
        assertEquals("1.0", checked.provided().get("library"));
        assertEquals("library", checked.mismatched().get(0).id());
    }

    /// The exact reported empty-prerelease lower bound accepts the release but rejects the preceding version.
    @Test void handlesMalilibEmptyPrereleaseBound() {
        assertTrue(AiModDependencies.matches("0.21.9", ">=0.21.9-", "fabric"));
        assertTrue(AiModDependencies.matches("0.21.10", ">=0.21.9-", "fabric"));
        assertTrue(AiModDependencies.matches("0.21.9-beta.1", ">=0.21.9-", "fabric"));
        assertFalse(AiModDependencies.matches("0.21.8", ">=0.21.9-", "fabric"));
    }

    /// Fabric's build metadata does not affect equality or range checks.
    @Test void ignoresFabricBuildMetadataForComparison() {
        assertTrue(AiModDependencies.matches("0.4.42+6573ed8c19", "0.4.42+different", "fabric"));
        assertTrue(AiModDependencies.matches("0.4.42+6573ed8c19", ">=0.4.42", "fabric"));
    }

    /// Common Fabric predicates are evaluated by the actual loader version API.
    @Test void supportsCaretTildeWildcardAndAlternatives() {
        assertTrue(AiModDependencies.matches("1.5.0", "^1.2", "fabric"));
        assertFalse(AiModDependencies.matches("2.0.0", "^1.2", "fabric"));
        assertTrue(AiModDependencies.matches("1.2.7", "~1.2", "fabric"));
        assertFalse(AiModDependencies.matches("1.3.0", "~1.2", "fabric"));
        assertTrue(AiModDependencies.matches("0.8.13", "0.8.x", "fabric"));
        assertFalse(AiModDependencies.matches("0.9.0", "0.8.x", "fabric"));
        assertTrue(AiModDependencies.matches("0.21.10", "[\">=0.21.9-\",\"0.20.x\"]", "fabric"));
    }

    /// MaLiLib repairs the original missing requirement without altering any shared nested copies.
    @Test void addingMalilibResolvesTheUsersFailure() throws Exception {
        byte[] base = mod("fabric-api-base", "0.4.42+6573ed8c19", Map.of(), Map.of());
        Path api = write("fabric-api.jar", mod("fabric-api", "0.116.17", Map.of(), Map.of("META-INF/jars/base.jar", base)));
        Path sodium = write("sodium.jar", mod("sodium", "0.8.13", Map.of(), Map.of("META-INF/jars/base.jar", base)));
        Path owner = write("tweakeroo.jar", mod("tweakeroo", "0.21.61", Map.of("malilib", ">=0.21.9-"), Map.of()));
        Path library = write("malilib.jar", mod("malilib", "0.21.10", Map.of(), Map.of()));
        var checked = AiModDependencies.scan(List.of(api, sodium, owner, library), "fabric");
        assertTrue(checked.missing().isEmpty()); assertTrue(checked.mismatched().isEmpty());
    }

    /// Nested paths are read exactly as declared, including valid paths outside META-INF/jars.
    @Test void readsCustomDeclaredNestedPath() throws Exception {
        Path owner = write("owner.jar", mod("owner", "1", Map.of("library", "*"), Map.of("bundled/library.jar", mod("library", "1", Map.of(), Map.of()))));
        assertTrue(AiModDependencies.scan(List.of(owner), "fabric").missing().isEmpty());
    }

    /// Creates a small Fabric JAR with declared nested archives and no executable bytecode.
    private static byte[] mod(String id, String version, Map<String, String> depends, Map<String, byte[]> nested) throws IOException {
        JsonObject json = new JsonObject(); json.addProperty("schemaVersion", 1); json.addProperty("id", id); json.addProperty("version", version);
        json.add("depends", new Gson().toJsonTree(depends));
        JsonArray jars = new JsonArray();
        for (String path : nested.keySet()) { JsonObject entry = new JsonObject(); entry.addProperty("file", path); jars.add(entry); }
        json.add("jars", jars);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json")); zip.write(json.toString().getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
            for (var entry : nested.entrySet()) { zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry(); }
        }
        return output.toByteArray();
    }

    /// Writes an isolated enabled mod fixture.
    private Path write(String name, byte[] bytes) throws IOException { return Files.write(temporary.resolve(name), bytes); }
}
