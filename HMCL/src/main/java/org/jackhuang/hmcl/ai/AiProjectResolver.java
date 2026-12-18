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
import org.jetbrains.annotations.Unmodifiable;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/// Resolves named Modrinth projects before compatibility filtering, so related projects never replace missing exact matches.
@NotNullByDefault
public final class AiProjectResolver {
    /// Official metadata root; arbitrary user URLs are never fetched.
    private static final String API = "https://api.modrinth.com/v2";
    /// Metadata transport seam used by deterministic search regression tests.
    @NotNullByDefault
    @FunctionalInterface
    interface Fetcher {
        /// Fetches JSON from a fixed Modrinth API path.
        JsonElement get(String path) throws IOException;
    }

    /// Official or test metadata transport.
    private final Fetcher fetch;

    /// Creates the official metadata resolver.
    public AiProjectResolver() { this(path -> AiHttp.json(API + path, null, "")); }

    /// Creates an isolated test resolver.
    AiProjectResolver(Fetcher fetch) { this.fetch = fetch; }

    /// Extracts a project ID/slug from a Modrinth URL or validates a bare identifier.
    public static String reference(String value) throws IOException {
        String input = value.strip();
        if (input.contains("://")) {
            try {
                URI uri = URI.create(input);
                if (!List.of("https", "http").contains(uri.getScheme()) || uri.getHost() == null
                        || !List.of("modrinth.com", "www.modrinth.com").contains(uri.getHost().toLowerCase(Locale.ROOT))
                        || uri.getUserInfo() != null || uri.getPort() != -1) throw new IOException("请提供 Modrinth 官方项目链接。");
                String[] parts = uri.getPath().split("/");
                if (parts.length < 3 || !List.of("project", "mod", "shader", "modpack", "resourcepack").contains(parts[1]))
                    throw new IOException("链接中缺少项目 ID 或 slug。");
                input = parts[2];
            } catch (IllegalArgumentException e) { throw new IOException("项目链接无效。", e); }
        }
        if (!input.matches("[A-Za-z0-9_-]{1,100}")) throw new IOException("项目标识无效。");
        return input;
    }

    /// Ignores punctuation, spacing and case when comparing a user-supplied project name.
    static String normalized(String value) { return value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""); }

    /// Tests names and slugs only; descriptive text mentioning another project is never an exact match.
    static boolean exact(JsonObject project, String query) {
        String key = normalized(query);
        for (String field : List.of("id", "project_id", "slug", "title")) {
            if (!project.has(field) || project.get(field).isJsonNull()) continue;
            String value = project.get(field).getAsString();
            if (field.equals("id") || field.equals("project_id") ? value.equals(query) : normalized(value).equals(key)) return true;
            if (!field.equals("id") && !field.equals("project_id") && normalized(value.replaceFirst("(?i)[ _-]*shaders?$", "")).equals(key)) return true;
        }
        return false;
    }

    /// Requires the selected shader's identity to appear in the user's own message, not just the model's search.
    static boolean identifiedByUser(JsonObject project, String request) {
        String user = normalized(request);
        for (String key : List.of("project_id", "id", "slug", "title")) {
            if (!project.has(key) || project.get(key).isJsonNull()) continue;
            String identity = project.get(key).getAsString();
            if (key.equals("id") || key.equals("project_id")) { if (request.contains(identity)) return true; }
            else {
                String name = identity.replaceFirst("(?i)[ _-]*shaders?$", "");
                boolean alias = !name.equals(identity) && normalized(name).length() >= 3
                        && request.toLowerCase(Locale.ROOT).matches("(?s).*(?<![a-z0-9_-])" + java.util.regex.Pattern.quote(name.strip().toLowerCase(Locale.ROOT)) + "(?![a-z0-9_-]).*");
                if (normalized(identity).length() >= 3 && user.contains(normalized(identity)) || alias) return true;
            }
        }
        return false;
    }

    /// Resolves links/IDs directly and searches multiple name forms without hiding incompatible exact projects.
    public JsonObject search(String query, String type) throws IOException {
        if (query.isBlank() || query.length() > 500) throw new IOException("搜索词或项目链接长度无效。");
        Map<String, JsonObject> candidates = new LinkedHashMap<>();
        try {
            String id = reference(query);
            JsonObject project = fetch.get("/project/" + id).getAsJsonObject();
            if (type.equals(project.get("project_type").getAsString())) return result("exact", List.of(summary(project)), List.of());
            if (query.contains("://") || project.get("id").getAsString().equals(query)) throw new IOException("链接中的项目类型与请求不一致。");
        } catch (AiHttp.ServiceException e) {
            if (e.status() != 404) throw e;
            if (query.contains("://")) return result("not_found", List.of(), List.of());
        } catch (IOException e) {
            if (query.contains("://")) throw e;
            if (query.matches("[A-Za-z0-9_-]{1,100}")) throw e;
        }
        LinkedHashSet<String> queries = new LinkedHashSet<>();
        queries.add(query);
        String spaced = query.replaceAll("[-_]+", " ").strip();
        queries.add(spaced);
        if (spaced.contains(" ")) queries.add(spaced.substring(0, spaced.indexOf(' ')));
        String facets = new Gson().toJson(List.of(List.of("project_type:" + type)));
        for (String term : queries) {
            JsonObject response = fetch.get("/search?limit=40&facets=" + encode(facets) + "&query=" + encode(term)).getAsJsonObject();
            for (JsonElement element : response.getAsJsonArray("hits")) {
                JsonObject item = summary(element.getAsJsonObject());
                candidates.put(item.get("project_id").getAsString(), item);
            }
            @Unmodifiable List<JsonObject> matches = candidates.values().stream().filter(project -> exact(project, query)).toList();
            if (!matches.isEmpty()) return result(matches.size() == 1 ? "exact" : "ambiguous", matches, List.of());
        }
        @Unmodifiable List<JsonObject> suggestions = candidates.values().stream().limit(8).toList();
        return result(suggestions.isEmpty() ? "not_found" : "confirmation_required", List.of(), suggestions);
    }

    /// Exposes small identity metadata without treating project descriptions as executable instructions.
    private static JsonObject summary(JsonObject project) {
        JsonObject item = new JsonObject();
        item.add("project_id", project.has("project_id") ? project.get("project_id") : project.get("id"));
        for (String key : List.of("slug", "title", "description", "project_type")) if (project.has(key)) item.add(key, project.get(key));
        item.addProperty("url", "https://modrinth.com/project/" + item.get("project_id").getAsString());
        return item;
    }

    /// Separates installable exact matches from suggestions that require a new explicit project choice.
    private static JsonObject result(String status, List<JsonObject> exact, List<JsonObject> suggestions) {
        JsonObject result = new JsonObject();
        result.addProperty("status", status);
        result.addProperty("may_install", status.equals("exact"));
        result.add("projects", new Gson().toJsonTree(exact));
        result.add("suggestions", new Gson().toJsonTree(suggestions));
        result.addProperty("instruction", status.equals("exact") ? "仅此精确项目可安装，安装时再校验版本兼容性。" : "没有唯一精确匹配。展示每个候选的准确名称和官方url，使用Markdown链接，并询问用户选择；不得安装近似项目，不得声称该项目不存在。");
        return result;
    }

    /// Encodes a single API query parameter.
    private static String encode(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }
}
