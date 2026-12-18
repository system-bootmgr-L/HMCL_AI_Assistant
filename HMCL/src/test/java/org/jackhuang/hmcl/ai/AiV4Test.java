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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

/// Dependency failures, CurseForge source identity, compatible downloads and checksum boundaries.
@NotNullByDefault
final class AiV4Test {
    /// Isolated declarative mod fixtures, never actual game files.
    @TempDir Path temporary;

    /// Reproduces Tweakerge's real mandatory MaFgLib declaration independently of platform metadata.
    @Test void detectsMissingMafglibFromForgeJar() throws Exception {
        Path jar = forge("Tweakerge.jar", "tweakerge", "0.1.5", "mafglib", "*", true);
        var snapshot = AiModDependencies.scan(List.of(jar), "forge");
        assertEquals(1, snapshot.missing().size());
        assertEquals("mafglib", snapshot.missing().get(0).id());
        assertEquals("tweakerge", snapshot.missing().get(0).owner());
        assertTrue(AiModDependencies.describe(snapshot).toString().contains("mafglib"));
    }

    /// Adding a JAR declaring the required ID resolves the exact original failure.
    @Test void verifiesMafglibActuallyProvidesTheRequiredId() throws Exception {
        Path owner = forge("Tweakerge.jar", "tweakerge", "0.1.5", "mafglib", "[0.1.10,0.2)", true);
        Path library = forge("AnyFileName.jar", "mafglib", "0.1.14", "minecraft", "*", true);
        var checked = AiModDependencies.scan(List.of(owner, library), "forge");
        assertTrue(checked.missing().isEmpty()); assertTrue(checked.mismatched().isEmpty());
        Path wrong = forge("MaFgLib.jar", "unrelated", "0.1.14", "minecraft", "*", true);
        assertEquals("mafglib", AiModDependencies.scan(List.of(owner, wrong), "forge").missing().get(0).id());
    }

    /// Existing but incompatible versions must not be reported as a successful dependency repair.
    @Test void reportsWrongDependencyVersion() throws Exception {
        Path owner = forge("Owner.jar", "owner", "1", "library", "[2,3)", true);
        Path library = forge("Library.jar", "library", "1.5", "minecraft", "*", true);
        var checked = AiModDependencies.scan(List.of(owner, library), "forge");
        assertTrue(checked.missing().isEmpty()); assertEquals(1, checked.mismatched().size());
    }

    /// Disabled mods and optional or server-only dependencies are not repaired as current client requirements.
    @Test void excludesDisabledAndOptionalDependencies() throws Exception {
        forge("Disabled.jar.disabled", "disabled", "1", "missing", "*", true);
        Path optional = forge("Optional.jar", "optional", "1", "missing", "*", false);
        assertEquals(List.of(optional), AiModDependencies.enabledJars(temporary));
        assertTrue(AiModDependencies.scan(AiModDependencies.enabledJars(temporary), "forge").missing().isEmpty());
    }

    /// Mod ID collisions are rejected even if one file came from each download platform.
    @Test void rejectsDuplicateModIds() throws Exception {
        Path first = forge("FromModrinth.jar", "same", "1", "minecraft", "*", true);
        Path second = forge("FromCurseForge.jar", "same", "2", "minecraft", "*", true);
        assertThrows(IOException.class, () -> AiModDependencies.scan(List.of(first, second), "forge"));
    }

    /// Embedded libraries satisfy requirements and are not redundantly downloaded as a second top-level mod.
    @Test void recognizesDeclaredEmbeddedLibraries() throws Exception {
        Path nested = forge("Nested.jar", "library", "2", "minecraft", "*", true);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/mods.toml", metadata("owner", "1", "library", "[2,3)", true).getBytes(StandardCharsets.UTF_8));
        entries.put("META-INF/jarjar/metadata.json", "{\"jars\":[{\"path\":\"META-INF/jarjar/library.jar\"}]}".getBytes(StandardCharsets.UTF_8));
        entries.put("META-INF/jarjar/library.jar", Files.readAllBytes(nested));
        Path owner = zip("Owner.jar", entries);
        assertTrue(AiModDependencies.scan(List.of(owner), "forge").missing().isEmpty());
    }

    /// Fabric dependency alternatives and provided aliases are checked using actual metadata.
    @Test void checksFabricDependenciesAndAliases() throws Exception {
        Path owner = zip("FabricOwner.jar", Map.of("fabric.mod.json", "{\"id\":\"owner\",\"version\":\"1\",\"depends\":{\"library\":[\">=2 <3\",\"4.*\"]}}".getBytes(StandardCharsets.UTF_8)));
        Path library = zip("FabricLibrary.jar", Map.of("fabric.mod.json", "{\"id\":\"real_library\",\"provides\":[\"library\"],\"version\":\"2.1\"}".getBytes(StandardCharsets.UTF_8)));
        assertTrue(AiModDependencies.scan(List.of(owner, library), "fabric").mismatched().isEmpty());
        assertTrue(AiModDependencies.scan(List.of(owner, library), "fabric").missing().isEmpty());
    }

    /// Open and closed Maven interval endpoints are significant, and unknown predicates fail closed.
    @Test void checksVersionRanges() {
        assertTrue(AiModDependencies.matches("0.1.14", "[0.1.10,0.2)", "forge"));
        assertFalse(AiModDependencies.matches("0.2", "[0.1.10,0.2)", "forge"));
        assertTrue(AiModDependencies.matches("1", "(,1],[2,)", "forge"));
        assertFalse(AiModDependencies.matches("1.5", "(,1],[2,)", "forge"));
        assertTrue(AiModDependencies.matches("2.1", ">=2 <3", "fabric"));
        assertFalse(AiModDependencies.matches("3", ">=2 <3", "fabric"));
        assertFalse(AiModDependencies.matches("3", "unknown syntax", "fabric"));
    }

    /// The supplied crash pattern identifies both the missing library and the game JVM, rather than launcher JVM.
    @Test void extractsSpecificCrashEvidence() {
        JsonObject found = AiTools.crashEvidence("Failure message: Mod tweakerge requires mafglib any\n\t\tCurrently, mafglib is not installed\n\tJava Version: 17.0.12, Oracle Corporation");
        assertEquals("mafglib", found.getAsJsonArray("missing_dependencies").get(0).getAsJsonObject().get("required_mod_id").getAsString());
        assertEquals("17.0.12", found.get("game_java_at_crash").getAsString());
        assertFalse(found.toString().contains("Oracle"));
    }

    /// Official project links resolve exactly and cannot be redirected to another host or arbitrary local path.
    @Test void validatesCurseForgeReferences() throws Exception {
        assertEquals("the-twilight-forest", AiCurseForge.reference("https://www.curseforge.com/minecraft/mc-mods/the-twilight-forest"));
        assertEquals("227639", AiCurseForge.reference("cf-227639"));
        for (String bad : List.of("https://curseforge.com.evil.test/minecraft/mc-mods/test", "https://user@curseforge.com/minecraft/mc-mods/test", "https://curseforge.com:444/minecraft/mc-mods/test", "file:///C:/test")) assertThrows(IOException.class, () -> AiCurseForge.reference(bad));
    }

    /// Twilight Forest addons and unofficial ports cannot replace the official project returned for an exact link.
    @Test void resolvesOnlyExactCurseForgeIdentity() throws Exception {
        AiCurseForge resolver = new AiCurseForge(path -> {
            assertTrue(path.contains("slug=the-twilight-forest"));
            return JsonParser.parseString("{\"data\":[{\"id\":1,\"gameId\":432,\"classId\":6,\"name\":\"The Twilight Forest Unofficial\",\"slug\":\"twilight-unofficial\",\"links\":{\"websiteUrl\":\"https://www.curseforge.com/minecraft/mc-mods/twilight-unofficial\"}},{\"id\":227639,\"gameId\":432,\"classId\":6,\"name\":\"The Twilight Forest\",\"slug\":\"the-twilight-forest\",\"links\":{\"websiteUrl\":\"https://www.curseforge.com/minecraft/mc-mods/the-twilight-forest\"}}]}");
        });
        JsonObject result = resolver.search("https://www.curseforge.com/minecraft/mc-mods/the-twilight-forest", "mod");
        assertTrue(result.get("may_install").getAsBoolean());
        assertEquals("cf-227639", result.getAsJsonArray("projects").get(0).getAsJsonObject().get("project_id").getAsString());
    }

    /// Required and incompatible CurseForge dependencies retain their semantics and SHA-1 metadata.
    @Test void convertsCurseForgeFileWithoutLosingDependencies() throws Exception {
        JsonObject file = file();
        JsonObject converted = AiCurseForge.version(file, "mod");
        assertEquals("cf-227639", converted.get("project_id").getAsString());
        assertEquals(2, converted.getAsJsonArray("dependencies").size());
        assertEquals("required", converted.getAsJsonArray("dependencies").get(0).getAsJsonObject().get("dependency_type").getAsString());
        assertEquals("incompatible", converted.getAsJsonArray("dependencies").get(1).getAsJsonObject().get("dependency_type").getAsString());
        assertEquals("a".repeat(40), converted.getAsJsonArray("files").get(0).getAsJsonObject().getAsJsonObject("hashes").get("sha1").getAsString());
        file.getAsJsonArray("hashes").get(0).getAsJsonObject().addProperty("algo", 2);
        assertThrows(IOException.class, () -> AiCurseForge.version(file, "mod"));
    }

    /// A list response is rechecked for exact Minecraft and loader compatibility before selecting a file.
    @Test void filtersWrongLoaderAndVersionAndRespectsDownloadOptOut() throws Exception {
        JsonObject correct = file();
        JsonObject wrong = correct.deepCopy(); wrong.add("gameVersions", JsonParser.parseString("[\"1.21.1\",\"Fabric\"]"));
        AiCurseForge resolver = new AiCurseForge(path -> path.contains("/files") ? JsonParser.parseString("{\"data\":[" + wrong + "," + correct + "]}") : JsonParser.parseString("{\"data\":{\"gameId\":432,\"classId\":6,\"allowModDistribution\":true}}"));
        assertEquals("cf-5468648", resolver.select("cf-227639", "mod", "1.20.1", "forge").get("id").getAsString());
        correct.add("downloadUrl", JsonNull.INSTANCE);
        assertThrows(IOException.class, () -> resolver.select("cf-227639", "mod", "1.20.1", "forge"));
        AiCurseForge denied = new AiCurseForge(path -> JsonParser.parseString("{\"data\":{\"gameId\":432,\"classId\":6,\"allowModDistribution\":false}}"));
        assertThrows(IOException.class, () -> denied.select("cf-227639", "mod", "1.20.1", "forge"));
    }

    /// Each platform's CDN allowlist also applies to redirects, preventing cross-platform or local downloads.
    @Test void restrictsPlatformDownloadHosts() throws Exception {
        AiHttp.validateDownload(URI.create("https://edge.forgecdn.net/files/1/test.jar"), true);
        AiHttp.validateDownload(URI.create("https://mediafilez.forgecdn.net/files/1/test.jar"), true);
        AiHttp.validateDownload(URI.create("https://cdn.modrinth.com/data/1/test.jar"), false);
        for (String bad : List.of("https://evil.test/test.jar", "http://edge.forgecdn.net/test.jar", "https://user@edge.forgecdn.net/test.jar", "https://edge.forgecdn.net:443/test.jar", "https://cdn.modrinth.com/test.jar")) assertThrows(IOException.class, () -> AiHttp.validateDownload(URI.create(bad), true));
        assertTrue(AiClient.isMutation("repair_missing_dependencies"));
    }

    /// Produces a representative CurseForge response without making a network request.
    private static JsonObject file() {
        return JsonParser.parseString("{\"id\":5468648,\"modId\":227639,\"isAvailable\":true,\"releaseType\":1,\"displayName\":\"Twilight Forest\",\"fileName\":\"twilightforest.jar\",\"fileLength\":100,\"downloadUrl\":\"https://edge.forgecdn.net/files/1/test.jar\",\"hashes\":[{\"algo\":1,\"value\":\"" + "a".repeat(40) + "\"}],\"gameVersions\":[\"1.20.1\",\"Forge\"],\"dependencies\":[{\"modId\":10,\"relationType\":3},{\"modId\":11,\"relationType\":5},{\"modId\":12,\"relationType\":2}]}").getAsJsonObject();
    }

    /// Builds a declarative Forge fixture.
    private Path forge(String filename, String id, String version, String dependency, String range, boolean mandatory) throws IOException { return zip(filename, Map.of("META-INF/mods.toml", metadata(id, version, dependency, range, mandatory).getBytes(StandardCharsets.UTF_8))); }

    /// Creates Forge metadata with one explicit dependency.
    private static String metadata(String id, String version, String dependency, String range, boolean mandatory) { return "modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"MIT\"\n[[mods]]\nmodId=\"" + id + "\"\nversion=\"" + version + "\"\n[[dependencies." + id + "]]\nmodId=\"" + dependency + "\"\nmandatory=" + mandatory + "\nversionRange=\"" + range + "\"\nside=\"CLIENT\"\n"; }

    /// Writes a small ZIP fixture with no executable classes.
    private Path zip(String filename, Map<String, byte[]> entries) throws IOException {
        Path path = temporary.resolve(filename);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) { for (var entry : entries.entrySet()) { zip.putNextEntry(new ZipEntry(entry.getKey())); zip.write(entry.getValue()); zip.closeEntry(); } }
        return path;
    }
}
