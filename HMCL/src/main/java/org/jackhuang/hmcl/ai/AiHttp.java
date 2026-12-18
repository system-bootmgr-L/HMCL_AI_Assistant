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

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import java.util.Set;

/// Bounded HTTPS requests with explicit timeouts, no credential-bearing redirects, and verified downloads.
@NotNullByDefault
public final class AiHttp {
    /// Structured remote failure used for bounded retries without repeating any local operation.
    @NotNullByDefault
    public static final class ServiceException extends IOException {
        /// Remote HTTP status; response bodies and credentials are deliberately excluded.
        private final int status;

        /// Creates a safe, actionable error for a provider response.
        public ServiceException(int status) {
            super(switch (status) {
                case 401, 403 -> "认证失败，请检查 API Key 或访问权限（HTTP " + status + "）。";
                case 402 -> "API 账户余额不足（HTTP 402）。";
                case 404 -> "API 地址或模型不存在，请检查 API 设置（HTTP 404）。";
                case 429 -> "API 请求过于频繁，请稍后重试（HTTP 429）。";
                case 500, 502, 503, 504 -> "AI 服务暂时繁忙或不可用（HTTP " + status + "），请稍后重试。";
                default -> "远程服务请求失败（HTTP " + status + "）。";
            });
            this.status = status;
        }

        /// Whether retrying this rejected request is appropriate.
        public boolean retryable() { return status == 429 || status == 500 || status == 502 || status == 503 || status == 504; }

        /// Returns the status without exposing the response body or credentials.
        public int status() { return status; }
    }

    /// Maximum JSON response size, including model replies.
    private static final int JSON_LIMIT = 4 * 1024 * 1024;

    /// Utility class.
    private AiHttp() { }

    /// Sends JSON without automatically following redirects to a different credential destination.
    public static JsonElement json(String url, @Nullable JsonObject body, String key) throws IOException {
        return requestJson(url, body, key, java.util.Map.of());
    }

    /// Fetches fixed metadata endpoints with service-specific headers, without forwarding them on redirects.
    static JsonElement jsonWithHeaders(String url, java.util.Map<String, String> headers) throws IOException {
        return requestJson(url, null, "", headers);
    }

    /// Executes a bounded JSON request using only the caller-supplied authentication scheme.
    private static JsonElement requestJson(String url, @Nullable JsonObject body, String key, java.util.Map<String, String> headers) throws IOException {
        HttpURLConnection connection = connection(url);
        headers.forEach(connection::setRequestProperty);
        try {
            if (!key.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + key);
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
            }
            int status = connection.getResponseCode();
            if (status / 100 != 2) {
                // Do not echo response bodies, URLs, headers, or credentials from remote errors.
                throw new ServiceException(status);
            }
            try (InputStream input = connection.getInputStream()) {
                byte[] bytes = input.readNBytes(JSON_LIMIT + 1);
                if (bytes.length > JSON_LIMIT) throw new IOException("服务响应过大。");
                try { return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)); }
                catch (JsonParseException e) { throw new IOException("服务返回了无效 JSON。", e); }
            }
        } finally { connection.disconnect(); }
    }

    /// Downloads an official platform CDN file and verifies its metadata size and platform checksum.
    public static void download(JsonObject file, Path destination, long limit) throws IOException {
        URI uri = URI.create(file.get("url").getAsString());
        boolean curseForge = file.has("source") && "curseforge".equals(file.get("source").getAsString());
        validateDownload(uri, curseForge);
        long expectedSize = file.get("size").getAsLong();
        String algorithm = curseForge ? "sha1" : "sha512";
        String expected = file.getAsJsonObject("hashes").get(algorithm).getAsString();
        if (expectedSize < 1 || expectedSize > limit || !expected.matches(curseForge ? "[0-9a-fA-F]{40}" : "[0-9a-fA-F]{128}"))
            throw new IOException("文件大小或校验信息无效。");
        HttpURLConnection connection = connection(uri.toString());
        for (int redirects = 0; connection.getResponseCode() / 100 == 3; redirects++) {
            if (redirects >= 3) { connection.disconnect(); throw new IOException("下载重定向过多。"); }
            @Nullable String location = connection.getHeaderField("Location");
            connection.disconnect();
            if (location == null) throw new IOException("下载重定向无效。");
            uri = uri.resolve(location);
            validateDownload(uri, curseForge);
            connection = connection(uri.toString());
        }
        try {
            if (connection.getResponseCode() != 200) throw new IOException("下载失败，请稍后重试。");
            MessageDigest digest = digest(curseForge ? "SHA-1" : "SHA-512");
            long total = 0;
            try (InputStream input = connection.getInputStream(); OutputStream output = Files.newOutputStream(destination)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("操作已停止。");
                    total += count;
                    if (total > expectedSize || total > limit) throw new IOException("下载文件超过大小限制。");
                    digest.update(buffer, 0, count);
                    output.write(buffer, 0, count);
                }
            }
            if (total != expectedSize || !HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(expected))
                throw new IOException("文件校验失败，未安装该文件。");
        } finally { connection.disconnect(); }
    }

    /// Restricts redirects and initial downloads to the selected platform's official CDN hosts.
    static void validateDownload(URI uri, boolean curseForge) throws IOException {
        @Unmodifiable Set<String> hosts = curseForge ? java.util.Set.of("edge.forgecdn.net", "mediafilez.forgecdn.net", "media.forgecdn.net") : java.util.Set.of("cdn.modrinth.com");
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || !hosts.contains(uri.getHost().toLowerCase(java.util.Locale.ROOT))
                || uri.getUserInfo() != null || uri.getPort() != -1) throw new IOException("拒绝非所选平台官方 CDN 下载地址。");
    }

    /// Computes the same digest used by Modrinth file metadata.
    public static String hash(Path path) throws IOException {
        return hash(path, "SHA-512");
    }

    /// Computes a metadata-selected checksum for duplicate-file detection.
    static String hash(Path path, String algorithm) throws IOException {
        MessageDigest digest = digest(algorithm);
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /// Obtains a mandatory JDK SHA checksum implementation.
    private static MessageDigest digest(String algorithm) {
        try { return MessageDigest.getInstance(algorithm); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    /// Creates a direct HTTPS connection with finite timeouts and a Modrinth-compatible user agent.
    private static HttpURLConnection connection(String url) throws IOException {
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
            throw new IOException("仅支持 HTTPS 服务。");
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(120000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("User-Agent", "HMCL-AI/1.0 (https://github.com/HMCL-dev/HMCL)");
        connection.setRequestProperty("Accept", "application/json");
        return connection;
    }
}
