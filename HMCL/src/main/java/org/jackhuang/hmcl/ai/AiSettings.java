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
import org.jackhuang.hmcl.game.HMCLGameRepository;
import org.jackhuang.hmcl.setting.*;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;

import java.io.IOException;
import java.util.*;

/// Reads and edits a documented allowlist through HMCL properties on the JavaFX thread.
@NotNullByDefault
public final class AiSettings {
    /// Launcher preferences that can only be changed in global scope.
    private static final @Unmodifiable Set<String> LAUNCHER_KEYS = Set.of("animation_enabled", "download_threads", "auto_download_threads", "download_source");

    /// Utility class.
    private AiSettings() { }

    /// Returns global defaults and the captured instance's effective settings without account or credential fields.
    public static JsonObject read(AiGameContext context) {
        LauncherSettings launcher = SettingsManager.settings();
        GameSettings.Preset defaults = SettingsManager.getDefaultGameSettingsPresetOrCreate();
        JsonObject result = new JsonObject();
        JsonObject global = new JsonObject();
        global.addProperty("default_isolation", defaults.defaultIsolationTypeProperty().getValue().name().toLowerCase(Locale.ROOT));
        global.addProperty("auto_memory", defaults.autoMemoryProperty().getValue());
        global.addProperty("max_memory_mb", defaults.maxMemoryProperty().getValue());
        global.addProperty("java_auto", defaults.javaTypeProperty().getValue() == JavaVersionType.AUTO);
        global.addProperty("show_logs", defaults.showLogsProperty().getValue());
        global.addProperty("animation_enabled", !launcher.animationDisabledProperty().get());
        global.addProperty("download_threads", launcher.downloadThreadsProperty().get());
        global.addProperty("auto_download_threads", launcher.autoDownloadThreadsProperty().get());
        global.addProperty("download_source", launcher.fileDownloadSourceProperty().get().name().toLowerCase(Locale.ROOT));
        result.add("global", global);
        if (context.instanceId() != null && context.repository().hasVersion(context.instanceId())) {
            String id = context.instanceId();
            @Nullable GameSettings.Instance settings = context.repository().getInstanceGameSettings(id);
            JsonObject instance = new JsonObject();
            instance.addProperty("id", id);
            instance.addProperty("version_isolation", context.repository().isModpack(id) || settings != null && settings.getOverrideProperties().contains(GameSettings.PROPERTY_RUNNING_DIRECTORY));
            instance.addProperty("auto_memory", context.repository().getEffectiveGameSettings(id).getInheritable(GameSettings::autoMemoryProperty));
            result.add("instance", instance);
        }
        result.addProperty("global_isolation_effect", "全局默认隔离策略作用于之后新建的实例；已有实例需要显式指定 apply_to_existing。切换隔离只改变目录设置，不搬移原文件。");
        return result;
    }

    /// Applies one validated setting and reports its exact scope; callers wait for HMCL's ordinary persistence queue.
    public static String update(AiGameContext context, String scope, String key, JsonElement value, boolean applyExisting) throws IOException {
        if (!List.of("global", "instance").contains(scope)) throw new IOException("设置范围只能为 global 或 instance。");
        if (LAUNCHER_KEYS.contains(key)) {
            if (!scope.equals("global")) throw new IOException("这是启动器全局设置，请指定 global 范围。");
            if (SettingsManager.hasReadOnlyCoreSettings()) throw new IOException("启动器配置处于只读状态，无法保存。");
            LauncherSettings settings = SettingsManager.settings();
            switch (key) {
                case "animation_enabled" -> settings.animationDisabledProperty().set(!bool(value));
                case "download_threads" -> settings.downloadThreadsProperty().set(integer(value, 1, 64));
                case "auto_download_threads" -> settings.autoDownloadThreadsProperty().set(bool(value));
                case "download_source" -> {
                    DownloadSource source = enumeration(DownloadSource.class, value);
                    settings.versionListSourceProperty().set(source); settings.fileDownloadSourceProperty().set(source);
                }
                default -> throw new IOException("不支持的启动器设置。");
            }
            return "已保存启动器全局设置：" + key + " = " + value;
        }
        if (scope.equals("instance")) {
            String id = context.requireInstance();
            if (key.equals("default_isolation")) throw new IOException("默认隔离策略属于全局设置，当前实例请使用 version_isolation。");
            GameSettings.Instance settings = editable(context.repository(), id);
            if (key.equals("version_isolation")) {
                setIsolation(context.repository(), id, settings, bool(value));
                return "已保存当前实例 " + id + " 的版本隔离 = " + value + "。原 mods、存档、配置仍在原目录，未搬移文件。";
            }
            String property = applyGame(settings, key, value);
            settings.getOverrideProperties().add(property);
            return "已保存当前实例 " + id + " 的设置：" + key + " = " + value;
        }
        if (SettingsManager.isGameSettingsReadOnly() || SettingsManager.hasReadOnlyCoreSettings()) throw new IOException("全局游戏预设无法保存。");
        GameSettings.Preset preset = SettingsManager.getDefaultGameSettingsPresetOrCreate();
        if (key.equals("version_isolation") || key.equals("default_isolation")) {
            DefaultIsolationType mode = key.equals("version_isolation") ? (bool(value) ? DefaultIsolationType.ALWAYS : DefaultIsolationType.NEVER) : enumeration(DefaultIsolationType.class, value);
            Map<String, GameSettings.Instance> existing = new LinkedHashMap<>();
            if (applyExisting) {
                for (var version : context.repository().getVersions()) {
                    if (!context.repository().isModpack(version.getId())) existing.put(version.getId(), editable(context.repository(), version.getId()));
                }
            }
            preset.defaultIsolationTypeProperty().setValue(mode);
            for (var entry : existing.entrySet()) {
                boolean enabled = mode == DefaultIsolationType.ALWAYS || mode == DefaultIsolationType.MODDED
                        && org.jackhuang.hmcl.download.LibraryAnalyzer.analyze(context.repository().getVersion(entry.getKey()).resolvePreservingPatches(context.repository()),
                                context.repository().getGameVersion(entry.getKey()).orElse(null)).hasModLoader();
                setIsolation(context.repository(), entry.getKey(), entry.getValue(), enabled);
            }
            return "已保存全局默认版本隔离策略：" + mode + "，作用于之后新建的实例。"
                    + (applyExisting ? "另外更新了当前游戏目录中的 " + existing.size() + " 个已有实例。目录内容未搬移。" : "已有实例的目录设置保持原状。");
        }
        applyGame(preset, key, value);
        return "已保存全局默认游戏预设：" + key + " = " + value + "。已有实例的显式覆盖设置优先。";
    }

    /// Applies the same typed game setting to a preset or instance, returning its override-property name.
    static String applyGame(GameSettings settings, String key, JsonElement value) throws IOException {
        return switch (key) {
            case "auto_memory" -> { settings.autoMemoryProperty().setValue(bool(value)); yield GameSettings.PROPERTY_AUTO_MEMORY; }
            case "max_memory_mb" -> {
                int memory = integer(value, 256, 65536);
                @Nullable Integer minimum = settings.minMemoryProperty().getValue();
                if (minimum != null && minimum > memory) throw new IOException("最大内存不能小于当前最小内存设置。");
                settings.maxMemoryProperty().setValue(memory);
                settings.autoMemoryProperty().setValue(false);
                if (settings instanceof GameSettings.Instance instance) instance.getOverrideProperties().add(GameSettings.PROPERTY_AUTO_MEMORY);
                yield GameSettings.PROPERTY_MAX_MEMORY;
            }
            case "java_auto" -> {
                if (!bool(value)) throw new IOException("此接口只支持恢复自动选择 Java；指定运行时请使用游戏设置页面。");
                settings.javaTypeProperty().setValue(JavaVersionType.AUTO); yield GameSettings.PROPERTY_JAVA_TYPE;
            }
            case "show_logs" -> { settings.showLogsProperty().setValue(bool(value)); yield GameSettings.PROPERTY_SHOW_LOGS; }
            case "game_window" -> { settings.windowTypeProperty().setValue(enumeration(GameWindowType.class, value)); yield GameSettings.PROPERTY_WINDOW_TYPE; }
            case "launcher_visibility" -> { settings.launcherVisibilityProperty().setValue(enumeration(LauncherVisibility.class, value)); yield GameSettings.PROPERTY_LAUNCHER_VISIBILITY; }
            default -> throw new IOException("不支持的游戏设置项。");
        };
    }

    /// Refuses changes to an instance whose settings cannot safely be saved.
    private static GameSettings.Instance editable(HMCLGameRepository repository, String id) throws IOException {
        @Nullable GameSettings.Instance settings = repository.getInstanceGameSettingsOrCreate(id);
        if (settings == null || repository.isInstanceGameSettingsReadOnly(id)) throw new IOException("实例配置无法保存：" + id);
        return settings;
    }

    /// Matches HMCL's own isolation toggle semantics without moving or deleting any game files.
    private static void setIsolation(HMCLGameRepository repository, String id, GameSettings.Instance settings, boolean enabled) throws IOException {
        if (!enabled && repository.isModpack(id)) throw new IOException("整合包必须使用独立运行目录，不能关闭隔离。");
        applyIsolationFlag(settings, enabled);
    }

    /// Preserves an existing custom isolated directory when enabling isolation repeatedly.
    static void applyIsolationFlag(GameSettings.Instance settings, boolean enabled) {
        if (enabled && !settings.getOverrideProperties().contains(GameSettings.PROPERTY_RUNNING_DIRECTORY)) {
            settings.runningDirectoryProperty().setValue(""); settings.getOverrideProperties().add(GameSettings.PROPERTY_RUNNING_DIRECTORY);
        }
        else if (!enabled) settings.getOverrideProperties().remove(GameSettings.PROPERTY_RUNNING_DIRECTORY);
    }

    /// Accepts real JSON booleans only, avoiding silent coercion of arbitrary model text.
    private static boolean bool(JsonElement value) throws IOException {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IOException("此设置需要 true 或 false。");
        return value.getAsBoolean();
    }

    /// Validates integer settings without truncating fractional model output.
    private static int integer(JsonElement value, int minimum, int maximum) throws IOException {
        try {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new ArithmeticException();
            int number = value.getAsBigDecimal().intValueExact();
            if (number < minimum || number > maximum) throw new ArithmeticException();
            return number;
        } catch (RuntimeException e) { throw new IOException("整数设置范围应为 " + minimum + " 至 " + maximum + "。", e); }
    }

    /// Parses an allowlisted enumeration rather than accepting arbitrary launcher commands or paths.
    private static <T extends Enum<T>> T enumeration(Class<T> type, JsonElement value) throws IOException {
        try { return Enum.valueOf(type, value.getAsString().toUpperCase(Locale.ROOT)); }
        catch (RuntimeException e) { throw new IOException("设置值不受支持：" + type.getSimpleName(), e); }
    }
}
