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
import java.io.IOException;
import java.util.*;

/// Session-scoped, host-recorded project and preview permissions; model tool arguments cannot grant permission.
@NotNullByDefault
final class AiConsent {
    /// Metadata identities actually encountered by host tools, never extracted from assistant prose.
    private final Map<String, JsonObject> known = new LinkedHashMap<>();
    /// Pending questions keyed by project identity and permission kind.
    private final Map<String, JsonObject> pending = new LinkedHashMap<>();
    /// Projects the user specifically confirmed after seeing a host candidate.
    private final Set<String> confirmedProjects = new HashSet<>();
    /// Preview channels approved for a particular project only.
    private final Map<String, Set<String>> previewGrants = new HashMap<>();
    /// Explicit refusals take priority over preview permissions in an older original request.
    private final Map<String, Set<String>> deniedPreviews = new HashMap<>();
    /// Temporary permissions for verified required dependencies within one atomic installation plan.
    private final Map<String, Set<String>> requiredGrants = new HashMap<>();
    /// Required edges from the current install plan bind a library confirmation to its requested root project.
    private final Map<String, String> requiredParents = new HashMap<>();
    /// Captured target prevents confirmations being applied to another instance.
    private JsonObject target = new JsonObject();
    /// Original user request supports explicitly named preview installations in the first turn.
    private String original = "";
    /// Current user text can grant or retract scoped permissions.
    private String current = "";
    /// Saved host preference overrides conversational grants when bound; standalone legacy callers remain task-scoped.
    private @Nullable Boolean previewSetting;

    /// Binds the actual saved switch, which model arguments and chat confirmations cannot change.
    void configurePreviews(boolean enabled) { previewSetting = enabled; }

    /// Removes permission state when starting another task or clearing the conversation.
    void clear() { known.clear(); pending.clear(); confirmedProjects.clear(); previewGrants.clear(); deniedPreviews.clear(); requiredGrants.clear(); requiredParents.clear(); target = new JsonObject(); original = ""; current = ""; }

    /// Starts one explicitly requested task with stable-only defaults.
    void begin(JsonObject context, String request) { clear(); target = context.deepCopy(); original = request; current = request; }

    /// Follows an explicitly created instance based only on the real executor's snapshot.
    void target(JsonObject context) { target = context.deepCopy(); }

    /// Identifies replies naming pending host questions, including concise compound confirmations.
    boolean isReply(String input) { return !matched(input, false).isEmpty() || !matched(input, true).isEmpty(); }

    /// Applies only user-authored affirmations or retractions, scoped to pending project metadata and the target.
    void apply(JsonObject context, String input) throws IOException {
        boolean reply = isReply(input);
        if (reply) {
            for (String field : List.of("instance", "minecraft", "loader")) {
                if (target.has(field) && context.has(field) && !target.get(field).equals(context.get(field))) throw new IOException("当前实例与待确认项目的目标不同，请切回原实例后再确认。");
            }
        }
        if (!reply && !target.equals(context) && !target.entrySet().isEmpty()) { clear(); target = context.deepCopy(); }
        if (target.entrySet().isEmpty()) target = context.deepCopy();
        current = input;
        if (input.matches("(?is)\\s*(?:我)?(?:不接受|不同意|不允许|不要|拒绝|no|not|don't)(?:使用|安装| use| install)?\\s*(?:测试版|预发布版|beta|alpha|preview|prerelease)(?:版本)?\\s*")) {
            previewGrants.clear();
            for (String project : known.keySet()) deniedPreviews.computeIfAbsent(project, ignored -> new HashSet<>()).addAll(Set.of("beta", "alpha"));
        }
        for (JsonObject question : matched(input, true)) {
            String id = id(question.getAsJsonObject("project"));
            if (question.get("kind").getAsString().equals("project")) confirmedProjects.remove(id);
            else { previewGrants.remove(id); deniedPreviews.computeIfAbsent(id, ignored -> new HashSet<>()).addAll(Set.of("beta", "alpha")); }
        }
        for (JsonObject question : matched(input, false)) {
            String id = id(question.getAsJsonObject("project"));
            if (question.get("kind").getAsString().equals("project")) confirmedProjects.add(id);
            else {
                String channel = question.get("channel").getAsString();
                previewGrants.computeIfAbsent(id, ignored -> new HashSet<>()).add(channel);
                if (deniedPreviews.containsKey(id)) deniedPreviews.get(id).remove(channel);
            }
        }
    }

    /// Stores a bounded identity-only projection of authoritative platform metadata.
    JsonObject remember(JsonObject metadata) {
        JsonObject item = new JsonObject(); item.addProperty("project_id", id(metadata));
        for (String field : List.of("title", "slug", "project_type")) if (metadata.has(field)) item.add(field, metadata.get(field));
        if (!item.has("title") && metadata.has("name")) item.add("title", metadata.get("name"));
        known.put(id(item), item);
        return item;
    }

    /// Records a precise project identity question when the original shader name did not authorize substitution.
    void requestProject(JsonObject metadata, String type) { question(metadata, type, "project", "release"); }

    /// Records why stable-only selection stopped and asks for a specific preview channel instead of manual installation.
    IOException requestPreview(JsonObject metadata, String type, String channel) {
        if (Boolean.FALSE.equals(previewSetting)) return new IOException("没有匹配当前版本的正式版。项目 " + label(remember(metadata)) + " 需要 " + channel + " 测试渠道。请在 AI 助手 → API 设置中打开“允许安装测试版模组（beta / alpha）”并保存，再继续。没有单独的项目授权按钮，文字同意不会改变此开关。");
        question(metadata, type, "preview", channel);
        String root = id(metadata); Set<String> visited = new HashSet<>();
        while (requiredParents.containsKey(root) && visited.add(root)) root = requiredParents.get(root);
        @Nullable JsonObject parent = known.get(root);
        if (!root.equals(id(metadata)) && parent != null) {
            question(parent, type, "preview", channel);
            return new IOException("项目 " + label(parent) + " 的必需前置 " + label(remember(metadata)) + " 需要 " + channel + " 测试渠道。请询问用户是否接受该项目及必需前置的相应测试渠道，确认后直接继续安装。");
        }
        return new IOException("没有匹配当前版本的已授权发布版本。项目 " + label(remember(metadata)) + " 有兼容的 " + channel + " 测试版；请询问用户是否接受该项目及必需前置的相应测试渠道，确认后可直接调用安装工具。不要要求用户手动安装。");
    }

    /// Adds a bounded pending permission question.
    private void question(JsonObject metadata, String type, String kind, String channel) {
        JsonObject item = new JsonObject(); JsonObject project = remember(metadata); project.addProperty("project_type", type);
        item.add("project", project); item.addProperty("kind", kind); item.addProperty("channel", channel);
        pending.put(id(project) + ":" + kind, item);
        while (pending.size() > 32) pending.remove(pending.keySet().iterator().next());
    }

    /// Reports explicit selection without treating the original ambiguous short name as a confirmation.
    boolean confirmed(JsonObject metadata) { return confirmedProjects.contains(id(metadata)); }

    /// Checks user project identity without trusting a model-chosen near match.
    boolean projectAllowed(JsonObject metadata, String request) { return confirmedProjects.contains(id(metadata)) || AiProjectResolver.identifiedByUser(metadata, request); }

    /// Allows previews only from scoped confirmations or explicit user-authored preview requests for this project.
    boolean allows(JsonObject metadata, String channel) {
        if (previewSetting != null) return channel.equals("release") || previewSetting && Set.of("beta", "alpha").contains(channel);
        String project = id(metadata);
        return directlyAllows(metadata, channel) || !deniedPreviews.getOrDefault(project, Set.of()).contains(channel) && requiredGrants.getOrDefault(project, Set.of()).contains(channel);
    }

    /// Direct user permission can prefer previews; inherited dependency permission only allows a necessary fallback.
    boolean directlyAllows(JsonObject metadata, String channel) {
        JsonObject project = remember(metadata);
        if (channel.equals("release")) return true;
        if (Boolean.FALSE.equals(previewSetting)) return false;
        if (!Set.of("beta", "alpha").contains(channel) || deniedPreviews.getOrDefault(id(project), Set.of()).contains(channel)) return false;
        if (previewGrants.getOrDefault(id(project), Set.of()).contains(channel)) return true;
        for (String clause : clauses(original + "\n" + current)) {
            if (negative(clause) || asksPermission(clause) || !clause.matches("(?is).*(允许|接受|同意|安装|使用|改用|allow|accept|install|use).*")) continue;
            boolean channelNamed = clause.toLowerCase(Locale.ROOT).contains(channel) || clause.matches("(?s).*(测试版|预发布版|preview|prerelease).*" );
            if (!channelNamed) continue;
            if (AiProjectResolver.identifiedByUser(project, clause) || clause.matches("(?is).*(全部|所有|both|all).*")
                    || clause.matches("(?is)\\s*(?:我)?(?:允许|接受|同意|allow|accept)(?:使用|安装| use| install)?\\s*(测试版|预发布版|beta|alpha|preview|prerelease)(?:版本)?\\s*")) return true;
        }
        return false;
    }

    /// Checks a previously resolved identity, used to enforce preview permission for pinned dependencies too.
    boolean allows(String projectId, String channel) {
        if (previewSetting != null) return channel.equals("release") || previewSetting && Set.of("beta", "alpha").contains(channel);
        @Nullable JsonObject project = known.get(projectId);
        if (project != null) return allows(project, channel);
        return channel.equals("release") || !deniedPreviews.getOrDefault(projectId, Set.of()).contains(channel) && (previewGrants.getOrDefault(projectId, Set.of()).contains(channel) || requiredGrants.getOrDefault(projectId, Set.of()).contains(channel));
    }

    /// Extends only approved channels along an authoritative required-dependency edge.
    void requiredDependency(String parent, String child) {
        requiredParents.putIfAbsent(child, parent);
        for (String channel : List.of("beta", "alpha")) if (allows(parent, channel)) requiredGrants.computeIfAbsent(child, ignored -> new HashSet<>()).add(channel);
    }

    /// Ends transient dependency permission at the installation boundary, including failures.
    void clearRequiredDependencies() { requiredGrants.clear(); requiredParents.clear(); }

    /// Supplies compact host confirmation state to the model on follow-up turns.
    JsonObject describe() {
        JsonObject result = new JsonObject(); result.add("pending_confirmations", new Gson().toJsonTree(pending.values()));
        if (previewSetting != null) result.addProperty("allow_preview_releases", previewSetting);
        result.add("user_denied_preview_channels", new Gson().toJsonTree(deniedPreviews));
        result.add("user_confirmed_projects", new Gson().toJsonTree(confirmedProjects)); result.add("user_allowed_preview_channels", new Gson().toJsonTree(previewGrants)); return result;
    }

    /// Matches each clause to named pending projects; a bare yes is accepted only for a single project.
    private @Unmodifiable List<JsonObject> matched(String input, boolean rejection) {
        List<JsonObject> matches = new ArrayList<>();
        long projects = pending.values().stream().map(item -> id(item.getAsJsonObject("project"))).distinct().count();
        for (String clause : clauses(input)) {
            if (asksPermission(clause) || negative(clause) != rejection || !clause.matches("(?is).*(接受|同意|允许|确认|是的|就是|可以|好的|没错|不要|不接受|不同意|拒绝|禁止|yes|accept|allow|confirm|okay|\\bok\\b|\\bno\\b|reject).*")) continue;
            @Unmodifiable List<JsonObject> named = pending.values().stream().filter(item -> AiProjectResolver.identifiedByUser(item.getAsJsonObject("project"), clause)).toList();
            boolean all = clause.matches("(?is).*(两个|两项|全部|都|both|all).*");
            if (!all && named.stream().map(item -> id(item.getAsJsonObject("project"))).distinct().count() > 1) continue;
            for (JsonObject item : pending.values()) {
                if (named.contains(item) || projects == 1 && clause.strip().matches("(?is)(我)?(接受|同意|允许|确认|是的|就是这个|可以|好的|没错|yes|accept|allow|confirm|okay|ok)") || all) matches.add(item);
            }
        }
        return List.copyOf(matches);
    }

    /// Splits compound confirmations so approval of one project does not approve an unrelated project.
    private static String @Unmodifiable [] clauses(String input) { return input.split("[，,；;\\n。]"); }

    /// Questions about permission are not themselves user approval.
    private static boolean asksPermission(String text) { return text.matches("(?is).*(是否|能否|先问|询问|确认后|需要确认|等我|whether|ask|unless|\\?|？|吗).*" ); }

    /// Recognizes explicit refusals before testing acceptance keywords.
    private static boolean negative(String text) { return text.matches("(?is).*(不接受|不同意|不允许|不要|不是|拒绝|禁止|取消|\\bno\\b|\\bnot\\b|don't|reject).*" ); }

    /// Uses a platform project ID, preserving the CurseForge prefix.
    static String id(JsonObject project) { return project.get(project.has("project_id") ? "project_id" : "id").getAsString(); }

    /// Displays the authoritative project title with its ID for a confirmation question.
    private static String label(JsonObject project) { return (project.has("title") ? project.get("title").getAsString() : "") + " (" + id(project) + ")"; }
}
