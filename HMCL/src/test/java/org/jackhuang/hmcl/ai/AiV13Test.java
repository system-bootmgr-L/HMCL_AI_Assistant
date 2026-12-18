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
import javafx.scene.input.*;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

/// Candidate-page completeness, canonical destinations, exact mouse modifiers and compatible shortcut persistence.
@NotNullByDefault
final class AiV13Test {
    /// Existing configurations adopt Ctrl+Click and retain API, deletion and composer preferences.
    @Test void migratesLegacyPreferences(@TempDir Path root) throws Exception {
        Path file = root.resolve("config.json"); Files.writeString(file, "{\"apiKey\":\"test-secret\",\"allowDeletion\":true,\"sendShortcut\":\"Ctrl+Enter\",\"newlineShortcut\":\"Enter\"}");
        AiConfig config = AiConfig.load(file); assertEquals("Ctrl+Click", config.openLinkShortcut); assertTrue(config.allowDeletion); assertEquals("Ctrl+Enter", config.sendShortcut);
        config.openLinkShortcut = "Alt+Shift+Click"; config.save(file); AiConfig restored = AiConfig.load(file);
        assertEquals("Alt+Shift+Click", restored.openLinkShortcut); assertEquals("test-secret", restored.apiKey); assertTrue(restored.allowDeletion); assertEquals("Enter", restored.newlineShortcut);
    }

    /// Explicit null legacy fields migrate to the same safe default.
    @Test void repairsNullLinkPreference(@TempDir Path root) throws Exception {
        Path file = root.resolve("config.json"); Files.writeString(file, "{\"openLinkShortcut\":null}"); assertEquals("Ctrl+Click", AiConfig.load(file).openLinkShortcut);
    }

    /// All supported modifier sets have an exact canonical spelling; ordinary key combinations are rejected.
    @Test void validatesMouseShortcuts() {
        assertEquals("Ctrl+Alt+Shift+Meta+Click", AiLinkBindings.parse("meta+shift+alt+ctrl+click").name()); assertEquals("Click", AiLinkBindings.parse("Click").name());
        for (String text : List.of("", "Ctrl+Enter", "Ctrl", "Ctrl+Ctrl+Click", "Any+Click", "Ctrl++Click", "Ctrl+Click+Alt", "RightClick", "Shortcut+Click"))
            assertThrows(IllegalArgumentException.class, () -> AiLinkBindings.parse(text), text);
    }

    /// Ctrl+Click requires a single primary click with exactly Ctrl and a non-dragged gesture.
    @Test void matchesDefaultGestureExactly() {
        AiLinkBindings keys = AiLinkBindings.parse("Ctrl+Click");
        assertTrue(keys.matches(mouse(MouseButton.PRIMARY, 1, true, false, false, false, true)));
        assertFalse(keys.matches(mouse(MouseButton.PRIMARY, 1, false, false, false, false, true)));
        assertFalse(keys.matches(mouse(MouseButton.PRIMARY, 1, true, true, false, false, true)));
        assertFalse(keys.matches(mouse(MouseButton.SECONDARY, 1, true, false, false, false, true)));
        assertFalse(keys.matches(mouse(MouseButton.PRIMARY, 2, true, false, false, false, true)));
        assertFalse(keys.matches(mouse(MouseButton.PRIMARY, 1, true, false, false, false, false)));
    }

    /// Shift and Alt combinations do not inherit Ctrl behavior; Click is explicitly selectable.
    @Test void supportsCustomAndUnmodifiedGestures() {
        assertTrue(AiLinkBindings.parse("Shift+Click").matches(mouse(MouseButton.PRIMARY, 1, false, true, false, false, true)));
        assertTrue(AiLinkBindings.parse("Alt+Click").matches(mouse(MouseButton.PRIMARY, 1, false, false, true, false, true)));
        assertTrue(AiLinkBindings.parse("Click").matches(mouse(MouseButton.PRIMARY, 1, false, false, false, false, true)));
        assertFalse(AiLinkBindings.parse("Alt+Click").matches(mouse(MouseButton.PRIMARY, 1, true, false, false, false, true)));
    }

    /// Settings capture the same concrete modifier states used for opening links.
    @Test void capturesMouseAndModifierKeys() {
        assertEquals("Ctrl+Shift+Click", AiLinkBindings.capture(mouse(MouseButton.PRIMARY, 1, true, true, false, false, true)));
        assertEquals("Alt+Click", AiLinkBindings.capture(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ALT, false, false, true, false)));
        assertThrows(IllegalArgumentException.class, () -> AiLinkBindings.capture(mouse(MouseButton.SECONDARY, 1, true, false, false, false, true)));
        assertThrows(IllegalArgumentException.class, () -> AiLinkBindings.capture(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.F2, false, false, false, false)));
    }

    /// Arbitrary metadata URLs cannot replace a Modrinth project destination.
    @Test void reconstructsModrinthProjectLinks() {
        JsonObject item = mod("Ab12Cd34", "Project A"); item.addProperty("url", "javascript:alert(1)");
        AiCandidateLinks.Project page = AiCandidateLinks.project(item); assertNotNull(page); assertEquals("https://modrinth.com/project/Ab12Cd34", page.url());
        item.addProperty("project_id", "../../private"); assertNull(AiCandidateLinks.project(item));
    }

    /// CurseForge project categories retain the correct official page path, including resource packs.
    @Test void reconstructsAllCurseForgeCategories() {
        for (String type : List.of("mod", "resourcepack", "shader", "modpack")) {
            JsonObject item = curse(type); AiCandidateLinks.Project page = AiCandidateLinks.project(item); assertNotNull(page);
            String category = switch (type) {
                case "resourcepack" -> "texture-packs";
                case "shader" -> "shaders";
                case "modpack" -> "modpacks";
                default -> "mc-mods";
            };
            assertEquals("https://www.curseforge.com/minecraft/" + category + "/project-b", page.url());
        }
        JsonObject invalid = curse("mod"); invalid.addProperty("slug", "../outside"); assertNull(AiCandidateLinks.project(invalid));
    }

    /// Both platforms' ambiguous matches receive clickable Markdown links even when all model links are omitted.
    @Test void fillsMissingCandidateLinksAcrossPlatforms() {
        JsonObject data = result(mod("ProjectA", "A")); data.add("curseforge_result", result(curse("mod")));
        AiCandidateLinks links = new AiCandidateLinks(); links.search("similar", data.toString()); String answer = links.append("请选择 A 或 B");
        assertTrue(answer.contains("[A](https://modrinth.com/project/ProjectA)")); assertTrue(answer.contains("[Project B](https://www.curseforge.com/minecraft/mc-mods/project-b)"));
    }

    /// A bare URL still needs a clickable replacement, while existing Markdown links are not repeated.
    @Test void avoidsDuplicatesButMakesBareUrlsClickable() {
        AiCandidateLinks links = new AiCandidateLinks(); links.search("A", result(mod("ProjectA", "A")).toString());
        String rendered = "[A](https://modrinth.com/project/ProjectA)"; assertEquals(rendered, links.append(rendered));
        assertTrue(links.append("https://modrinth.com/project/ProjectA").contains(rendered));
    }

    /// Metadata titles cannot escape their link label and introduce executable destinations.
    @Test void escapesUntrustedCandidateTitles() {
        AiCandidateLinks links = new AiCandidateLinks(); links.search("A", result(mod("ProjectA", "A](javascript:alert(1))\n[evil")).toString());
        String answer = links.append("候选"); Node document = Parser.builder().build().parse(answer); List<String> destinations = new ArrayList<>(); links(document, destinations);
        assertEquals(List.of("https://modrinth.com/project/ProjectA"), destinations);
    }

    /// A later exact choice clears its earlier alternatives rather than repeatedly showing a resolved search.
    @Test void clearsResolvedCandidateGroups() {
        AiCandidateLinks links = new AiCandidateLinks(); links.search("A", result(mod("ProjectA", "A"), mod("ProjectB", "B")).toString()); assertTrue(links.hasCandidates());
        JsonObject exact = new JsonObject(); exact.addProperty("may_install", true); JsonArray projects = new JsonArray(); projects.add(mod("ProjectB", "B")); exact.add("projects", projects);
        links.search("ProjectB", exact.toString()); assertFalse(links.hasCandidates()); assertEquals("done", links.append("done"));
        links.search("A", result(mod("ProjectA", "A")).toString()); links.resolved("ProjectA"); assertFalse(links.hasCandidates());
    }

    /// Malformed tool output and unknown identities cannot create candidate links or bypass the prose-only guard.
    @Test void ignoresMalformedOrUnknownCandidates() {
        AiCandidateLinks links = new AiCandidateLinks(); links.search("A", "not-json"); assertFalse(links.hasCandidates());
        JsonObject item = mod("https://evil.example", "Bad"); links.search("Bad", result(item).toString()); assertFalse(links.hasCandidates());
    }

    /// A long series of ambiguous tool calls remains bounded and deduplicates repeated project destinations.
    @Test void boundsAndDeduplicatesCandidateOutput() {
        AiCandidateLinks links = new AiCandidateLinks();
        for (int index = 0; index < 30; index++) links.search("query" + index, result(mod("P" + index, "Title " + index), mod("Shared", "Shared")).toString());
        List<String> destinations = new ArrayList<>(); links(Parser.builder().build().parse(links.append("choose")), destinations);
        assertEquals(16, destinations.size()); assertEquals(destinations.size(), new HashSet<>(destinations).size());
    }

    /// Actual client flow stops for a genuine host-observed ambiguity, adds both links and rejects a model's fake install claim.
    @Test void clientRendersVerifiedChoiceInsteadOfFakeSuccess() throws Exception {
        AtomicInteger requests = new AtomicInteger(), operations = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            if (requests.getAndIncrement() == 0) return response("{\"tool_calls\":[{\"id\":\"a\",\"function\":{\"name\":\"search_content\",\"arguments\":\"{\\\"query\\\":\\\"similar\\\",\\\"type\\\":\\\"mod\\\"}\"}}]}");
            return response("{\"content\":\"已安装 A 和 B\"}");
        });
        AiConfig config = new AiConfig(); config.apiKey = "test-secret";
        String answer = client.chat(config, new JsonObject(), "帮我安装 similar 模组", (name, args) -> {
            assertEquals("search_content", name); operations.incrementAndGet(); return result(mod("ProjectA", "A"), mod("ProjectB", "B")).toString();
        }, new AtomicBoolean(), ignored -> { });
        assertEquals(2, requests.get()); assertEquals(1, operations.get()); assertFalse(answer.contains("已安装 A"));
        assertTrue(answer.contains("https://modrinth.com/project/ProjectA")); assertTrue(answer.contains("https://modrinth.com/project/ProjectB"));
    }

    /// Builds a concrete click with a caller-controlled drag and modifier state, without initializing JavaFX UI.
    private static MouseEvent mouse(MouseButton button, int count, boolean control, boolean shift, boolean alt, boolean meta, boolean still) {
        return new MouseEvent(MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0, button, count, shift, control, alt, meta, false, false, false, false, false, still, null);
    }

    /// Creates minimal metadata with a real platform identity rather than a model-supplied URL.
    private static JsonObject mod(String id, String title) { JsonObject item = new JsonObject(); item.addProperty("project_id", id); item.addProperty("title", title); item.addProperty("project_type", "mod"); return item; }

    /// Creates one CurseForge candidate with its exact native content category.
    private static JsonObject curse(String type) { JsonObject item = mod("cf-12345", "Project B"); item.addProperty("project_type", type); item.addProperty("slug", "project-b"); return item; }

    /// Builds the same ambiguous result shape returned by the production search tools.
    private static JsonObject result(JsonObject... projects) { JsonObject result = new JsonObject(); result.addProperty("may_install", false); JsonArray suggestions = new JsonArray(); for (JsonObject project : projects) suggestions.add(project); result.add("suggestions", suggestions); return result; }

    /// Collects parsed destinations to verify escaping without comparing implementation-specific strings.
    private static void links(Node node, List<String> destination) { if (node instanceof Link link) destination.add(link.getDestination()); for (@Nullable Node child = node.getFirstChild(); child != null; child = child.getNext()) links(child, destination); }

    /// Wraps a deterministic assistant message in the provider protocol.
    private static JsonObject response(String message) { return JsonParser.parseString("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":" + message + "}]}").getAsJsonObject(); }
}
