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
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.*;

/// Checks resource-pack archive identity without applying any mod-loader constraint or executing its contents.
@NotNullByDefault
final class AiResourcePack {
    /// Utility class.
    private AiResourcePack() { }

    /// Requires bounded root pack metadata; game compatibility is separately verified against platform version declarations.
    static void verify(Path archive) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            @Nullable ZipEntry entry = zip.getEntry("pack.mcmeta");
            if (entry == null || entry.isDirectory()) throw new IOException("资源包缺少根目录 pack.mcmeta，未安装。");
            try (InputStream input = zip.getInputStream(entry)) {
                byte[] bytes = input.readNBytes(1024 * 1024 + 1);
                if (bytes.length > 1024 * 1024) throw new IOException("资源包元数据过大，未安装。");
                JsonObject metadata = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                if (!metadata.has("pack") || !metadata.get("pack").isJsonObject()) throw new IOException("资源包 pack.mcmeta 缺少 pack 声明，未安装。");
            }
        } catch (RuntimeException e) { throw new IOException("资源包元数据不是有效 JSON，未安装。", e); }
    }
}
