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
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/// Stable defaults, explicit preview consent, follow-up project confirmations and generic shader names.
@NotNullByDefault
final class AiV7Test {
    /// Stable releases remain the default even when a newer beta exists.
    @Test void defaultsToStable() throws Exception {
        AiConsent consent = consent("安装 JEI");
        assertEquals("stable", choose(consent, version("beta", "beta"), version("stable", "release")).get("id").getAsString());
    }

    /// A preview-only project prompts the user rather than permanently blocking automatic installation.
    @Test void asksThenInstallsApprovedBeta() throws Exception {
        AiConsent consent = consent("安装 JEI");
        assertThrows(IOException.class, () -> choose(consent, version("preview", "beta")));
        assertTrue(consent.isReply("JEI接受")); consent.apply(context("one"), "JEI接受");
        assertEquals("preview", choose(consent, version("preview", "beta")).get("id").getAsString());
    }

    /// An explicitly requested beta is preferred over stable without requiring another confirmation.
    @Test void supportsExplicitFirstTurnBetaRequest() throws Exception {
        AiConsent consent = consent("请安装 JEI beta 版本");
        assertEquals("preview", choose(consent, version("stable", "release"), version("preview", "beta")).get("id").getAsString());
        assertFalse(consent.allows(project("sodium", "sodium", "Sodium"), "beta"));
    }

    /// Approving beta never implicitly authorizes alpha for the same project.
    @Test void doesNotBroadenBetaIntoAlpha() throws Exception {
        AiConsent consent = consent("安装 JEI"); consent.requestPreview(jei(), "mod", "beta"); consent.apply(context("one"), "JEI接受");
        assertTrue(consent.allows(jei(), "beta")); assertFalse(consent.allows(jei(), "alpha"));
        assertThrows(IOException.class, () -> choose(consent, version("alpha", "alpha")));
    }

    /// Compound replies bind approval to their respective host-recorded questions.
    @Test void acceptsJeiAndPhotonCompoundReply() throws Exception {
        AiConsent consent = consent("安装 JEI 和 photon 光影"); consent.requestPreview(jei(), "mod", "beta"); consent.requestProject(photon(), "shader");
        consent.apply(context("one"), "jei接受，photon是的");
        assertTrue(consent.allows(jei(), "beta")); assertTrue(consent.confirmed(photon()));
        assertFalse(consent.allows(photon(), "beta")); assertFalse(consent.confirmed(project("other", "makeup-breezy", "MakeUp Breezy")));
    }

    /// A bare yes is ambiguous when two different projects are waiting for an answer.
    @Test void rejectsAmbiguousBlanketConfirmation() throws Exception {
        AiConsent consent = consent("安装内容"); consent.requestPreview(jei(), "mod", "beta"); consent.requestProject(photon(), "shader");
        assertFalse(consent.isReply("好的")); consent.apply(context("one"), "好的");
        assertFalse(consent.allows(jei(), "beta")); assertFalse(consent.confirmed(photon()));
    }

    /// A bare yes is sufficient for one precise host-recorded project question.
    @Test void acceptsSinglePendingProject() throws Exception {
        AiConsent consent = consent("安装 JEI"); consent.requestPreview(jei(), "mod", "beta"); consent.apply(context("one"), "是的"); assertTrue(consent.allows(jei(), "beta"));
    }

    /// A named response about an unrelated project cannot approve the one pending project.
    @Test void rejectsUnrelatedNamedResponse() throws Exception {
        AiConsent consent = consent("安装 JEI"); consent.requestPreview(jei(), "mod", "beta");
        assertFalse(consent.isReply("sodium可以")); consent.apply(context("one"), "sodium可以"); assertFalse(consent.allows(jei(), "beta"));
    }

    /// Explicit retraction takes priority over an earlier preview request in the original task.
    @Test void honorsPreviewRevocation() throws Exception {
        AiConsent consent = consent("安装 JEI 测试版"); assertTrue(consent.allows(jei(), "beta"));
        consent.requestPreview(jei(), "mod", "beta"); consent.apply(context("one"), "JEI不接受测试版"); assertFalse(consent.allows(jei(), "beta"));
        consent.apply(context("one"), "JEI接受"); assertTrue(consent.allows(jei(), "beta")); assertFalse(consent.allows(jei(), "alpha"));
    }

    /// Approvals cannot be reused after switching to another instance.
    @Test void bindsConfirmationToTargetInstance() {
        AiConsent consent = consent("安装 JEI"); consent.requestPreview(jei(), "mod", "beta"); assertThrows(IOException.class, () -> consent.apply(context("other"), "JEI接受"));
    }

    /// Starting another task clears old preview and project grants.
    @Test void clearsConsentForAnotherTask() throws Exception {
        AiConsent consent = consent("安装 JEI"); consent.requestPreview(jei(), "mod", "beta"); consent.apply(context("one"), "JEI接受"); consent.begin(context("one"), "安装另一个项目"); assertFalse(consent.allows(jei(), "beta"));
    }

    /// Preview approval cannot bypass exact Minecraft or loader compatibility.
    @Test void filtersIncompatiblePreviewsBeforeAsking() {
        AiConsent consent = consent("安装 JEI beta"); JsonObject wrong = version("wrong", "beta"); wrong.add("game_versions", JsonParser.parseString("[\"1.21.1\"]"));
        assertThrows(IOException.class, () -> choose(consent, wrong)); assertTrue(consent.describe().getAsJsonArray("pending_confirmations").isEmpty());
    }

    /// Photon is a valid short name for Photon Shaders while fork names remain distinct.
    @Test void matchesGenericShaderSuffixWithoutMatchingForks() {
        assertTrue(AiProjectResolver.exact(photon(), "photon")); assertTrue(AiProjectResolver.identifiedByUser(photon(), "安装photon光影"));
        assertFalse(AiProjectResolver.exact(project("fork", "photon-lite", "Photon Lite Shaders"), "photon"));
        assertFalse(AiProjectResolver.identifiedByUser(photon(), "安装photon-lite光影"));
        assertFalse(AiProjectResolver.identifiedByUser(project("breezy", "makeup-breezy", "MakeUp Breezy"), "安装makeup-ultra fast"));
    }

    /// A bare slug for another project type must not hide the correctly typed shader search result.
    @Test void searchesShaderWhenBareSlugNamesAnotherType() throws Exception {
        AiProjectResolver resolver = new AiProjectResolver(path -> path.startsWith("/project/") ? JsonParser.parseString("{\"id\":\"serverproject\",\"project_type\":\"mod\"}") : JsonParser.parseString("{\"hits\":[{\"project_id\":\"photonid\",\"title\":\"Photon Shaders\",\"slug\":\"photon-shader\",\"project_type\":\"shader\"}]}"));
        assertTrue(resolver.search("photon", "shader").get("may_install").getAsBoolean());
        assertThrows(IOException.class, () -> resolver.search("https://modrinth.com/project/serverproject", "shader"));
    }

    /// Confirming a shared short name cannot choose between different candidate IDs with that same name.
    @Test void requiresUniqueConfirmedIdentity() throws Exception {
        AiConsent consent = consent("安装 photon"); JsonObject first = photon(), second = photon(); second.addProperty("project_id", "another-photon");
        consent.requestProject(first, "shader"); consent.requestProject(second, "shader"); consent.apply(context("one"), "photon是的"); assertFalse(consent.confirmed(first)); assertFalse(consent.confirmed(second));
        consent.apply(context("one"), "确认 lLqFfGNs"); assertTrue(consent.confirmed(first)); assertFalse(consent.confirmed(second));
    }

    /// Normal completion followed by a short project confirmation retains the task and the saved preview policy.
    @Test void followsNormalAnswerWithCompoundConfirmation() throws Exception {
        AtomicReference<AiConsent> bound = new AtomicReference<>(); AtomicInteger requests = new AtomicInteger(); AtomicInteger installs = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            return switch (requests.getAndIncrement()) {
                case 0 -> call("a", "install_content");
                case 1 -> answer("JEI是否接受测试版，Photon是否就是这个项目？");
                case 2 -> { assertEquals("required", request.get("tool_choice").getAsString()); assertTrue(request.toString().contains("original-list")); yield call("b", "install_content"); }
                default -> answer("安装完成");
            };
        });
        AiClient.ToolExecutor executor = new AiClient.ToolExecutor() {
            /// Stores only the client-provided host registry, not arguments supplied by the model.
            @Override public void bindConsent(AiConsent value) { bound.set(value); }

            /// Simulates precise host questions and checks both scoped approvals before a write.
            @Override public String execute(String name, JsonObject args) throws IOException {
                AiConsent consent = bound.get();
                if (!consent.confirmed(photon())) { consent.requestProject(photon(), "shader"); throw new IOException("请确认 Photon 项目"); }
                assertTrue(consent.confirmed(photon())); assertTrue(consent.allows(jei(), "beta")); installs.incrementAndGet(); return "安装完成";
            }
        };
        AiConfig config = new AiConfig(); config.apiKey = "test-key"; config.allowPreviewReleases = true;
        client.chat(config, context("one"), "安装 original-list 的JEI和photon", executor, new AtomicBoolean(), ignored -> { });
        assertTrue(client.toolRequest(context("one"), "jei接受，photon是的").contains("original-list"));
        client.chat(config, context("one"), "jei接受，photon是的", executor, new AtomicBoolean(), ignored -> { }); assertEquals(1, installs.get());
    }

    /// CurseForge beta files obey the same stable default and scoped user confirmation as Modrinth.
    @Test void installsCurseForgeBetaOnlyAfterConfirmation() throws Exception {
        AiConsent consent = consent("安装JEI"); AiCurseForge repository = curseForge(2);
        assertThrows(IOException.class, () -> repository.select("cf-42", "mod", "26.2", "fabric", consent));
        consent.apply(context("one"), "JEI接受");
        assertEquals("beta", repository.select("cf-42", "mod", "26.2", "fabric", consent).get("version_type").getAsString());
    }

    /// Explicit alpha selection is possible without treating a mere beta approval as alpha approval.
    @Test void supportsExplicitCurseForgeAlpha() throws Exception {
        AiConsent consent = consent("安装JEI alpha版本");
        assertEquals("alpha", curseForge(3).select("cf-42", "mod", "26.2", "fabric", consent).get("version_type").getAsString());
    }

    /// Produces a bounded public-download CurseForge fixture with the chosen release type.
    private static AiCurseForge curseForge(int channel) {
        return new AiCurseForge(path -> {
            if (!path.contains("/files")) return JsonParser.parseString("{\"data\":{\"id\":42,\"gameId\":432,\"classId\":6,\"name\":\"Just Enough Items\",\"slug\":\"jei\",\"allowModDistribution\":true}}");
            return JsonParser.parseString("{\"data\":[{\"id\":5,\"modId\":42,\"isAvailable\":true,\"releaseType\":" + channel + ",\"displayName\":\"JEI preview\",\"fileName\":\"jei.jar\",\"fileLength\":100,\"downloadUrl\":\"https://edge.forgecdn.net/files/1/jei.jar\",\"hashes\":[{\"algo\":1,\"value\":\"" + "a".repeat(40) + "\"}],\"gameVersions\":[\"26.2\",\"Fabric\"],\"dependencies\":[]}]}");
        });
    }

    /// A beta mod may bring a mandatory beta library, without granting unrelated projects or alpha.
    @Test void inheritsOnlyRequiredChannelsWithinTheInstallation() throws Exception {
        AiConsent consent = consent("安装JEI"); consent.requestPreview(jei(), "mod", "beta"); consent.apply(context("one"), "JEI接受");
        JsonObject library = project("library-id", "mezzconfig", "MezzConfig"); consent.requiredDependency("jei-id", "library-id");
        assertTrue(consent.allows(library, "beta")); assertFalse(consent.directlyAllows(library, "beta")); assertFalse(consent.allows(library, "alpha"));
        assertFalse(consent.allows(project("other", "other", "Other"), "beta"));
        consent.clearRequiredDependencies(); assertFalse(consent.allows(library, "beta"));
    }

    /// Inherited preview permission prefers a stable library when one is compatible.
    @Test void prefersStableRequiredLibrariesWhenAvailable() throws Exception {
        AiConsent consent = consent("安装JEI beta"); consent.allows(jei(), "beta"); consent.requiredDependency("jei-id", "library-id");
        JsonObject library = project("library-id", "mezzconfig", "MezzConfig"); JsonArray versions = new JsonArray(); versions.add(version("preview", "beta")); versions.add(version("stable", "release"));
        assertEquals("stable", AiReleaseSelector.choose(versions, library, "mod", "26.2", "fabric", consent).get("id").getAsString());
    }

    /// A request to ask about previews must never be mistaken for preview permission.
    @Test void doesNotTreatPermissionQuestionsAsApproval() throws Exception {
        AiConsent consent = consent("安装JEI，没有正式版请先询问是否接受测试版"); assertFalse(consent.allows(jei(), "beta"));
        consent.requestPreview(jei(), "mod", "beta"); consent.apply(context("one"), "JEI是否可以测试版？"); assertFalse(consent.allows(jei(), "beta"));
    }

    /// A preview-only required library asks about the requested root too, so a reply naming JEI can approve its closure.
    @Test void associatesDependencyQuestionWithRequestedRoot() throws Exception {
        AiConsent consent = consent("安装JEI"); consent.remember(jei()); JsonObject library = project("library-id", "mezzconfig", "MezzConfig");
        consent.requiredDependency("jei-id", "library-id"); consent.requestPreview(library, "mod", "beta");
        assertTrue(consent.isReply("JEI接受")); consent.apply(context("one"), "JEI接受"); assertTrue(consent.allows(jei(), "beta"));
        consent.clearRequiredDependencies(); consent.requiredDependency("jei-id", "library-id"); assertTrue(consent.allows(library, "beta"));
    }

    /// Creates target-bound default consent.
    private static AiConsent consent(String input) { AiConsent value = new AiConsent(); value.begin(context("one"), input); return value; }

    /// Selects a tiny metadata-only fixture without making a network request.
    private static JsonObject choose(AiConsent consent, JsonObject... versions) throws IOException { JsonArray array = new JsonArray(); for (JsonObject value : versions) array.add(value); return AiReleaseSelector.choose(array, jei(), "mod", "26.2", "fabric", consent); }

    /// Builds project identity metadata.
    private static JsonObject project(String id, String slug, String title) { JsonObject value = new JsonObject(); value.addProperty("project_id", id); value.addProperty("slug", slug); value.addProperty("title", title); return value; }

    /// Uses a stable synthetic JEI ID with its real short name.
    private static JsonObject jei() { return project("jei-id", "jei", "Just Enough Items"); }

    /// Uses the official Photon identity for confirmation regressions.
    private static JsonObject photon() { return project("lLqFfGNs", "photon-shader", "Photon Shaders"); }

    /// Creates a compatible version with a declared release channel.
    private static JsonObject version(String id, String channel) { JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("project_id", "jei-id"); value.addProperty("version_type", channel); value.add("game_versions", JsonParser.parseString("[\"26.2\"]")); value.add("loaders", JsonParser.parseString("[\"fabric\"]")); return value; }

    /// Creates identity-only instance context.
    private static JsonObject context(String id) { JsonObject value = new JsonObject(); value.addProperty("instance", id); value.addProperty("minecraft", "26.2"); value.addProperty("loader", "fabric"); return value; }

    /// Builds a provider tool-call response.
    private static JsonObject call(String id, String name) { return JsonParser.parseString("{\"choices\":[{\"message\":{\"content\":null,\"tool_calls\":[{\"id\":\"" + id + "\",\"function\":{\"name\":\"" + name + "\",\"arguments\":\"{}\"}}]}}]}").getAsJsonObject(); }

    /// Builds a provider text response.
    private static JsonObject answer(String text) { JsonObject message = new JsonObject(); message.addProperty("content", text); return JsonParser.parseString("{\"choices\":[{\"message\":" + message + "}]}").getAsJsonObject(); }
}
