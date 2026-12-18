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

import org.jetbrains.annotations.NotNullByDefault;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.ArrayDeque;
import java.util.Deque;

/// Lossless local skin pixels and bounded manual undo history; no model-directed pixel-edit method is exposed.
@NotNullByDefault
final class AiSkinImage {
    /// Fixed Minecraft skin width.
    private final int width;
    /// Legacy or modern skin height.
    private final int height;
    /// Editable ARGB pixels, never shared with an attachment or account skin.
    private int[] pixels;
    /// At most fifty completed stroke snapshots.
    private final Deque<int[]> undo = new ArrayDeque<>();
    /// Reverted snapshots available for redo.
    private final Deque<int[]> redo = new ArrayDeque<>();

    /// Captures independent pixels from one validated image.
    private AiSkinImage(BufferedImage image) { width = image.getWidth(); height = image.getHeight(); pixels = image.getRGB(0, 0, width, height, null, 0, width); }

    /// Validates the real PNG header and dimensions before fully decoding or allocating an image.
    static AiSkinImage read(byte[] png) throws IOException {
        if (png.length > 1024 * 1024) throw new IOException("皮肤 PNG 不能超过 1 MB。");
        try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(png))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("请上传有效的 PNG 皮肤。");
            var reader = readers.next();
            try {
                reader.setInput(input);
                if (!reader.getFormatName().equalsIgnoreCase("png") || reader.getWidth(0) != 64 || !validHeight(reader.getHeight(0))) throw new IOException("皮肤必须是 64×64 或 64×32 的 PNG 图片。");
                return new AiSkinImage(reader.read(0));
            } finally { reader.dispose(); }
        }
    }

    /// Creates an empty modern skin for explicit manual drawing.
    static AiSkinImage blank() { return new AiSkinImage(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)); }

    /// Accepts the two standard upload dimensions used by HMCL's skin upload interface.
    private static boolean validHeight(int height) { return height == 32 || height == 64; }

    /// Returns the texture width.
    int width() { return width; }

    /// Returns the texture height.
    int height() { return height; }

    /// Returns an exact ARGB value without normalizing away transparency.
    int pixel(int x, int y) { if (x < 0 || y < 0 || x >= width || y >= height) throw new IllegalArgumentException("Pixel outside skin"); return pixels[y * width + x]; }

    /// Starts one user stroke; drag events within that stroke share a single undo checkpoint.
    void beginStroke() { undo.addLast(pixels.clone()); while (undo.size() > 50) undo.removeFirst(); redo.clear(); }

    /// Changes a manually selected pixel only inside the texture.
    void paint(int x, int y, int argb) { if (x >= 0 && y >= 0 && x < width && y < height) pixels[y * width + x] = argb; }

    /// Draws continuous user strokes even when mouse events skip canvas cells.
    void line(int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0), sx = x0 < x1 ? 1 : -1, dy = -Math.abs(y1 - y0), sy = y0 < y1 ? 1 : -1, error = dx + dy;
        while (true) { paint(x0, y0, argb); if (x0 == x1 && y0 == y1) break; int doubled = 2 * error; if (doubled >= dy) { error += dy; x0 += sx; } if (doubled <= dx) { error += dx; y0 += sy; } }
    }

    /// Restores one complete user stroke if available.
    void undo() { if (!undo.isEmpty()) { redo.addLast(pixels.clone()); pixels = undo.removeLast(); } }

    /// Reapplies one reverted user stroke if available.
    void redo() { if (!redo.isEmpty()) { undo.addLast(pixels.clone()); pixels = redo.removeLast(); } }

    /// Encodes a fresh PNG without changing the source file or converting it to JPEG.
    byte[] png() throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB); image.setRGB(0, 0, width, height, pixels, 0, width);
        ByteArrayOutputStream output = new ByteArrayOutputStream(); if (!ImageIO.write(image, "png", output)) throw new IOException("皮肤 PNG 编码失败。"); return output.toByteArray();
    }
}
