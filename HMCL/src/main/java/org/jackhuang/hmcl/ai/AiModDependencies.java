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
import org.jackhuang.hmcl.util.versioning.VersionNumber;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;
import org.tomlj.Toml;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.Manifest;
import java.util.zip.*;

/// Inspects declarative mod metadata locally; neither mod classes nor downloaded instructions are executed.
@NotNullByDefault
final class AiModDependencies {
    /// Required mod identity and version constraint declared by a particular owner.
    @NotNullByDefault record Requirement(String owner, String id, String range, String format) { }
    /// One shared nested library, with filenames identifying its containers rather than unrelated top-level duplicates.
    @NotNullByDefault record SharedLibrary(String id, String selectedVersion, @Unmodifiable List<String> containers) { }
    /// One actual Fabric mod candidate; parent identifies which selected archive makes a nested candidate available.
    @NotNullByDefault private record FabricCandidate(String id, String version, @Unmodifiable Set<String> aliases,
                                                    @Unmodifiable List<Requirement> requirements, String origin, @Nullable String parent) { }
    /// Immutable inspection results, including selected embedded mods and unresolved declarations.
    @NotNullByDefault record Snapshot(@Unmodifiable Map<String, String> provided, @Unmodifiable List<Requirement> required,
                                     @Unmodifiable List<String> unrecognized, @Unmodifiable List<SharedLibrary> sharedEmbeddedLibraries) {
        /// Finds absent required mod IDs, without inferring them from filenames.
        @Unmodifiable List<Requirement> missing() { return required.stream().filter(r -> !provided.containsKey(r.id())).toList(); }

        /// Finds declared version mismatches without silently replacing an existing mod.
        @Unmodifiable List<Requirement> mismatched() { return required.stream().filter(r -> provided.containsKey(r.id()) && !matches(provided.get(r.id()), r.range(), r.format())).toList(); }
    }
    /// Built-in components are supplied by the chosen Minecraft loader, not downloadable mod projects.
    private static final @Unmodifiable Set<String> BUILTINS = Set.of("minecraft", "forge", "neoforge", "java", "fabricloader", "quilt_loader");

    /// Utility class.
    private AiModDependencies() { }

    /// Lists enabled JARs only; disabled mods and filesystem links are not treated as active mods.
    static @Unmodifiable List<Path> enabledJars(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (var paths = Files.list(directory)) {
            @Unmodifiable List<Path> result = paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).limit(1001).toList();
            if (result.size() > 1000) throw new IOException("模组数量超过自动检查限制。");
            return result;
        }
    }

    /// Rejects actual duplicate top-level mods while allowing Fabric Loader to select shared nested library candidates.
    static Snapshot scan(List<Path> files, String loader) throws IOException {
        if (loader.equals("fabric") || loader.equals("quilt")) return scanFabric(files);
        Map<String, String> provided = new LinkedHashMap<>();
        List<Requirement> requirements = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (Path path : files) {
            if (Files.size(path) > 512L * 1024 * 1024) throw new IOException("模组文件超过自动检查大小限制。");
            Map<String, String> perFile = new LinkedHashMap<>();
            try (InputStream input = Files.newInputStream(path)) { read(input, loader, perFile, requirements, 0, new long[]{0}); }
            if (perFile.isEmpty()) unknown.add(path.getFileName().toString());
            for (var entry : perFile.entrySet()) {
                if (provided.putIfAbsent(entry.getKey(), entry.getValue()) != null) throw new IOException("检测到重复模组 ID：" + entry.getKey() + "，请先在模组管理中处理旧文件。");
            }
        }
        return new Snapshot(Map.copyOf(provided), List.copyOf(requirements), List.copyOf(unknown), List.of());
    }

    /// Collects nested Fabric candidates with provenance instead of flattening every JAR into mandatory top-level mods.
    private static Snapshot scanFabric(List<Path> files) throws IOException {
        List<FabricCandidate> candidates = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (Path path : files) {
            if (Files.size(path) > 512L * 1024 * 1024) throw new IOException("模组文件超过自动检查大小限制。");
            int before = candidates.size();
            try (InputStream input = Files.newInputStream(path)) {
                readFabric(input, path.getFileName().toString(), null, candidates, 0, new long[]{0});
            }
            if (candidates.size() == before) unknown.add(path.getFileName().toString());
        }
        Map<String, FabricCandidate> roots = new LinkedHashMap<>();
        for (FabricCandidate candidate : candidates) {
            if (candidate.parent() != null) continue;
            @Nullable FabricCandidate existing = roots.putIfAbsent(candidate.id(), candidate);
            if (existing != null) throw new IOException("检测到真正重复的顶层模组 ID：" + candidate.id() + "，文件：" + existing.origin() + "；" + candidate.origin() + "。请在模组管理中处理重复文件；内嵌库不属于此类重复。");
        }
        Map<String, FabricCandidate> selected = new LinkedHashMap<>(roots);
        for (int iteration = 0; iteration < 64; iteration++) {
            Set<String> activeOrigins = new HashSet<>();
            selected.values().forEach(candidate -> activeOrigins.add(candidate.origin()));
            @Unmodifiable List<Requirement> required = selected.values().stream().flatMap(candidate -> candidate.requirements().stream()).toList();
            Map<String, List<FabricCandidate>> available = new LinkedHashMap<>();
            for (FabricCandidate candidate : candidates) {
                if (candidate.parent() != null && activeOrigins.contains(candidate.parent()) && !roots.containsKey(candidate.id()))
                    available.computeIfAbsent(candidate.id(), ignored -> new ArrayList<>()).add(candidate);
            }
            Map<String, FabricCandidate> next = new LinkedHashMap<>(roots);
            for (var entry : available.entrySet()) {
                entry.getValue().sort((left, right) -> compareFabric(right.version(), left.version()));
                FabricCandidate choice = entry.getValue().stream().filter(candidate -> required.stream()
                        .filter(requirement -> requirement.id().equals(candidate.id()) || candidate.aliases().contains(requirement.id()))
                        .allMatch(requirement -> matches(candidate.version(), requirement.range(), requirement.format())))
                        .findFirst().orElse(entry.getValue().get(0));
                next.put(entry.getKey(), choice);
            }
            if (next.equals(selected)) return fabricSnapshot(next, candidates, unknown);
            selected = next;
        }
        throw new IOException("内嵌依赖候选未能完成有限静态解析；这不代表安装了重复 Fabric API。请使用 Fabric Loader 的实际报错继续定位，不要删除正常内嵌库。");
    }

    /// Returns requirements from selected candidates only, excluding obsolete nested variants and their dependencies.
    private static Snapshot fabricSnapshot(Map<String, FabricCandidate> selected, List<FabricCandidate> candidates, List<String> unknown) throws IOException {
        Map<String, String> provided = new LinkedHashMap<>();
        Map<String, String> origins = new HashMap<>();
        List<Requirement> requirements = new ArrayList<>();
        List<SharedLibrary> shared = new ArrayList<>();
        for (FabricCandidate candidate : selected.values()) {
            Set<String> identifiers = new LinkedHashSet<>(candidate.aliases()); identifiers.add(candidate.id());
            for (String id : identifiers) {
                @Nullable String previous = origins.putIfAbsent(id, candidate.origin());
                if (previous != null) throw new IOException("选中模组存在 ID/别名冲突：" + id + "，来源：" + previous + "；" + candidate.origin() + "。这不是相同内嵌库的多份副本。");
                provided.put(id, candidate.version());
            }
            requirements.addAll(candidate.requirements());
            @Unmodifiable List<String> containers = candidates.stream().filter(other -> other.id().equals(candidate.id()) && other.parent() != null)
                    .map(FabricCandidate::origin).distinct().toList();
            if (!containers.isEmpty() && (containers.size() > 1 || candidate.parent() == null)) shared.add(new SharedLibrary(candidate.id(), candidate.version(), containers));
        }
        return new Snapshot(Map.copyOf(provided), List.copyOf(requirements), List.copyOf(unknown), List.copyOf(shared));
    }

    /// Parses one Fabric archive and the exact nested JAR paths declared by its metadata without executing mod code.
    private static void readFabric(InputStream input, String origin, @Nullable String parent, List<FabricCandidate> candidates, int depth, long[] nestedBytes) throws IOException {
        if (depth > 4 || candidates.size() > 4096) throw new IOException("嵌套模组数量或层数超过检查限制。");
        Map<String, byte[]> entries = metadataEntries(input, nestedBytes);
        if (!entries.containsKey("fabric.mod.json")) return;
        JsonObject json = object(entries.get("fabric.mod.json"));
        String id = json.get("id").getAsString(), version = json.get("version").getAsString();
        if (id.isBlank() || version.isBlank() || id.length() > 100 || version.length() > 255) throw new IOException("Fabric 模组 ID 或版本元数据无效。");
        Set<String> aliases = new LinkedHashSet<>();
        if (json.has("provides")) for (JsonElement alias : json.getAsJsonArray("provides")) aliases.add(alias.getAsString());
        List<Requirement> requirements = new ArrayList<>();
        if (json.has("depends")) {
            for (var dependency : json.getAsJsonObject("depends").entrySet()) {
                if (!BUILTINS.contains(dependency.getKey())) requirements.add(new Requirement(id, dependency.getKey(), dependency.getValue().isJsonArray() ? dependency.getValue().toString() : dependency.getValue().getAsString(), "fabric"));
            }
        }
        candidates.add(new FabricCandidate(id, version, Set.copyOf(aliases), List.copyOf(requirements), origin, parent));
        if (json.has("jars")) {
            for (JsonElement entry : json.getAsJsonArray("jars")) {
                String nested = entry.getAsJsonObject().get("file").getAsString();
                if (!entries.containsKey(nested)) throw new IOException("Fabric 声明的内嵌模组缺失或超过检查限制。");
                readFabric(new ByteArrayInputStream(entries.get(nested)), origin + "!/" + nested, origin, candidates, depth + 1, nestedBytes);
            }
        }
    }

    /// Compares Fabric semantic versions using its own API, including empty prereleases and ignored build metadata.
    private static int compareFabric(String left, String right) {
        try { return Version.parse(left).compareTo(Version.parse(right)); }
        catch (VersionParsingException e) { throw new IllegalArgumentException("Fabric 模组版本无效。", e); }
    }

    /// Reads small metadata entries and bounded nested JARs without extracting anything to the filesystem.
    private static void read(InputStream input, String loader, Map<String, String> provided, List<Requirement> requirements, int depth, long[] nestedBytes) throws IOException {
        if (depth > 4) throw new IOException("嵌套模组层数超过检查限制。");
        Map<String, byte[]> entries = metadataEntries(input, nestedBytes);
        Set<String> embedded = new LinkedHashSet<>();
        if (loader.equals("forge") || loader.equals("neoforge")) {
            String key = loader.equals("neoforge") && entries.containsKey("META-INF/neoforge.mods.toml") ? "META-INF/neoforge.mods.toml" : "META-INF/mods.toml";
            if (entries.containsKey(key)) forge(new String(entries.get(key), StandardCharsets.UTF_8), entries.get("META-INF/MANIFEST.MF"), provided, requirements);
            if (entries.containsKey("META-INF/jarjar/metadata.json")) {
                JsonObject json = object(entries.get("META-INF/jarjar/metadata.json"));
                if (json.has("jars")) for (JsonElement jar : json.getAsJsonArray("jars")) embedded.add(jar.getAsJsonObject().get("path").getAsString());
            }
        }
        for (String path : embedded) {
            if (!entries.containsKey(path)) throw new IOException("内嵌模组缺失或路径不受支持，无法完成依赖检查。");
            read(new ByteArrayInputStream(entries.get(path)), loader, provided, requirements, depth + 1, nestedBytes);
        }
    }

    /// Reads bounded metadata and nested archives; undeclared nested JARs are never selected or executed.
    private static Map<String, byte[]> metadataEntries(InputStream input, long[] nestedBytes) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(input)) {
            int count = 0;
            for (@Nullable ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                if (++count > 100000) throw new IOException("模组压缩条目过多。");
                String name = entry.getName();
                boolean nested = name.endsWith(".jar");
                if (!nested && !Set.of("META-INF/mods.toml", "META-INF/neoforge.mods.toml", "META-INF/MANIFEST.MF", "fabric.mod.json", "META-INF/jarjar/metadata.json").contains(name)) continue;
                int limit = nested ? 16 * 1024 * 1024 : 1024 * 1024;
                byte[] bytes = zip.readNBytes(limit + 1);
                if (bytes.length > limit || entries.putIfAbsent(name, bytes) != null) throw new IOException("模组元数据过大或重复。");
                if (nested && (nestedBytes[0] += bytes.length) > 64L * 1024 * 1024) throw new IOException("内嵌模组总大小超过检查限制。");
            }
        }
        return entries;
    }

    /// Parses Forge and NeoForge mandatory client dependencies and actual mod IDs.
    private static void forge(String text, byte @Nullable [] manifestBytes, Map<String, String> provided, List<Requirement> requirements) throws IOException {
        var parsed = Toml.parse(text);
        if (parsed.hasErrors()) throw new IOException("模组的 TOML 元数据无效，未继续自动安装。");
        JsonObject json = JsonParser.parseString(parsed.toJson()).getAsJsonObject();
        String manifestVersion = "";
        if (manifestBytes != null) {
            @Nullable String version = new Manifest(new ByteArrayInputStream(manifestBytes)).getMainAttributes().getValue("Implementation-Version");
            if (version != null) manifestVersion = version;
        }
        if (!json.has("mods")) return;
        for (JsonElement element : json.getAsJsonArray("mods")) {
            JsonObject mod = element.getAsJsonObject();
            String id = mod.get("modId").getAsString();
            provided.put(id, mod.get("version").getAsString().replace("${file.jarVersion}", manifestVersion));
        }
        if (!json.has("dependencies")) return;
        for (var owner : json.getAsJsonObject("dependencies").entrySet()) {
            for (JsonElement element : owner.getValue().getAsJsonArray()) {
                JsonObject dependency = element.getAsJsonObject();
                boolean mandatory = dependency.has("mandatory") && dependency.get("mandatory").getAsBoolean() || dependency.has("type") && dependency.get("type").getAsString().equals("required");
                String id = dependency.get("modId").getAsString();
                if (!mandatory || BUILTINS.contains(id) || dependency.has("side") && dependency.get("side").getAsString().equalsIgnoreCase("SERVER")) continue;
                requirements.add(new Requirement(owner.getKey(), id, dependency.has("versionRange") ? dependency.get("versionRange").getAsString() : "*", "forge"));
            }
        }
    }

    /// Parses bounded UTF-8 JSON metadata, reporting malformed data as an installation failure.
    private static JsonObject object(byte[] bytes) throws IOException {
        try { return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject(); }
        catch (RuntimeException e) { throw new IOException("模组 JSON 元数据无效。", e); }
    }

    /// Checks Maven intervals or common Fabric predicates; unsupported syntax fails closed.
    static boolean matches(String version, String range, String format) {
        if (range.isBlank() || range.equals("*") || range.equals("any")) return true;
        if (version.isBlank() || version.contains("${")) return false;
        if (format.equals("forge")) {
            if (!range.startsWith("[") && !range.startsWith("(")) return VersionNumber.compare(version, range) >= 0;
            var intervals = java.util.regex.Pattern.compile("([\\[(])([^\\]()]*)[\\])]").matcher(range);
            int end = 0; boolean matched = false;
            while (intervals.find()) {
                if (!range.substring(end, intervals.start()).replace(",", "").isBlank()) return false;
                String[] bounds = intervals.group(2).split(",", -1);
                if (bounds.length == 1) matched |= intervals.group(1).equals("[") && VersionNumber.compare(version, bounds[0].strip()) == 0;
                else if (bounds.length == 2) {
                    String low = bounds[0].strip(), high = bounds[1].strip();
                    boolean lower = low.isEmpty() || (intervals.group(1).equals("[") ? VersionNumber.compare(version, low) >= 0 : VersionNumber.compare(version, low) > 0);
                    boolean upper = high.isEmpty() || (range.charAt(intervals.end() - 1) == ']' ? VersionNumber.compare(version, high) <= 0 : VersionNumber.compare(version, high) < 0);
                    matched |= lower && upper;
                } else return false;
                end = intervals.end();
            }
            return end == range.length() && matched;
        }
        if (range.startsWith("[")) {
            try { for (JsonElement alternative : JsonParser.parseString(range).getAsJsonArray()) if (matches(version, alternative.getAsString(), format)) return true; }
            catch (RuntimeException ignored) { return false; }
            return false;
        }
        try { return VersionPredicate.parse(range).test(Version.parse(version)); }
        catch (VersionParsingException e) { return false; }
    }

    /// Exposes actionable, path-free findings even when sharing full logs is disabled.
    static JsonObject describe(Snapshot snapshot) {
        JsonObject result = new JsonObject();
        result.add("missing_required_dependencies", new Gson().toJsonTree(snapshot.missing()));
        result.add("dependency_version_mismatches", new Gson().toJsonTree(snapshot.mismatched()));
        result.add("unrecognized_mod_files", new Gson().toJsonTree(snapshot.unrecognized()));
        result.add("shared_embedded_libraries", new Gson().toJsonTree(snapshot.sharedEmbeddedLibraries()));
        result.addProperty("embedded_library_notice", "多个模组可合法内嵌相同Fabric组件；这些副本由加载器选择，不等于重复安装顶层Fabric API，不能据此要求删除模组。静态检查不能替代加载器的完整解析和实际启动。");
        result.addProperty("scope", "当前启用模组的声明式元数据；禁用文件不参与检查；不执行模组代码。未知格式无法证明不存在其他依赖问题。");
        return result;
    }
}
