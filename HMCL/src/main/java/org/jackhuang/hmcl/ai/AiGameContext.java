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

import com.google.gson.JsonObject;
import org.jackhuang.hmcl.download.LibraryAnalyzer;
import org.jackhuang.hmcl.game.HMCLGameRepository;
import org.jackhuang.hmcl.game.Version;
import org.jackhuang.hmcl.setting.GameDirectoryManager;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.*;

/// Captures the selected instance once per user turn so navigation cannot retarget an operation.
@NotNullByDefault
public record AiGameContext(HMCLGameRepository repository, @Nullable String instanceId,
                            String gameVersion, String loader) {
    /// Captures current launcher selection on the JavaFX thread.
    public static AiGameContext capture() {
        HMCLGameRepository repository = GameDirectoryManager.getSelectedRepository();
        @Nullable String id = repository.getSelectedInstance();
        return of(repository, id);
    }

    /// Explicitly binds a newly created instance without consulting an unrelated current selection.
    public static AiGameContext forInstance(HMCLGameRepository repository, String id) { return of(repository, id); }

    /// Refreshes metadata for the same target, including a loader installed during this turn.
    public AiGameContext refresh() {
        AiGameContext latest = of(repository, instanceId);
        // Installing a loader does not change Minecraft itself; retain this turn's verified base version.
        return latest.instanceId == null || !latest.gameVersion.isEmpty() ? latest
                : new AiGameContext(repository, latest.instanceId, gameVersion, latest.loader);
    }

    /// Reads metadata without consulting or changing the user's current selection.
    private static AiGameContext of(HMCLGameRepository repository, @Nullable String id) {
        if (id == null || !repository.isLoaded() || !repository.hasVersion(id))
            return new AiGameContext(repository, null, "", "");
        Version version = repository.getVersion(id).resolvePreservingPatches(repository);
        String game = repository.getGameVersion(version).orElse("");
        LibraryAnalyzer analyzer = LibraryAnalyzer.analyze(version, game);
        String loader = analyzer.has(LibraryAnalyzer.LibraryType.NEO_FORGE) ? "neoforge"
                : analyzer.has(LibraryAnalyzer.LibraryType.FORGE) ? "forge"
                : analyzer.has(LibraryAnalyzer.LibraryType.QUILT) ? "quilt"
                : analyzer.has(LibraryAnalyzer.LibraryType.FABRIC) ? "fabric" : "";
        return new AiGameContext(repository, id, game, loader);
    }

    /// Validates that the captured instance still exists.
    public String requireInstance() throws IOException {
        if (instanceId == null || !repository.hasVersion(instanceId))
            throw new IOException("请先在AI页面上方选择一个已安装的游戏实例。");
        return instanceId;
    }

    /// Builds minimal model context without accounts, paths, or launch credentials.
    public JsonObject describe() {
        JsonObject result = new JsonObject();
        result.addProperty("instance", instanceId == null ? "未选择" : instanceId);
        result.addProperty("minecraft", gameVersion);
        result.addProperty("loader", loader.isEmpty() ? "vanilla" : loader);
        result.addProperty("launcherJava", System.getProperty("java.version"));
        result.addProperty("java_notice", "launcherJava仅为启动器运行时，不是游戏运行时，不能据此判断游戏Java版本错误。");
        return result;
    }

    /// Returns an instance-relative path, rejecting traversal and links outside the game directory.
    public Path safePath(String relative) throws IOException {
        Path root = repository.getRunDirectory(requireInstance()).toAbsolutePath().normalize();
        Path path = root.resolve(relative).normalize();
        if (!path.startsWith(root) || path.equals(root)) throw new IOException("无效的实例内路径。");
        Path realRoot = root.toRealPath();
        @Nullable Path current = path;
        while (current != null && current.startsWith(root)) {
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS) && !current.toRealPath().startsWith(realRoot))
                throw new IOException("拒绝访问实例目录外的链接。");
            current = current.getParent();
        }
        return path;
    }
}
