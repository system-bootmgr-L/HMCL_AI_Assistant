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

import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Tooltip;
import javafx.scene.input.*;
import javafx.scene.text.Text;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Unmodifiable;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/// Exact modifier-plus-primary-click bindings, shared by existing messages without re-rendering them.
@NotNullByDefault
record AiLinkBindings(boolean control, boolean alt, boolean shift, boolean meta) {
    /// Saved binding shown in current tooltips and read by event handlers at click time.
    private static final ReadOnlyStringWrapper ACTIVE = new ReadOnlyStringWrapper(initial());

    /// Loads only preferences and falls back without replacing unreadable user configuration.
    private static String initial() {
        try { return parse(AiConfig.load().openLinkShortcut).name(); }
        catch (IOException | IllegalArgumentException error) { return "Ctrl+Click"; }
    }

    /// Accepts exact Ctrl/Alt/Shift/Meta modifiers followed by Click, including an explicit unmodified click.
    static AiLinkBindings parse(String text) {
        String @Unmodifiable [] parts = text.split("\\+", -1); Set<String> modifiers = new HashSet<>();
        if (parts.length == 0 || !parts[parts.length - 1].strip().equalsIgnoreCase("Click")) throw invalid();
        for (int index = 0; index < parts.length - 1; index++) {
            String value = parts[index].strip().toLowerCase(Locale.ROOT);
            if (!Set.of("ctrl", "alt", "shift", "meta").contains(value) || !modifiers.add(value)) throw invalid();
        }
        return new AiLinkBindings(modifiers.contains("ctrl"), modifiers.contains("alt"), modifiers.contains("shift"), modifiers.contains("meta"));
    }

    /// Supplies a stable local validation message without reflecting arbitrary settings text.
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("打开链接的按键无效，请按住所需修饰键并单击按键框。"); }

    /// Returns one portable canonical spelling for saved preferences.
    String name() {
        StringBuilder result = new StringBuilder();
        if (control) result.append("Ctrl+"); if (alt) result.append("Alt+"); if (shift) result.append("Shift+"); if (meta) result.append("Meta+");
        return result.append("Click").toString();
    }

    /// Captures modifiers from the same primary-click gesture that will later open a link.
    static String capture(MouseEvent event) {
        if (event.getButton() != MouseButton.PRIMARY) throw invalid();
        return new AiLinkBindings(event.isControlDown(), event.isAltDown(), event.isShiftDown(), event.isMetaDown()).name();
    }

    /// Allows pressing modifier keys in the settings field without a simultaneous mouse click.
    static String capture(KeyEvent event) {
        if (!event.getCode().isModifierKey()) throw invalid();
        return new AiLinkBindings(event.isControlDown(), event.isAltDown(), event.isShiftDown(), event.isMetaDown()).name();
    }

    /// Refreshes the active choice only after settings have been saved, preserving existing rendered links.
    static void configure(AiConfig config) { ACTIVE.set(parse(config.openLinkShortcut).name()); }

    /// Exposes the current saved choice for tooltip bindings.
    static ReadOnlyStringProperty shortcutProperty() { return ACTIVE.getReadOnlyProperty(); }

    /// Uses exact modifier states and a genuine single primary click, never drags, double-clicks or context clicks.
    boolean matches(MouseEvent event) {
        return event.getEventType() == MouseEvent.MOUSE_CLICKED && gesture(event) && event.isStillSincePress();
    }

    /// Matches the press as well as the click so Shift selection does not swallow a configured Shift-click link.
    private boolean gesture(MouseEvent event) {
        return event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 1
                && event.isControlDown() == control && event.isAltDown() == alt && event.isShiftDown() == shift && event.isMetaDown() == meta;
    }

    /// Identifies a renderer-created safe link gesture without giving downloaded text control over event routing.
    static boolean isLinkGesture(MouseEvent event) {
        return event.getTarget() instanceof Text text && text.getProperties().containsKey("ai.link.url") && parse(ACTIVE.get()).gesture(event);
    }

    /// Installs one safe external link, retaining selection for ordinary gestures and dynamically showing the shortcut.
    static void install(Text text, String url, Consumer<String> opener) {
        if (!AiMarkdown.safeLink(url)) return;
        text.getProperties().put("ai.link.url", url); text.getStyleClass().add("ai-link"); text.setUnderline(true); text.setCursor(javafx.scene.Cursor.HAND);
        Tooltip tooltip = new Tooltip();
        tooltip.textProperty().bind(Bindings.createStringBinding(() -> ACTIVE.get() + AiI18n.text("：在默认浏览器打开链接") + "\n" + url, ACTIVE, AiI18n.languageProperty()));
        Tooltip.install(text, tooltip); text.getProperties().put("ai.link.tooltip", tooltip);
        text.setOnMouseClicked(event -> {
            if (parse(ACTIVE.get()).matches(event)) { opener.accept(url); event.consume(); }
        });
    }
}
