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

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import org.jackhuang.hmcl.ui.Controllers;
import org.jackhuang.hmcl.util.skin.NormalizedSkin;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/// Local manual pixel editor and explicit account-target preview, sharing no pixels or file paths with the model.
@NotNullByDefault
final class AiSkinDialog {
    /// A user-approved immutable skin and chosen arm model.
    @NotNullByDefault record Selection(AiSkinStore.Asset asset, boolean slim) { }

    /// Utility class.
    private AiSkinDialog() { }

    /// Waits for human interaction without a thirty-second tool timeout; Stop closes the pending dialog.
    static @Nullable Selection await(AiSkinStore store, @Nullable String initial, boolean editor, String target, String model, AtomicBoolean stopped) throws Exception {
        CompletableFuture<@Nullable Selection> result = new CompletableFuture<>(); AtomicReference<Dialog<Selection>> active = new AtomicReference<>();
        Platform.runLater(() -> {
            if (stopped.get()) { result.complete(null); return; }
            try { Dialog<Selection> dialog = build(store, initial, editor, target, model); active.set(dialog); result.complete(dialog.showAndWait().orElse(null)); }
            catch (Exception error) { result.completeExceptionally(error); }
        });
        while (true) {
            if (stopped.get() || Thread.currentThread().isInterrupted()) {
                Platform.runLater(() -> { @Nullable Dialog<Selection> dialog = active.get(); if (dialog != null) dialog.close(); });
                throw new IOException("皮肤操作已取消，未应用到账号。");
            }
            try { return result.get(200, TimeUnit.MILLISECONDS); } catch (TimeoutException ignored) { }
        }
    }

    /// Builds the same testable dialog for direct page actions and AI tool requests.
    static Dialog<Selection> build(AiSkinStore store, @Nullable String initial, boolean editor, String target, String model) throws IOException {
        Dialog<Selection> dialog = new Dialog<>(); dialog.initOwner(Controllers.getStage()); dialog.setResizable(true);
        dialog.setTitle(AiI18n.text(editor ? "手动皮肤编辑器" : "确认更换皮肤"));
        SkinPane pane = new SkinPane(store, initial, editor, model);
        Label heading = new Label(editor ? AiI18n.text("手动编辑副本；原始皮肤不会被覆盖。") : AiI18n.text("目标账号：") + target); heading.setWrapText(true);
        Label detail = new Label(editor ? "完成后加入本次对话，应用账号时仍会显示预览。" : "请核对账号、皮肤和手臂模型。点击应用后，离线账号保存本地皮肤，在线账号上传到对应账号服务。"); detail.setWrapText(true);
        VBox content = new VBox(10, heading, pane, detail); content.setPadding(new Insets(14));
        dialog.getDialogPane().setContent(content);
        ButtonType accept = new ButtonType(AiI18n.text(editor ? "完成编辑" : "应用皮肤"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().setAll(accept, new ButtonType(AiI18n.text("取消"), ButtonBar.ButtonData.CANCEL_CLOSE));
        AtomicReference<Selection> prepared = new AtomicReference<>();
        dialog.getDialogPane().lookupButton(accept).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try { prepared.set(new Selection(pane.result(), pane.slim())); }
            catch (IOException error) { pane.error.setText(error.getMessage()); event.consume(); }
        });
        dialog.setResultConverter(button -> button == accept ? prepared.get() : null); AiI18n.watchTree(content); return dialog;
    }

    /// Holds one detached editable texture plus all local preview controls.
    @NotNullByDefault
    private static final class SkinPane extends VBox {
        /// Conversation registry receives only completed manual edits.
        private final AiSkinStore store;
        /// Whether completed work is a manual edit rather than an account preview.
        private final boolean manualEditor;
        /// Stable chooser rows independent of later registry additions.
        private final List<AiSkinStore.Asset> options = new ArrayList<>();
        /// User-selected local skin names.
        private final ComboBox<String> sources = new ComboBox<>();
        /// Current detached pixel document.
        private AiSkinImage document = AiSkinImage.blank();
        /// Original asset label, never a filesystem destination.
        private String name = "skin.png";
        /// Enlarged pixel grid.
        private final Canvas texture = new Canvas(512, 512);
        /// Front and rear character previews.
        private final Canvas preview = new Canvas(250, 185);
        /// Classic or slim arms selected explicitly by the user.
        private final ComboBox<String> model = new ComboBox<>();
        /// Current manual paint color including alpha.
        private final ColorPicker color = new ColorPicker(Color.BLACK);
        /// Eraser draws transparent pixels.
        private final ToggleButton erase = new ToggleButton("橡皮");
        /// Picker samples original ARGB instead of painting.
        private final ToggleButton pick = new ToggleButton("取色");
        /// Shows safe local validation errors.
        private final Label error = new Label();
        /// Whether a stroke is currently active inside the texture.
        private boolean drawing;
        /// Previous pixel coordinates connect sparse mouse events.
        private int lastX, lastY;

        /// Creates local import, drawing, undo, export and front/back preview controls.
        SkinPane(AiSkinStore store, @Nullable String initial, boolean editor, String requestedModel) throws IOException {
            super(8); this.store = store; this.manualEditor = editor; setId("ai-skin-pane");
            options.addAll(store.all()); for (AiSkinStore.Asset asset : options) sources.getItems().add(asset.name() + " · " + asset.id().substring(5, 13));
            sources.setPrefWidth(330); sources.setId("ai-skin-sources");
            Button choose = new Button("选择 PNG 皮肤"); choose.setId("ai-skin-import"); choose.setOnAction(event -> importSkin());
            Button blank = new Button("新建空白皮肤"); blank.setOnAction(event -> { document = AiSkinImage.blank(); name = "new-skin.png"; redraw(); });
            getChildren().add(new HBox(8, sources, choose));
            model.getItems().setAll("Classic (Steve)", "Slim (Alex)"); model.setId("ai-skin-model"); model.getSelectionModel().select(0); model.setOnAction(event -> redraw());
            color.setId("ai-skin-color"); color.setStyle("-fx-color-label-visible: false;"); erase.setId("ai-skin-eraser"); pick.setId("ai-skin-picker");
            Button undo = new Button("撤销"); undo.setId("ai-skin-undo"); undo.setOnAction(event -> { document.undo(); redraw(); });
            Button redo = new Button("重做"); redo.setId("ai-skin-redo"); redo.setOnAction(event -> { document.redo(); redraw(); });
            Button export = new Button("另存为 PNG"); export.setId("ai-skin-export"); export.setOnAction(event -> exportSkin());
            if (editor) getChildren().add(new HBox(8, color, erase, pick, undo, redo, blank));
            texture.setId("ai-skin-texture"); preview.setId("ai-skin-preview");
            if (editor) {
                texture.setOnMousePressed(event -> {
                    if (event.getButton() != MouseButton.PRIMARY) return;
                    int x = (int) Math.floor(event.getX() / 8), y = (int) Math.floor(event.getY() / 8);
                    if (x < 0 || y < 0 || x >= 64 || y >= document.height()) return;
                    if (pick.isSelected()) { color.setValue(fromArgb(document.pixel(x, y))); pick.setSelected(false); return; }
                    document.beginStroke(); drawing = true; lastX = x; lastY = y; document.paint(x, y, paintColor()); redraw();
                });
                texture.setOnMouseDragged(event -> {
                    if (!drawing) return;
                    int x = Math.max(0, Math.min(63, (int) event.getX() / 8)), y = Math.max(0, Math.min(document.height() - 1, (int) event.getY() / 8));
                    document.line(lastX, lastY, x, y, paintColor()); lastX = x; lastY = y; redraw();
                });
                texture.setOnMouseReleased(event -> drawing = false);
            }
            VBox side = new VBox(10, new Label("手臂模型"), model, new Label("正面 / 背面预览"), preview, export, error); error.setWrapText(true); side.setPrefWidth(260);
            ScrollPane imageScroll = new ScrollPane(texture); imageScroll.setPrefViewportWidth(514); imageScroll.setPrefViewportHeight(editor ? 512 : 360);
            getChildren().add(new HBox(14, imageScroll, side));
            sources.setOnAction(event -> { int index = sources.getSelectionModel().getSelectedIndex(); if (index >= 0) load(options.get(index), "auto"); });
            if (initial != null) { AiSkinStore.Asset asset = store.get(initial); load(asset, requestedModel); sources.getSelectionModel().select(options.indexOf(asset)); load(asset, requestedModel); }
            else if (!options.isEmpty()) { sources.getSelectionModel().select(options.size() - 1); load(options.get(options.size() - 1), requestedModel); }
            redraw();
        }

        /// Switches source documents without mutating any registered source pixels.
        private void load(AiSkinStore.Asset asset, String requestedModel) {
            try {
                document = AiSkinImage.read(asset.png()); name = asset.name();
                boolean slim = requestedModel.equals("slim") || requestedModel.equals("auto") && new NormalizedSkin(new Image(new ByteArrayInputStream(asset.png()))).isSlim();
                model.getSelectionModel().select(slim ? 1 : 0); redraw();
            } catch (Exception failure) { error.setText(AiI18n.text("无法读取皮肤。")); }
        }

        /// Imports only a PNG explicitly chosen by the local user.
        private void importSkin() {
            FileChooser picker = new FileChooser(); picker.setTitle(AiI18n.text("选择 PNG 皮肤")); picker.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG", "*.png"));
            @Nullable File file = picker.showOpenDialog(getScene().getWindow()); if (file == null) return;
            try {
                if (Files.size(file.toPath()) > 1024 * 1024) throw new IOException(AiI18n.text("皮肤 PNG 不能超过 1 MB。"));
                AiSkinStore.Asset asset = store.add(file.getName(), Files.readAllBytes(file.toPath()));
                if (!options.contains(asset)) { options.add(asset); sources.getItems().add(asset.name() + " · " + asset.id().substring(5, 13)); }
                sources.getSelectionModel().select(options.indexOf(asset)); load(asset, "auto"); error.setText("");
            } catch (IOException failure) { error.setText(AiI18n.text(Objects.toString(failure.getMessage(), "无法读取皮肤。"))); }
        }

        /// Exports to a path selected by the user, never a model-supplied destination.
        private void exportSkin() {
            FileChooser picker = new FileChooser(); picker.setTitle(AiI18n.text("另存为 PNG")); picker.setInitialFileName("edited-skin.png"); picker.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG", "*.png"));
            @Nullable File file = picker.showSaveDialog(getScene().getWindow()); if (file == null) return;
            try { Files.write(file.toPath(), document.png()); error.setText(AiI18n.text("PNG 已保存。")); }
            catch (IOException failure) { error.setText(AiI18n.text("PNG 保存失败。")); }
        }

        /// Publishes only the completed local copy to the conversation registry.
        AiSkinStore.Asset result() throws IOException { return store.add(manualEditor ? "edited-" + name : name, document.png()); }

        /// Returns the user's explicit arm-model selection.
        boolean slim() { return model.getSelectionModel().getSelectedIndex() == 1; }

        /// Converts the current paint color to exact ARGB, or zero for the eraser.
        private int paintColor() { Color value = color.getValue(); return erase.isSelected() ? 0 : (int) Math.round(value.getOpacity() * 255) << 24 | (int) Math.round(value.getRed() * 255) << 16 | (int) Math.round(value.getGreen() * 255) << 8 | (int) Math.round(value.getBlue() * 255); }

        /// Shows transparency as a checkerboard with one border per skin pixel.
        private void redraw() {
            try {
                Image image = new Image(new ByteArrayInputStream(document.png())); texture.setHeight(document.height() * 8);
                var graphics = texture.getGraphicsContext2D(); graphics.setImageSmoothing(false);
                for (int y = 0; y < document.height(); y++) for (int x = 0; x < 64; x++) { graphics.setFill((x + y) % 2 == 0 ? Color.LIGHTGRAY : Color.WHITE); graphics.fillRect(x * 8, y * 8, 8, 8); }
                graphics.drawImage(image, 0, 0, 512, document.height() * 8); graphics.setStroke(Color.color(0, 0, 0, .13));
                for (int x = 0; x <= 64; x++) graphics.strokeLine(x * 8, 0, x * 8, texture.getHeight());
                for (int y = 0; y <= document.height(); y++) graphics.strokeLine(0, y * 8, 512, y * 8);
                var view = preview.getGraphicsContext2D(); view.setFill(Color.web("#e7eaf0")); view.fillRect(0, 0, 250, 185); view.setImageSmoothing(false);
                Image normalized = new NormalizedSkin(image).getNormalizedTexture(); figure(normalized, false, 20); figure(normalized, true, 140);
            } catch (Exception failure) { error.setText(AiI18n.text("无法读取皮肤。")); }
        }

        /// Draws standard skin UV faces and overlays for a front or rear preview.
        private void figure(Image image, boolean back, int x) {
            int arm = slim() ? 3 : 4, armBack = slim() ? 51 : 52, leftBack = slim() ? 43 : 44;
            face(image, back ? 24 : 8, 8, 8, 8, x + 16, 8); face(image, back ? 56 : 40, 8, 8, 8, x + 16, 8);
            face(image, back ? 32 : 20, 20, 8, 12, x + 16, 40); face(image, back ? 32 : 20, 36, 8, 12, x + 16, 40);
            face(image, back ? armBack : 44, 20, arm, 12, x + (4 - arm) * 4, 40); face(image, back ? armBack : 44, 36, arm, 12, x + (4 - arm) * 4, 40);
            face(image, back ? leftBack : 36, 52, arm, 12, x + 48, 40); face(image, back ? leftBack + 16 : 52, 52, arm, 12, x + 48, 40);
            face(image, back ? 12 : 4, 20, 4, 12, x + 16, 88); face(image, back ? 12 : 4, 36, 4, 12, x + 16, 88);
            face(image, back ? 28 : 20, 52, 4, 12, x + 32, 88); face(image, back ? 12 : 4, 52, 4, 12, x + 32, 88);
        }

        /// Copies one UV rectangle at fourfold nearest-neighbor scale.
        private void face(Image image, int sx, int sy, int width, int height, int x, int y) { preview.getGraphicsContext2D().drawImage(image, sx, sy, width, height, x, y, width * 4, height * 4); }

        /// Reconstructs exact opacity and RGB for the local eyedropper.
        private static Color fromArgb(int value) { return Color.rgb(value >>> 16 & 255, value >>> 8 & 255, value & 255, (value >>> 24 & 255) / 255.0); }
    }
}
