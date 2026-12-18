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
import java.util.*;

/// Applies user-approved release channels after exact Minecraft and loader filtering for either download platform.
@NotNullByDefault
final class AiReleaseSelector {
    /// Utility class.
    private AiReleaseSelector() { }

    /// Prefers an approved preview when requested, otherwise a stable release; never silently permits a preview.
    static JsonObject choose(JsonArray versions, JsonObject project, String type, String minecraft, String loader, AiConsent consent) throws IOException {
        consent.remember(project);
        @Unmodifiable List<JsonObject> compatible = versions.asList().stream().map(JsonElement::getAsJsonObject)
                .filter(version -> type.equals("modpack") || version.getAsJsonArray("game_versions").contains(new JsonPrimitive(minecraft)))
                .filter(version -> !type.equals("mod") || version.getAsJsonArray("loaders").contains(new JsonPrimitive(loader)))
                .sorted(Comparator.comparing((JsonObject version) -> version.has("date_published") ? version.get("date_published").getAsString() : "").reversed()).toList();
        for (JsonObject version : compatible) {
            String channel = version.get("version_type").getAsString();
            if (!channel.equals("release") && consent.directlyAllows(project, channel)) return version;
        }
        for (JsonObject version : compatible) if (version.get("version_type").getAsString().equals("release")) return version;
        for (JsonObject version : compatible) if (consent.allows(project, version.get("version_type").getAsString())) return version;
        for (JsonObject version : compatible) {
            String channel = version.get("version_type").getAsString();
            if (Set.of("beta", "alpha").contains(channel)) throw consent.requestPreview(project, type, channel);
        }
        throw new IOException("没有找到匹配当前 Minecraft、加载器和发布渠道的可用版本。");
    }
}
