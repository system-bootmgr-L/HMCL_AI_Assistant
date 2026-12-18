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

import com.google.gson.Gson;
import org.jackhuang.hmcl.Metadata;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;

/// Local AI preferences. The key is stored separately from HMCL's exportable configuration.
@NotNullByDefault
public final class AiConfig {
    /// Persistent configuration path for this OS user.
    private static final Path FILE = Metadata.HMCL_USER_HOME.resolve("ai-assistant.json");
    /// Whether first-run setup has been completed, including explicitly skipping AI.
    public boolean initialized;
    /// HTTPS API root in Chat Completions format.
    public String endpoint = "https://api.deepseek.com";
    /// Default model from DeepSeek's current model catalog; editable by the user.
    public String model = "deepseek-flash";
    /// User-supplied API credential; never added to chat or game logs.
    public String apiKey = "";
    /// Whether explicit user requests may install content and repair files automatically.
    public boolean allowChanges = true;
    /// Shared opt-in for removing, disabling and re-enabling explicitly requested content; retains the v11 saved value.
    public boolean allowDeletion;
    /// Persistent user switch allowing compatible beta and alpha content, including required dependencies.
    public boolean allowPreviewReleases;
    /// Optional user-controlled AI RGB replacement on detached skin copies; disabled by default.
    public boolean allowSkinColorEdits;
    /// AI interface language, independent of the main launcher language.
    public String uiLanguage = "zh_CN";
    /// Concrete composer send combination; absent legacy fields adopt Enter-to-send.
    public String sendShortcut = "Enter";
    /// Primary line-break combination.
    public String newlineShortcut = "Shift+Enter";
    /// Alternate line-break combination.
    public String alternateNewlineShortcut = "Ctrl+Enter";
    /// Exact modifier-plus-click gesture for external links; older settings default to Ctrl+Click.
    public String openLinkShortcut = "Ctrl+Click";
    /// Whether tools may send redacted game logs to the configured provider.
    public boolean shareLogs;

    /// Loads settings without silently replacing an unreadable or corrupt saved credential.
    public static AiConfig load() throws IOException {
        return load(FILE);
    }

    /// Loads a specific file, allowing isolated persistence verification without the user's real settings.
    static AiConfig load(Path file) throws IOException {
        if (!Files.exists(file)) return new AiConfig();
        try {
            @Nullable AiConfig config = new Gson().fromJson(Files.readString(file), AiConfig.class);
            if (config == null || config.endpoint == null || config.model == null || config.apiKey == null)
                throw new IOException("AI 配置文件不完整，请在 AI 设置中重新保存。");
            if (config.sendShortcut == null) config.sendShortcut = "Enter";
            if (config.newlineShortcut == null) config.newlineShortcut = "Shift+Enter";
            if (config.alternateNewlineShortcut == null) config.alternateNewlineShortcut = "Ctrl+Enter";
            if (config.openLinkShortcut == null) config.openLinkShortcut = "Ctrl+Click";
            if (!"en".equals(config.uiLanguage)) config.uiLanguage = "zh_CN";
            return config;
        } catch (RuntimeException e) {
            throw new IOException("AI 配置文件损坏，请在 AI 设置中重新保存。", e);
        }
    }

    /// Validates the destination before a credential can be transmitted.
    public void validate() {
        URI uri = URI.create(endpoint.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalArgumentException("API 地址必须是有效的 HTTPS 地址，且不能包含账号、查询参数或片段。");
        if (apiKey.isBlank() || apiKey.contains("\n") || apiKey.contains("\r"))
            throw new IllegalArgumentException("请输入有效的 API Key。");
        if (model.isBlank()) throw new IllegalArgumentException("请输入模型名称。");
        AiInputBindings.from(this);
        AiLinkBindings.parse(openLinkShortcut);
    }

    /// Saves through a temporary file, retaining the previous complete configuration on failure.
    public void save() throws IOException {
        save(FILE);
    }

    /// Writes settings to a chosen file with atomic replacement where supported.
    void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "ai-settings-", ".tmp");
        try {
            if (Files.getFileStore(temporary).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString("rw-------"));
            Files.writeString(temporary, new Gson().toJson(this), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
