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
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;
import java.util.*;

/// Host-observed, turn-local candidate links; optional model prose cannot omit their official project destinations.
@NotNullByDefault
final class AiCandidateLinks {
    /// Unresolved searches retain platform ordering and exact project identity.
    private final Map<String, @Unmodifiable List<Project>> searches = new LinkedHashMap<>();

    /// Minimal safe display data derived from returned search metadata.
    @NotNullByDefault
    record Project(String id, String title, String source, String url) { }

    /// Collects both platforms, resolving an earlier candidate group when a later exact search selects its project.
    void search(String query, String result) {
        try {
            JsonObject data = JsonParser.parseString(result).getAsJsonObject();
            if (data.has("may_install") && data.get("may_install").getAsBoolean()) {
                if (data.has("projects")) for (JsonElement element : data.getAsJsonArray("projects")) resolved(value(element.getAsJsonObject(), "project_id"));
                searches.remove(query); return;
            }
            List<Project> projects = new ArrayList<>(); collect(data, projects);
            if (data.has("curseforge_result")) collect(data.getAsJsonObject("curseforge_result"), projects);
            if (!projects.isEmpty()) searches.put(query, List.copyOf(projects));
            while (searches.size() > 16) searches.remove(searches.keySet().iterator().next());
        } catch (RuntimeException ignored) { /* Malformed tool output cannot inject links or bypass normal action checks. */ }
    }

    /// Drops the whole ambiguous group once its exact choice has actually been selected or installed.
    void resolved(String projectId) { searches.values().removeIf(group -> group.stream().anyMatch(project -> project.id().equals(projectId))); }

    /// Reports a genuine unresolved search independently of whether the model happened to ask a question.
    boolean hasCandidates() { return !searches.isEmpty(); }

    /// Appends missing clickable Markdown links, deduplicated by destination and bounded to observed search results.
    String append(String answer) {
        Map<String, Project> missing = new LinkedHashMap<>();
        for (@Unmodifiable List<Project> group : searches.values()) {
            for (Project project : group) {
                if (!answer.contains("](" + project.url() + ")") && !answer.contains("<" + project.url() + ">")) missing.putIfAbsent(project.url(), project);
            }
        }
        if (missing.isEmpty()) return answer;
        StringBuilder result = new StringBuilder(answer).append("\n\n**").append(AiI18n.text("候选项目链接")).append("**\n\n");
        int count = 0;
        for (Project project : missing.values()) {
            if (++count > 16) break;
            result.append(count).append(". [").append(escape(project.title())).append("](").append(project.url()).append(") · ").append(project.source()).append('\n');
        }
        if (missing.size() > 16) result.append('\n').append(AiI18n.text("候选较多，先显示 16 项；请缩小名称或提供项目链接。"));
        return result.toString().stripTrailing();
    }

    /// Collects only finite project arrays supplied by search tools, never arbitrary links from model prose.
    private static void collect(JsonObject data, List<Project> target) {
        for (String field : List.of("projects", "suggestions")) {
            if (!data.has(field)) continue;
            for (JsonElement item : data.getAsJsonArray(field)) {
                @Nullable Project project = project(item.getAsJsonObject());
                if (project != null && target.size() < 32) target.add(project);
            }
        }
    }

    /// Reconstructs canonical project pages from platform IDs and category, preventing arbitrary metadata redirects.
    static @Nullable Project project(JsonObject item) {
        String id = value(item, "project_id"), title = value(item, "title");
        if (title.isBlank()) return null;
        if (id.matches("cf-[0-9]{1,20}")) {
            String slug = value(item, "slug"), category = switch (value(item, "project_type")) {
                case "mod" -> "mc-mods";
                case "shader" -> "shaders";
                case "resourcepack" -> "texture-packs";
                case "modpack" -> "modpacks";
                default -> "";
            };
            if (!slug.matches("[A-Za-z0-9_-]{1,160}") || category.isEmpty()) return null;
            return new Project(id, title, "CurseForge", "https://www.curseforge.com/minecraft/" + category + "/" + slug);
        }
        if (!id.matches("[A-Za-z0-9]{1,64}")) return null;
        return new Project(id, title, "Modrinth", "https://modrinth.com/project/" + id);
    }

    /// Reads scalar metadata without interpreting JSON objects or missing values as strings.
    private static String value(JsonObject item, String key) {
        return item.has(key) && item.get(key).isJsonPrimitive() ? item.get(key).getAsString() : "";
    }

    /// Keeps platform-authored titles as literal link labels rather than new Markdown syntax or instructions.
    private static String escape(String value) {
        String title = value.replaceAll("[\\r\\n\\p{Cntrl}]", " "); if (title.length() > 160) title = title.substring(0, 160);
        StringBuilder result = new StringBuilder();
        for (char character : title.toCharArray()) { if ("\\[]()*_`!<>".indexOf(character) >= 0) result.append('\\'); result.append(character); }
        return result.toString();
    }
}
