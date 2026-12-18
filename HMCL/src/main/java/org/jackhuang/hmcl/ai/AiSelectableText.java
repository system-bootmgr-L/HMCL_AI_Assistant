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

import javafx.geometry.Point2D;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.control.TextInputControl;
import javafx.scene.input.KeyEvent;
import java.lang.ref.WeakReference;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.paint.Color;
import javafx.scene.shape.Path;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

/// Native styled text supporting drag selection, keyboard copying and a selection context menu.
@NotNullByDefault
final class AiSelectableText extends TextFlow {
    /// Unmanaged highlight does not contribute a character to TextFlow layout.
    private final Path highlight = new Path();
    /// Fixed end of the current selection.
    private int anchor;
    /// Moving end of the current selection.
    private int caret;

    /// Installs selection gestures while preserving ordinary link clicks.
    AiSelectableText() {
        setFocusTraversable(true);
        setCursor(Cursor.TEXT);
        highlight.setManaged(false);
        highlight.setMouseTransparent(true);
        highlight.setFill(Color.rgb(96, 143, 245, 0.35));
        getChildren().add(highlight);
        focusedProperty().addListener((observable, before, focused) -> { if (focused) rememberSelection(); });
        addEventFilter(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() != MouseButton.PRIMARY) return;
            requestFocus();
            rememberSelection();
            int position = position(event);
            select(event.isShiftDown() && !AiLinkBindings.isLinkGesture(event) ? anchor : position, position);
            if (event.getClickCount() == 2) {
                String value = text();
                int start = Math.min(position, value.length()), end = start;
                while (start > 0 && !Character.isWhitespace(value.charAt(start - 1))) start--;
                while (end < value.length() && !Character.isWhitespace(value.charAt(end))) end++;
                select(start, end);
            }
            // Prevent ScrollPane's bubbling press handler from taking focus away from selected text.
            event.consume();
        });
        addEventFilter(MouseEvent.MOUSE_DRAGGED, event -> {
            if (event.isPrimaryButtonDown()) { select(anchor, position(event)); event.consume(); }
        });
        addEventFilter(MouseEvent.MOUSE_CLICKED, event -> { if (!selectedText().isEmpty()) event.consume(); });
        addEventFilter(MouseEvent.MOUSE_RELEASED, event -> {
            if (event.getButton() == MouseButton.PRIMARY) { requestFocus(); rememberSelection(); }
        });
        setOnKeyPressed(event -> {
            if (event.isShortcutDown() && event.getCode() == KeyCode.C && !selectedText().isEmpty()) { AiMarkdown.copy(selectedText()); event.consume(); }
            if (event.isShortcutDown() && event.getCode() == KeyCode.A) { select(0, text().length()); event.consume(); }
            if (event.getCode() == KeyCode.ESCAPE) select(caret, caret);
        });
        MenuItem copy = new MenuItem(AiI18n.text("复制选中文字"));
        copy.setOnAction(event -> AiMarkdown.copy(selectedText()));
        MenuItem all = new MenuItem(AiI18n.text("全选本段"));
        all.setOnAction(event -> select(0, text().length()));
        ContextMenu menu = new ContextMenu(copy, all);
        setOnContextMenuRequested(event -> { copy.setText(AiI18n.text("复制选中文字")); all.setText(AiI18n.text("全选本段")); copy.setDisable(selectedText().isEmpty()); menu.show(this, event.getScreenX(), event.getScreenY()); event.consume(); });
    }

    /// Routes copying to the active paragraph even when a surrounding scroll container temporarily owns focus.
    private void rememberSelection() {
        @Nullable Scene scene = getScene();
        if (scene == null) return;
        scene.getProperties().put("hmcl.ai.selection", new WeakReference<>(this));
        if (scene.getProperties().putIfAbsent("hmcl.ai.selection.copy-handler", true) != null) return;
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (!event.isShortcutDown() || event.getCode() != KeyCode.C || scene.getFocusOwner() instanceof TextInputControl) return;
            @Nullable Object value = scene.getProperties().get("hmcl.ai.selection");
            if (value instanceof WeakReference<?> reference && reference.get() instanceof AiSelectableText selected
                    && selected.getScene() == scene && selected.isVisible() && !selected.selectedText().isEmpty()) {
                AiMarkdown.copy(selected.selectedText()); event.consume();
            }
        });
    }

    /// Converts pointer coordinates to a text insertion position across styled spans and wrapped lines.
    private int position(MouseEvent event) {
        Point2D local = sceneToLocal(event.getSceneX(), event.getSceneY());
        return hitTest(local).getInsertionIndex();
    }

    /// Returns plain text in the same order as the styled spans.
    String text() {
        StringBuilder value = new StringBuilder();
        getChildren().forEach(node -> { if (node instanceof Text span) value.append(span.getText()); });
        return value.toString();
    }

    /// Selects a bounded range, including a reverse drag across multiple spans.
    void select(int start, int end) {
        int length = text().length();
        anchor = Math.max(0, Math.min(start, length));
        caret = Math.max(0, Math.min(end, length));
        if (anchor != caret) rememberSelection();
        requestLayout();
    }

    /// Returns exactly the selected substring for both keyboard and context-menu copy.
    String selectedText() { return text().substring(Math.min(anchor, caret), Math.max(anchor, caret)); }

    /// Rebuilds the highlight after wrapping or selection changes.
    @Override protected void layoutChildren() {
        super.layoutChildren();
        highlight.getElements().setAll(rangeShape(Math.min(anchor, caret), Math.max(anchor, caret)));
    }
}
