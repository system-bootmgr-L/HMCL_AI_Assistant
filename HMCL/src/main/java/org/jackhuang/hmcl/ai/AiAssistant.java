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

import org.jackhuang.hmcl.ui.Controllers;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;

/// JavaFX lifecycle entry point for the singleton conversation page and first-run setup.
@NotNullByDefault
public final class AiAssistant {
    /// Conversation page retains history while navigating within one launcher session.
    private static @Nullable AiPage page;
    /// Prevents duplicate setup dialogs during a single startup.
    private static boolean startupChecked;

    /// Utility class.
    private AiAssistant() { }

    /// Opens the AI page from the launcher sidebar.
    public static void open() {
        if (page == null) page = new AiPage();
        Controllers.navigate(page);
    }

    /// Opens API configuration only until the user saves or explicitly skips initial setup.
    public static void firstRun() {
        if (startupChecked) return;
        startupChecked = true;
        try {
            if (AiConfig.load().initialized) return;
        } catch (IOException ignored) {
            // Present recoverable configuration rather than replacing the existing file.
        }
        AiPage.settings(true);
    }
}
