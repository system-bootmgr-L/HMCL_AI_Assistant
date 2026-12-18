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
import org.jackhuang.hmcl.addon.repository.CurseForgeRemoteAddonRepository;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/// CurseForge identity and file resolution using HMCL's supported metadata mirror when no official API key is supplied.
@NotNullByDefault
final class AiCurseForge {
    /// Official authenticated API root.
    private static final String OFFICIAL = "https://api.curseforge.com/v1";
    /// Same public metadata mirror already supported by HMCL's BMCLAPI download provider.
    private static final String MIRROR = "https://mod.mcimirror.top/curseforge/v1";
    /// Testable bounded metadata transport with no model-provided URL.
    @NotNullByDefault @FunctionalInterface interface Fetcher {
        /// Fetches one fixed API path.
        JsonElement get(String path) throws IOException;
    }

    /// Authenticated official API or public HMCL metadata mirror.
    private final Fetcher fetch;

    /// Uses the launcher-provided CurseForge API key when available; otherwise uses the existing HMCL mirror.
    AiCurseForge() {
        this(path -> CurseForgeRemoteAddonRepository.API_KEY.isEmpty()
                ? AiHttp.json(MIRROR + path, null, "")
                : AiHttp.jsonWithHeaders(OFFICIAL + path, Map.of("X-API-KEY", CurseForgeRemoteAddonRepository.API_KEY)));
    }

    /// Creates an isolated metadata resolver for tests.
    AiCurseForge(Fetcher fetch) { this.fetch = fetch; }

    /// Parses only official Minecraft project links; rejects unrelated hosts and credentials.
    static String reference(String value) throws IOException {
        if (value.matches("cf-[0-9]+")) return value.substring(3);
        if (!value.contains("://")) return value;
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || !Set.of("www.curseforge.com", "curseforge.com").contains(uri.getHost().toLowerCase(Locale.ROOT))
                    || uri.getUserInfo() != null || uri.getPort() != -1) throw new IOException("请提供 CurseForge 官方 HTTPS 项目链接。");
            String[] parts = uri.getPath().split("/");
            if (parts.length < 4 || !parts[1].equals("minecraft") || !Set.of("mc-mods", "shaders", "modpacks", "texture-packs").contains(parts[2])
                    || !parts[3].matches("[a-zA-Z0-9_-]+")) throw new IOException("CurseForge 项目链接无效。");
            return parts[3];
        } catch (IllegalArgumentException e) { throw new IOException("CurseForge 项目链接无效。", e); }
    }

    /// Resolves exact official identity before filtering by the target game's version.
    JsonObject search(String query, String type) throws IOException {
        String term = reference(query);
        if (query.contains("://")) {
            String category = switch (type) {
                case "resourcepack" -> "texture-packs";
                case "shader" -> "shaders";
                case "modpack" -> "modpacks";
                default -> "mc-mods";
            };
            if (!URI.create(query).getPath().split("/")[2].equals(category)) throw new IOException("项目链接分类与请求类型不一致；资源包/材质包请使用 resourcepack 类型。");
        }
        JsonArray data;
        if (term.matches("[0-9]+")) {
            data = new JsonArray(); data.add(fetch.get("/mods/" + term).getAsJsonObject().get("data"));
        } else {
            String filter = query.contains("://") ? "slug=" : "searchFilter=";
            data = fetch.get("/mods/search?gameId=432&classId=" + classId(type) + "&pageSize=50&" + filter + encode(term)).getAsJsonObject().getAsJsonArray("data");
        }
        JsonArray exact = new JsonArray(), suggestions = new JsonArray();
        for (JsonElement element : data) {
            JsonObject project = element.getAsJsonObject();
            if (!project.has("classId") || project.get("classId").getAsInt() != classId(type) || project.get("gameId").getAsInt() != 432) continue;
            JsonObject item = new JsonObject();
            item.addProperty("project_id", "cf-" + project.get("id").getAsString());
            item.addProperty("title", project.get("name").getAsString());
            item.add("slug", project.get("slug")); item.addProperty("project_type", type);
            item.addProperty("source", "CurseForge");
            @Nullable AiCandidateLinks.Project page = AiCandidateLinks.project(item);
            item.addProperty("url", page == null ? "" : page.url());
            if (AiProjectResolver.exact(item, term) || project.get("id").getAsString().equals(term)) exact.add(item);
            else if (suggestions.size() < 8) suggestions.add(item);
        }
        JsonObject result = new JsonObject();
        result.addProperty("status", exact.size() == 1 ? "exact" : exact.isEmpty() ? "not_found" : "ambiguous");
        result.addProperty("may_install", exact.size() == 1);
        result.add("projects", exact); result.add("suggestions", suggestions);
        result.addProperty("metadata_source", CurseForgeRemoteAddonRepository.API_KEY.isEmpty() ? "CurseForge / HMCL MCIM metadata mirror" : "CurseForge API");
        result.addProperty("instruction", "仅唯一精确项目可安装；候选或附属模组不能替代用户指定的本体。展示每个候选时附上返回的官方url，使用Markdown链接供用户查看。");
        return result;
    }

    /// Resolves a compatible release and never reconstructs an author-disabled download URL.
    JsonObject select(String project, String type, AiGameContext context) throws IOException {
        return select(project, type, context.gameVersion(), context.loader());
    }

    /// Selects files using explicit compatibility values, independently of launcher settings.
    JsonObject select(String project, String type, String minecraft, String loader) throws IOException {
        return select(project, type, minecraft, loader, new AiConsent());
    }

    /// Applies the same host consent policy as Modrinth, including beta and alpha after user approval.
    JsonObject select(String project, String type, String minecraft, String loader, AiConsent consent) throws IOException {
        String id = project.substring(3);
        JsonObject meta = fetch.get("/mods/" + id).getAsJsonObject().getAsJsonObject("data");
        if (meta.get("gameId").getAsInt() != 432 || meta.get("classId").getAsInt() != classId(type)) throw new IOException("CurseForge 项目类型不匹配。");
        if (meta.has("allowModDistribution") && !meta.get("allowModDistribution").isJsonNull() && !meta.get("allowModDistribution").getAsBoolean()) throw new IOException("作者未授权第三方分发此项目，请使用 CurseForge 官方下载页面。");
        meta.addProperty("project_id", project);
        JsonArray candidates = new JsonArray();
        String filter = type.equals("modpack") ? "" : "&gameVersion=" + encode(minecraft);
        if (type.equals("mod")) filter += "&modLoaderType=" + switch (loader) {
                case "forge" -> 1;
                case "fabric" -> 4;
                case "quilt" -> 5;
                case "neoforge" -> 6;
                default -> 0;
            };
        for (int page = 0; page < 20; page++) {
            JsonArray files = fetch.get("/mods/" + id + "/files?pageSize=50&index=" + page * 50 + filter).getAsJsonObject().getAsJsonArray("data");
            for (JsonElement element : files) {
                JsonObject file = element.getAsJsonObject();
                if (!file.get("modId").getAsString().equals(id) || !file.get("isAvailable").getAsBoolean() || file.get("releaseType").getAsInt() < 1 || file.get("releaseType").getAsInt() > 3 || file.has("isServerPack") && file.get("isServerPack").getAsBoolean()) continue;
                if (!type.equals("modpack") && !file.getAsJsonArray("gameVersions").contains(new JsonPrimitive(minecraft))) continue;
                if (type.equals("mod") && file.getAsJsonArray("gameVersions").asList().stream().noneMatch(v -> v.getAsString().equalsIgnoreCase(loader))) continue;
                if (!file.has("downloadUrl") || file.get("downloadUrl").isJsonNull()) throw new IOException("作者未向第三方提供此文件的下载地址，请在 CurseForge 官方页面下载。");
                candidates.add(version(file, type));
            }
            if (files.size() < 50 || candidates.asList().stream().anyMatch(value -> value.getAsJsonObject().get("version_type").getAsString().equals("release")) && !consent.allows(meta, "beta") && !consent.allows(meta, "alpha")) break;
        }
        return AiReleaseSelector.choose(candidates, meta, type, minecraft, loader, consent);
    }

    /// Converts authoritative CurseForge file metadata to the common checked installation plan.
    static JsonObject version(JsonObject file, String type) throws IOException {
        JsonObject result = new JsonObject();
        result.addProperty("id", "cf-" + file.get("id").getAsString());
        result.addProperty("project_id", "cf-" + file.get("modId").getAsString());
        result.addProperty("version_type", switch (file.get("releaseType").getAsInt()) {
            case 1 -> "release";
            case 2 -> "beta";
            case 3 -> "alpha";
            default -> "unknown";
        });
        if (file.has("fileDate")) result.add("date_published", file.get("fileDate"));
        result.add("name", file.get("displayName")); result.add("game_versions", file.get("gameVersions"));
        JsonArray loaders = new JsonArray();
        for (JsonElement value : file.getAsJsonArray("gameVersions")) if (Set.of("Forge", "Fabric", "Quilt", "NeoForge").contains(value.getAsString())) loaders.add(value.getAsString().toLowerCase(Locale.ROOT));
        result.add("loaders", loaders);
        JsonObject download = new JsonObject();
        download.addProperty("source", "curseforge"); download.add("url", file.get("downloadUrl"));
        download.add("filename", file.get("fileName")); download.add("size", file.get("fileLength")); download.addProperty("primary", true);
        JsonObject hashes = new JsonObject();
        for (JsonElement item : file.getAsJsonArray("hashes")) if (item.getAsJsonObject().get("algo").getAsInt() == 1) hashes.add("sha1", item.getAsJsonObject().get("value"));
        if (!hashes.has("sha1")) throw new IOException("CurseForge 文件缺少 SHA-1 校验信息。");
        download.add("hashes", hashes); JsonArray files = new JsonArray(); files.add(download); result.add("files", files);
        JsonArray dependencies = new JsonArray();
        for (JsonElement element : file.getAsJsonArray("dependencies")) {
            JsonObject item = element.getAsJsonObject();
            int relation = item.get("relationType").getAsInt();
            if (relation != 3 && relation != 5) continue;
            JsonObject dependency = new JsonObject();
            dependency.addProperty("project_id", "cf-" + item.get("modId").getAsString());
            dependency.addProperty("dependency_type", relation == 3 ? "required" : "incompatible");
            dependencies.add(dependency);
        }
        result.add("dependencies", dependencies);
        return result;
    }

    /// Maps supported types to CurseForge's Minecraft class identifiers.
    private static int classId(String type) {
        return switch (type) {
            case "mod" -> 6;
            case "shader" -> 6552;
            case "modpack" -> 4471;
            case "resourcepack" -> CurseForgeRemoteAddonRepository.SECTION_RESOURCE_PACK;
            default -> throw new IllegalArgumentException("Unsupported project type");
        };
    }

    /// Encodes a single query parameter.
    private static String encode(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }
}
