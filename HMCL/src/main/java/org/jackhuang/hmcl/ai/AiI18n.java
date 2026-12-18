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

import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.WeakChangeListener;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
import javafx.scene.control.ListCell;
import javafx.scene.control.TextInputControl;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;
import java.io.IOException;
import java.util.Map;

/// Reactive Chinese/English AI interface strings; conversation text and user-entered data are never rewritten.
@NotNullByDefault
final class AiI18n {
    /// Shared display language for AI pages and setup dialogs.
    private static final ReadOnlyStringWrapper LANGUAGE = new ReadOnlyStringWrapper(loadLanguage());
    /// Complete static UI string mapping, independent of provider prompts and machine-readable tool names.
    private static final @Unmodifiable Map<String, String> ENGLISH = Map.ofEntries(
            Map.entry("已完成的操作会保留，可展开执行记录检查。", "Completed actions are retained. Expand the activity log to review them."),
            Map.entry("API 地址必须是有效的 HTTPS 地址，且不能包含账号、查询参数或片段。", "Use a valid HTTPS API endpoint without user information, query parameters, or fragments."),
            Map.entry("请输入有效的 API Key。", "Enter a valid API key."),
            Map.entry("请输入模型名称。", "Enter a model name."),
            Map.entry("AI 配置文件不完整，请在 AI 设置中重新保存。", "AI configuration is incomplete. Save it again in AI settings."),
            Map.entry("AI 配置文件损坏，请在 AI 设置中重新保存。", "AI configuration is damaged. Save it again in AI settings."),
            Map.entry("API 账户余额不足（HTTP 402）。", "API balance is insufficient (HTTP 402)."),
            Map.entry("API 地址或模型不存在，请检查 API 设置（HTTP 404）。", "API endpoint or model not found. Check API settings (HTTP 404)."),
            Map.entry("API 请求过于频繁，请稍后重试（HTTP 429）。", "Too many API requests. Try again later (HTTP 429)."),

            Map.entry("允许 AI 删除/禁用 模组/资源包/光影/实例", "Allow AI to remove/disable mods, resource packs, shaders and instances"),
            Map.entry("默认关闭。开启后允许按明确请求删除、禁用或重新启用指定内容。删除保留恢复副本，禁用保留原文件；删除或禁用整个实例仍需本地确认。保存后下次发送消息生效。", "Off by default. Explicit requests may remove, disable or re-enable content. Removal keeps recovery copies; disabling preserves files. Removing or disabling an instance requires local confirmation. Save to apply from the next message."),
            Map.entry("确认禁用实例", "Confirm instance disabling"),
            Map.entry("禁用并保留文件", "Disable and keep files"),
            Map.entry("实例及其存档、模组和配置将保留在游戏目录的 .hmcl-ai-disabled/instances 中，暂时无法从游戏列表启动。可让 AI 重新启用此实例。共享存档和依赖库不变。", "The instance, saves, mods and settings are preserved in .hmcl-ai-disabled/instances inside the game directory. It will be unavailable from the game list until you ask AI to re-enable it. Shared saves and libraries are unchanged."),
            Map.entry("✓ 启用状态已处理 · 展开查看结果", "✓ Activation request processed · Expand for result"),
            Map.entry("确认删除实例", "Confirm instance removal"),
            Map.entry("目标实例：", "Target instance: "),
            Map.entry("删除并保留恢复副本", "Remove and keep recovery copy"),
            Map.entry("将移除整个实例目录，包括其中的存档、模组和配置。目录外的共享存档、资源和依赖库会保留。内容将移入游戏目录的 .hmcl-ai-trash 恢复文件夹，不会永久擦除。", "The entire instance folder, including saves, mods and settings inside it, will be removed. Shared saves, assets and libraries outside that folder are retained. Content is moved into .hmcl-ai-trash in the game directory for recovery, without permanent erasure."),
            Map.entry("✓ 本地内容列表已读取", "✓ Local content listed"),
            Map.entry("✓ 删除操作已处理 · 展开查看结果", "✓ Removal request processed · Expand for result"),
            Map.entry("允许 AI 按请求修改皮肤颜色（生成副本）", "Allow AI to recolor skin copies when requested"),
            Map.entry("皮肤副本已加入本次对话，可让 AI 应用到指定账号。skin_id=", "The skin copy is available in this chat. Ask AI to apply it to an account. skin_id="),
            Map.entry("皮肤编辑器", "Skin editor"),
            Map.entry("手动皮肤编辑器", "Manual skin editor"),
            Map.entry("确认更换皮肤", "Confirm skin change"),
            Map.entry("目标账号：", "Target account: "),
            Map.entry("手动编辑副本；原始皮肤不会被覆盖。", "Edit a local copy. The original skin is preserved."),
            Map.entry("完成后加入本次对话，应用账号时仍会显示预览。", "The finished copy is added to this chat. Applying it to an account still shows a preview."),
            Map.entry("请核对账号、皮肤和手臂模型。点击应用后，离线账号保存本地皮肤，在线账号上传到对应账号服务。", "Check the account, skin and arm model. Apply saves a local offline skin or uploads to the online account service."),
            Map.entry("完成编辑", "Finish editing"),
            Map.entry("应用皮肤", "Apply skin"),
            Map.entry("选择 PNG 皮肤", "Choose PNG skin"),
            Map.entry("新建空白皮肤", "New blank skin"),
            Map.entry("橡皮", "Eraser"),
            Map.entry("取色", "Eyedropper"),
            Map.entry("撤销", "Undo"),
            Map.entry("重做", "Redo"),
            Map.entry("另存为 PNG", "Save PNG as"),
            Map.entry("手臂模型", "Arm model"),
            Map.entry("正面 / 背面预览", "Front / back preview"),
            Map.entry("无法读取皮肤。", "Could not read the skin."),
            Map.entry("皮肤 PNG 不能超过 1 MB。", "Skin PNG must be no larger than 1 MB."),
            Map.entry("皮肤必须是 64×64 或 64×32 的 PNG 图片。", "Use a 64×64 or 64×32 PNG skin."),
            Map.entry("PNG 已保存。", "PNG saved."),
            Map.entry("PNG 保存失败。", "Could not save PNG."),
            Map.entry("管理账号", "Manage accounts"),
            Map.entry("查看我已保存的账号和当前选择", "Show my saved accounts and the current selection"),
            Map.entry("✓ 当前账号已切换", "✓ Current account switched"),
            Map.entry("✓ 离线账号已创建", "✓ Offline account created"),
            Map.entry("✓ 皮肤操作已完成", "✓ Skin operation finished"),
            Map.entry("✓ 手动编辑器已关闭", "✓ Manual editor closed"),
            Map.entry("✓ 已生成改色副本", "✓ Recolored copy created"),
            Map.entry("✓ 账号列表已读取", "✓ Account list loaded"),
            Map.entry("✓ 本地皮肤已读取", "✓ Local skins loaded"),
            Map.entry("AI 助手", "AI Assistant"),
            Map.entry("无法保存语言设置：", "Could not save language preference: "),
            Map.entry("＋ 附件", "+ Attach"),
            Map.entry("选择本轮操作的实例", "Choose an instance for this task"),
            Map.entry("重试上条消息", "Retry message"),
            Map.entry("继续未完成任务", "Continue task"),
            Map.entry("就绪", "Ready"),
            Map.entry("发送", "Send"),
            Map.entry("发送  ↑", "Send  ↑"),
            Map.entry("停止", "Stop"),
            Map.entry("API 设置", "API settings"),
            Map.entry("清空对话", "Clear chat"),
            Map.entry("选择游戏实例", "Choose an instance"),
            Map.entry("后续消息将操作此实例", "Future messages will use this instance"),
            Map.entry("告诉我你想做什么，或拖入报错日志与截图…", "Tell me what to do, or drop logs and screenshots here…"),
            Map.entry("发送：", "Send: "),
            Map.entry("换行：", "Newline: "),
            Map.entry("打开链接按键", "Open link shortcut"),
            Map.entry("按住所需修饰键并单击链接按键框，也可直接按 Ctrl、Alt、Shift 或 Meta。仅单击可设为 Click。", "Hold your preferred modifiers and click the link shortcut field, or press Ctrl, Alt, Shift or Meta. A plain click sets Click."),
            Map.entry("打开链接的按键无效，请按住所需修饰键并单击按键框。", "Invalid link shortcut. Hold your preferred modifiers and click the shortcut field."),
            Map.entry("：在默认浏览器打开链接", ": Open in the default browser"),
            Map.entry("候选项目链接", "Candidate project links"),
            Map.entry("候选较多，先显示 16 项；请缩小名称或提供项目链接。", "Showing the first 16 candidates. Narrow the name or provide a project link."),
            Map.entry("找到以下候选项目。请查看项目页面后，回复项目名称或链接再继续安装。", "Found these candidate projects. Check their project pages, then reply with the project name or link to continue installing."),
            Map.entry("发送按键", "Send shortcut"),
            Map.entry("换行按键 1", "Newline shortcut 1"),
            Map.entry("换行按键 2", "Newline shortcut 2"),
            Map.entry("恢复默认按键", "Reset shortcuts"),
            Map.entry("点击按键框，然后按下需要的组合键。", "Click a shortcut field, then press your preferred key combination."),
            Map.entry("发送与换行快捷键不能重复。", "Send and newline shortcuts must be different."),
            Map.entry("快捷键无效，请点击按键框后按下需要的组合键。", "Invalid shortcut. Click a shortcut field and press the desired key combination."),
            Map.entry("附件将发送给所配置的 AI 服务 · 日志自动脱敏，截图需自行检查隐私 · 最多 4 个文件", "Attachments go to your AI provider · Logs are redacted; review screenshots for privacy · Up to 4 files"),
            Map.entry("正在停止，等待当前请求结束…", "Stopping; waiting for the current request…"),
            Map.entry("可聊天、分析附件或新建实例", "Chat, analyze files, or create an instance"),
            Map.entry("原版", "Vanilla"),
            Map.entry("正在连接 AI…", "Connecting to AI…"),
            Map.entry("正在读取附件…", "Reading attachments…"),
            Map.entry("正在测试连接…", "Testing connection…"),
            Map.entry("AI 正在思考…", "AI is thinking…"),
            Map.entry("复制", "Copy"),
            Map.entry("选择文本", "Select text"),
            Map.entry("切换后可跨段落拖选文字，用 Ctrl+C 或右键复制", "Switch to select across paragraphs. Use Ctrl+C or right-click to copy."),
            Map.entry("你", "You"),
            Map.entry("提示", "Notice"),
            Map.entry("附件", "Attachment"),
            Map.entry("✦  AI 助手", "✦  AI Assistant"),
            Map.entry("让启动器替你动手", "Let the launcher handle it"),
            Map.entry("安装模组、资源包和光影，或把报错交给我分析。", "Install mods, resource packs and shaders, or get help with a crash."),
            Map.entry("安装模组", "Install mods"),
            Map.entry("添加光影", "Add shaders"),
            Map.entry("添加资源包", "Add resource pack"),
            Map.entry("帮我安装 Xekr 红石材质包", "Install the XeKr redstone display resource pack"),
            Map.entry("新建实例", "Create instance"),
            Map.entry("全局设置", "Global settings"),
            Map.entry("诊断报错", "Diagnose a crash"),
            Map.entry("安装整合包", "Install modpack"),
            Map.entry("给当前实例安装 Sodium", "Install Sodium in the current instance"),
            Map.entry("帮我安装 Complementary 光影和所需依赖", "Install Complementary shaders and the required dependencies"),
            Map.entry("帮我安装一个 Forge 1.20.1 新实例", "Create a new Forge 1.20.1 instance"),
            Map.entry("查看全局游戏设置和版本隔离策略", "Show global game settings and instance isolation"),
            Map.entry("帮我分析游戏无法启动的问题", "Help diagnose why the game will not start"),
            Map.entry("安装 Fabulously Optimized 整合包", "Install the Fabulously Optimized modpack"),
            Map.entry("继续上次未完成的任务", "Continue the unfinished task"),
            Map.entry("操作未完成 · 展开查看原因", "Action incomplete · Expand for details"),
            Map.entry("✓ 已补装并检查模组前置", "✓ Required dependencies installed and checked"),
            Map.entry("✓ 加载器安装完成", "✓ Loader installed"),
            Map.entry("✓ 内容安装完成", "✓ Content installed"),
            Map.entry("✓ 已找到兼容的下载内容", "✓ Content search completed"),
            Map.entry("✓ 已检查当前实例", "✓ Current instance checked"),
            Map.entry("✓ 已检查依赖声明和崩溃证据", "✓ Dependencies and crash evidence checked"),
            Map.entry("✓ 游戏文件校验完成", "✓ Game files verified"),
            Map.entry("✓ 已恢复自动选择 Java", "✓ Automatic Java selection restored"),
            Map.entry("✓ 已恢复自动内存分配", "✓ Automatic memory allocation restored"),
            Map.entry("✓ 新游戏实例安装完成", "✓ New game instance installed"),
            Map.entry("✓ 已读取全局与实例设置", "✓ Global and instance settings loaded"),
            Map.entry("✓ HMCL 设置已保存", "✓ HMCL settings saved"),
            Map.entry("✓ 操作完成 · 展开查看详情", "✓ Action completed · Expand for details"),
            Map.entry("添加日志、配置或截图", "Attach logs, configuration, or screenshots"),
            Map.entry("日志、配置、截图及归档", "Logs, configuration, images and archives"),
            Map.entry("每条消息最多添加 4 个文件。", "You can attach up to 4 files per message."),
            Map.entry("欢迎使用 HMCL AI：首次 API 配置", "Welcome to HMCL AI: first-time API setup"),
            Map.entry("AI API 设置", "AI API settings"),
            Map.entry("输入你的 DeepSeek API Key", "Enter your DeepSeek API key"),
            Map.entry("允许 AI 按我的请求执行安装、修复和账号操作", "Allow AI to install, repair and manage accounts when I ask"),
            Map.entry("允许安装测试版模组（beta / alpha）", "Allow preview mods (beta / alpha)"),
            Map.entry("默认关闭，仅安装正式版。开启后允许兼容的 beta / alpha 内容及必需前置，无需逐项确认；仍优先正式版。保存后下次发送消息生效。", "Off by default: stable releases only. Enable to allow compatible beta / alpha content and required dependencies without individual confirmation. Stable releases remain preferred. Save to apply from your next message."),
            Map.entry("允许诊断时向 API 服务发送脱敏游戏日志", "Allow redacted game logs to be sent for diagnosis"),
            Map.entry("仅首次启动显示此窗口，以后可从 AI 助手 → API 设置修改。\n聊天会发送到上方配置的服务，使用你的 API 额度。日志脱敏为尽力处理。\nAPI Key 保存在当前系统用户的 HMCL 配置目录（本地明文），请勿分享该文件。", "This setup appears only on first launch. Change it later in AI Assistant → API settings.\nChat is sent to your selected provider and uses your API balance. Log redaction is best effort.\nYour API key is stored as plain text in your local HMCL user configuration. Do not share that file."),
            Map.entry("测试连接", "Test connection"),
            Map.entry("API 地址（默认 DeepSeek）", "API endpoint (DeepSeek by default)"),
            Map.entry("模型名称", "Model name"),
            Map.entry("保存", "Save"),
            Map.entry("暂不启用", "Not now"),
            Map.entry("取消", "Cancel"),
            Map.entry("连接成功，模型支持工具调用（测试会使用少量 API 额度）。", "Connected. The model supports tool calls (testing uses a small amount of API credit)."),
            Map.entry("消息过长，请控制在 16000 个字符以内。", "Message too long. Please use no more than 16,000 characters."),
            Map.entry("语言", "Language"),
            Map.entry("复制代码", "Copy code"),
            Map.entry("代码", "Code"),
            Map.entry("复制选中文字", "Copy selection"),
            Map.entry("全选本段", "Select this paragraph"),
            Map.entry("搜索兼容内容", "Search content"),
            Map.entry("下载并安装内容", "Download and install content"),
            Map.entry("检查缺失前置和崩溃证据", "Check dependencies and crash evidence"),
            Map.entry("补装缺失前置模组", "Install missing dependencies"),
            Map.entry("校验并修复游戏文件", "Verify and repair game files"),
            Map.entry("恢复自动内存分配", "Restore automatic memory allocation"),
            Map.entry("创建并安装新实例", "Create and install instance"),
            Map.entry("读取启动器与游戏设置", "Read launcher and game settings"),
            Map.entry("保存 HMCL 设置", "Save HMCL settings"),
            Map.entry("安装加载器", "Install loader"),
            Map.entry("检查游戏实例", "Check game instance"),
            Map.entry("本轮已达到分批执行上限。原始清单和执行记录已保留；发送“继续”或点击“继续未完成任务”，会核对实例后处理剩余项目。", "This batch reached its action limit. Your original checklist and execution records are saved. Send “continue” or click “Continue task” to check the instance and handle the remaining items."),
            Map.entry("本轮已达到分批推理上限。原始清单和执行记录已保留；发送“继续”或点击“继续未完成任务”即可接着处理。", "This batch reached its reasoning limit. Your checklist and execution records are saved. Send “continue” or click “Continue task” to resume."),
            Map.entry("本轮 AI 回答被截断，原始任务与执行记录已保留；发送“继续”可接着处理。", "The AI response was cut off. Your original task and execution records are saved. Send “continue” to resume."),
            Map.entry("操作已停止。已完成的更改会保留。", "Stopped. Completed changes are retained."),
            Map.entry("操作已停止。", "Stopped."),
            Map.entry("未执行：本轮已中断。必须先核对当前实例，再由下一轮重新决定；不会自动重放。", "Not executed: this batch was interrupted. Check the current instance before deciding what to run next. This call will not be replayed automatically.")
    );

    /// Utility class.
    private AiI18n() { }

    /// Loads a saved preference without replacing a damaged API configuration.
    private static String loadLanguage() { try { return AiConfig.load().uiLanguage; } catch (IOException error) { return "zh_CN"; } }

    /// Returns the active interface language code.
    static String language() { return LANGUAGE.get(); }

    /// Exposes language changes for page metadata and selectors.
    static ReadOnlyStringProperty languageProperty() { return LANGUAGE.getReadOnlyProperty(); }

    /// Updates UI bindings after the caller has saved the selected language.
    static void language(String value) { LANGUAGE.set("en".equals(value) ? "en" : "zh_CN"); }

    /// Translates static strings and a small set of status prefixes while preserving instance names and file data.
    static String text(String value) {
        if (!language().equals("en")) return value;
        if (value.endsWith("  →")) return text(value.substring(0, value.length() - 3)) + "  →";
        @Nullable String exact = ENGLISH.get(value); if (exact != null) return exact;
        for (var prefix : Map.of("后续操作 · Minecraft ", "Next actions · Minecraft ", "当前实例 · ", "Current instance · ", "正在执行：", "Running: ", "操作失败：", "Action failed: ", "无法保存首次启动状态：", "Could not save first-launch status: ", "下载并校验：", "Downloading and verifying: ", "完成 [", "Completed [").entrySet()) {
            if (value.startsWith(prefix.getKey())) return prefix.getValue() + text(value.substring(prefix.getKey().length()));
        }
        return value;
    }

    /// Reactively localizes labels, buttons and prompts within a newly created page or message card.
    static void watchTree(Node node) {
        if (node instanceof Labeled labeled) watch(labeled);
        if (node instanceof TextInputControl input) watchPrompt(input);
        if (node instanceof Parent parent) parent.getChildrenUnmodifiable().forEach(AiI18n::watchTree);
    }

    /// Keeps dynamic labels translatable without binding their text property or retaining detached pages globally.
    private static void watch(Labeled labeled) {
        if (labeled instanceof ListCell<?>) return;
        if (labeled.getProperties().putIfAbsent("ai.i18n.watched", true) != null || labeled.textProperty().isBound()) return;
        final String[] source = {labeled.getText() == null ? "" : labeled.getText()};
        final boolean[] updating = {false};
        Runnable render = () -> { updating[0] = true; try { labeled.setText(text(source[0])); } finally { updating[0] = false; } };
        labeled.textProperty().addListener((observable, before, after) -> { if (!updating[0]) { source[0] = after == null ? "" : after; render.run(); } });
        ChangeListener<String> listener = (observable, before, after) -> render.run();
        labeled.getProperties().put("ai.i18n.listener", listener);
        LANGUAGE.addListener(new WeakChangeListener<>(listener)); render.run();
    }

    /// Localizes placeholders while leaving typed API keys, endpoints, messages and file content intact.
    private static void watchPrompt(TextInputControl input) {
        if (input.getProperties().putIfAbsent("ai.i18n.prompt", true) != null) return;
        String source = input.getPromptText() == null ? "" : input.getPromptText();
        ChangeListener<String> listener = (observable, before, after) -> input.setPromptText(text(source));
        input.getProperties().put("ai.i18n.prompt.listener", listener); LANGUAGE.addListener(new WeakChangeListener<>(listener)); input.setPromptText(text(source));
    }
}
