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
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/// Long-batch continuity, interrupted protocol recovery, target binding, bounded context and language persistence.
@NotNullByDefault
final class AiV6Test {
    /// Isolated settings file for language persistence checks.
    @TempDir Path temporary;

    /// The reported eighteen mods plus two shaders need forty search/install calls and must pass the old limits.
    @Test void completesTwentyItemsAcrossFortyTools() throws Exception {
        AtomicInteger requests = new AtomicInteger(), installed = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            int step = requests.getAndIncrement(); assertProtocol(request);
            if (step == 40) return answer("完整清单已处理");
            assertTrue(request.toString().contains("makeup-ultra fast"));
            return call("call-" + step, step % 2 == 0 ? "search_content" : "install_content", "{\"project_id\":\"p" + step / 2 + "\",\"type\":\"mod\"}");
        });
        String result = client.chat(config(), context("26.2-fabric"), "帮我安装十八个模组及 makeup-ultra fast 和 photon 光影，完整清单", (name, args) -> { if (name.equals("install_content")) installed.incrementAndGet(); return "已处理 " + args; }, new AtomicBoolean(), ignored -> { });
        assertTrue(result.contains("完整清单")); assertEquals(20, installed.get()); assertEquals(41, requests.get()); assertFalse(client.canContinue());
    }

    /// A limit preserves successful operations and fills unexecuted calls before the next request.
    @Test void resumesAfterToolLimitWithoutReplayingCompletedCalls() throws Exception {
        AtomicBoolean second = new AtomicBoolean(); AtomicInteger phase = new AtomicInteger(), installed = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            assertProtocol(request);
            if (!second.get()) return response("{\"content\":null,\"tool_calls\":[" + tool("a", "get_context", "{}") + "," + tool("b", "install_content", "{\"project_id\":\"done-a\"}") + "," + tool("c", "install_content", "{\"project_id\":\"pending-b\"}") + "]}");
            assertTrue(request.toString().contains("原始安装清单 photon")); assertTrue(request.toString().contains("done-a")); assertTrue(request.toString().contains("未执行"));
            return phase.getAndIncrement() == 0 ? call("d", "install_content", "{\"project_id\":\"pending-b\"}") : answer("剩余项目完成");
        }, 8, 2);
        AiClient.ToolExecutor tools = (name, args) -> { if (name.equals("install_content")) { if (second.get()) assertEquals("pending-b", args.get("project_id").getAsString()); installed.incrementAndGet(); } return "安装完成"; };
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "帮我安装原始安装清单 photon", tools, new AtomicBoolean(), ignored -> { }));
        assertTrue(client.canContinue()); assertEquals(1, installed.get()); second.set(true);
        assertTrue(client.toolRequest(context("target"), "你继续操作").contains("photon"));
        client.chat(config(), context("target"), "你继续操作", tools, new AtomicBoolean(), ignored -> { });
        assertEquals(2, installed.get()); assertFalse(client.canContinue());
    }

    /// A provider failure after a completed write retains the receipt and original request.
    @Test void savesTaskAfterNetworkFailure() throws Exception {
        AtomicInteger count = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            int step = count.getAndIncrement();
            if (step == 0) return call("a", "install_content", "{\"project_id\":\"first\"}");
            if (step == 1) throw new IOException("temporary network failure");
            assertTrue(request.toString().contains("original-checklist")); assertTrue(request.toString().contains("first")); assertProtocol(request);
            return answer("请提供剩余项目的精确链接");
        });
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "帮我安装 original-checklist", (name, args) -> "安装完成 first", new AtomicBoolean(), ignored -> { }));
        assertTrue(client.canContinue()); client.chat(config(), context("target"), "继续", (name, args) -> "{}", new AtomicBoolean(), ignored -> { });
    }

    /// A stop between model-generated calls does not replay the skipped call or forget the completed call.
    @Test void cancellationRetainsProtocolCompleteCheckpoint() throws Exception {
        AtomicBoolean stopped = new AtomicBoolean(); AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            if (requests.getAndIncrement() == 0) return response("{\"content\":null,\"tool_calls\":[" + tool("a", "install_content", "{}") + "," + tool("b", "install_content", "{}") + "]}");
            assertProtocol(request); assertTrue(request.toString().contains("未执行")); return answer("请提供尚未处理项目的精确名称");
        });
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装 photon", (name, args) -> { stopped.set(true); return "第一项已完成"; }, stopped, ignored -> { }));
        assertTrue(client.canContinue()); stopped.set(false);
        client.chat(config(), context("target"), "继续", (name, args) -> fail("Skipped calls must not be automatically replayed"), stopped, ignored -> { });
    }

    /// Rolling conversational turns cannot evict an unfinished original checklist.
    @Test void pinsChecklistBeyondTwentyTurns() throws Exception {
        AtomicBoolean fail = new AtomicBoolean(true);
        AiClient client = new AiClient((url, request, key) -> { if (fail.getAndSet(false)) throw new IOException("offline"); return answer("说明"); });
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装 pinned-photon-checklist", (name, args) -> "{}", new AtomicBoolean(), ignored -> { }));
        for (int index = 0; index < 25; index++) client.chat(config(), context("target"), "解释第 " + index + " 个问题", (name, args) -> "{}", new AtomicBoolean(), ignored -> { });
        assertTrue(client.canContinue()); assertTrue(client.toolRequest(context("target"), "继续").contains("pinned-photon-checklist"));
    }

    /// New-instance creation updates the pinned target before a later interrupted continuation.
    @Test void followsActualCreatedInstanceAndRejectsUnrelatedTarget() throws Exception {
        AtomicReference<JsonObject> actual = new AtomicReference<>(context("old"));
        AiClient client = new AiClient((url, request, key) -> call("a", "create_instance", "{}"), 1, 2);
        AiClient.ToolExecutor tools = new AiClient.ToolExecutor() {
            /// Simulates only the executor's verified target change after successful instance creation.
            @Override public String execute(String name, JsonObject args) { actual.set(context("new")); return "新实例安装完成 new"; }

            /// Supplies the host target independently of any model prose.
            @Override public JsonObject currentContextSnapshot() { return actual.get(); }
        };
        assertThrows(IOException.class, () -> client.chat(config(), context("old"), "帮我安装新实例和 photon", tools, new AtomicBoolean(), ignored -> { }));
        assertTrue(client.toolRequest(context("new"), "继续").contains("photon"));
        assertThrows(IOException.class, () -> client.toolRequest(context("old"), "继续"));
    }

    /// The user's original shader identity reaches host identity checks on a continuation.
    @Test void retainsShaderAuthorizationAndContinuationActionChoice() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            if (requests.getAndIncrement() == 0) throw new IOException("offline");
            assertEquals("required", request.get("tool_choice").getAsString()); return answer("请提供精确项目链接");
        });
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装 makeup-ultra fast 和 photon", (name, args) -> "{}", new AtomicBoolean(), ignored -> { }));
        String original = client.toolRequest(context("target"), "继续");
        assertTrue(original.contains("makeup-ultra fast")); assertTrue(original.contains("photon"));
        client.chat(config(), context("target"), "继续", (name, args) -> "{}", new AtomicBoolean(), ignored -> { });
    }

    /// Large tool output is dropped as whole protocol groups; bounded task receipts still preserve actual writes.
    @Test void compactsContextWithoutOrphanToolResults() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            assertProtocol(request);
            int characters = request.getAsJsonArray("messages").asList().stream().mapToInt(value -> value.toString().length()).sum();
            assertTrue(characters <= AiClient.CONTEXT_CHAR_BUDGET, "Context grew to " + characters);
            int step = requests.getAndIncrement();
            return step < 8 ? call("call-" + step, "diagnose", "{}") : answer("诊断记录完成");
        });
        client.chat(config(), context("target"), "诊断这个实例", (name, args) -> "大日志".repeat(20000), new AtomicBoolean(), ignored -> { });
        assertEquals(9, requests.get());
    }

    /// Truncated responses retain the user checklist instead of requiring a smaller rewritten task.
    @Test void retainsTaskAfterResponseLengthLimit() {
        AiClient client = new AiClient((url, request, key) -> JsonParser.parseString("{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"partial\"}}]}").getAsJsonObject());
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装 full-checklist", (name, args) -> "{}", new AtomicBoolean(), ignored -> { }));
        assertTrue(client.canContinue());
    }

    /// Explicitly clearing the conversation removes pinned task state and old authorization too.
    @Test void clearDropsContinuationState() throws Exception {
        AiClient client = new AiClient((url, request, key) -> { throw new IOException("offline"); });
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装 photon", (name, args) -> "{}", new AtomicBoolean(), ignored -> { }));
        client.clear(); assertFalse(client.canContinue()); assertEquals("继续", client.toolRequest(context("target"), "继续"));
    }

    /// Continuing an explanation or explicitly cancelling must not imply resuming file modifications.
    @Test void distinguishesContinuationFromExplanationAndStop() {
        for (String value : List.of("你继续操作", "好，继续", "continue", "继续上次未完成的任务")) assertTrue(AiClient.isContinuation(value));
        for (String value : List.of("继续解释", "不要继续", "停止操作", "继续分析原因", "continue explaining", "do not continue")) assertFalse(AiClient.isContinuation(value));
    }

    /// Saving a language preference keeps existing API configuration and the first-run marker intact.
    @Test void persistsLanguageWithoutLosingCredentials() throws Exception {
        AiConfig config = config(); config.initialized = true; config.uiLanguage = "en";
        Path file = temporary.resolve("ai.json"); config.save(file); AiConfig restored = AiConfig.load(file);
        assertEquals("en", restored.uiLanguage); assertEquals("test-key", restored.apiKey); assertTrue(restored.initialized);
        restored.uiLanguage = "unknown"; restored.save(file); assertEquals("zh_CN", AiConfig.load(file).uiLanguage);
    }

    /// Switching only UI language does not clear conversation continuity or replace user-entered data.
    @Test void languageSwitchPreservesTask() throws Exception {
        AiClient client = new AiClient((url, request, key) -> { throw new IOException("offline"); });
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装 photon", (name, args) -> "{}", new AtomicBoolean(), ignored -> { }));
        try {
            AiI18n.language("en"); assertEquals("AI Assistant", AiI18n.text("AI 助手")); assertEquals("Continue task", AiI18n.text("继续未完成任务"));
            assertEquals("Install mods  →", AiI18n.text("安装模组  →")); assertEquals("26.2-fabric", AiI18n.text("26.2-fabric"));
            assertTrue(AiClient.requestsAction("Create a new Fabric 26.2 instance"));
            assertFalse(AiClient.requestsAction("Explain how to install shaders"));
            assertTrue(client.canContinue()); assertTrue(client.toolRequest(context("target"), "continue").contains("photon"));
        } finally { AiI18n.language("zh_CN"); }
    }

    /// A continuation may verify that the final pre-limit write already completed the task without repeating it.
    @Test void allowsReadOnlyCompletionAfterFinalWriteAtLimit() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            int step = requests.getAndIncrement();
            if (step == 0) return response("{\"content\":null,\"tool_calls\":[" + tool("a", "install_content", "{}") + "," + tool("c", "get_context", "{}") + "]}");
            if (step == 1) return call("b", "get_context", "{}");
            return answer("所有请求项目已在实例中，复查完成");
        }, 2, 1);
        assertThrows(IOException.class, () -> client.chat(config(), context("target"), "安装最后一个项目", (name, args) -> "安装完成", new AtomicBoolean(), ignored -> { }));
        String result = client.chat(config(), context("target"), "继续", (name, args) -> { assertEquals("get_context", name); return "项目已安装"; }, new AtomicBoolean(), ignored -> { });
        assertTrue(result.contains("复查完成")); assertFalse(client.canContinue());
    }

    /// Produces an isolated valid provider configuration.
    private static AiConfig config() { AiConfig config = new AiConfig(); config.apiKey = "test-key"; return config; }

    /// Produces the minimum host context needed to verify instance binding.
    private static JsonObject context(String id) { JsonObject value = new JsonObject(); value.addProperty("instance", id); value.addProperty("minecraft", "26.2"); value.addProperty("loader", "fabric"); return value; }

    /// Wraps a provider assistant response.
    private static JsonObject response(String json) { return JsonParser.parseString("{\"choices\":[{\"message\":" + json + "}]}").getAsJsonObject(); }

    /// Produces a normal model answer.
    private static JsonObject answer(String value) { JsonObject message = new JsonObject(); message.addProperty("content", value); return response(message.toString()); }

    /// Produces one model-selected tool call.
    private static JsonObject call(String id, String name, String args) { return response("{\"content\":null,\"tool_calls\":[" + tool(id, name, args) + "]}"); }

    /// Encodes arguments exactly as the provider protocol requires.
    private static String tool(String id, String name, String args) { JsonObject value = new JsonObject(), function = new JsonObject(); value.addProperty("id", id); value.addProperty("type", "function"); function.addProperty("name", name); function.addProperty("arguments", args); value.add("function", function); return value.toString(); }

    /// Checks every tool reply has its assistant call and every assistant call receives a reply before another role.
    private static void assertProtocol(JsonObject request) {
        Set<String> pending = new LinkedHashSet<>();
        for (JsonElement element : request.getAsJsonArray("messages")) {
            JsonObject message = element.getAsJsonObject(); String role = message.get("role").getAsString();
            if (role.equals("tool")) assertTrue(pending.remove(message.get("tool_call_id").getAsString()), "Orphan tool reply");
            else { assertTrue(pending.isEmpty(), "Unanswered tool calls"); if (message.has("tool_calls") && message.get("tool_calls").isJsonArray()) for (JsonElement call : message.getAsJsonArray("tool_calls")) assertTrue(pending.add(call.getAsJsonObject().get("id").getAsString())); }
        }
        assertTrue(pending.isEmpty());
    }
}
