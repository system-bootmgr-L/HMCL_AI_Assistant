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
import javafx.scene.control.*;
import org.jackhuang.hmcl.ui.Controllers;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/// Local confirmation for whole-instance removals, with cancellation and no timeout on a human decision.
@NotNullByDefault
final class AiRemovalDialog {
    /// Prevents construction of the static dialog helper.
    private AiRemovalDialog() { }

    /// Opens the exact host-selected target and keeps the worker cancellable while the user decides.
    static boolean await(AiRemoval.Entry entry, AtomicBoolean stopped) throws Exception {
        return await(entry, stopped, false);
    }

    /// Shares cancellation behavior while clearly distinguishing temporary disabling from recoverable removal.
    static boolean await(AiRemoval.Entry entry, AtomicBoolean stopped, boolean disabling) throws Exception {
        CompletableFuture<Boolean> result = new CompletableFuture<>(); AtomicReference<Dialog<Boolean>> active = new AtomicReference<>();
        Platform.runLater(() -> {
            if (stopped.get()) { result.complete(false); return; }
            try { Dialog<Boolean> dialog = build(entry, disabling); active.set(dialog); result.complete(dialog.showAndWait().orElse(false)); }
            catch (Exception error) { result.completeExceptionally(error); }
        });
        while (true) {
            if (stopped.get() || Thread.currentThread().isInterrupted()) {
                Platform.runLater(() -> { @Nullable Dialog<Boolean> dialog = active.get(); if (dialog != null) dialog.close(); });
                throw new IOException("操作已停止，未移除实例。");
            }
            try { return result.get(200, TimeUnit.MILLISECONDS); } catch (TimeoutException ignored) { }
        }
    }

    /// Shows the original directory and explains isolated versus shared data before any move takes place.
    static Dialog<Boolean> build(AiRemoval.Entry entry) {
        return build(entry, false);
    }

    /// Shows disabled storage separately from deletion recovery so the user knows how to enable the instance again.
    static Dialog<Boolean> build(AiRemoval.Entry entry, boolean disabling) {
        Dialog<Boolean> dialog = new Dialog<>(); dialog.initOwner(Controllers.getStage()); dialog.setTitle(AiI18n.text(disabling ? "确认禁用实例" : "确认删除实例"));
        Label title = new Label(AiI18n.text("目标实例：") + entry.instance());
        String message = disabling ? "实例及其存档、模组和配置将保留在游戏目录的 .hmcl-ai-disabled/instances 中，暂时无法从游戏列表启动。可让 AI 重新启用此实例。共享存档和依赖库不变。" : "将移除整个实例目录，包括其中的存档、模组和配置。目录外的共享存档、资源和依赖库会保留。内容将移入游戏目录的 .hmcl-ai-trash 恢复文件夹，不会永久擦除。";
        Label scope = new Label(message); scope.setWrapText(true);
        scope.setPrefWidth(518); scope.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        TextArea path = new TextArea(entry.source().toString()); path.setEditable(false); path.setWrapText(true); path.setPrefRowCount(2); path.setId("ai-removal-path");
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(12, title, path, scope); content.setPrefWidth(550); content.setPadding(new javafx.geometry.Insets(16));
        dialog.getDialogPane().setId("ai-removal-confirmation"); dialog.getDialogPane().setContent(content);
        ButtonType accept = new ButtonType(AiI18n.text(disabling ? "禁用并保留文件" : "删除并保留恢复副本"), ButtonBar.ButtonData.OK_DONE);
        ButtonType cancel = new ButtonType(AiI18n.text("取消"), ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().setAll(accept, cancel);
        ((Button) dialog.getDialogPane().lookupButton(accept)).setDefaultButton(false);
        ((Button) dialog.getDialogPane().lookupButton(cancel)).setDefaultButton(true);
        dialog.setResultConverter(button -> button == accept); AiI18n.watchTree(content); return dialog;
    }
}
