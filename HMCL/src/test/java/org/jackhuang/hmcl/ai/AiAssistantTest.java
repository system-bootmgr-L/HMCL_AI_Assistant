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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.atomic.*;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/// Regression tests for first-run persistence, credential boundaries, and multi-round agent protocol.
@NotNullByDefault
final class AiAssistantTest {
    /// Per-test filesystem isolated from the user's actual HMCL settings.
    @TempDir Path temporary;

    /// Saving either a credential or a skip must suppress the next startup prompt.
    @Test void persistsFirstRunAndCredential() throws Exception {
        Path file = temporary.resolve("ai.json");
        AiConfig config = AiConfig.load(file);
        assertFalse(config.initialized);
        config.initialized = true;
        config.apiKey = "test-credential";
        config.save(file);
        assertTrue(AiConfig.load(file).initialized);
        assertEquals("test-credential", AiConfig.load(file).apiKey);
        config.apiKey = "";
        config.save(file);
        assertTrue(AiConfig.load(file).initialized);
        assertEquals("", AiConfig.load(file).apiKey);
    }

    /// A corrupt settings file must remain recoverable instead of silently losing a saved key.
    @Test void rejectsCorruptConfiguration() throws Exception {
        Path file = temporary.resolve("ai.json");
        Files.writeString(file, "{broken");
        assertThrows(IOException.class, () -> AiConfig.load(file));
        assertEquals("{broken", Files.readString(file));
    }

    /// Credentials must not be sent to cleartext or credential-bearing URLs.
    @Test void validatesProviderDestination() {
        AiConfig config = config();
        for (String url : new String[]{"http://example.com", "https://user:pass@example.com", "https://example.com?a=b", "https://example.com#fragment"}) {
            config.endpoint = url;
            assertThrows(IllegalArgumentException.class, config::validate);
        }
        config.endpoint = "https://api.deepseek.com/v1";
        assertDoesNotThrow(config::validate);
        assertEquals("https://api.deepseek.com/v1/chat/completions", AiClient.completionUrl(config.endpoint));
        assertEquals("https://example.com/chat/completions", AiClient.completionUrl("https://example.com/chat/completions/"));
    }

    /// Download metadata cannot traverse paths, create NTFS streams, or disguise executables as mods.
    @Test void blocksUnsafeFilenamesAndDownloadHosts() {
        for (String name : new String[]{"../bad.jar", "..\\bad.jar", "mod.jar:stream", "C:\\bad.jar", ".hidden.jar", "bad.exe", "CON.jar", "a\nb.jar"})
            assertThrows(IOException.class, () -> AiTools.safeFilename(name, ".jar"));
        assertDoesNotThrow(() -> AiTools.safeFilename("sodium-1.21.jar", ".jar"));
        JsonObject file = new JsonObject();
        file.addProperty("url", "https://example.com/mod.jar");
        assertThrows(IOException.class, () -> AiHttp.download(file, temporary.resolve("mod.jar"), 100));
        assertFalse(Files.exists(temporary.resolve("mod.jar")));
    }

    /// Logs sent for diagnosis must mask common account secrets and private paths.
    @Test void redactsCredentialsAndPaths() {
        String result = AiTools.redact("C:\\Users\\Alice\\game --accessToken SECRET --username Steve api_key=ABC authorization: Bearer TOKEN sk-private-key name@example.com 192.168.1.5:25565");
        for (String secret : new String[]{"Alice", "SECRET", "Steve", "ABC", "TOKEN", "sk-private-key", "name@example.com", "192.168.1.5"}) assertFalse(result.contains(secret), secret);
    }

    /// A declared incompatibility is relevant only when its project or pinned version is actually present.
    @Test void enforcesOnlyPresentIncompatibilities() throws Exception {
        JsonObject version = JsonParser.parseString("{\"id\":\"new-version\",\"dependencies\":[{\"dependency_type\":\"incompatible\",\"project_id\":\"other-project\",\"version_id\":null}]}").getAsJsonObject();
        var plan = java.util.Map.of("requested-project", version);
        assertDoesNotThrow(() -> AiTools.verifyIncompatibilities(plan, java.util.Map.of()));
        assertThrows(IOException.class, () -> AiTools.verifyIncompatibilities(plan, java.util.Map.of("other-project", "old-version")));
        version.getAsJsonArray("dependencies").get(0).getAsJsonObject().addProperty("version_id", "bad-version");
        assertDoesNotThrow(() -> AiTools.verifyIncompatibilities(plan, java.util.Map.of("other-project", "good-version")));
        assertThrows(IOException.class, () -> AiTools.verifyIncompatibilities(plan, java.util.Map.of("other-project", "bad-version")));
    }

    /// Provider calls receive actual operation failures and matching tool-call IDs before the final reply.
    @Test void returnsToolFailureAndThenFinalAnswer() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            assertEquals("test-key", key);
            assertFalse(request.toString().contains("test-key"));
            if (requests.getAndIncrement() == 0) return response("{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":\"repair_game\",\"arguments\":\"{}\"}}]}");
            JsonObject tool = request.getAsJsonArray("messages").asList().stream().map(JsonElement::getAsJsonObject).filter(message -> "tool".equals(message.get("role").getAsString())).reduce((before, after) -> after).orElseThrow();
            assertEquals("tool", tool.get("role").getAsString());
            assertEquals("call-1", tool.get("tool_call_id").getAsString());
            assertTrue(tool.get("content").getAsString().contains("操作失败"));
            return response("{\"role\":\"assistant\",\"content\":\"修复失败，请检查网络\",\"tool_calls\":null}");
        });
        assertTrue(client.chat(config(), new JsonObject(), "修复游戏", (name, args) -> {
            throw new IOException("模拟网络不可用");
        }, new AtomicBoolean(), activity -> { }).startsWith("修复失败，请检查网络"));
        assertEquals(2, requests.get());
    }

    /// A stop request prevents later model-directed changes in a multi-call response.
    @Test void cancellationPreventsNextTool() {
        AtomicBoolean stopped = new AtomicBoolean();
        AtomicInteger executed = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> response("{\"content\":null,\"tool_calls\":[{\"id\":\"a\",\"function\":{\"name\":\"repair_game\",\"arguments\":\"{}\"}},{\"id\":\"b\",\"function\":{\"name\":\"repair_game\",\"arguments\":\"{}\"}}]}"));
        assertThrows(IOException.class, () -> client.chat(config(), new JsonObject(), "修复", (name, args) -> {
            executed.incrementAndGet(); stopped.set(true); return "第一步完成";
        }, stopped, activity -> { }));
        assertEquals(1, executed.get());
    }

    /// Misbehaving models cannot start an unbounded number of automatic operation rounds.
    @Test void boundsAutomaticRounds() {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            requests.incrementAndGet();
            return response("{\"content\":null,\"tool_calls\":[{\"id\":\"a\",\"function\":{\"name\":\"get_context\",\"arguments\":\"{}\"}}]}");
        }, 12, 24);
        assertThrows(IOException.class, () -> client.chat(config(), new JsonObject(), "你好", (name, args) -> "{}", new AtomicBoolean(), activity -> { }));
        assertEquals(12, requests.get());
    }

    /// Busy provider responses are retried without inventing success or replaying a local change.
    @Test void retriesRejected503Requests() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            if (requests.getAndIncrement() == 0) throw new AiHttp.ServiceException(503);
            return response("{\"content\":\"服务已恢复\"}");
        });
        assertEquals("服务已恢复", client.chat(config(), new JsonObject(), "你好", (name, args) -> fail("No tool expected"), new AtomicBoolean(), activity -> { }));
        assertEquals(2, requests.get());
    }

    /// Invalid credentials must fail immediately rather than consuming repeated requests.
    @Test void doesNotRetryAuthenticationFailure() {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> { requests.incrementAndGet(); throw new AiHttp.ServiceException(401); });
        assertThrows(AiHttp.ServiceException.class, () -> client.chat(config(), new JsonObject(), "你好", (name, args) -> "", new AtomicBoolean(), activity -> { }));
        assertEquals(1, requests.get());
    }

    /// An installation request cannot finish successfully when the provider returns only prose.
    @Test void refusesProseOnlyInstallation() {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            requests.incrementAndGet();
            if (requests.get() == 1) assertEquals("required", request.get("tool_choice").getAsString());
            return response("{\"content\":\"已安装 Sodium，祝你玩得开心\"}");
        });
        IOException failure = assertThrows(IOException.class, () -> client.chat(config(), new JsonObject(), "给当前实例安装 Sodium", (name, args) -> fail("No call was returned"), new AtomicBoolean(), activity -> { }));
        assertTrue(failure.getMessage().contains("没有修改游戏文件"));
        assertEquals(2, requests.get());
    }

    /// A tutorial is conversational, while a direct install request starts the actual operation flow.
    @Test void distinguishesTutorialsFromExecution() {
        assertTrue(AiClient.requestsAction("给当前实例安装 Sodium"));
        assertFalse(AiClient.requestsAction("如何安装 Sodium？"));
        assertFalse(AiClient.requestsAction("检查已安装的模组，不要更改任何内容"));
    }

    /// Log attachments use the diagnostic tail and redact secrets before building the provider message.
    @Test void readsAndRedactsLogAttachment() throws Exception {
        Path log = temporary.resolve("latest.log");
        Files.writeString(log, "early-line\n".repeat(10000) + "accessToken=SECRET_TEST\njava.lang.OutOfMemoryError: Java heap space\n");
        AiAttachment attachment = AiAttachment.read(log);
        assertTrue(attachment.text().contains("OutOfMemoryError"));
        assertFalse(attachment.text().contains("SECRET_TEST"));
        assertTrue(attachment.text().length() <= 16000);
        assertFalse(AiAttachment.content("分析报错", List.of(attachment)).toString().contains(temporary.toString()));
    }

    /// Archive metadata is read as data and cannot extract a traversal entry onto disk.
    @Test void inspectsArchiveWithoutExtractingEntries() throws Exception {
        Path archive = temporary.resolve("mod.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("../../fabric.mod.json"));
            zip.write("{\"id\":\"test-mod\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        assertTrue(AiAttachment.read(archive).text().contains("test-mod"));
        assertFalse(Files.exists(temporary.resolve("fabric.mod.json")));
    }

    /// Markdown links cannot launch local files or executable URL schemes.
    @Test void rejectsUnsafeMarkdownLinks() {
        assertTrue(AiMarkdown.safeLink("https://modrinth.com/mod/sodium"));
        assertFalse(AiMarkdown.safeLink("file:///C:/Windows/System32/cmd.exe"));
        assertFalse(AiMarkdown.safeLink("javascript:alert(1)"));
        assertFalse(AiMarkdown.safeLink("https://user:pass@example.com"));
    }

    /// Attachments use the multimodal content array and omit image data from later history turns.
    @Test void keepsImageDataOutOfConversationHistory() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            JsonArray messages = request.getAsJsonArray("messages");
            if (requests.getAndIncrement() == 0) assertTrue(messages.get(1).getAsJsonObject().get("content").isJsonArray());
            else assertFalse(messages.toString().contains("base64,IMAGE_TEST"));
            return response("{\"content\":\"已分析图片\"}");
        });
        AiAttachment image = new AiAttachment("error.png", "图片", null, "data:image/png;base64,IMAGE_TEST");
        client.chat(config(), new JsonObject(), "分析图片", List.of(image), (name, args) -> "", new AtomicBoolean(), activity -> { });
        client.chat(config(), new JsonObject(), "继续解释", (name, args) -> "", new AtomicBoolean(), activity -> { });
        assertEquals(2, requests.get());
    }

    /// Produces a non-secret fake key accepted by local validation.
    private static AiConfig config() { AiConfig config = new AiConfig(); config.apiKey = "test-key"; return config; }

    /// Wraps a fake assistant message in the provider's actual response envelope.
    private static JsonElement response(String message) { return JsonParser.parseString("{\"choices\":[{\"message\":" + message + "}]}"); }
}
