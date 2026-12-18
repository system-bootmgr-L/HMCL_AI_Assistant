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

/// Optional deterministic RGB replacement on a detached skin; alpha, originals and accounts remain unchanged.
@NotNullByDefault
final class AiSkinColors {
    /// One standard skin UV area, including an overlay when requested by its body-part group.
    @NotNullByDefault private record Area(int x, int y, int width, int height) { }

    /// Utility class.
    private AiSkinColors() { }

    /// Requires both the saved opt-in and an explicit user color request before any pixel replacement.
    static void authorize(boolean enabled, String request) throws IOException {
        if (!enabled) throw new IOException("AI 皮肤改色已关闭，请在 AI 助手 → API 设置开启“允许 AI 按请求修改皮肤颜色（生成副本）”后再试；手动编辑器仍可使用。");
        boolean accepted = false;
        for (String clause : request.split("[，,；;。\n]")) {
            boolean color = clause.matches("(?is).*(改色|换色|(?:改|换|修改|替换).*(?:颜色|红|蓝|绿|黑|白|黄|紫|橙|粉)|recolou?r|replace.*colou?r|change.*colou?r).*");
            if (!color) continue;
            if (clause.matches("(?is).*(不要|不允许|禁止|取消|别|do not|don't).*(改色|换色|(?:改|换|修改|替换).*(?:颜色|红|蓝|绿|黑|白|黄|紫|橙|粉)|recolou?r|colou?r).*")) throw new IOException("用户没有同意这次改色，未生成副本。");
            if (!clause.matches("(?is).*(如何|怎么|怎样|教程|介绍|是否|how to|whether|explain).*")) accepted = true;
        }
        if (!accepted) throw new IOException("需要用户明确提出皮肤颜色修改要求，开关本身不授权自动改色。");
    }

    /// Returns a small dominant-color summary only when the user has enabled the AI color feature.
    static JsonArray palette(AiSkinStore.Asset asset) throws IOException {
        AiSkinImage image = AiSkinImage.read(asset.png()); Map<Integer, Integer> counts = new HashMap<>();
        for (int y = 0; y < image.height(); y++) for (int x = 0; x < image.width(); x++) { int pixel = image.pixel(x, y); if ((pixel >>> 24) != 0) counts.merge(pixel & 0xffffff, 1, Integer::sum); }
        JsonArray result = new JsonArray();
        counts.entrySet().stream().sorted(Map.Entry.<Integer, Integer>comparingByValue().reversed()).limit(16).forEach(entry -> { JsonObject item = new JsonObject(); item.addProperty("rgb", String.format(Locale.ROOT, "#%06X", entry.getKey())); item.addProperty("pixels", entry.getValue()); result.add(item); }); return result;
    }

    /// Replaces matching nontransparent pixels in a standard region, preserving the original alpha channel.
    static AiSkinStore.Asset replace(AiSkinStore store, String id, String source, String target, String region, int tolerance) throws IOException {
        if (tolerance < 0 || tolerance > 64) throw new IOException("颜色容差范围为 0 至 64。");
        int from = rgb(source), to = rgb(target); AiSkinStore.Asset original = store.get(id); AiSkinImage image = AiSkinImage.read(original.png()); int changed = 0;
        for (Area area : areas(region)) {
            for (int y = area.y(); y < Math.min(image.height(), area.y() + area.height()); y++) {
                for (int x = area.x(); x < area.x() + area.width(); x++) {
                    int pixel = image.pixel(x, y); if ((pixel >>> 24) == 0) continue;
                    int difference = Math.max(Math.abs((pixel >>> 16 & 255) - (from >>> 16 & 255)), Math.max(Math.abs((pixel >>> 8 & 255) - (from >>> 8 & 255)), Math.abs((pixel & 255) - (from & 255))));
                    if (difference <= tolerance && (pixel & 0xffffff) != to) { image.paint(x, y, pixel & 0xff000000 | to); changed++; }
                }
            }
        }
        if (changed == 0) throw new IOException("该区域没有匹配的可替换颜色，未生成修改副本。");
        return store.add("recolored-" + original.name(), image.png());
    }

    /// Accepts RGB colors only so model arguments cannot silently remove or change transparency.
    private static int rgb(String value) throws IOException { if (!value.matches("#[0-9A-Fa-f]{6}")) throw new IOException("颜色需要 #RRGGBB 格式。"); return Integer.parseInt(value.substring(1), 16); }

    /// Uses a closed set of standard UV regions instead of arbitrary executable or file-edit arguments.
    private static @Unmodifiable List<Area> areas(String region) throws IOException {
        return switch (region) {
            case "all" -> List.of(new Area(0, 0, 64, 64));
            case "head" -> List.of(new Area(0, 0, 64, 16));
            case "body" -> List.of(new Area(16, 16, 24, 16), new Area(16, 32, 24, 16));
            case "arms" -> List.of(new Area(40, 16, 24, 16), new Area(40, 32, 24, 16), new Area(32, 48, 32, 16));
            case "legs" -> List.of(new Area(0, 16, 16, 16), new Area(0, 32, 16, 16), new Area(0, 48, 32, 16));
            default -> throw new IOException("不支持的皮肤区域。");
        };
    }
}
