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

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/// Turn-local removal and activation targets changed by non-overwriting moves; no recursive deletion or arbitrary paths.
@NotNullByDefault
final class AiRemoval {
    /// Entries actually observed on this host, invalidated after a successful move.
    private final Map<String, Entry> entries = new HashMap<>();

    /// Immutable identity and filesystem snapshot of one listed direct child.
    @NotNullByDefault
    record Entry(String id, String type, String instance, Path base, Path baseReal, Path parent,
                 Path parentReal, Path source, BasicFileAttributes attributes, Path activeParent, boolean enabled) {
        /// Returns public identity without exposing paths for model reuse.
        JsonObject describe() {
            JsonObject result = new JsonObject(); result.addProperty("entry_id", id); result.addProperty("type", type);
            result.addProperty("instance", instance); result.addProperty("filename", source.getFileName().toString());
            result.addProperty("directory", attributes.isDirectory()); result.addProperty("enabled", enabled);
            result.addProperty("active_filename", activeName(this)); return result;
        }
    }

    /// Requires the saved opt-in, automatic actions and a direct deletion request, independently of model arguments.
    static void authorize(AiConfig config, String request) throws IOException {
        permission(config);
        String text = request.toLowerCase(Locale.ROOT);
        if (text.matches("(?s).*(不要|别|禁止|不许|不允许|do not|don't|never|without).*(删除|删掉|移除|卸载|delete|remove|uninstall).*"))
            throw new IOException("用户没有授权此删除操作，请明确指定要移除的内容。");
        if (text.matches("(?s).*(如何|怎么|怎样|教程|介绍|how to|explain|tutorial).*"))
            throw new IOException("使用说明或提问不授权删除，请明确指定要移除的内容。");
        if (!text.matches("(?s).*(删除|删掉|删去|移除|卸载|\\bdelete\\b|\\bremove\\b|\\buninstall\\b).*"))
            throw new IOException("仅安装、诊断或修复请求不授权删除，请用户明确指定要移除的内容。");
    }

    /// Uses the existing saved deletion permission for removal, disabling and restoring local content alike.
    private static void permission(AiConfig config) throws IOException {
        if (!config.allowChanges) throw new IOException("AI 自动操作已关闭，请在 API 设置中开启后重试。");
        if (!config.allowDeletion) throw new IOException("AI 删除/禁用权限已关闭，请到 AI 助手 → API 设置开启“允许 AI 删除/禁用 模组/资源包/光影/实例”并保存。");
    }

    /// Requires the user's own explicit enable or disable intent; deletion and repair requests do not grant it.
    static void authorizeActivation(AiConfig config, String request, boolean enabled) throws IOException {
        permission(config);
        if (!requestsActivation(request, enabled)) throw new IOException("请用户明确要求启用或禁用指定内容；否定、教程、安装、删除或诊断不能代替授权。");
    }

    /// Recognizes the requested direction while keeping a negative deletion clause separate from a positive disable clause.
    static boolean requestsActivation(String request, boolean enabled) {
        String action = enabled ? "启用|开启|重新启用|恢复.*(?:模组|资源包|光影|实例)|\\benable\\b|\\breactivate\\b|turn on"
                : "禁用|停用|关闭|关掉|\\bdisable\\b|\\bdeactivate\\b|turn off";
        String text = request.toLowerCase(Locale.ROOT);
        if (text.matches("(?s).*(不要|别|禁止|不许|不允许|不需要|不用|无需|do not|don't|never|without|no need to)[^，,。;；\n]*(?:" + action + ").*")
                || text.matches("(?s).*(如何|怎么|怎样|教程|介绍|推荐|how to|explain|tutorial|recommend).*")) return false;
        return text.matches("(?s).*(?:" + action + ").*");
    }

    /// Lists only direct supported content children; links and arbitrary sibling files are never offered.
    JsonArray list(Path base, Path runDirectory, String instance, String type) throws IOException {
        String directory = AiTools.contentDirectory(type);
        Path parent = runDirectory.toAbsolutePath().normalize().resolve(directory);
        JsonArray result = new JsonArray();
        if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            checkedChild(runDirectory, parent);
            try (var paths = Files.list(parent)) {
                for (Path path : paths.sorted().toList()) {
                    String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                    String plain = withoutDisabledSuffix(name);
                    boolean folder = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
                    boolean accepted = type.equals("mod") ? !folder && plain.endsWith(".jar") : plain.endsWith(".zip") || folder;
                    if (!accepted || Files.isHidden(path)) continue;
                    try { result.add(offer(base, parent, path, instance, type, parent, folder || name.equals(plain)).describe()); }
                    catch (IOException ignored) { /* Unreadable or linked files are not deletion targets. */ }
                }
            }
        }
        if (!type.equals("mod")) {
            @Nullable Path stored = disabledDirectory(runDirectory, directory, false);
            if (stored != null) {
                try (var paths = Files.list(stored)) {
                    for (Path path : paths.sorted().toList()) {
                        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                        try { result.add(offer(base, stored, path, instance, type, parent, false).describe()); }
                        catch (IOException ignored) { /* Linked or unreadable inactive folders are not offered. */ }
                    }
                }
            }
        }
        return result;
    }

    /// Captures one direct child that the launcher has independently identified as an installed instance.
    Entry instance(Path base, Path source, String instance) throws IOException {
        Path versions = base.toAbsolutePath().normalize().resolve("versions");
        checkedChild(base, versions);
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) throw new IOException("实例目录不存在或不是普通目录。");
        return offer(base, versions, source, instance, "instance", versions, true);
    }

    /// Discovers inactive instance directories across restarts without treating the storage folder as an instance.
    JsonArray disabledInstances(Path base) throws IOException {
        JsonArray result = new JsonArray(); @Nullable Path stored = disabledDirectory(base, "instances", false);
        if (stored == null) return result;
        try (var paths = Files.list(stored)) {
            for (Path path : paths.sorted().toList()) {
                if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
                String id = path.getFileName().toString(); Path json = path.resolve(id + ".json");
                try {
                    checkedChild(path, json);
                    if (Files.isRegularFile(json, LinkOption.NOFOLLOW_LINKS)) result.add(offer(base, stored, path, id, "instance", base.toAbsolutePath().normalize().resolve("versions"), false).describe());
                } catch (IOException ignored) { /* Only intact, unlinked version directories can be restored. */ }
            }
        }
        return result;
    }

    /// Registers an exact existing child with fresh identity, preserving a bounded registry.
    private Entry offer(Path base, Path parent, Path source, String instance, String type, Path activeParent, boolean enabled) throws IOException {
        if (entries.size() >= 4096) throw new IOException("本轮本地条目过多，请缩小范围后重新发送请求。");
        Path normalized = source.toAbsolutePath().normalize(); checkedChild(parent, normalized);
        BasicFileAttributes attributes = Files.readAttributes(normalized, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() && !attributes.isDirectory()) throw new IOException("不支持的文件类型。");
        Entry entry = new Entry("local-" + UUID.randomUUID(), type, instance, base.toAbsolutePath().normalize(), base.toRealPath(),
                parent.toAbsolutePath().normalize(), parent.toRealPath(), normalized, attributes, activeParent.toAbsolutePath().normalize(), enabled);
        entries.put(entry.id(), entry); return entry;
    }

    /// Accepts only a host-issued ID of the correct kind from this executor and instance.
    Entry get(String id, String type, @Nullable String instance) throws IOException {
        @Nullable Entry entry = entries.get(id);
        if (entry == null || !entry.type().equals(type) || instance != null && !entry.instance().equals(instance))
            throw new IOException("删除目标无效或不属于当前实例，请重新列出本地内容后选择。");
        return entry;
    }

    /// Resolves a listed host ID without accepting any path or type supplied by the model.
    Entry get(String id) throws IOException {
        @Nullable Entry entry = entries.get(id);
        if (entry == null) throw new IOException("删除目标无效，请重新列出本地内容后选择。");
        return entry;
    }

    /// Revalidates the actual parent, identity, modification time and size after any local confirmation.
    private static void validate(Entry entry) throws IOException {
        if (!entry.base().toRealPath().equals(entry.baseReal()) || !entry.parent().toRealPath().equals(entry.parentReal()))
            throw new IOException("目录已经改变，请重新列出内容后重试。");
        checkedChild(entry.parent(), entry.source());
        BasicFileAttributes now = Files.readAttributes(entry.source(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!Objects.equals(now.fileKey(), entry.attributes().fileKey()) || now.isDirectory() != entry.attributes().isDirectory()
                || !now.lastModifiedTime().equals(entry.attributes().lastModifiedTime()) || now.size() != entry.attributes().size())
            throw new IOException("目标文件已经改变，请重新列出内容后重试。");
    }

    /// Revalidates an inactive instance and its descriptor before the launcher parses any local JSON.
    Path instanceDescriptor(Entry entry) throws IOException {
        if (!entry.type().equals("instance") || entries.get(entry.id()) != entry) throw new IOException("实例目标无效，请重新列出实例。");
        validate(entry); Path json = entry.source().resolve(entry.instance() + ".json"); checkedChild(entry.source(), json);
        if (!Files.isRegularFile(json, LinkOption.NOFOLLOW_LINKS) || Files.size(json) > 8 * 1024 * 1024) throw new IOException("实例描述文件无效或过大。");
        return json;
    }

    /// Moves one exact item to a unique recovery record, without merging, overwriting or following directory contents.
    JsonObject remove(Entry entry, AtomicBoolean stopped) throws IOException {
        if (entries.get(entry.id()) != entry) throw new IOException("删除目标已经失效，请重新列出内容。");
        if (stopped.get() || Thread.currentThread().isInterrupted()) throw new IOException("操作已停止，未移除内容。");
        validate(entry);
        Path trash = directory(entry.base(), ".hmcl-ai-trash");
        Path record = directory(trash, UUID.randomUUID().toString());
        Path destination = directory(record, "content").resolve(entry.source().getFileName());
        Path manifest = record.resolve("restore-info.json");
        JsonObject receipt = entry.describe(); receipt.addProperty("original_path", entry.source().toString());
        receipt.addProperty("recovery_path", destination.toString()); receipt.addProperty("status", "prepared");
        Files.writeString(manifest, receipt.toString(), StandardOpenOption.CREATE_NEW);
        validate(entry);
        if (stopped.get() || Thread.currentThread().isInterrupted()) throw new IOException("操作已停止，未移除内容。");
        Files.move(entry.source(), destination);
        entries.remove(entry.id()); receipt.addProperty("status", "removed");
        receipt.addProperty("note", "已从原目录移除并保留恢复副本。需要恢复时，关闭游戏并按restore-info.json移回原位置；不覆盖现有同名内容。");
        try { Files.writeString(manifest, receipt.toString(), StandardOpenOption.TRUNCATE_EXISTING); }
        catch (IOException error) { receipt.addProperty("manifest_warning", "恢复说明未能更新，移动前记录仍保留。"); }
        return receipt;
    }

    /// Renames files using HMCL's suffix or moves directories outside loader discovery; the inverse never overwrites files.
    JsonObject setEnabled(Entry entry, boolean enabled, AtomicBoolean stopped) throws IOException {
        if (entries.get(entry.id()) != entry) throw new IOException("目标已经失效，请重新列出本地内容。");
        if (stopped.get() || Thread.currentThread().isInterrupted()) throw new IOException("操作已停止，未改变启用状态。");
        validate(entry);
        JsonObject result = entry.describe();
        if (entry.enabled() == enabled) { result.addProperty("changed", false); return result; }
        Path destination;
        if (!entry.attributes().isDirectory()) {
            destination = entry.parent().resolve(enabled ? activeName(entry) : entry.source().getFileName() + ".disabled");
        } else if (enabled) {
            Path active = directory(entry.activeParent().getParent(), entry.activeParent().getFileName().toString());
            destination = active.resolve(entry.source().getFileName());
        } else {
            Path anchor = entry.type().equals("instance") ? entry.base() : entry.activeParent().getParent();
            Path stored = Objects.requireNonNull(disabledDirectory(anchor, entry.type().equals("instance") ? "instances" : entry.activeParent().getFileName().toString(), true));
            destination = stored.resolve(entry.source().getFileName());
        }
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) throw new IOException("目标位置已有同名内容，未覆盖；请先处理同名冲突。");
        validate(entry);
        if (stopped.get() || Thread.currentThread().isInterrupted()) throw new IOException("操作已停止，未改变启用状态。");
        Files.move(entry.source(), destination); entries.remove(entry.id());
        result.addProperty("enabled", enabled); result.addProperty("changed", true); result.addProperty("current_path", destination.toString());
        result.addProperty("note", enabled ? "已重新启用，原文件内容保留；请重新启动游戏验证。" : "已禁用，文件内容保留；可通过AI重新启用，需先重新列出本地内容。");
        return result;
    }

    /// Returns the active filename without stripping legitimate suffixes from directory names.
    private static String activeName(Entry entry) {
        String name = entry.source().getFileName().toString();
        return !entry.enabled() && !entry.attributes().isDirectory() ? withoutDisabledSuffix(name) : name;
    }

    /// Accepts HMCL's standard suffix and recognizes the user's manually added singular variant on import.
    private static String withoutDisabledSuffix(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".disabled") ? name.substring(0, name.length() - 9) : lower.endsWith(".disable") ? name.substring(0, name.length() - 8) : name;
    }

    /// Locates or creates one fixed inactive-content category, validating both directory levels against links.
    private static @Nullable Path disabledDirectory(Path anchor, String category, boolean create) throws IOException {
        Path root = anchor.toAbsolutePath().normalize().resolve(".hmcl-ai-disabled");
        if (create) root = directory(anchor.toAbsolutePath().normalize(), ".hmcl-ai-disabled");
        else { if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return null; checkedChild(anchor, root); }
        Path path = root.resolve(category);
        if (create) return directory(root, category);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        checkedChild(root, path); if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("禁用目录无效。");
        return path;
    }

    /// Creates one recovery directory and rejects an existing link or file in its place.
    private static Path directory(Path parent, String name) throws IOException {
        Path path = parent.resolve(name);
        try { Files.createDirectory(path); } catch (FileAlreadyExistsException ignored) { /* Validate the existing directory below. */ }
        checkedChild(parent, path);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("恢复目录不可用，未移除内容。");
        return path;
    }

    /// Rejects traversal, symlinks and Windows junctions rather than resolving them as removal targets.
    private static void checkedChild(Path parent, Path child) throws IOException {
        Path root = parent.toAbsolutePath().normalize(), path = child.toAbsolutePath().normalize();
        if (!root.equals(path.getParent()) || Files.isSymbolicLink(path) || !path.toRealPath().equals(root.toRealPath().resolve(path.getFileName())))
            throw new IOException("拒绝移除目录外的文件或链接。");
    }
}
