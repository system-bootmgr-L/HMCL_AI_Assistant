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

import javafx.scene.input.*;
import org.jetbrains.annotations.NotNullByDefault;
import java.util.HashSet;
import java.util.List;

/// Immutable composer shortcuts, parsed once from saved preferences and matched before TextArea defaults.
@NotNullByDefault
record AiInputBindings(KeyCodeCombination send, KeyCodeCombination newline, KeyCodeCombination alternate) {
    /// Distinguishes a matched action from an ordinary typing event.
    @NotNullByDefault enum Action {
        /// Ordinary editor input.
        NONE,
        /// Submit the current message.
        SEND,
        /// Insert a line break at the selection.
        NEWLINE
    }

    /// Parses all shortcuts and rejects conflicting combinations before settings are saved.
    static AiInputBindings from(AiConfig config) {
        KeyCodeCombination send = parse(config.sendShortcut), newline = parse(config.newlineShortcut), alternate = parse(config.alternateNewlineShortcut);
        if (new HashSet<>(List.of(send, newline, alternate)).size() != 3) throw new IllegalArgumentException("发送与换行快捷键不能重复。");
        return new AiInputBindings(send, newline, alternate);
    }

    /// Accepts an actual key plus exact modifier states, never a modifier-only or wildcard combination.
    private static KeyCodeCombination parse(String text) {
        try {
            KeyCombination value = KeyCombination.valueOf(text);
            if (!(value instanceof KeyCodeCombination key) || key.getCode().isModifierKey()
                    || key.getShift() == KeyCombination.ModifierValue.ANY || key.getControl() == KeyCombination.ModifierValue.ANY
                    || key.getAlt() == KeyCombination.ModifierValue.ANY || key.getMeta() == KeyCombination.ModifierValue.ANY
                    || key.getShortcut() != KeyCombination.ModifierValue.UP) throw new IllegalArgumentException();
            return key;
        } catch (RuntimeException error) { throw new IllegalArgumentException("快捷键无效，请点击按键框后按下需要的组合键。", error); }
    }

    /// Matches only key presses; ordinary text input is left to the editor.
    Action action(KeyEvent event) {
        if (event.getEventType() != KeyEvent.KEY_PRESSED) return Action.NONE;
        if (send.match(event)) return Action.SEND;
        if (newline.match(event) || alternate.match(event)) return Action.NEWLINE;
        return Action.NONE;
    }

    /// Captures a concrete combination from the user's key press without retaining the event.
    static String capture(KeyEvent event) {
        return new KeyCodeCombination(event.getCode(), event.isShiftDown() ? KeyCombination.ModifierValue.DOWN : KeyCombination.ModifierValue.UP,
                event.isControlDown() ? KeyCombination.ModifierValue.DOWN : KeyCombination.ModifierValue.UP,
                event.isAltDown() ? KeyCombination.ModifierValue.DOWN : KeyCombination.ModifierValue.UP,
                event.isMetaDown() ? KeyCombination.ModifierValue.DOWN : KeyCombination.ModifierValue.UP, KeyCombination.ModifierValue.UP).getName();
    }
}
