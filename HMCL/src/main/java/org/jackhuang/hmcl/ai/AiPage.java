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

import com.jfoenix.controls.JFXButton;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.DragEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.css.PseudoClass;
import org.jackhuang.hmcl.theme.Themes;
import org.jackhuang.hmcl.setting.GameDirectoryManager;
import org.jackhuang.hmcl.ui.Controllers;
import org.jackhuang.hmcl.ui.decorator.DecoratorPage;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/// In-launcher AI conversation with visible execution activity and editable provider preferences.
@NotNullByDefault
public final class AiPage extends BorderPane implements DecoratorPage {
    /// Daemon worker keeps HTTP and game operations off the JavaFX application thread.
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "HMCL AI assistant"); thread.setDaemon(true); return thread;
    });
    /// Separate executor lets a settings connection check run without queuing behind a stopped chat.
    private static final ExecutorService CHECKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "HMCL AI connection check"); thread.setDaemon(true); return thread;
    });
    /// Page title and launcher navigation metadata.
    private final ReadOnlyObjectWrapper<State> state = new ReadOnlyObjectWrapper<>(State.fromTitle(AiI18n.text("AI 助手")));
    /// In-memory complete-turn history for model context.
    private final AiClient client = new AiClient();
    /// Strong page-owned listener keeps navigation metadata synchronized without retaining detached pages globally.
    private final ChangeListener<String> displayLanguageListener = (observable, before, after) -> state.set(State.fromTitle(AiI18n.text("AI 助手")));
    /// Native message cards with Markdown rendering and independently expandable tool output.
    private final VBox transcript = new VBox(18);
    /// Scrollable conversation; it does not expose executable web content.
    private final ScrollPane conversation = new ScrollPane(transcript);
    /// In-memory explicitly selected attachments, cleared after sending.
    private final List<AiAttachment> attachments = new ArrayList<>();
    /// Attachment chips displayed above the composer.
    private final FlowPane attachmentChips = new FlowPane(8, 8);
    /// Upload action opens a native file picker or accepts dropped files.
    private final JFXButton upload = new JFXButton("＋ 附件");
    /// Per-turn target remains visible without exposing a local filesystem path.
    private final Label target = new Label("选择本轮操作的实例");
    /// Instance selector synchronizes with the launcher selection before capturing each turn.
    private final ComboBox<String> instances = new ComboBox<>();
    /// Suppresses selection actions while refreshing the available instance list.
    private boolean refreshingInstances;
    /// Last submitted text supports an explicit retry without silently replaying completed operations.
    private String lastInput = "";
    /// Last selected files remain in memory for a user-requested retry.
    private List<AiAttachment> lastAttachments = new ArrayList<>();
    /// Retry is offered on failure and always starts with fresh instance metadata.
    private final JFXButton retry = new JFXButton("重试上条消息");
    /// Explicitly resumes a saved interrupted task without requiring the original checklist again.
    private final JFXButton resume = new JFXButton("继续未完成任务");
    /// User's next message.
    private final TextArea input = new TextArea();
    /// Reloadable composer shortcuts, independent of provider configuration and task history.
    private final javafx.beans.property.ObjectProperty<AiInputBindings> inputBindings = new javafx.beans.property.SimpleObjectProperty<>(AiInputBindings.from(new AiConfig()));
    /// Activity label for the current network or game operation.
    private final Label status = new Label("就绪");
    /// Send control, disabled while a turn is active.
    private final JFXButton send = new JFXButton("发送");
    /// Stop control requests cancellation of future operations and active HMCL tasks.
    private final JFXButton stop = new JFXButton("停止");
    /// Configuration control, disabled until the active turn completes.
    private final JFXButton configure = new JFXButton("API 设置");
    /// Removes conversation state once no operation is running.
    private final JFXButton clear = new JFXButton("清空对话");
    /// Current tools, allowing the stop button to cancel an HMCL task.
    private @Nullable AiTools activeTools;
    /// Whether a turn is active; modified only on JavaFX.
    private boolean busy;
    /// Prevents Enter from submitting while an input method is still composing characters.
    private boolean composing;

    /// Creates the chat page and keyboard shortcuts without initiating network requests.
    public AiPage() {
        getStyleClass().add("ai-page");
        getStylesheets().add(java.util.Objects.requireNonNull(AiPage.class.getResource("/assets/css/ai-assistant.css")).toExternalForm());
        setPadding(new Insets(20, 24, 18, 24));
        pseudoClassStateChanged(PseudoClass.getPseudoClass("dark"), Themes.darkModeProperty().get());
        Themes.darkModeProperty().addListener((observable, oldValue, dark) -> pseudoClassStateChanged(PseudoClass.getPseudoClass("dark"), dark));
        Label symbol = new Label("✦");
        symbol.getStyleClass().add("ai-brand-icon");
        Label title = new Label("AI 助手");
        title.getStyleClass().add("ai-brand-title");
        target.getStyleClass().add("ai-muted");
        instances.setPromptText("选择游戏实例");
        instances.setPrefWidth(255);
        instances.getStyleClass().add("ai-instance-selector");
        instances.setOnShowing(event -> refreshInstances());
        instances.setOnAction(event -> {
            if (refreshingInstances || busy || instances.getValue() == null) return;
            if (!java.util.Objects.equals(GameDirectoryManager.getSelectedInstance(), instances.getValue())) {
                GameDirectoryManager.setSelectedInstance(instances.getValue());
                client.clear();
                target.setText("后续消息将操作此实例");
            }
        });
        refreshInstances();
        sceneProperty().addListener((observable, previous, scene) -> { if (scene != null && !busy) refreshInstances(); });
        VBox identity = new VBox(4, title, instances, target);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        status.getStyleClass().add("ai-status");
        configure.getStyleClass().add("ai-secondary-button");
        clear.getStyleClass().add("ai-text-button");
        HBox header = new HBox(12, symbol, identity, spacer, status, languageSelector(), configure, clear);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(0, 0, 16, 0));
        setTop(header);
        transcript.setPadding(new Insets(20));
        transcript.setFillWidth(true);
        transcript.setMinWidth(0);
        conversation.setFitToWidth(true);
        conversation.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        conversation.getStyleClass().add("ai-conversation");
        setCenter(conversation);
        welcome();
        input.setPromptText("告诉我你想做什么，或拖入报错日志与截图…");
        input.setWrapText(true);
        input.setPrefRowCount(3);
        input.getStyleClass().add("ai-input");
        refreshInputBindings();
        Label shortcut = new Label();
        shortcut.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> AiI18n.text("发送：") + inputBindings.get().send().getName()
                + " · " + AiI18n.text("换行：") + inputBindings.get().newline().getName() + " / " + inputBindings.get().alternate().getName(), AiI18n.languageProperty(), inputBindings));
        shortcut.setWrapText(true); shortcut.setMaxWidth(360);
        shortcut.getStyleClass().add("ai-muted");
        Region actionSpacer = new Region();
        HBox.setHgrow(actionSpacer, Priority.ALWAYS);
        send.setText("发送  ↑");
        send.getStyleClass().add("ai-primary-button");
        upload.getStyleClass().add("ai-secondary-button");
        stop.getStyleClass().add("ai-secondary-button");
        retry.getStyleClass().add("ai-text-button");
        retry.setVisible(false); retry.setManaged(false);
        resume.getStyleClass().add("ai-secondary-button"); resume.setVisible(false); resume.setManaged(false);
        resume.setOnAction(event -> { input.setText("继续上次未完成的任务"); submit(); });
        Button skinEditor = new Button("皮肤编辑器"); skinEditor.setId("ai-open-skin-editor"); skinEditor.getStyleClass().add("ai-secondary-button");
        skinEditor.disableProperty().bind(send.disabledProperty());
        skinEditor.setOnAction(event -> {
            try {
                @Nullable String initial = null;
                for (AiAttachment attachment : attachments) { byte @Nullable [] png = attachment.skinPng(); if (png != null) initial = client.skins().add(attachment.name(), png).id(); }
                @Nullable AiSkinDialog.Selection result = AiSkinDialog.build(client.skins(), initial, true, "", "auto").showAndWait().orElse(null);
                if (result != null) append("提示", AiI18n.text("皮肤副本已加入本次对话，可让 AI 应用到指定账号。skin_id=") + result.asset().id());
            }
            catch (IOException error) { append("提示", AiClient.safeError(error, "")); }
        });
        HBox actions = new HBox(10, upload, skinEditor, shortcut, actionSpacer, resume, retry, stop, send);
        actions.setAlignment(Pos.CENTER_LEFT);
        VBox composer = new VBox(10, attachmentChips, input, actions);
        composer.getStyleClass().add("ai-composer");
        attachmentChips.setVisible(false); attachmentChips.setManaged(false);
        Label disclosure = new Label("附件将发送给所配置的 AI 服务 · 日志自动脱敏，截图需自行检查隐私 · 最多 4 个文件");
        disclosure.getStyleClass().add("ai-disclosure");
        disclosure.setWrapText(true);
        VBox footer = new VBox(8, composer, disclosure);
        footer.setPadding(new Insets(14, 0, 0, 0));
        setBottom(footer);
        stop.setDisable(true);
        send.setOnAction(e -> submit());
        stop.setOnAction(e -> { if (activeTools != null) activeTools.cancel(); status.setText("正在停止，等待当前请求结束…"); });
        configure.setOnAction(e -> { settings(false); refreshInputBindings(); });
        clear.setOnAction(e -> {
            client.clear(); transcript.getChildren().clear(); attachments.clear(); lastAttachments.clear(); lastInput = "";
            retry.setVisible(false); retry.setManaged(false); resume.setVisible(false); resume.setManaged(false); refreshAttachments(); welcome();
        });
        upload.setOnAction(e -> chooseFiles());
        retry.setOnAction(e -> {
            input.setText(client.canContinue() ? "继续上次未完成的任务" : lastInput);
            attachments.clear(); attachments.addAll(lastAttachments); refreshAttachments();
            submit();
        });
        setOnDragOver(e -> { if (!busy && e.getDragboard().hasFiles()) e.acceptTransferModes(TransferMode.COPY); e.consume(); });
        setOnDragDropped(this::dropFiles);
        input.addEventFilter(javafx.scene.input.InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, event -> composing = !event.getComposed().isEmpty());
        input.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (composing) return;
            AiInputBindings.Action action = inputBindings.get().action(event);
            if (action == AiInputBindings.Action.NONE) return;
            if (!busy && !input.isDisabled()) {
                if (action == AiInputBindings.Action.SEND) submit();
                else input.replaceSelection("\n");
            }
            event.consume();
        });
        AiI18n.watchTree(this);
        AiI18n.languageProperty().addListener(new javafx.beans.value.WeakChangeListener<>(displayLanguageListener));
    }

    /// Reloads saved composer bindings without altering the conversation; damaged shortcuts use safe defaults.
    private void refreshInputBindings() {
        try { AiConfig config = AiConfig.load(); inputBindings.set(AiInputBindings.from(config)); AiLinkBindings.configure(config); }
        catch (IOException | IllegalArgumentException error) { inputBindings.set(AiInputBindings.from(new AiConfig())); AiLinkBindings.configure(new AiConfig()); }
    }

    /// Exposes page navigation metadata.
    @Override public ReadOnlyObjectProperty<State> stateProperty() { return state.getReadOnlyProperty(); }

    /// Refreshes the current game directory's installed instances without triggering a selection change.
    private void refreshInstances() {
        refreshingInstances = true;
        try {
            var repository = GameDirectoryManager.getSelectedRepository();
            instances.getItems().setAll(repository.getVersions().stream().map(version -> version.getId()).sorted(String.CASE_INSENSITIVE_ORDER).toList());
            instances.setValue(repository.getSelectedInstance());
            AiGameContext context = AiGameContext.capture();
            target.setText(context.instanceId() == null ? "可聊天、分析附件或新建实例" : "后续操作 · Minecraft " + context.gameVersion() + " / " + (context.loader().isEmpty() ? "原版" : context.loader()));
        } finally { refreshingInstances = false; }
    }

    /// Captures one target and configuration before sending work to the background executor.
    private void submit() {
        if (busy || input.getText().isBlank() && attachments.isEmpty()) return;
        String text = input.getText().isBlank() ? "请分析我附上的文件，给出具体结论。" : input.getText().trim();
        if (text.length() > 16000) { append("提示", "消息过长，请控制在 16000 个字符以内。"); return; }
        AiConfig config;
        AiGameContext context;
        try {
            config = AiConfig.load();
            config.validate();
            context = AiGameContext.capture();
        } catch (Exception e) {
            append("提示", "请先完成 API 设置，或检查选中的游戏实例。" + AiClient.safeError(e, ""));
            return;
        }
        String operationRequest;
        try { operationRequest = client.toolRequest(context.describe(), text); }
        catch (IOException error) { append("提示", AiClient.safeError(error, config.apiKey)); return; }
        input.clear();
        lastInput = text;
        lastAttachments = new ArrayList<>(attachments);
        List<AiAttachment> selected = new ArrayList<>(attachments);
        attachments.clear(); refreshAttachments();
        if (transcript.getChildren().size() == 1 && transcript.getChildren().get(0).getStyleClass().contains("ai-welcome")) transcript.getChildren().clear();
        append("你", text);
        for (AiAttachment file : selected) append("附件", file.name() + " · " + file.description());
        target.setText(context.instanceId() == null ? "尚未选择游戏实例 · 可聊天和分析附件" : "当前实例 · " + context.instanceId() + "  /  " + context.gameVersion());
        retry.setVisible(false); retry.setManaged(false);
        setBusy(true);
        AtomicBoolean stopped = new AtomicBoolean();
        AiTools tools = new AiTools(context, config, activity -> Platform.runLater(() -> {
            status.setText(activity.length() > 80 ? activity.substring(0, 80) + "…" : activity);
            if (activity.startsWith("完成 [") || activity.startsWith("操作失败：")) append("执行记录", activity);
        }), stopped, operationRequest);
        activeTools = tools;
        WORKER.execute(() -> {
            try {
                String answer = client.chat(config, context.describe(), text, selected, tools, stopped, activity -> Platform.runLater(() -> status.setText(activity)));
                Platform.runLater(() -> {
                    append("AI", answer);
                    AiGameContext actual = tools.currentContext();
                    target.setText(actual.instanceId() == null ? "尚未选择游戏实例" : "当前实例 · " + actual.instanceId() + "  /  " + actual.gameVersion());
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    append("提示", AiClient.safeError(e, config.apiKey) + "\n" + AiI18n.text("已完成的操作会保留，可展开执行记录检查。"));
                    retry.setVisible(true); retry.setManaged(true);
                });
            } finally {
                Platform.runLater(() -> { activeTools = null; setBusy(false); refreshInstances(); });
            }
        });
    }

    /// Keeps page actions from racing with an active turn.
    private void setBusy(boolean value) {
        busy = value;
        instances.setDisable(value); send.setDisable(value); stop.setDisable(!value); clear.setDisable(value); configure.setDisable(value); upload.setDisable(value); retry.setDisable(value); resume.setDisable(value);
        resume.setVisible(client.canContinue()); resume.setManaged(client.canContinue());
        status.setText(value ? "正在连接 AI…" : "就绪");
    }

    /// Appends native message cards, keeping tool JSON out of the primary reading flow.
    private void append(String speaker, String text) {
        if (transcript.getChildren().size() > 120) transcript.getChildren().remove(0, 20);
        if (speaker.equals("执行记录")) {
            TextArea detail = new TextArea(text.length() > 24000 ? text.substring(0, 24000) + "…" : text);
            detail.setEditable(false); detail.setWrapText(true); detail.setPrefRowCount(5);
            detail.getStyleClass().add("ai-tool-detail");
            String summary = text.startsWith("操作失败") ? "操作未完成 · 展开查看原因" : toolSummary(text);
            TitledPane card = new TitledPane(summary, detail);
            card.setExpanded(false);
            card.getStyleClass().add("ai-tool-card");
            AiI18n.watchTree(card);
            transcript.getChildren().add(card);
        } else {
            Label author = new Label(speaker.equals("AI") ? "✦  AI 助手" : speaker);
            author.getStyleClass().add("ai-author");
            Button copy = new Button("复制");
            copy.getStyleClass().add("ai-text-button");
            copy.setOnAction(e -> AiMarkdown.copy(text));
            Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
            HBox heading = new HBox(8, author, spacer, copy);
            heading.setAlignment(Pos.CENTER_LEFT);
            VBox rendered = AiMarkdown.render(text);
            TextArea selectable = new TextArea(text);
            selectable.setEditable(false); selectable.setWrapText(true);
            selectable.setPrefRowCount(Math.max(4, Math.min(20, text.split("\\n").length + 2)));
            selectable.getStyleClass().add("ai-selectable-source");
            selectable.setVisible(false); selectable.setManaged(false);
            ToggleButton selectText = new ToggleButton("选择文本");
            selectText.getStyleClass().add("ai-text-button");
            Tooltip selectionTip = new Tooltip();
            selectionTip.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> AiI18n.text("切换后可跨段落拖选文字，用 Ctrl+C 或右键复制"), AiI18n.languageProperty()));
            selectText.setTooltip(selectionTip);
            heading.getChildren().add(heading.getChildren().size() - 1, selectText);
            selectText.selectedProperty().addListener((observable, before, selected) -> {
                rendered.setVisible(!selected); rendered.setManaged(!selected);
                selectable.setVisible(selected); selectable.setManaged(selected);
                if (selected) selectable.requestFocus();
            });
            VBox card = new VBox(10, heading, rendered, selectable);
            card.getStyleClass().addAll("ai-message", speaker.equals("你") ? "ai-user-message" : speaker.equals("提示") ? "ai-error-message" : "ai-assistant-message");
            AiI18n.watchTree(card);
            transcript.getChildren().add(card);
        }
        Platform.runLater(() -> conversation.setVvalue(1));
    }

    /// Displays quick starters until the first message is sent.
    private void welcome() {
        Label icon = new Label("✦"); icon.getStyleClass().add("ai-welcome-icon");
        Label title = new Label("让启动器替你动手"); title.getStyleClass().add("ai-welcome-title");
        Label subtitle = new Label("安装模组、资源包和光影，或把报错交给我分析。"); subtitle.getStyleClass().add("ai-muted");
        TilePane starters = new TilePane(10, 10);
        starters.setPrefColumns(2); starters.setAlignment(Pos.CENTER);
        starters.setMaxWidth(490);
        starters.getChildren().addAll(starter("安装模组", "给当前实例安装 Sodium"), starter("添加光影", "帮我安装 Complementary 光影和所需依赖"),
                starter("新建实例", "帮我安装一个 Forge 1.20.1 新实例"), starter("全局设置", "查看全局游戏设置和版本隔离策略"),
                starter("诊断报错", "帮我分析游戏无法启动的问题"), starter("安装整合包", "安装 Fabulously Optimized 整合包"), starter("添加资源包", "帮我安装 Xekr 红石材质包"), starter("管理账号", "查看我已保存的账号和当前选择"));
        VBox welcome = new VBox(14, icon, title, subtitle, starters);
        welcome.getStyleClass().add("ai-welcome");
        welcome.setAlignment(Pos.CENTER); welcome.setPadding(new Insets(28, 8, 28, 8));
        AiI18n.watchTree(welcome);
        transcript.getChildren().add(welcome);
    }

    /// Creates a starter that fills the composer without starting a paid request.
    private Button starter(String label, String prompt) {
        Button button = new Button(label + "  →");
        button.getStyleClass().add("ai-starter"); button.setPrefWidth(230);
        button.setOnAction(e -> { input.setText(AiI18n.text(prompt)); input.requestFocus(); });
        return button;
    }

    /// Converts internal tool identifiers to concise user-facing operation labels.
    private static String toolSummary(String text) {
        if (text.contains("[list_local_content]")) return "✓ 本地内容列表已读取";
        if (text.contains("[set_local_content_enabled]")) return "✓ 启用状态已处理 · 展开查看结果";
        if (text.contains("[remove_local_content]")) return "✓ 删除操作已处理 · 展开查看结果";
        if (text.contains("[switch_account]")) return "✓ 当前账号已切换";
        if (text.contains("[create_offline_account]")) return "✓ 离线账号已创建";
        if (text.contains("[apply_skin]")) return "✓ 皮肤操作已完成";
        if (text.contains("[open_skin_editor]")) return "✓ 手动编辑器已关闭";
        if (text.contains("[recolor_skin]")) return "✓ 已生成改色副本";
        if (text.contains("[list_accounts]")) return "✓ 账号列表已读取";
        if (text.contains("[list_skins]")) return "✓ 本地皮肤已读取";
        if (text.contains("[repair_missing_dependencies]")) return "✓ 已补装并检查模组前置";
        if (text.contains("[install_loader]")) return "✓ 加载器安装完成";
        if (text.contains("[install_content]")) return "✓ 内容安装完成";
        if (text.contains("[search_content]")) return "✓ 已找到兼容的下载内容";
        if (text.contains("[get_context]")) return "✓ 已检查当前实例";
        if (text.contains("[diagnose]")) return "✓ 已检查依赖声明和崩溃证据";
        if (text.contains("[repair_game]")) return "✓ 游戏文件校验完成";
        if (text.contains("[automatic_java]")) return "✓ 已恢复自动选择 Java";
        if (text.contains("[automatic_memory]")) return "✓ 已恢复自动内存分配";
        if (text.contains("[create_instance]")) return "✓ 新游戏实例安装完成";
        if (text.contains("[get_settings]")) return "✓ 已读取全局与实例设置";
        if (text.contains("[update_settings]")) return "✓ HMCL 设置已保存";
        return "✓ 操作完成 · 展开查看详情";
    }

    /// Opens the native file picker; file content is read off the JavaFX thread.
    private void chooseFiles() {
        FileChooser picker = new FileChooser();
        picker.setTitle("添加日志、配置或截图");
        picker.getExtensionFilters().add(new FileChooser.ExtensionFilter("日志、配置、截图及归档", "*.log", "*.txt", "*.json", "*.toml", "*.yaml", "*.yml", "*.properties", "*.cfg", "*.md", "*.png", "*.jpg", "*.jpeg", "*.zip", "*.jar", "*.mrpack"));
        @Nullable List<File> files = picker.showOpenMultipleDialog(Controllers.getStage());
        if (files != null) addFiles(files);
    }

    /// Adds files dropped over the page without implicitly sending them to the service.
    private void dropFiles(DragEvent event) {
        boolean accepted = !busy && event.getDragboard().hasFiles();
        if (accepted) addFiles(event.getDragboard().getFiles());
        event.setDropCompleted(accepted); event.consume();
    }

    /// Bounds attachments before background decoding and preserves previous selections on read failures.
    private void addFiles(List<File> files) {
        if (files.size() + attachments.size() > AiAttachment.MAX_FILES) { append("提示", "每条消息最多添加 4 个文件。"); return; }
        setBusy(true);
        status.setText("正在读取附件…");
        WORKER.execute(() -> {
            for (File file : files) {
                try {
                    AiAttachment attachment = AiAttachment.read(file.toPath());
                    Platform.runLater(() -> { attachments.add(attachment); refreshAttachments(); });
                } catch (IOException e) { Platform.runLater(() -> append("提示", file.getName() + "：" + e.getMessage())); }
            }
            Platform.runLater(() -> setBusy(false));
        });
    }

    /// Updates removable attachment chips without retaining original local file paths.
    private void refreshAttachments() {
        attachmentChips.getChildren().clear();
        for (AiAttachment attachment : attachments) {
            Label name = new Label((attachment.imageUrl() == null ? "▤ " : "▧ ") + attachment.name());
            name.setTooltip(new Tooltip(attachment.description()));
            Button remove = new Button("×"); remove.getStyleClass().add("ai-text-button");
            remove.setOnAction(e -> { if (!busy) { attachments.remove(attachment); refreshAttachments(); } });
            HBox chip = new HBox(6, name, remove); chip.setAlignment(Pos.CENTER_LEFT); chip.getStyleClass().add("ai-attachment");
            attachmentChips.getChildren().add(chip);
        }
        attachmentChips.setVisible(!attachments.isEmpty()); attachmentChips.setManaged(!attachments.isEmpty());
    }

    /// Displays first-run or on-demand settings; a saved skip suppresses later startup prompts.
    public static void settings(boolean firstRun) {
        AiConfig config;
        String warning = "";
        try { config = AiConfig.load(); }
        catch (IOException e) { config = new AiConfig(); warning = e.getMessage(); }
        AiConfig original = config;
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Controllers.getStage());
        dialog.titleProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> AiI18n.text(firstRun ? "欢迎使用 HMCL AI：首次 API 配置" : "AI API 设置"), AiI18n.languageProperty()));
        dialog.setResizable(true);
        TextField endpoint = new TextField(config.endpoint);
        TextField model = new TextField(config.model);
        PasswordField key = new PasswordField();
        key.setText(config.apiKey);
        key.setPromptText("输入你的 DeepSeek API Key");
        CheckBox changes = new CheckBox("允许 AI 按我的请求执行安装、修复和账号操作");
        changes.setSelected(config.allowChanges);
        CheckBox deletion = new CheckBox("允许 AI 删除/禁用 模组/资源包/光影/实例");
        deletion.setId("ai-allow-deletion"); deletion.setSelected(config.allowDeletion);
        deletion.setWrapText(true);
        Tooltip deletionHint = new Tooltip();
        deletionHint.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> AiI18n.text("默认关闭。开启后允许按明确请求删除、禁用或重新启用指定内容。删除保留恢复副本，禁用保留原文件；删除或禁用整个实例仍需本地确认。保存后下次发送消息生效。"), AiI18n.languageProperty()));
        deletion.setTooltip(deletionHint);
        CheckBox previews = new CheckBox("允许安装测试版模组（beta / alpha）");
        previews.setId("ai-allow-preview-releases");
        previews.setSelected(config.allowPreviewReleases);
        Tooltip previewHint = new Tooltip();
        previewHint.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(() -> AiI18n.text("默认关闭，仅安装正式版。开启后允许兼容的 beta / alpha 内容及必需前置，无需逐项确认；仍优先正式版。保存后下次发送消息生效。"), AiI18n.languageProperty()));
        previews.setTooltip(previewHint);
        CheckBox skinEdits = new CheckBox("允许 AI 按请求修改皮肤颜色（生成副本）");
        skinEdits.setId("ai-allow-skin-color-edits"); skinEdits.setSelected(config.allowSkinColorEdits);
        CheckBox logs = new CheckBox("允许诊断时向 API 服务发送脱敏游戏日志");
        logs.setSelected(config.shareLogs);
        TextField sendKey = shortcutField("ai-send-shortcut", config.sendShortcut);
        TextField newlineKey = shortcutField("ai-newline-shortcut", config.newlineShortcut);
        TextField alternateKey = shortcutField("ai-alternate-newline-shortcut", config.alternateNewlineShortcut);
        TextField linkKey = linkShortcutField(config.openLinkShortcut);
        GridPane shortcuts = new GridPane(); shortcuts.setHgap(10); shortcuts.setVgap(6);
        shortcuts.addRow(0, new Label("发送按键"), sendKey);
        shortcuts.addRow(1, new Label("换行按键 1"), newlineKey);
        shortcuts.addRow(2, new Label("换行按键 2"), alternateKey);
        shortcuts.addRow(3, new Label("打开链接按键"), linkKey);
        Label linkHint = new Label("按住所需修饰键并单击链接按键框，也可直接按 Ctrl、Alt、Shift 或 Meta。仅单击可设为 Click。"); linkHint.setWrapText(true); linkHint.setPrefWidth(480); linkHint.setMinHeight(Region.USE_PREF_SIZE);
        shortcuts.add(linkHint, 0, 4, 2, 1);
        Button resetKeys = new Button("恢复默认按键");
        resetKeys.setOnAction(event -> { sendKey.setText("Enter"); newlineKey.setText("Shift+Enter"); alternateKey.setText("Ctrl+Enter"); linkKey.setText("Ctrl+Click"); });
        shortcuts.add(resetKeys, 1, 5);
        Label notice = new Label("仅首次启动显示此窗口，以后可从 AI 助手 → API 设置修改。\n聊天会发送到上方配置的服务，使用你的 API 额度。日志脱敏为尽力处理。\nAPI Key 保存在当前系统用户的 HMCL 配置目录（本地明文），请勿分享该文件。");
        notice.setWrapText(true);
        notice.setMinHeight(Region.USE_PREF_SIZE);
        Label error = new Label(warning);
        error.setWrapText(true);
        Button test = new Button("测试连接");
        VBox body = new VBox(9, languageSelector(), new Label("API 地址（默认 DeepSeek）"), endpoint,
                new Label("模型名称"), model, new Label("API Key"), key, changes, deletion, previews, skinEdits, logs, new Label("点击按键框，然后按下需要的组合键。"), shortcuts, notice, test, error);
        body.setPadding(new Insets(15));
        body.setPrefWidth(540);
        AiI18n.watchTree(body);
        ScrollPane settingsScroll = new ScrollPane(body); settingsScroll.setFitToWidth(true); settingsScroll.setPrefViewportHeight(620);
        settingsScroll.setPrefViewportWidth(565); dialog.getDialogPane().setContent(settingsScroll);
        ButtonType save = new ButtonType("保存", ButtonBar.ButtonData.OK_DONE);
        ButtonType skip = new ButtonType(firstRun ? "暂不启用" : "取消", ButtonBar.ButtonData.CANCEL_CLOSE);
        dialog.getDialogPane().getButtonTypes().setAll(save, skip);
        test.setOnAction(e -> {
            AiConfig candidate = candidate(endpoint, model, key, changes, deletion, previews, skinEdits, logs, sendKey, newlineKey, alternateKey, linkKey);
            try { candidate.validate(); } catch (Exception failure) { error.setText(AiClient.safeError(failure, candidate.apiKey)); return; }
            test.setDisable(true);
            error.setText("正在测试连接…");
            CHECKER.execute(() -> {
                String result;
                try {
                    AiClient.testConnection(candidate);
                    result = "连接成功，模型支持工具调用（测试会使用少量 API 额度）。";
                } catch (Exception failure) { result = AiClient.safeError(failure, candidate.apiKey); }
                String display = result;
                Platform.runLater(() -> { test.setDisable(false); error.setText(display); });
            });
        });
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            AiConfig candidate = candidate(endpoint, model, key, changes, deletion, previews, skinEdits, logs, sendKey, newlineKey, alternateKey, linkKey);
            try { candidate.validate(); candidate.initialized = true; candidate.save(); AiLinkBindings.configure(candidate); }
            catch (Exception failure) { error.setText(AiClient.safeError(failure, candidate.apiKey)); e.consume(); }
        });
        dialog.getDialogPane().lookupButton(skip).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            if (!firstRun) return;
            try { original.initialized = true; original.uiLanguage = AiI18n.language(); original.save(); }
            catch (IOException failure) { error.setText("无法保存首次启动状态：" + failure.getMessage()); e.consume(); }
        });
        AiI18n.watchTree(dialog.getDialogPane());
        AiI18n.watchTree(dialog.getDialogPane().lookupButton(save));
        AiI18n.watchTree(dialog.getDialogPane().lookupButton(skip));
        dialog.showAndWait();
    }

    /// Creates a self-contained language control that saves only the display preference, preserving task state and credentials.
    private static ComboBox<String> languageSelector() {
        ComboBox<String> selector = new ComboBox<>(); selector.getItems().setAll("简体中文", "English");
        selector.setId("ai-language-selector"); selector.setPrefWidth(112); selector.getStyleClass().add("ai-instance-selector");
        selector.setValue(AiI18n.language().equals("en") ? "English" : "简体中文");
        ChangeListener<String> listener = (observable, before, after) -> selector.setValue(after.equals("en") ? "English" : "简体中文");
        selector.getProperties().put("ai.language.listener", listener);
        AiI18n.languageProperty().addListener(new javafx.beans.value.WeakChangeListener<>(listener));
        selector.setOnAction(event -> {
            String language = "English".equals(selector.getValue()) ? "en" : "zh_CN";
            if (language.equals(AiI18n.language())) return;
            try { AiConfig config = AiConfig.load(); config.uiLanguage = language; config.save(); AiI18n.language(language); }
            catch (IOException error) {
                selector.setValue(AiI18n.language().equals("en") ? "English" : "简体中文");
                Alert alert = new Alert(Alert.AlertType.ERROR, AiI18n.text("无法保存语言设置：") + AiClient.safeError(error, "")); alert.showAndWait();
            }
        });
        return selector;
    }

    /// Records the next concrete key combination while preventing dialog or text-editing shortcuts from firing.
    private static TextField shortcutField(String id, String initial) {
        TextField field = new TextField(initial); field.setId(id); field.setEditable(false); field.setPrefWidth(230);
        field.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (!event.getCode().isModifierKey()) field.setText(AiInputBindings.capture(event));
            event.consume();
        });
        return field;
    }

    /// Captures modifier-plus-click gestures separately from composer keyboard shortcuts.
    private static TextField linkShortcutField(String initial) {
        TextField field = new TextField(initial); field.setId("ai-open-link-shortcut"); field.setEditable(false); field.setPrefWidth(230);
        field.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == javafx.scene.input.MouseButton.PRIMARY) { field.setText(AiLinkBindings.capture(event)); event.consume(); }
        });
        field.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == javafx.scene.input.KeyCode.TAB) return;
            if (event.getCode().isModifierKey()) field.setText(AiLinkBindings.capture(event));
            event.consume();
        });
        return field;
    }

    /// Copies form values to an independent settings object before background use.
    private static AiConfig candidate(TextField endpoint, TextField model, PasswordField key, CheckBox changes, CheckBox deletion, CheckBox previews, CheckBox skinEdits, CheckBox logs, TextField sendKey, TextField newlineKey, TextField alternateKey, TextField linkKey) {
        AiConfig result = new AiConfig();
        result.endpoint = endpoint.getText().trim(); result.model = model.getText().trim(); result.apiKey = key.getText().trim();
        result.allowChanges = changes.isSelected(); result.allowDeletion = deletion.isSelected(); result.shareLogs = logs.isSelected(); result.uiLanguage = AiI18n.language();
        result.allowPreviewReleases = previews.isSelected(); result.allowSkinColorEdits = skinEdits.isSelected();
        result.sendShortcut = sendKey.getText(); result.newlineShortcut = newlineKey.getText(); result.alternateNewlineShortcut = alternateKey.getText(); result.openLinkShortcut = linkKey.getText();
        return result;
    }
}
