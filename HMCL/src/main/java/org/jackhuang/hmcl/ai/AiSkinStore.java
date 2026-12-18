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
import java.security.*;
import java.util.*;

/// Bounded conversation-local skin assets; provider context contains IDs and dimensions, never PNG bytes or local paths.
@NotNullByDefault
final class AiSkinStore {
    /// Lossless immutable PNG plus safe display metadata.
    @NotNullByDefault record Asset(String id, String name, byte @Unmodifiable [] png, int height) {
        /// Owns a defensive PNG copy.
        Asset { png = png.clone(); }

        /// Returns another copy so an editor cannot mutate the registered source asset.
        @Override public byte @Unmodifiable [] png() { return png.clone(); }
    }

    /// User-selected and user-edited assets retained until chat clear or launcher exit.
    private final Map<String, Asset> assets = new LinkedHashMap<>();

    /// Registers a bounded standard skin and deduplicates it by its complete lossless encoded content.
    synchronized Asset add(String name, byte[] bytes) throws IOException {
        AiSkinImage image = AiSkinImage.read(bytes); byte[] png = image.png(); String id = "skin-" + hash(png);
        @Nullable Asset previous = assets.get(id); if (previous != null) return previous;
        if (assets.size() >= 24) throw new IOException("本次对话最多保留 24 个皮肤，请清空对话后再添加。");
        String safeName = name.replaceAll("[\\r\\n\\p{Cntrl}]", " "); if (safeName.length() > 120) safeName = safeName.substring(0, 120);
        Asset asset = new Asset(id, safeName, png, image.height()); assets.put(id, asset); return asset;
    }

    /// Returns an existing opaque ID only; the model cannot supply a file path or URL.
    synchronized Asset get(String id) throws IOException { @Nullable Asset asset = assets.get(id); if (asset == null) throw new IOException("皮肤 ID 不存在，请先添加 PNG 皮肤或打开皮肤编辑器。"); return asset; }

    /// Produces a detached immutable list for the local chooser.
    synchronized @Unmodifiable List<Asset> all() { return List.copyOf(assets.values()); }

    /// Clears local bytes when the conversation is explicitly discarded.
    synchronized void clear() { assets.clear(); }

    /// Whitelists only attachment IDs, filenames and dimensions for AI tools.
    synchronized JsonArray describe() {
        JsonArray result = new JsonArray();
        for (Asset asset : assets.values()) { JsonObject item = new JsonObject(); item.addProperty("skin_id", asset.id()); item.addProperty("name", asset.name()); item.addProperty("width", 64); item.addProperty("height", asset.height()); result.add(item); }
        return result;
    }

    /// Uses a deterministic content name rather than any model-supplied destination.
    static String hash(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); } }
}
