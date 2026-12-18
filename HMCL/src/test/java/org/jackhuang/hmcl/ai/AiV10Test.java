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
import org.jackhuang.hmcl.auth.*;
import org.jackhuang.hmcl.auth.authlibinjector.SimpleAuthlibInjectorArtifactProvider;
import org.jackhuang.hmcl.auth.offline.*;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/// Credential boundaries, lossless skin assets, native account interfaces and explicitly enabled copy-only recoloring.
@NotNullByDefault
final class AiV10Test {
    /// Transparent and semitransparent pixels survive import and export exactly.
    @Test void preservesArgbAndLegacyDimensions() throws Exception {
        for (int height : List.of(32, 64)) {
            AiSkinImage image = AiSkinImage.read(png(64, height)); image.paint(8, 8, 0x80ff0000); image.paint(9, 8, 0x00010203);
            AiSkinImage decoded = AiSkinImage.read(image.png()); assertEquals(height, decoded.height()); assertEquals(0x80ff0000, decoded.pixel(8, 8)); assertEquals(0x00010203, decoded.pixel(9, 8));
        }
    }

    /// Renamed JPEGs, screenshots and excessive data are not accepted as uploadable skins.
    @Test void rejectsInvalidSkinInputs() throws Exception {
        assertThrows(IOException.class, () -> AiSkinImage.read(png(128, 128)));
        assertThrows(IOException.class, () -> AiSkinImage.read(new byte[1024 * 1024 + 1]));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        assertThrows(IOException.class, () -> AiSkinImage.read(bytes.toByteArray()));
    }

    /// Registry bytes are defensive copies and metadata exposes no raw image payload.
    @Test void isolatesStoredAssets() throws Exception {
        AiSkinStore store = new AiSkinStore(); AiSkinStore.Asset asset = store.add("skin.png", png(64, 64)); byte[] copy = asset.png(); copy[0] = 0;
        assertNotEquals(0, store.get(asset.id()).png()[0]); assertEquals(1, store.describe().size()); assertFalse(store.describe().toString().contains("base64"));
        assertThrows(IOException.class, () -> store.get("C:/private/file.png"));
    }

    /// Clearing a chat drops its local image registry and opaque IDs.
    @Test void clearsSkinAssets() throws Exception {
        AiClient client = new AiClient(); client.skins().add("skin.png", png(64, 64)); client.clear(); assertTrue(client.skins().all().isEmpty());
    }

    /// A source PNG remains untouched after creating more than fifty manual stroke checkpoints.
    @Test void manualStrokesUndoRedoAndBounds() throws Exception {
        AiSkinImage image = AiSkinImage.read(png(64, 64)); image.beginStroke(); image.line(1, 1, 5, 1, 0xff00ff00); assertEquals(0xff00ff00, image.pixel(3, 1));
        image.undo(); assertEquals(0, image.pixel(3, 1)); image.redo(); assertEquals(0xff00ff00, image.pixel(3, 1));
        image.beginStroke(); image.paint(3, 1, 0); assertEquals(0, image.pixel(3, 1)); image.undo(); assertEquals(0xff00ff00, image.pixel(3, 1));
        image.paint(-1, -1, -1); assertThrows(IllegalArgumentException.class, () -> image.pixel(-1, -1));
    }

    /// Standard PNG attachments are local lossless assets, not lossy screenshots or vision uploads.
    @Test void preservesSkinAttachmentLocally(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("skin.png"); byte[] original = png(64, 64); Files.write(file, original); AiAttachment attachment = AiAttachment.read(file);
        assertNotNull(attachment.skinPng()); assertNull(attachment.imageUrl()); assertArrayEquals(original, attachment.skinPng());
        String provider = AiAttachment.content("应用这个皮肤", List.of(attachment)).toString(); assertFalse(provider.contains("image_url")); assertFalse(provider.contains(directory.toString()));
    }

    /// Provider requests contain only registry IDs and dimensions and keep assets for a later turn.
    @Test void bindsLocalAssetsWithoutSendingPixels() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AiClient client = new AiClient((url, request, key) -> {
            calls.incrementAndGet(); assertTrue(request.toString().contains("skin_id")); assertFalse(request.toString().contains("data:image")); assertTrue(request.toString().contains("allow_skin_color_edits=false"));
            return JsonParser.parseString("{\"choices\":[{\"message\":{\"content\":\"收到\"}}]}");
        });
        AiConfig config = new AiConfig(); config.apiKey = "test-key";
        AiAttachment attachment = new AiAttachment("skin.png", "皮肤", null, null, png(64, 64));
        client.chat(config, new JsonObject(), "你好", List.of(attachment), (name, args) -> "unused", new AtomicBoolean(), ignored -> { });
        client.chat(config, new JsonObject(), "这张图片是什么尺寸", (name, args) -> "unused", new AtomicBoolean(), ignored -> { });
        assertEquals(2, calls.get()); assertEquals(1, client.skins().all().size());
    }

    /// The optional color permission defaults off and survives save/reload in either position.
    @Test void persistsColorOptIn(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("config.json"); Files.writeString(file, "{\"apiKey\":\"test-key\"}"); AiConfig config = AiConfig.load(file); assertFalse(config.allowSkinColorEdits);
        config.allowSkinColorEdits = true; config.save(file); assertTrue(AiConfig.load(file).allowSkinColorEdits);
        config.allowSkinColorEdits = false; config.save(file); assertFalse(AiConfig.load(file).allowSkinColorEdits);
    }

    /// Both the host switch and explicit color intent must be present; enabling alone grants no automatic edit.
    @Test void enforcesColorPermissionAndIntent() throws Exception {
        assertThrows(IOException.class, () -> AiSkinColors.authorize(false, "把皮肤红色改成蓝色"));
        assertThrows(IOException.class, () -> AiSkinColors.authorize(true, "看看这个皮肤"));
        assertThrows(IOException.class, () -> AiSkinColors.authorize(true, "不要把皮肤红色改成蓝色"));
        assertThrows(IOException.class, () -> AiSkinColors.authorize(true, "如何改色"));
        AiSkinColors.authorize(true, "把皮肤红色改成蓝色"); AiSkinColors.authorize(true, "Please recolor the skin");
    }

    /// Color edits change a detached head region while preserving alpha and unrelated body pixels.
    @Test void recolorsOnlyMatchingRegionAndPreservesOriginal() throws Exception {
        AiSkinImage image = AiSkinImage.blank(); image.paint(8, 8, 0x80ff0000); image.paint(20, 20, 0xffff0000); image.paint(9, 8, 0x00ff0000);
        AiSkinStore store = new AiSkinStore(); AiSkinStore.Asset original = store.add("red.png", image.png()); AiSkinStore.Asset edited = AiSkinColors.replace(store, original.id(), "#FF0000", "#0000FF", "head", 0);
        AiSkinImage result = AiSkinImage.read(edited.png()); assertEquals(0x800000ff, result.pixel(8, 8)); assertEquals(0xffff0000, result.pixel(20, 20)); assertEquals(0x00ff0000, result.pixel(9, 8));
        assertEquals(0x80ff0000, AiSkinImage.read(original.png()).pixel(8, 8)); assertNotEquals(original.id(), edited.id());
    }

    /// Invalid color formats, unsupported regions and excessive tolerances cannot produce a new asset.
    @Test void rejectsInvalidColorPlans() throws Exception {
        AiSkinStore store = new AiSkinStore(); AiSkinStore.Asset original = store.add("blank.png", png(64, 64));
        assertThrows(IOException.class, () -> AiSkinColors.replace(store, original.id(), "red", "#0000FF", "head", 0));
        assertThrows(IOException.class, () -> AiSkinColors.replace(store, original.id(), "#FF0000", "#0000FF", "unknown", 0));
        assertThrows(IOException.class, () -> AiSkinColors.replace(store, original.id(), "#FF0000", "#0000FF", "head", 65)); assertEquals(1, store.all().size());
    }

    /// Palettes ignore invisible pixels and expose finite counts rather than a reconstructable pixel map.
    @Test void summarizesVisiblePalette() throws Exception {
        AiSkinImage image = AiSkinImage.blank(); image.paint(8, 8, 0xffff0000); image.paint(9, 8, 0x00ff0000); AiSkinStore store = new AiSkinStore();
        JsonArray palette = AiSkinColors.palette(store.add("skin.png", image.png())); assertEquals(1, palette.size()); assertEquals(1, palette.get(0).getAsJsonObject().get("pixels").getAsInt());
    }

    /// Account projection never invokes credential serialization or returns the Minecraft profile UUID.
    @Test void projectsPublicAccountFieldsOnly() {
        ProbeAccount account = new ProbeAccount(); String json = AiAccounts.describe(List.of(account), account).toString();
        assertTrue(json.contains("MockPlayer")); assertTrue(json.contains(account.getAccountID().toString())); assertFalse(json.contains("mock-private-token")); assertFalse(json.contains(account.getProfileID().toString()));
    }

    /// Account IDs distinguish same-named profiles and reject a name or made-up path as an identifier.
    @Test void resolvesOnlyExactSavedAccountId() throws Exception {
        ProbeAccount first = new ProbeAccount(), second = new ProbeAccount(); assertSame(second, AiAccounts.resolve(List.of(first, second), second.getAccountID().toString()));
        assertThrows(IOException.class, () -> AiAccounts.resolve(List.of(first), "MockPlayer"));
    }

    /// Standard offline usernames are accepted; malformed names never reach the account factory.
    @Test void validatesOfflineUsernames() throws Exception {
        AiAccounts.validateName("Player_123"); AiAccounts.validateName("A".repeat(16));
        for (String bad : List.of("", "A".repeat(17), "../player", "two names", "user@example.com")) assertThrows(IOException.class, () -> AiAccounts.validateName(bad));
    }

    /// Local skins persist as their exact hash-derived PNG and conflicting cache files are not overwritten.
    @Test void persistsOfflineSkinWithoutOverwriting(@TempDir Path home) throws Exception {
        AiSkinStore store = new AiSkinStore(); AiSkinStore.Asset asset = store.add("skin.png", png(64, 64)); Path saved = AiAccounts.persistSkin(home, asset);
        assertArrayEquals(asset.png(), Files.readAllBytes(saved)); assertEquals(saved, AiAccounts.persistSkin(home, asset));
        Files.writeString(saved, "conflict"); assertThrows(IOException.class, () -> AiAccounts.persistSkin(home, asset)); assertEquals("conflict", Files.readString(saved));
    }

    /// The native factory uses HMCL's deterministic offline profile UUID without changing any saved account.
    @Test void createsNativeOfflineIdentity(@TempDir Path home) {
        OfflineAccountFactory factory = new OfflineAccountFactory(new SimpleAuthlibInjectorArtifactProvider(home.resolve("unused.jar")));
        OfflineAccount account = factory.create("TestPlayer", OfflineAccountFactory.getUUIDFromUserName("TestPlayer"));
        assertEquals("TestPlayer", account.getProfileName()); assertEquals(OfflineAccountFactory.getUUIDFromUserName("TestPlayer"), account.getProfileID());
    }

    /// Online upload refreshes an existing account and passes the verified local PNG and model to its native interface.
    @Test void callsExistingUploadInterface(@TempDir Path directory) throws Exception {
        ProbeAccount account = new ProbeAccount(); Path file = directory.resolve("skin.png"); Files.write(file, png(64, 64)); AiAccounts.upload(account, file, true, new AtomicBoolean());
        assertTrue(account.loggedIn); assertEquals(file, account.uploaded); assertTrue(account.slim);
    }

    /// Remote failures cannot echo a private token, and a canceled upload never calls the account service.
    @Test void redactsUploadFailuresAndHonorsCancellation(@TempDir Path directory) {
        ProbeAccount account = new ProbeAccount(); account.fail = true;
        IOException failure = assertThrows(IOException.class, () -> AiAccounts.upload(account, directory.resolve("unused.png"), false, new AtomicBoolean()));
        assertFalse(failure.getMessage().contains("mock-private-token")); assertNull(failure.getCause());
        account.fail = false; assertThrows(IOException.class, () -> AiAccounts.upload(account, directory.resolve("unused.png"), false, new AtomicBoolean(true))); assertNull(account.uploaded);
    }

    /// New tools have real finite schemas and action receipts, while plain account queries stay read-only.
    @Test void declaresAccountAndSkinTools() {
        Set<String> tools = new HashSet<>(); for (JsonElement entry : AiTools.schemas()) tools.add(entry.getAsJsonObject().getAsJsonObject("function").get("name").getAsString());
        assertTrue(tools.containsAll(List.of("list_accounts", "switch_account", "create_offline_account", "list_skins", "open_skin_editor", "apply_skin", "recolor_skin")));
        assertTrue(AiClient.requestsAction("切换到我的离线账号")); assertTrue(AiClient.requestsAction("把皮肤红色改成蓝色")); assertFalse(AiClient.requestsAction("查看当前账号"));
        assertTrue(AiClient.isMutation("apply_skin")); assertFalse(AiClient.isMutation("list_accounts"));
    }

    /// Produces a small transparent PNG fixture without user files or credentials.
    private static byte[] png(int width, int height) throws IOException { ByteArrayOutputStream output = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", output); return output.toByteArray(); }

    /// Isolated account adapter proves the real upload interface is used without contacting a real account service.
    @NotNullByDefault private static final class ProbeAccount extends Account {
        /// Independent nonsecret Minecraft profile identifier.
        private final UUID profile = UUID.randomUUID();
        /// Records refresh before upload.
        private boolean loggedIn;
        /// Simulates a service failure containing private text.
        private boolean fail;
        /// Captured verified file passed to the account interface.
        private @Nullable Path uploaded;
        /// Captured arm model.
        private boolean slim;

        /// Creates a temporary account identity.
        ProbeAccount() { super(AccountID.generate()); }

        /// Returns a public test profile name.
        @Override public String getProfileName() { return "MockPlayer"; }

        /// Returns a private profile ID that must not be exposed in AI metadata.
        @Override public UUID getProfileID() { return profile; }

        /// Simulates refresh without exposing the resulting credential.
        @Override public AuthInfo logIn() { if (fail) throw new IllegalStateException("mock-private-token"); loggedIn = true; return new AuthInfo("MockPlayer", profile, "mock-private-token", "msa", "{}"); }

        /// Supplies an isolated offline fallback.
        @Override public AuthInfo playOffline() { return logIn(); }

        /// Advertises the existing native upload capability.
        @Override public boolean canUploadSkin() { return true; }

        /// Records the only file the verified upload interface receives.
        @Override public void uploadSkin(boolean slim, Path file) { this.slim = slim; uploaded = file; }

        /// Fails if any AI account-list code tries to serialize private data.
        @Override public void writePrivateData(JsonObject target) { throw new AssertionError("Private data must never be serialized for AI"); }
    }
}
