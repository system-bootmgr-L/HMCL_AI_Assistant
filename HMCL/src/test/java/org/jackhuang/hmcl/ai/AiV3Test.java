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
import org.jackhuang.hmcl.setting.*;
import org.jetbrains.annotations.NotNullByDefault;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/// Regression coverage for exact project identity, new-instance names and typed native settings edits.
@NotNullByDefault
final class AiV3Test {
    /// Modrinth project links resolve through the fixed metadata endpoint without searching descriptions.
    @Test void resolvesProjectLinkDirectly() throws Exception {
        AiProjectResolver resolver = new AiProjectResolver(path -> {
            assertEquals("/project/izsIPI7a", path);
            return JsonParser.parseString("{\"id\":\"izsIPI7a\",\"slug\":\"makeup-ultra-fast\",\"title\":\"MakeUp - Ultra Fast\",\"project_type\":\"shader\"}");
        });
        JsonObject result = resolver.search("https://modrinth.com/project/izsIPI7a", "shader");
        assertTrue(result.get("may_install").getAsBoolean());
        assertEquals("izsIPI7a", result.getAsJsonArray("projects").get(0).getAsJsonObject().get("project_id").getAsString());
    }

    /// A hyphenated user name still finds Ultra Fast when its title uses additional spaces and punctuation.
    @Test void findsExactProjectBeyondBreezyDescription() throws Exception {
        AiProjectResolver resolver = new AiProjectResolver(path -> {
            if (path.startsWith("/project/")) throw new AiHttp.ServiceException(404);
            assertFalse(path.contains("versions"));
            return JsonParser.parseString("{\"hits\":[{\"project_id\":\"breezy\",\"slug\":\"makeup-breezy\",\"title\":\"MakeUp - Breezy\",\"description\":\"Based on MakeUp UltraFast\"},{\"project_id\":\"izsIPI7a\",\"slug\":\"makeup-ultra-fast\",\"title\":\"MakeUp - Ultra Fast\"}]}");
        });
        JsonObject result = resolver.search("makeup-ultrafast", "shader");
        assertEquals(1, result.getAsJsonArray("projects").size());
        assertEquals("izsIPI7a", result.getAsJsonArray("projects").get(0).getAsJsonObject().get("project_id").getAsString());
    }

    /// Related search results are suggestions and can never be installed as an implicit substitute.
    @Test void relatedProjectRequiresUserChoice() throws Exception {
        AiProjectResolver resolver = new AiProjectResolver(path -> {
            if (path.startsWith("/project/")) throw new AiHttp.ServiceException(404);
            return JsonParser.parseString("{\"hits\":[{\"project_id\":\"breezy\",\"slug\":\"makeup-breezy\",\"title\":\"MakeUp - Breezy\",\"description\":\"MakeUp UltraFast fork\"}]}");
        });
        JsonObject result = resolver.search("makeup-ultrafast", "shader");
        assertFalse(result.get("may_install").getAsBoolean());
        assertTrue(result.getAsJsonArray("projects").isEmpty());
        assertEquals(1, result.getAsJsonArray("suggestions").size());
    }

    /// Untrusted URLs cannot redirect the resolver to arbitrary sites or authenticated URL forms.
    @Test void validatesOfficialProjectReferences() {
        assertDoesNotThrow(() -> assertEquals("makeup-ultra-fast", AiProjectResolver.reference("https://modrinth.com/shader/makeup-ultra-fast")));
        assertThrows(IOException.class, () -> AiProjectResolver.reference("https://example.com/project/izsIPI7a"));
        assertThrows(IOException.class, () -> AiProjectResolver.reference("https://user@modrinth.com/project/izsIPI7a"));
        assertThrows(IOException.class, () -> AiProjectResolver.reference("../../secret"));
    }

    /// Identity matching uses the user's own request rather than a description mentioning another project.
    @Test void doesNotAuthorizeBreezyForUltraFastRequest() {
        JsonObject breezy = JsonParser.parseString("{\"project_id\":\"breezy\",\"slug\":\"makeup-breezy\",\"title\":\"MakeUp - Breezy\"}").getAsJsonObject();
        assertFalse(AiProjectResolver.identifiedByUser(breezy, "帮我安装makeup-ultrafast光影"));
        assertTrue(AiProjectResolver.identifiedByUser(breezy, "确认安装 MakeUp - Breezy"));
    }

    /// Instance names cannot escape the versions directory or use Windows reserved names.
    @Test void validatesNewInstanceName() {
        assertDoesNotThrow(() -> AiTools.validateInstanceNameSyntax("1.20.1-Forge"));
        assertThrows(IOException.class, () -> AiTools.validateInstanceNameSyntax("../old-instance"));
        assertThrows(IOException.class, () -> AiTools.validateInstanceNameSyntax("CON"));
        assertThrows(IOException.class, () -> AiTools.validateInstanceNameSyntax(".."));
    }

    /// Explicit fixed memory disables automatic allocation and sets instance override flags.
    @Test void appliesFixedMemoryThroughNativeProperties() throws Exception {
        GameSettings.Instance settings = new GameSettings.Instance();
        assertEquals(GameSettings.PROPERTY_MAX_MEMORY, AiSettings.applyGame(settings, "max_memory_mb", new JsonPrimitive(4096)));
        assertEquals(4096, settings.maxMemoryProperty().getValue());
        assertFalse(settings.autoMemoryProperty().getValue());
        assertTrue(settings.getOverrideProperties().contains(GameSettings.PROPERTY_AUTO_MEMORY));
        assertThrows(IOException.class, () -> AiSettings.applyGame(settings, "max_memory_mb", new JsonPrimitive(1.5)));
        assertThrows(IOException.class, () -> AiSettings.applyGame(settings, "preLaunchCommand", new JsonPrimitive("arbitrary")));
    }

    /// Game configuration accepts only the documented boolean and enumerated values.
    @Test void validatesGameSettingTypes() throws Exception {
        GameSettings.Instance settings = new GameSettings.Instance();
        AiSettings.applyGame(settings, "game_window", new JsonPrimitive("fullscreen"));
        assertEquals(GameWindowType.FULLSCREEN, settings.windowTypeProperty().getValue());
        assertThrows(IOException.class, () -> AiSettings.applyGame(settings, "auto_memory", new JsonPrimitive("true")));
        assertThrows(IOException.class, () -> AiSettings.applyGame(settings, "game_window", new JsonPrimitive("arbitrary")));
    }

    /// Both new capabilities are included in local mutation accounting and explicit-action detection.
    @Test void recognizesNewOperations() {
        assertTrue(AiClient.isMutation("create_instance"));
        assertTrue(AiClient.isMutation("update_settings"));
        assertTrue(AiClient.requestsAction("全局开启版本隔离"));
        assertFalse(AiClient.requestsAction("如何开启版本隔离？"));
        assertTrue(AiTools.schemas().toString().contains("create_instance"));
        assertTrue(AiTools.schemas().toString().contains("update_settings"));
    }

    /// Repeating an enable request cannot redirect an already isolated custom directory or disable isolation.
    @Test void repeatedIsolationPreservesCustomDirectory() {
        GameSettings.Instance settings = new GameSettings.Instance();
        settings.runningDirectoryProperty().setValue("custom-run");
        settings.getOverrideProperties().add(GameSettings.PROPERTY_RUNNING_DIRECTORY);
        AiSettings.applyIsolationFlag(settings, true);
        assertEquals("custom-run", settings.runningDirectoryProperty().getValue());
        assertTrue(settings.getOverrideProperties().contains(GameSettings.PROPERTY_RUNNING_DIRECTORY));
        AiSettings.applyIsolationFlag(settings, false);
        assertFalse(settings.getOverrideProperties().contains(GameSettings.PROPERTY_RUNNING_DIRECTORY));
    }
}
