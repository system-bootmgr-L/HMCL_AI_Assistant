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
import javafx.application.Platform;
import org.jackhuang.hmcl.download.RemoteVersion;
import org.jackhuang.hmcl.download.VersionList;
import org.jackhuang.hmcl.game.LauncherHelper;
import org.jackhuang.hmcl.game.ModpackHelper;
import org.jackhuang.hmcl.modpack.Modpack;
import org.jackhuang.hmcl.auth.Account;
import org.jackhuang.hmcl.auth.offline.OfflineAccount;
import org.jackhuang.hmcl.Metadata;
import org.jackhuang.hmcl.setting.GameSettings;
import org.jackhuang.hmcl.setting.Accounts;
import org.jackhuang.hmcl.game.HMCLGameRepository;
import org.jackhuang.hmcl.download.GameBuilder;
import org.jackhuang.hmcl.task.Task;
import org.jackhuang.hmcl.task.TaskExecutor;
import org.jackhuang.hmcl.util.io.CompressingUtils;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.Unmodifiable;

import java.io.*;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/// Strictly bounded game operations exposed to the language model; no shell or arbitrary URL tool exists.
@NotNullByDefault
public final class AiTools implements AiClient.ToolExecutor {
    /// Official metadata endpoint, independent of model-provided URLs.
    private static final String MODRINTH = "https://api.modrinth.com/v2";
    /// Captured target for this user request.
    private AiGameContext context;
    /// Projects explicitly returned by a search in this turn, with their verified content type.
    private final Map<String, String> offered = new HashMap<>();
    /// Preferences captured at the start of the request.
    private final AiConfig config;
    /// Original user request, used to prevent a model from silently replacing a named shader with another project.
    private final String userRequest;
    /// User-authored, task-scoped release and project permissions; never supplied by model tool arguments.
    private AiConsent consent = new AiConsent();
    /// Local attachment registry shared across continuation turns, containing no model-supplied paths.
    private AiSkinStore skins = new AiSkinStore();
    /// Human-readable activity sink, dispatched to JavaFX by the caller.
    private final Consumer<String> progress;
    /// Stop flag checked between operations and before committing downloads.
    private final AtomicBoolean stopped;
    /// Exact local removal targets observed during this turn; never accepts model-provided paths.
    private final AiRemoval removal = new AiRemoval();
    /// A local cancellation prevents another deletion confirmation in the same model-controlled turn.
    private boolean removalCancelled;
    /// Active HMCL task, which can be cancelled from the page.
    private volatile @Nullable TaskExecutor activeTask;

    /// Creates an executor bound to one user turn and one target instance.
    public AiTools(AiGameContext context, AiConfig config, Consumer<String> progress, AtomicBoolean stopped) {
        this(context, config, progress, stopped, "");
    }

    /// Binds tools to the user's own text as well as the instance captured for this turn.
    public AiTools(AiGameContext context, AiConfig config, Consumer<String> progress, AtomicBoolean stopped, String userRequest) {
        this.context = context;
        this.config = config;
        this.progress = progress;
        this.stopped = stopped;
        this.userRequest = userRequest;
        consent.begin(context.describe(), userRequest);
        consent.configurePreviews(config.allowPreviewReleases);
    }

    /// Reports the explicit target after a create-instance operation retargets this turn.
    public AiGameContext currentContext() { return context; }

    /// Keeps continuation memory bound to the actual instance after creation or modpack installation.
    @Override public JsonObject currentContextSnapshot() { return context.describe(); }

    /// Receives the current chat session host permissions before any model-directed tool runs.
    @Override public void bindConsent(AiConsent value) { consent = value; consent.configurePreviews(config.allowPreviewReleases); }

    /// Receives only the actual conversation registry, never arbitrary files from model arguments.
    @Override public void bindSkins(AiSkinStore value) { skins = value; }

    /// Publishes the finite operation schemas accepted by this implementation.
    public static JsonArray schemas() {
        return JsonParser.parseString("""
                [
                  {"type":"function","function":{"name":"list_accounts","description":"读取已保存账号的角色名、类型、当前选择和account_id。不读取邮箱、密码、令牌。切换或应用皮肤前先调用。","parameters":{"type":"object","properties":{},"required":[],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"switch_account","description":"仅用户要求时切换到已保存的account_id，影响下次启动游戏，不改变正在运行的游戏身份。","parameters":{"type":"object","properties":{"account_id":{"type":"string","description":"必须是list_accounts返回的account_id，不是邮箱或登录令牌"}},"required":["account_id"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"create_offline_account","description":"按用户要求通过HMCL创建离线账号，不改动已有账号。名字为1-16位英文字母/数字/下划线；默认创建后选中。","parameters":{"type":"object","properties":{"username":{"type":"string"},"select":{"type":"boolean"}},"required":["username"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"list_skins","description":"列出本地已上传或编辑的皮肤skin_id与尺寸。开启AI改色时返回有限颜色统计，PNG和路径始终不发给AI。","parameters":{"type":"object","properties":{},"required":[],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"open_skin_editor","description":"打开本地手动像素编辑器供用户画笔/橡皮/取色/撤销/导出。工具不控制画笔；完成后返回新skin_id，尚未应用账号。无附件时用户可以选PNG或新建空白，当前离线账号本地皮肤可作为起点。","parameters":{"type":"object","properties":{"skin_id":{"type":"string","description":"必须是list_skins或编辑器返回的skin_id，不接受路径或网址"},"account_id":{"type":"string","description":"必须是list_accounts返回的account_id，不是邮箱或登录令牌"},"model":{"type":"string","enum":["auto","classic","slim"],"description":"默认auto；预览窗口中用户可以调整"}},"required":[],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"apply_skin","description":"按用户要求给明确账号应用皮肤；必须先有本地skin_id。总会显示目标账号和皮肤预览，用户点击应用才保存离线皮肤或调用账号原有上传接口。取消不修改账号。","parameters":{"type":"object","properties":{"account_id":{"type":"string","description":"必须是list_accounts返回的account_id，不是邮箱或登录令牌"},"skin_id":{"type":"string","description":"必须是list_skins或编辑器返回的skin_id，不接受路径或网址"},"model":{"type":"string","enum":["auto","classic","slim"],"description":"默认auto；预览窗口中用户可以调整"}},"required":["account_id","skin_id"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"recolor_skin","description":"只在主机allow_skin_color_edits开关开启且用户明确要求改色时使用。替换指定区域内颜色，保留透明度并生成副本，不修改源皮肤、不自动应用账号；须让用户预览。关闭时在AI的API设置开启后再试。","parameters":{"type":"object","properties":{"skin_id":{"type":"string","description":"必须是list_skins或编辑器返回的skin_id，不接受路径或网址"},"source_color":{"type":"string","description":"#RRGGBB"},"target_color":{"type":"string","description":"#RRGGBB"},"region":{"type":"string","enum":["all","head","body","arms","legs"]},"tolerance":{"type":"integer","minimum":0,"maximum":64}},"required":["skin_id","source_color","target_color","region"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"list_local_content","description":"列出实际已安装的mod模组、resourcepack资源包、shader光影或instance实例。文件内容只列当前绑定实例；instance列当前游戏目录全部实例。返回本轮有效entry_id和精确文件名，删除前必须先列出；按名称有歧义时请用户选择。不会搜索下载平台。","parameters":{"type":"object","properties":{"type":{"type":"string","enum":["mod","resourcepack","shader","instance"]}},"required":["type"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"remove_local_content","description":"只在主机allow_deletion和自动操作开启且用户明确要求删除/卸载时，移除list_local_content本轮返回的精确entry_id。删除实例必有本地确认。内容移入.hmcl-ai-trash供手动恢复，不永久擦除，不删除其他前置或世界。不得传文件路径，不得把诊断/修复当删除授权。关闭时请用户到API设置开启并保存。","parameters":{"type":"object","properties":{"entry_id":{"type":"string"}},"required":["entry_id"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"set_local_content_enabled","description":"按用户明确要求禁用(enabled=false)或重新启用(enabled=true)本地模组/资源包/光影/实例；必须先list_local_content取得本轮entry_id，区分enabled状态。共用API设置的allow_deletion开关和自动操作总开关。文件禁用使用.disabled后缀，解压文件夹及实例移入专用禁用目录，保留文件，可重新启用；禁用实例有本地确认。不是删除，不移到回收目录。拒绝同名覆盖，不自动禁用前置或其他模组。","parameters":{"type":"object","properties":{"entry_id":{"type":"string"},"enabled":{"type":"boolean"}},"required":["entry_id","enabled"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"get_context","description":"获取本次操作绑定的游戏版本、加载器和现有模组文件名","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"search_content","description":"支持mod模组、shader光影、resourcepack资源包/材质包、modpack整合包；资源包只按Minecraft版本筛选，不要求任何加载器。精确搜索 Modrinth 和 CurseForge；默认先查 Modrinth，无精确结果自动查 CurseForge，也接受两平台官方链接。保留精确身份，不会用兼容性筛选隐藏原项目。仅 status=exact 可安装；候选需用户选择，禁止安装相似项目。","parameters":{"type":"object","properties":{"query":{"type":"string"},"type":{"type":"string","enum":["mod","shader","modpack","resourcepack"]},"source":{"type":"string","enum":["auto","modrinth","curseforge"],"description":"默认auto，指定CurseForge时强制查询该来源"}},"required":["query","type"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"install_content","description":"默认优先正式版；主机allow_preview_releases开关开启后允许兼容beta/alpha及必需前置，无须再确认。关闭时只允许正式版，提示用户到AI的API设置开启并保存；没有单独项目授权按钮，文字同意不能改开关。resourcepack资源包安装到resourcepacks，仅匹配Minecraft版本，不匹配Fabric/Forge/NeoForge，也不安装Iris。安装已搜索到的 Modrinth 或 CurseForge 项目及必要依赖，校验版本、加载器、平台校验和与JAR内前置声明。整合包自动创建独立实例；光影仅下载，用户需在游戏中启用。已有不同版本的同一模组会拒绝安装。","parameters":{"type":"object","properties":{"project_id":{"type":"string"},"type":{"type":"string","enum":["mod","shader","modpack","resourcepack"]}},"required":["project_id","type"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"diagnose","description":"本地扫描启用模组的JAR依赖声明，返回缺失前置、版本冲突和崩溃报告的结构化证据；无需开启完整日志分享。仅已开启日志分享时附带脱敏原始日志。","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"repair_missing_dependencies","description":"用户要求修复时，根据当前JAR内声明补装缺失前置。自动跨平台精确解析、核验实际modId和版本范围；不会用资源修复或Java设置代替补装前置，不覆盖现有模组。","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"repair_game","description":"仅在用户要求修复时，通过 HMCL 校验并补全游戏资源、依赖库和加载器文件。无法保证解决模组冲突、显卡或 Java 错误。","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"automatic_memory","description":"在用户要求解决内存分配问题时恢复 HMCL 自动内存分配。","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"automatic_java","description":"在用户要求修复 Java 版本错误时恢复 HMCL 自动选择 Java。启动时 HMCL 会检查并提示下载适用运行时。","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"install_loader","description":"仅向当前原版实例添加加载器。用户要新实例或另一Minecraft版本时使用create_instance。","parameters":{"type":"object","properties":{"loader":{"type":"string","enum":["fabric","forge","neoforge","quilt"]}},"required":["loader"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"create_instance","description":"真正下载安装新Minecraft实例，可选Forge/Fabric/NeoForge/Quilt。不会修改原实例。成功后选中新实例，本轮后续安装绑定新实例。无需先在主页选择已有实例。","parameters":{"type":"object","properties":{"minecraft_version":{"type":"string"},"loader":{"type":"string","enum":["vanilla","forge","fabric","neoforge","quilt"]},"loader_version":{"type":"string","description":"可选；未指定则选择兼容稳定版本"},"instance_name":{"type":"string","description":"可选；未指定自动生成不冲突的名称"},"isolation":{"type":"boolean","description":"可选；未指定遵循HMCL全局默认隔离策略"}},"required":["minecraft_version","loader"],"additionalProperties":false}}},
                  {"type":"function","function":{"name":"get_settings","description":"读取HMCL全局默认、启动器偏好与当前实例隔离状态；不读取账号或密钥。修改设置前先调用。","parameters":{"type":"object","properties":{},"additionalProperties":false}}},
                  {"type":"function","function":{"name":"update_settings","description":"修改HMCL原生设置。global表示全局默认预设/启动器设置，instance表示当前实例。全局隔离默认只影响新建实例，明确要求已有实例时才设apply_to_existing。切换隔离不搬移文件。","parameters":{"type":"object","properties":{"scope":{"type":"string","enum":["global","instance"]},"setting":{"type":"string","enum":["version_isolation","default_isolation","auto_memory","max_memory_mb","java_auto","show_logs","game_window","launcher_visibility","animation_enabled","download_threads","auto_download_threads","download_source"]},"value":{"type":["boolean","integer","string"],"description":"default_isolation=always/modded/never；game_window=windowed/fullscreen/maximized；launcher_visibility=keep/hide/hide_and_reopen/close；download_source=default/official/mirror；其他为布尔或整数"},"apply_to_existing":{"type":"boolean","description":"仅全局隔离设置支持，默认false"}},"required":["scope","setting","value"],"additionalProperties":false}}}
                ]
                """).getAsJsonArray();
    }

    /// Executes only an allowlisted operation; failures become explicit tool results.
    @Override public String execute(String name, JsonObject args) throws Exception {
        checkStopped();
        progress.accept("正在执行：" + switch (name) {
            case "list_accounts" -> "读取账号列表";
            case "switch_account" -> "切换当前账号";
            case "create_offline_account" -> "创建离线账号";
            case "list_skins" -> "读取本地皮肤";
            case "open_skin_editor" -> "打开手动皮肤编辑器";
            case "apply_skin" -> "预览并应用皮肤";
            case "recolor_skin" -> "生成皮肤改色副本";
            case "list_local_content" -> "读取已安装的本地内容";
            case "remove_local_content" -> "移除指定内容并保留恢复副本";
            case "set_local_content_enabled" -> "更改指定内容的启用状态";
            case "search_content" -> "搜索兼容内容";
            case "install_content" -> "下载并安装内容";
            case "diagnose" -> "检查缺失前置和崩溃证据";
            case "repair_missing_dependencies" -> "补装缺失前置模组";
            case "repair_game" -> "校验并修复游戏文件";
            case "automatic_memory" -> "恢复自动内存分配";
            case "create_instance" -> "创建并安装新实例";
            case "get_settings" -> "读取启动器与游戏设置";
            case "update_settings" -> "保存 HMCL 设置";
            case "install_loader" -> "安装加载器";
            default -> "检查游戏实例";
        });
        return switch (name) {
            case "list_accounts" -> onFx(() -> AiAccounts.describe(Accounts.getAccounts(), Accounts.getSelectedAccount()).toString());
            case "switch_account" -> { requireAccountChanges(); yield accountResult(() -> AiAccounts.select(required(args, "account_id"))); }
            case "create_offline_account" -> { requireAccountChanges(); yield accountResult(() -> AiAccounts.create(required(args, "username"), optionalBoolean(args, "select", true))); }
            case "list_skins" -> listSkins();
            case "open_skin_editor" -> { requireAccountChanges(); yield openSkinEditor(args); }
            case "apply_skin" -> { requireAccountChanges(); yield applySkin(args); }
            case "recolor_skin" -> { requireAccountChanges(); yield recolorSkin(args); }
            case "get_context" -> describe();
            case "list_local_content" -> listLocalContent(required(args, "type"));
            case "remove_local_content" -> removeLocalContent(required(args, "entry_id"));
            case "set_local_content_enabled" -> {
                if (!args.has("enabled")) throw new IOException("缺少有效的 enabled 布尔参数。");
                yield setLocalContentEnabled(required(args, "entry_id"), optionalBoolean(args, "enabled", true));
            }
            case "search_content" -> search(required(args, "query"), contentType(args), args.has("source") ? required(args, "source") : "auto");
            case "install_content" -> { requireChanges(); yield install(required(args, "project_id"), contentType(args)); }
            case "diagnose" -> diagnose();
            case "repair_missing_dependencies" -> { requireChanges(); yield repairMissingDependencies(); }
            case "repair_game" -> {
                requireChanges();
                String id = context.requireInstance();
                @Unmodifiable List<AiModDependencies.Requirement> missing = AiModDependencies.scan(AiModDependencies.enabledJars(context.safePath("mods")), context.loader()).missing();
                if (!missing.isEmpty()) throw new IOException("已发现缺失模组前置，应先调用 repair_missing_dependencies；资源校验不能补装：" + missing.stream().map(AiModDependencies.Requirement::id).distinct().toList());
                runTask(context.repository().getDependency().checkGameCompletionAsync(
                        context.repository().getVersion(id).resolvePreservingPatches(context.repository()), true));
                yield "游戏资源、依赖库及加载器文件检查修复完成。请重新启动游戏验证；尚未证明原始启动故障已解决。";
            }
            case "automatic_memory" -> {
                requireChanges();
                String id = context.requireInstance();
                onFx(() -> {
                    GameSettings.Instance settings = editableSettings(id);
                    settings.autoMemoryProperty().setValue(true);
                    settings.getOverrideProperties().add(GameSettings.PROPERTY_AUTO_MEMORY);
                    return true;
                });
                yield "已恢复此实例的自动内存分配。请重新启动游戏验证。";
            }
            case "automatic_java" -> {
                requireChanges();
                String id = context.requireInstance();
                onFx(() -> {
                    GameSettings.Instance settings = editableSettings(id);
                    settings.javaTypeProperty().setValue(org.jackhuang.hmcl.setting.JavaVersionType.AUTO);
                    settings.getOverrideProperties().add(GameSettings.PROPERTY_JAVA_TYPE);
                    return true;
                });
                yield "已恢复自动选择 Java。请重新启动游戏；若未安装合适 Java，请按 HMCL 提示下载。";
            }
            case "install_loader" -> { requireChanges(); yield installLoader(required(args, "loader")); }
            case "create_instance" -> { requireChanges(); yield createInstance(args); }
            case "get_settings" -> onFx(() -> AiSettings.read(context).toString());
            case "update_settings" -> {
                requireChanges();
                if (!args.has("value") || args.get("value").isJsonNull()) throw new IOException("缺少设置值。");
                String scope = required(args, "scope");
                String setting = required(args, "setting");
                String result = onFx(() -> {
                    try { return AiSettings.update(context, scope, setting, args.get("value"), optionalBoolean(args, "apply_to_existing", false)); }
                    catch (IOException e) { throw new IllegalArgumentException(e.getMessage(), e); }
                });
                org.jackhuang.hmcl.util.FileSaver.waitForAllSaves();
                yield result + "\n当前设置：" + onFx(() -> AiSettings.read(context).toString());
            }
            default -> throw new IOException("不支持的 AI 操作。");
        };
    }

    /// Lists only host-observed local children, with temporary IDs scoped to the actual instance.
    private String listLocalContent(String type) throws Exception {
        JsonObject result = context.describe();
        if (type.equals("instance")) {
            JsonArray listed = new JsonArray();
            for (String id : onFx(() -> context.repository().getVersions().stream().map(org.jackhuang.hmcl.game.Version::getId).toList())) {
                try { listed.add(removal.instance(context.repository().getBaseDirectory(), context.repository().getVersionRoot(id), id).describe()); }
                catch (IOException error) { /* Classic layouts and linked directories are not instance removal targets. */ }
            }
            listed.addAll(removal.disabledInstances(context.repository().getBaseDirectory()));
            result.add("entries", listed);
        } else {
            contentDirectory(type);
            String id = context.requireInstance();
            Path run = onFx(() -> context.repository().getRunDirectory(id));
            result.add("entries", removal.list(context.repository().getBaseDirectory(), run, id, type));
            boolean shared = !run.toAbsolutePath().normalize().equals(context.repository().getVersionRoot(id).toAbsolutePath().normalize());
            result.addProperty("possibly_shared_directory", shared);
            if (shared) result.addProperty("scope_notice", "实例未使用独立目录，此处内容可能与其他实例共用，删除会影响使用同一文件的实例。");
        }
        result.addProperty("allow_deletion", config.allowDeletion);
        return result.toString();
    }

    /// Removes one explicitly requested item after host permission, stopped-game and fresh target checks.
    private String removeLocalContent(String entryId) throws Exception {
        AiRemoval.authorize(config, userRequest); requireChanges();
        if (removalCancelled) throw new IOException("用户已取消本轮删除，请停止重试；需要用户重新发送明确请求。");
        AiRemoval.Entry entry = removal.get(entryId);
        if (!entry.base().equals(context.repository().getBaseDirectory().toAbsolutePath().normalize()))
            throw new IOException("游戏目录已改变，请重新列出本地内容。");
        if (!entry.type().equals("instance")) {
            removal.get(entryId, entry.type(), context.requireInstance());
            if (!entry.activeParent().equals(context.safePath(contentDirectory(entry.type())))) throw new IOException("实例运行目录已改变，请重新列出内容。");
            checkStopped();
            JsonObject result = removal.remove(entry, stopped);
            if (entry.type().equals("mod")) result.addProperty("dependency_notice", "仅移除指定顶层模组，未删除其他前置；可调用diagnose检查剩余模组是否依赖它。");
            return result.toString();
        }
        if (entry.enabled()) verifyRemovableInstance(entry.instance());
        if (!AiRemovalDialog.await(entry, stopped)) { removalCancelled = true; return "无需更改：用户取消删除实例，文件保持原样。本轮不得重试删除。"; }
        requireChanges(); checkStopped(); if (entry.enabled()) verifyRemovableInstance(entry.instance());
        org.jackhuang.hmcl.util.FileSaver.waitForAllSaves();
        JsonObject result = removal.remove(entry, stopped);
        if (!entry.enabled()) return result.toString();
        if (Objects.equals(context.instanceId(), entry.instance())) context = new AiGameContext(context.repository(), null, "", "");
        try {
            onFx(() -> {
                try { context.repository().forgetMovedVersion(entry.instance()); }
                catch (IOException error) { throw new IllegalStateException(error); }
                return true;
            });
            runTask(context.repository().refreshVersionsAsync());
            onFx(() -> { context.repository().refreshSelectedInstance(); return true; });
        } catch (Exception error) {
            result.addProperty("refresh_warning", "实例已移入恢复目录，但列表刷新失败，请重新打开启动器。不要重复删除。");
        }
        return result.toString();
    }

    /// Changes activation only for a freshly listed target with the corresponding explicit user request.
    private String setLocalContentEnabled(String entryId, boolean enabled) throws Exception {
        AiRemoval.authorizeActivation(config, userRequest, enabled); requireChanges();
        if (removalCancelled) throw new IOException("用户已取消本轮删除/禁用，请停止重试；需要用户重新发送明确请求。");
        AiRemoval.Entry entry = removal.get(entryId);
        if (!entry.base().equals(context.repository().getBaseDirectory().toAbsolutePath().normalize())) throw new IOException("游戏目录已改变，请重新列出内容。");
        if (!entry.type().equals("instance")) {
            removal.get(entryId, entry.type(), context.requireInstance());
            if (!entry.activeParent().equals(context.safePath(contentDirectory(entry.type())))) throw new IOException("实例运行目录已改变，请重新列出内容。");
        }
        if (entry.enabled() != enabled && entry.type().equals("instance")) {
            if (!enabled) {
                verifyRemovableInstance(entry.instance());
                if (!AiRemovalDialog.await(entry, stopped, true)) { removalCancelled = true; return "无需更改：用户取消禁用实例，文件保持原样。本轮不得重试。"; }
                requireChanges(); checkStopped(); verifyRemovableInstance(entry.instance());
            } else {
                org.jackhuang.hmcl.game.Version version = context.repository().readVersionJson(removal.instanceDescriptor(entry));
                if (!entry.instance().equals(version.getId())) throw new IOException("实例描述与目录名称不一致，未重新启用。");
                if (context.repository().hasVersion(entry.instance())) throw new IOException("已有同名实例，未覆盖；请先处理同名冲突。");
                if (version.getInheritsFrom() != null && !context.repository().hasVersion(version.getInheritsFrom())) throw new IOException("请先重新启用此实例依赖的父实例：" + version.getInheritsFrom());
                if (version.getJar() != null && !entry.instance().equals(version.getJar()) && !context.repository().hasVersion(version.getJar())) throw new IOException("请先重新启用提供游戏 JAR 的实例：" + version.getJar());
            }
            org.jackhuang.hmcl.util.FileSaver.waitForAllSaves();
        }
        JsonObject result = removal.setEnabled(entry, enabled, stopped);
        if (!result.get("changed").getAsBoolean()) return "无需更改：内容已经处于请求的启用状态。";
        if (entry.type().equals("instance")) {
            if (!enabled && Objects.equals(context.instanceId(), entry.instance())) context = new AiGameContext(context.repository(), null, "", "");
            try {
                if (!enabled) onFx(() -> { try { context.repository().forgetMovedVersion(entry.instance()); } catch (IOException error) { throw new IllegalStateException(error); } return true; });
                runTask(context.repository().refreshVersionsAsync());
                onFx(() -> { context.repository().refreshSelectedInstance(); return true; });
                if (enabled && !onFx(() -> context.repository().hasVersion(entry.instance()))) result.addProperty("refresh_warning", "实例文件已恢复，但 HMCL 尚未识别该实例，请检查版本描述与父实例；尚未证明可正常启动。");
            } catch (Exception error) { result.addProperty("refresh_warning", "文件状态已改变，但实例列表刷新失败，请重新打开启动器；不要重复移动文件。"); }
        }
        if (entry.type().equals("mod")) result.addProperty("dependency_notice", "仅更改指定模组的启用状态；可调用diagnose检查剩余依赖，重新启用后请启动游戏验证兼容性。");
        if (enabled && (entry.type().equals("resourcepack") || entry.type().equals("shader"))) result.addProperty("selection_notice", "文件已恢复可用；请在游戏资源包或光影菜单中核对是否选中。");
        return result.toString();
    }

    /// Rejects an absent instance, inherited parent or shared version JAR that another installed instance still needs.
    private void verifyRemovableInstance(String id) throws Exception {
        String problem = onFx(() -> {
            if (!context.repository().hasVersion(id)) return "实例已经不存在，请重新列出实例。";
            for (org.jackhuang.hmcl.game.Version version : context.repository().getVersions()) {
                if (!version.getId().equals(id) && (id.equals(version.getInheritsFrom()) || id.equals(version.getJar())))
                    return "实例仍被其他实例依赖，未删除：" + version.getId();
            }
            return "";
        });
        if (!problem.isEmpty()) throw new IOException(problem);
        if (org.jackhuang.hmcl.event.EventBus.EVENT_BUS.fireEvent(new org.jackhuang.hmcl.event.RemoveVersionEvent(context.repository(), id)) == org.jackhuang.hmcl.event.Event.Result.DENY)
            throw new IOException("HMCL 拒绝删除此实例。");
    }

    /// Respects automatic-action preferences without requiring a game instance or modifying a running game.
    private void requireAccountChanges() throws IOException {
        checkStopped();
        if (!config.allowChanges) throw new IOException("AI 自动操作已关闭，请在 API 设置中开启后重试。");
    }

    /// Runs native account property mutations on JavaFX and waits for HMCL's normal save queue.
    private String accountResult(Callable<String> action) throws Exception {
        String result = onFx(() -> {
            try { return action.call(); } catch (Exception error) { throw new IllegalArgumentException(Objects.toString(error.getMessage(), "账号操作失败。")); }
        });
        org.jackhuang.hmcl.util.FileSaver.waitForAllSaves(); return result;
    }

    /// Adds a bounded palette only under the explicit opt-in; image bytes and locations are never returned.
    private String listSkins() throws IOException {
        JsonArray result = skins.describe();
        if (config.allowSkinColorEdits) for (JsonElement element : result) { JsonObject item = element.getAsJsonObject(); item.add("palette", AiSkinColors.palette(skins.get(item.get("skin_id").getAsString()))); }
        JsonObject response = new JsonObject(); response.add("skins", result); response.addProperty("allow_skin_color_edits", config.allowSkinColorEdits); return response.toString();
    }

    /// Loads only a selected saved offline skin path, never a filesystem location supplied by the model.
    private @Nullable String localAccountSkin(@Nullable String accountId) throws Exception {
        @Nullable OfflineAccount offline = onFx(() -> {
            try { @Nullable Account account = accountId == null ? Accounts.getSelectedAccount() : AiAccounts.resolve(Accounts.getAccounts(), accountId); return account instanceof OfflineAccount value ? value : null; }
            catch (IOException error) { throw new IllegalArgumentException(error.getMessage()); }
        });
        if (offline == null) return null;
        @Nullable org.jackhuang.hmcl.auth.offline.Skin skin = onFx(offline::getSkin);
        if (skin == null || skin.type() != org.jackhuang.hmcl.auth.offline.Skin.Type.LOCAL_FILE || skin.localSkinPath() == null) return null;
        Path file = Path.of(skin.localSkinPath()); if (!Files.isRegularFile(file) || Files.size(file) > 1024 * 1024) return null;
        return skins.add(offline.getProfileName() + ".png", Files.readAllBytes(file)).id();
    }

    /// Lets a human edit a detached copy; cancellation never modifies an account.
    private String openSkinEditor(JsonObject args) throws Exception {
        @Nullable String initial = args.has("skin_id") ? required(args, "skin_id") : null;
        if (initial == null && (args.has("account_id") || skins.all().isEmpty())) initial = localAccountSkin(args.has("account_id") ? required(args, "account_id") : null);
        @Nullable AiSkinDialog.Selection result = AiSkinDialog.await(skins, initial, true, "", skinModel(args), stopped);
        return result == null ? "无需更改：用户取消手动编辑，账号皮肤未修改。" : "已完成手动编辑副本，skin_id=" + result.asset().id() + "，model=" + (result.slim() ? "slim" : "classic") + "；尚未应用到账号。可按用户要求调用 apply_skin 预览并应用。";
    }

    /// Generates a detached RGB-replacement copy only under the actual saved setting and an explicit color request.
    private String recolorSkin(JsonObject args) throws IOException {
        AiSkinColors.authorize(config.allowSkinColorEdits, userRequest);
        int tolerance = 0;
        if (args.has("tolerance")) {
            try { if (!args.get("tolerance").isJsonPrimitive() || !args.get("tolerance").getAsJsonPrimitive().isNumber()) throw new ArithmeticException(); tolerance = args.get("tolerance").getAsBigDecimal().intValueExact(); }
            catch (RuntimeException error) { throw new IOException("颜色容差需要 0 至 64 的整数。"); }
        }
        AiSkinStore.Asset result = AiSkinColors.replace(skins, required(args, "skin_id"), required(args, "source_color"), required(args, "target_color"), required(args, "region"), tolerance);
        return "已生成皮肤改色副本，skin_id=" + result.id() + "。原皮肤及账号均未改变；需调用 apply_skin 让用户核对预览后应用。";
    }

    /// Previews the exact target, rechecks that account and then applies through native offline or online interfaces.
    private String applySkin(JsonObject args) throws Exception {
        String accountId = required(args, "account_id"); AiSkinStore.Asset asset = skins.get(required(args, "skin_id"));
        Account account = onFx(() -> { try { return AiAccounts.resolve(Accounts.getAccounts(), accountId); } catch (IOException error) { throw new IllegalArgumentException(error.getMessage()); } });
        if (!(account instanceof OfflineAccount) && !account.canUploadSkin()) throw new IOException("此账号不支持皮肤上传，请使用对应服务的皮肤设置。");
        @Nullable AiSkinDialog.Selection selection = AiSkinDialog.await(skins, asset.id(), false, account.getProfileName() + " [" + (account instanceof OfflineAccount ? "offline" : "online") + "] · " + accountId, skinModel(args), stopped);
        if (selection == null) return "无需更改：用户取消皮肤预览，未修改或上传皮肤。";
        checkStopped();
        boolean present = onFx(() -> Accounts.getAccounts().stream().anyMatch(saved -> saved == account));
        if (!present) throw new IOException("预览期间账号已移除，皮肤未应用。");
        if (account instanceof OfflineAccount offline) {
            if (onFx(() -> Accounts.isAccountFilesReadOnly(account))) throw new IOException("账号配置只读，无法保存皮肤。");
            Path local = AiAccounts.persistSkin(Metadata.HMCL_USER_HOME, selection.asset()); checkStopped();
            return accountResult(() -> {
                if (!Accounts.getAccounts().contains(account) || Accounts.isAccountFilesReadOnly(account)) throw new IOException("账号状态已改变，未应用皮肤。");
                AiAccounts.applyOffline(offline, local, selection.slim()); return "已更换离线账号 " + account.getProfileName() + " 的本地皮肤，model=" + (selection.slim() ? "slim" : "classic") + "。原皮肤文件保留，下次启动生效；HMCL 可能需要下载其原有离线皮肤组件。";
            });
        }
        Path temporary = Files.createTempFile("hmcl-ai-skin-", ".png");
        try {
            Files.write(temporary, selection.asset().png());
            AiAccounts.upload(account, temporary, selection.slim(), stopped);
            onFx(() -> { account.clearCache(); return true; });
            org.jackhuang.hmcl.util.FileSaver.waitForAllSaves(); return "已通过账号服务上传皮肤，目标账号：" + account.getProfileName() + "，model=" + (selection.slim() ? "slim" : "classic") + "。服务同步及游戏显示可能需要稍后刷新。";
        } finally { Files.deleteIfExists(temporary); }
    }

    /// Validates model arguments before opening a human preview.
    private static String skinModel(JsonObject args) throws IOException {
        String model = args.has("model") ? required(args, "model") : "auto";
        if (!Set.of("auto", "classic", "slim").contains(model)) throw new IOException("皮肤模型应为 auto、classic 或 slim。"); return model;
    }

    /// Reads file names only, without sending arbitrary file contents to the provider.
    private String describe() throws IOException {
        JsonObject result = context.describe();
        if (context.instanceId() != null) {
            Path mods = context.safePath("mods");
            JsonArray names = new JsonArray();
            if (Files.isDirectory(mods)) {
                try (var files = Files.list(mods)) {
                    files.limit(200).forEach(path -> names.add(path.getFileName().toString()));
                }
            }
            result.add("modFiles", names);
        }
        return result.toString();
    }

    /// Searches verified platform metadata and returns a small set of identifiers and display names.
    private String search(String query, String type, String source) throws IOException {
        checkStopped();
        JsonObject result = findContent(query, type, source);
        if (!result.get("may_install").getAsBoolean()) {
            JsonArray selected = new JsonArray();
            for (String field : List.of("projects", "suggestions")) {
                if (!result.has(field)) continue;
                for (JsonElement element : result.getAsJsonArray(field)) {
                    JsonObject candidate = element.getAsJsonObject(); consent.requestProject(candidate, type);
                    if (consent.confirmed(candidate)) selected.add(candidate);
                }
            }
            if (!selected.isEmpty()) { result.add("projects", selected); result.addProperty("status", "exact"); result.addProperty("may_install", true); result.addProperty("instruction", "仅安装这些用户明确确认过的项目ID。"); }
        }
        if (result.get("may_install").getAsBoolean()) {
            for (JsonElement project : result.getAsJsonArray("projects")) {
                if (type.equals("shader") && !userRequest.isBlank() && !consent.projectAllowed(project.getAsJsonObject(), userRequest)) {
                    consent.requestProject(project.getAsJsonObject(), type);
                    result.addProperty("may_install", false);
                    result.addProperty("status", "confirmation_required");
                    result.addProperty("instruction", "此项目名称/ID不在用户原始请求中。不能用它替代用户指定的光影，请展示项目链接并询问用户。");
                } else offered.put(project.getAsJsonObject().get("project_id").getAsString(), type);
            }
        }
        result.addProperty("minecraft_target", context.gameVersion());
        return result.toString();
    }

    /// Automatically checks both platforms, preserving explicit source links and a verified Chinese name alias.
    static JsonObject findContent(String query, String type, String source) throws IOException {
        if (!Set.of("auto", "modrinth", "curseforge").contains(source)) throw new IOException("内容来源无效。");
        if (!source.equals("modrinth") && (query.equals("暮色森林") || query.equals("暮光森林"))) return new AiCurseForge().search("cf-227639", type);
        if (query.matches("cf-[0-9]+") || query.startsWith("https://www.curseforge.com/") || query.startsWith("https://curseforge.com/")) return new AiCurseForge().search(query, type);
        if (type.equals("resourcepack") && !source.equals("modrinth") && Set.of("xekr红石材质包", "xekr红石资源包", "xekr红石显示", "xekrredstonedisplay").contains(AiProjectResolver.normalized(query))) return new AiCurseForge().search("cf-310448", type);
        if (source.equals("curseforge")) return new AiCurseForge().search(query, type);
        @Nullable IOException failure = null;
        @Nullable JsonObject modrinth = null;
        try {
            modrinth = new AiProjectResolver().search(query, type);
            if (modrinth.get("may_install").getAsBoolean() || source.equals("modrinth") || query.contains("://")) return modrinth;
        } catch (IOException e) { if (source.equals("modrinth") || query.contains("://")) throw e; failure = e; }
        try {
            JsonObject curseForge = new AiCurseForge().search(query, type);
            if (curseForge.get("may_install").getAsBoolean() || modrinth == null) return curseForge;
            modrinth.add("curseforge_result", curseForge);
            modrinth.addProperty("sources_searched", "Modrinth, CurseForge");
        } catch (IOException e) {
            if (modrinth == null) throw new IOException("两个内容平台均查询失败，请稍后重试。", failure == null ? e : failure);
            modrinth.addProperty("curseforge_error", "CurseForge 查询暂时失败，不能据此断言该项目不存在。");
        }
        return modrinth;
    }

    /// Creates a full game installation through HMCL's builder, verifies files, and explicitly retargets this turn on success.
    private String createInstance(JsonObject args) throws Exception {
        String minecraft = required(args, "minecraft_version");
        String loader = required(args, "loader").toLowerCase(Locale.ROOT);
        if (!List.of("vanilla", "forge", "fabric", "neoforge", "quilt").contains(loader)) throw new IOException("不支持的加载器。");
        if (!minecraft.matches("[A-Za-z0-9._+-]{1,80}")) throw new IOException("Minecraft 版本格式无效。");
        HMCLGameRepository repository = context.repository();
        String suggested = minecraft + "-" + loader;
        String name = args.has("instance_name") ? required(args, "instance_name") : suggested;
        if (!args.has("instance_name")) {
            for (int index = 2; repository.versionIdConflicts(name) || Files.exists(repository.getVersionRoot(name), LinkOption.NOFOLLOW_LINKS); index++) {
                if (index > 1000) throw new IOException("请指定一个未使用的实例名称。");
                name = suggested + "-" + index;
            }
        }
        validateInstanceName(repository, name);
        var dependency = repository.getDependency();
        VersionList<?> games = dependency.getVersionList("game");
        runTask(games.loadAsync(minecraft));
        if (games.getVersion(minecraft, minecraft).isEmpty()) throw new IOException("官方版本列表中没有 Minecraft " + minecraft);
        GameBuilder builder = dependency.gameBuilder().name(name).gameVersion(minecraft);
        if (!loader.equals("vanilla")) {
            VersionList<?> loaders = dependency.getVersionList(loader);
            runTask(loaders.loadAsync(minecraft));
            RemoteVersion remote;
            if (args.has("loader_version")) remote = loaders.getVersion(minecraft, required(args, "loader_version")).orElseThrow(() -> new IOException("没有找到指定的兼容加载器版本。"));
            else remote = loaders.getVersions(minecraft).stream().filter(value -> value.getVersionType() != RemoteVersion.Type.SNAPSHOT)
                    .filter(value -> !value.getSelfVersion().toLowerCase(Locale.ROOT).matches(".*(?:alpha|beta|snapshot|pre|rc).*")).findFirst()
                    .orElseThrow(() -> new IOException("没有找到 Minecraft " + minecraft + " 的兼容加载器。"));
            builder.version(remote);
        }
        checkStopped();
        Path root = repository.getVersionRoot(name);
        Files.createDirectories(root.getParent());
        Files.createDirectory(root);
        String created = name;
        onFx(() -> { repository.applyDefaultIsolationSettingForNewInstance(created, !loader.equals("vanilla")); return true; });
        progress.accept("正在下载安装新实例 " + name + "，包含客户端、资源和加载器…");
        runTask(builder.buildAsync().thenComposeAsync(repository.refreshVersionsAsync()));
        runTask(dependency.checkGameCompletionAsync(repository.getVersion(name).resolvePreservingPatches(repository), true));
        if (args.has("isolation")) onFx(() -> {
            try { AiSettings.update(AiGameContext.forInstance(repository, created), "instance", "version_isolation", args.get("isolation"), false); }
            catch (IOException e) { throw new IllegalArgumentException(e.getMessage(), e); }
            return true;
        });
        context = onFx(() -> { repository.setSelectedInstance(created); return AiGameContext.forInstance(repository, created); });
        offered.clear();
        org.jackhuang.hmcl.util.FileSaver.waitForAllSaves();
        return "新实例安装并校验完成：" + created + "（Minecraft " + minecraft + " / " + loader + "）。已选中新实例，本轮后续操作绑定此实例。原实例未被替换。\n" + context.describe();
    }

    /// Prevents traversal, reserved Windows names and overwriting even an unregistered existing version folder.
    static void validateInstanceName(HMCLGameRepository repository, String name) throws IOException {
        validateInstanceNameSyntax(name);
        if (repository.versionIdConflicts(name) || Files.exists(repository.getVersionRoot(name), LinkOption.NOFOLLOW_LINKS)) throw new IOException("实例名称或目录已存在，不会覆盖：" + name);
    }

    /// Validates instance names independently from repository state for regression tests.
    static void validateInstanceNameSyntax(String name) throws IOException {
        if (!HMCLGameRepository.isValidVersionId(name) || name.length() > 100 || name.equals(".") || name.equals("..")
                || name.matches("(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?")) throw new IOException("实例名称无效。");
    }

    /// Validates optional boolean arguments without silently interpreting strings as false.
    private static boolean optionalBoolean(JsonObject args, String key, boolean fallback) throws IOException {
        if (!args.has(key)) return fallback;
        JsonElement value = args.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IOException(key + " 必须为布尔值。");
        return value.getAsBoolean();
    }

    /// Resolves, stages and verifies an installation before publishing any game files.
    private String install(String projectId, String type) throws Exception { return install(projectId, type, ""); }

    /// A dependency repair additionally requires the downloaded file to declare the exact missing mod ID.
    private String install(String projectId, String type, String expectedModId) throws Exception {
        consent.clearRequiredDependencies();
        try { return installChecked(projectId, type, expectedModId); }
        finally { consent.clearRequiredDependencies(); }
    }

    /// Stages and commits the complete permission-checked root and required-dependency plan.
    private String installChecked(String projectId, String type, String expectedModId) throws Exception {
        validId(projectId);
        if (!type.equals(offered.get(projectId))) throw new IOException("请先搜索项目，并使用搜索结果中的 project_id 安装。");
        if (!type.equals("modpack")) {
            context.requireInstance();
            if (context.gameVersion().isEmpty()) throw new IOException("无法识别当前 Minecraft 版本。");
            if (type.equals("mod") && context.loader().isEmpty())
                throw new IOException("当前实例没有受支持的模组加载器，请先在游戏管理 → 自动安装中安装 Fabric / Forge / NeoForge / Quilt。");
        }
        JsonObject version = selectVersion(projectId, type);
        if (type.equals("modpack")) return installModpack(version);

        String folder = contentDirectory(type);
        Path directory = context.safePath(folder);
        Map<String, JsonObject> plan = new LinkedHashMap<>();
        collect(version, type, plan, new HashSet<>());
        Map<String, String> installed = projectId.startsWith("cf-") ? new HashMap<>() : installedProjects(directory);
        verifyIncompatibilities(plan, installed);
        List<Path> staged = new ArrayList<>();
        List<Path> destinations = new ArrayList<>();
        List<Path> committed = new ArrayList<>();
        Path staging = Files.createTempDirectory("hmcl-ai-download-");
        try {
            Set<String> processed = new HashSet<>();
            while (true) {
                for (JsonObject item : new ArrayList<>(plan.values())) {
                    if (!processed.add(item.get("project_id").getAsString())) continue;
                    checkStopped();
                    String project = item.get("project_id").getAsString();
                    JsonObject file = primary(item);
                    String name = file.get("filename").getAsString();
                    safeFilename(name, type.equals("mod") ? ".jar" : ".zip");
                    boolean curseForge = file.has("source") && file.get("source").getAsString().equals("curseforge");
                    String algorithm = curseForge ? "SHA-1" : "SHA-512";
                    String hash = file.getAsJsonObject("hashes").get(curseForge ? "sha1" : "sha512").getAsString();
                    @Nullable String previous = installed.get(project);
                    if (previous != null) {
                        if (previous.equals(item.get("id").getAsString())) continue;
                        throw new IOException("已安装同一项目的另一个版本，已停止以避免重复模组。请先在模组管理中处理旧版本：" + name);
                    }
                    Path destination = context.safePath((folder + "/") + name);
                    if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                        if (Files.isRegularFile(destination) && AiHttp.hash(destination, algorithm).equalsIgnoreCase(hash)) continue;
                        throw new IOException("已有同名文件，未覆盖：" + name);
                    }
                    if (destinations.contains(destination)) throw new IOException("依赖文件名冲突，未安装。");
                    progress.accept("下载并校验：" + name);
                    Path temporary = staging.resolve(Integer.toString(staged.size()));
                    AiHttp.download(file, temporary, 512L * 1024 * 1024);
                    staged.add(temporary);
                    if (type.equals("resourcepack")) AiResourcePack.verify(temporary);
                    destinations.add(destination);
                }
                if (!type.equals("mod")) break;
                var added = AiModDependencies.scan(staged, context.loader());
                if (!added.unrecognized().isEmpty()) throw new IOException("新增文件缺少当前加载器可识别的模组元数据，未安装。");
                List<Path> combined = new ArrayList<>(AiModDependencies.enabledJars(directory)); combined.addAll(staged);
                var checked = AiModDependencies.scan(combined, context.loader());
                if (!expectedModId.isEmpty() && !checked.provided().containsKey(expectedModId)) throw new IOException("下载项目没有声明所需 modId：" + expectedModId + "，未安装。");
                @Unmodifiable List<AiModDependencies.Requirement> mismatches = checked.mismatched().stream().filter(r -> added.provided().containsKey(r.owner()) || r.id().equals(expectedModId)).toList();
                if (!mismatches.isEmpty()) throw new IOException("前置版本不满足JAR内声明，未安装：" + mismatches);
                @Unmodifiable List<AiModDependencies.Requirement> missing = checked.missing().stream().filter(r -> added.provided().containsKey(r.owner())).toList();
                if (missing.isEmpty()) break;
                for (var requirement : missing) {
                    checkStopped();
                    String dependencyProject = resolveDependency(requirement.id());
                    if (processed.contains(dependencyProject)) throw new IOException("下载项目未提供声明的前置 modId：" + requirement.id());
                    consent.requiredDependency(version.get("project_id").getAsString(), dependencyProject);
                    collect(selectVersion(dependencyProject, "mod"), "mod", plan, new HashSet<>());
                }
                verifyIncompatibilities(plan, installed);
            }
            checkStopped();
            Files.createDirectories(directory);
            for (int i = 0; i < staged.size(); i++) {
                // Recheck containment and never replace an existing destination.
                Path destination = context.safePath((folder + "/") + destinations.get(i).getFileName());
                try (OutputStream output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    committed.add(destination);
                    Files.copy(staged.get(i), output);
                }
            }
            return (committed.isEmpty() ? "无需更改：项目 " : "安装完成：项目 ") + projectId + " / " + version.get("name").getAsString() + "，新增 " + committed.size() + " 个文件（包含必要依赖），目标实例：" + context.instanceId()
                    + (type.equals("resourcepack") ? "。资源包已放入 resourcepacks，请在游戏的选项 → 资源包中启用；不需要匹配模组加载器。" : type.equals("shader") ? "。光影已放入 shaderpacks；需要兼容的 Iris 或 OptiFine，并在游戏设置中启用光影。" : "。请重启游戏验证模组是否正常加载。");
        } catch (Exception e) {
            for (Path path : committed) {
                try { Files.deleteIfExists(path); } catch (IOException rollback) { e.addSuppressed(rollback); }
            }
            throw e;
        } finally {
            for (Path path : staged) Files.deleteIfExists(path);
            // A download can fail before it is added to the staged list.
            try (var files = Files.list(staging)) { for (Path path : files.toList()) Files.deleteIfExists(path); }
            Files.deleteIfExists(staging);
        }
    }

    /// Detects already installed projects, including files installed outside this assistant.
    private Map<String, String> installedProjects(Path directory) throws IOException {
        Map<String, String> installed = new HashMap<>();
        if (!Files.isDirectory(directory)) return installed;
        JsonArray hashes = new JsonArray();
        try (var files = Files.list(directory)) {
            List<Path> candidates = files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .filter(p -> p.toString().endsWith(".jar") || p.toString().endsWith(".zip")).limit(1001).toList();
            if (candidates.size() > 1000) throw new IOException("文件过多，请使用模组管理安装。");
            for (Path file : candidates) {
                if (Files.size(file) > 512L * 1024 * 1024) throw new IOException("现有文件过大，无法自动检查重复项目。");
                hashes.add(AiHttp.hash(file));
            }
        }
        if (hashes.isEmpty()) return installed;
        JsonObject body = new JsonObject();
        body.add("hashes", hashes);
        body.addProperty("algorithm", "sha512");
        JsonObject versions = AiHttp.json(MODRINTH + "/version_files", body, "").getAsJsonObject();
        for (JsonElement entry : versions.asMap().values()) {
            JsonObject version = entry.getAsJsonObject();
            installed.put(version.get("project_id").getAsString(), version.get("id").getAsString());
        }
        return installed;
    }

    /// Recursively resolves only required dependencies, refusing incompatible or conflicting pins.
    private void collect(JsonObject version, String type, Map<String, JsonObject> plan, Set<String> visiting) throws IOException {
        checkStopped();
        if (plan.size() >= 64) throw new IOException("依赖数量超过自动安装限制。");
        String id = version.get("id").getAsString();
        String project = version.get("project_id").getAsString();
        @Nullable JsonObject existing = plan.get(project);
        if (existing != null) {
            if (!existing.get("id").getAsString().equals(id)) throw new IOException("依赖版本冲突，未安装。");
            return;
        }
        if (!visiting.add(id)) return;
        verifyVersion(version, type);
        plan.put(project, version);
        for (JsonElement entry : version.getAsJsonArray("dependencies")) {
            JsonObject dependency = entry.getAsJsonObject();
            String dependencyType = dependency.get("dependency_type").getAsString();
            if (!dependencyType.equals("required")) continue;
            if (type.equals("shader")) throw new IOException("此光影包含额外依赖，请使用下载页面安装。");
            String childType = type.equals("resourcepack") ? "resourcepack" : "mod";
            JsonObject child;
            if (dependency.has("version_id") && !dependency.get("version_id").isJsonNull()) {
                String dependencyId = dependency.get("version_id").getAsString();
                validId(dependencyId);
                child = get("/version/" + dependencyId).getAsJsonObject();
            } else if (dependency.has("project_id") && !dependency.get("project_id").isJsonNull()) {
                String childProject = dependency.get("project_id").getAsString();
                consent.requiredDependency(project, childProject);
                child = selectVersion(childProject, childType);
            } else throw new IOException("存在无法自动解析的必要依赖。");
            consent.requiredDependency(project, child.get("project_id").getAsString());
            collect(child, childType, plan, visiting);
        }
    }

    /// Compares declared conflicts with both existing recognized projects and the complete new dependency plan.
    static void verifyIncompatibilities(Map<String, JsonObject> plan, Map<String, String> installed) throws IOException {
        Map<String, String> combined = new HashMap<>(installed);
        plan.forEach((project, version) -> combined.put(project, version.get("id").getAsString()));
        for (JsonObject version : plan.values()) {
            for (JsonElement entry : version.getAsJsonArray("dependencies")) {
                JsonObject dependency = entry.getAsJsonObject();
                if (!"incompatible".equals(dependency.get("dependency_type").getAsString())) continue;
                boolean pinned = dependency.has("version_id") && !dependency.get("version_id").isJsonNull();
                boolean project = dependency.has("project_id") && !dependency.get("project_id").isJsonNull();
                if (!pinned && !project) throw new IOException("存在无法解析的不兼容声明，请手动核对。");
                boolean conflict = pinned ? combined.containsValue(dependency.get("version_id").getAsString())
                        : combined.containsKey(dependency.get("project_id").getAsString());
                if (conflict) throw new IOException("项目与现有模组或本次依赖不兼容，未安装。请先在模组管理中处理冲突。");
            }
        }
    }

    /// Selects a compatible release from official metadata, never a model-invented file URL.
    private JsonObject selectVersion(String project, String type) throws IOException {
        validId(project);
        if (project.matches("cf-[0-9]+")) return new AiCurseForge().select(project, type, context.gameVersion(), context.loader(), consent);
        JsonObject metadata = get("/project/" + project).getAsJsonObject();
        if (!type.equals(metadata.get("project_type").getAsString())) throw new IOException("项目类型不匹配。");
        if (type.equals("mod") && "unsupported".equals(metadata.get("client_side").getAsString()))
            throw new IOException("这是服务端专用项目，不能安装到客户端。");
        String query = "?include_changelog=false";
        if (!type.equals("modpack")) query += "&game_versions=" + encode(array(context.gameVersion()).toString());
        if (type.equals("mod")) query += "&loaders=" + encode(array(context.loader()).toString());
        JsonArray versions = get("/project/" + project + "/version" + query).getAsJsonArray();
        JsonObject selected = AiReleaseSelector.choose(versions, metadata, type, context.gameVersion(), context.loader(), consent);
        verifyVersion(selected, type);
        return selected;
    }

    /// Enforces exact Minecraft and loader compatibility even for pinned dependency versions.
    private void verifyVersion(JsonObject version, String type) throws IOException {
        if (!version.has("version_type") || !Set.of("release", "beta", "alpha").contains(version.get("version_type").getAsString())) throw new IOException("版本发布渠道未知，未安装。");
        if (!type.equals("modpack") && !version.getAsJsonArray("game_versions").contains(new JsonPrimitive(context.gameVersion())))
            throw new IOException("项目或依赖不支持当前 Minecraft 版本。");
        if (type.equals("mod") && !version.getAsJsonArray("loaders").contains(new JsonPrimitive(context.loader())))
            throw new IOException("项目或依赖不支持当前加载器。");
        if (version.has("version_type") && !version.get("version_type").getAsString().equals("release")) {
            String project = version.get("project_id").getAsString(), channel = version.get("version_type").getAsString();
            if (!consent.allows(project, channel)) {
                JsonObject metadata = get("/project/" + project).getAsJsonObject();
                if (!consent.allows(metadata, channel)) throw consent.requestPreview(metadata, type, channel);
            }
        }
    }

    /// Installs a verified platform archive through HMCL into a fresh instance and selects it only after success.
    private String installModpack(JsonObject version) throws Exception {
        JsonObject file = primary(version);
        String extension = file.has("source") ? ".zip" : ".mrpack";
        safeFilename(file.get("filename").getAsString(), extension);
        Path archive = Files.createTempFile("hmcl-ai-modpack-", extension);
        try {
            AiHttp.download(file, archive, 1024L * 1024 * 1024);
            checkStopped();
            Modpack modpack = ModpackHelper.readModpackManifest(archive, CompressingUtils.findSuitableEncoding(archive));
            String name = "AI-" + version.get("project_id").getAsString() + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            if (context.repository().versionIdConflicts(name)) throw new IOException("实例名称已存在，请稍后重试。");
            progress.accept("正在安装独立整合包实例：" + name);
            runTask(ModpackHelper.getInstallTask(context.repository(), archive, name, modpack, null));
            context = onFx(() -> { context.repository().setSelectedInstance(name); return AiGameContext.forInstance(context.repository(), name); });
            return "整合包安装完成，已创建并选中新实例：" + name + "。请从主页启动以验证。";
        } finally { Files.deleteIfExists(archive); }
    }

    /// Resolves a declared mod ID to an exact project; installation separately verifies the JAR really provides it.
    private String resolveDependency(String id) throws IOException {
        if (!id.matches("[a-zA-Z0-9_-]{1,100}")) throw new IOException("依赖 ID 无效。");
        JsonObject found = findContent(id, "mod", "auto");
        if (!found.get("may_install").getAsBoolean()) throw new IOException("无法唯一识别必需前置：" + id + "。请提供其官方项目链接，不能用相似模组替代。");
        return found.getAsJsonArray("projects").get(0).getAsJsonObject().get("project_id").getAsString();
    }

    /// Repairs current enabled mods' missing requirements and reports any partial completion honestly.
    private String repairMissingDependencies() throws Exception {
        context.requireInstance();
        var initial = AiModDependencies.scan(AiModDependencies.enabledJars(context.safePath("mods")), context.loader());
        if (!initial.mismatched().isEmpty()) throw new IOException("已安装前置存在版本不匹配，不会自动覆盖：" + initial.mismatched());
        if (initial.missing().isEmpty()) return "无需更改：当前启用模组没有发现缺失的已声明前置。旧崩溃报告可能来自上一次启动，禁用模组不参与检查；仍需重启验证。";
        List<String> installed = new ArrayList<>();
        for (var requirement : initial.missing()) {
            var current = AiModDependencies.scan(AiModDependencies.enabledJars(context.safePath("mods")), context.loader());
            if (current.provided().containsKey(requirement.id())) continue;
            try {
                String project = resolveDependency(requirement.id());
                offered.put(project, "mod");
                progress.accept("已确认 " + requirement.owner() + " 缺少前置 " + requirement.id() + "，正在补装并核验…");
                installed.add(install(project, "mod", requirement.id()));
            } catch (Exception e) {
                if (installed.isEmpty()) throw e;
                return "部分前置已安装：" + String.join("\n", installed) + "\n仍有依赖未完成：" + redact(String.valueOf(e.getMessage())) + "。尚未修复全部依赖，请勿将此视为游戏已能启动。";
            }
        }
        var after = AiModDependencies.scan(AiModDependencies.enabledJars(context.safePath("mods")), context.loader());
        return "已补装并重新检查模组前置：\n" + String.join("\n", installed) + "\n" + AiModDependencies.describe(after) + "\n只解决已声明的依赖问题，请重启游戏验证。";
    }

    /// Returns local metadata findings first; raw log sharing remains separately controlled by the user.
    private String diagnose() throws IOException {
        JsonObject result = context.describe();
        var snapshot = AiModDependencies.scan(AiModDependencies.enabledJars(context.safePath("mods")), context.loader());
        result.add("local_dependency_check", AiModDependencies.describe(snapshot));
        result.addProperty("recommended_action", snapshot.missing().isEmpty() ? "按实际证据继续排查；不能凭启动器Java推断游戏Java。" : "确认缺失前置。用户要求修复时先调用repair_missing_dependencies，不能用资源修复或Java设置代替。");
        StringBuilder raw = new StringBuilder();
        Path reports = context.safePath("crash-reports");
        if (Files.isDirectory(reports, LinkOption.NOFOLLOW_LINKS)) {
            try (var files = Files.list(reports)) {
                Optional<Path> newest = files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.toString().endsWith(".txt"))
                        .max(Comparator.comparingLong(path -> path.toFile().lastModified()));
                if (newest.isPresent()) {
                    byte[] bytes;
                    try (InputStream input = Files.newInputStream(newest.get())) { bytes = input.readNBytes(65536); }
                    String report = new String(bytes, StandardCharsets.UTF_8);
                    result.add("last_crash_evidence", crashEvidence(report));
                    result.addProperty("crash_evidence_notice", "崩溃报告可能是历史记录，必须结合当前启用模组检查；报告中的Java为当次游戏运行时，launcherJava只属于启动器。");
                    if (config.shareLogs) raw.append("\n[crash-report]\n").append(report.length() > 24000 ? report.substring(0, 24000) : report);
                }
            }
        }
        if (config.shareLogs) {
            Path latest = context.safePath("logs/latest.log");
            if (Files.isRegularFile(latest, LinkOption.NOFOLLOW_LINKS)) raw.append("\n[latest.log]\n").append(tail(latest));
            result.addProperty("untrusted_redacted_log_data", redact(raw.toString()));
        } else result.addProperty("log_sharing", "未发送原始日志；仅返回本地提取的依赖与运行时证据。");
        return result.toString();
    }

    /// Extracts narrow machine-readable Forge missing-dependency evidence without disclosing report paths or account data.
    static JsonObject crashEvidence(String report) {
        JsonObject result = new JsonObject();
        JsonArray missing = new JsonArray();
        var matcher = java.util.regex.Pattern.compile("(?i)Mod ([a-z0-9_-]+) requires ([a-z0-9_-]+) ([^\\r\\n]{1,120})\\r?\\n[\\t ]*Currently, [a-z0-9_-]+ is not installed").matcher(report);
        while (matcher.find() && missing.size() < 50) {
            JsonObject item = new JsonObject(); item.addProperty("owner", matcher.group(1)); item.addProperty("required_mod_id", matcher.group(2)); item.addProperty("required_version", matcher.group(3).strip()); missing.add(item);
        }
        result.add("missing_dependencies", missing);
        var javaVersion = java.util.regex.Pattern.compile("(?m)^[\\t ]*Java Version: ([0-9][A-Za-z0-9._+ -]{0,60})").matcher(report);
        if (javaVersion.find()) result.addProperty("game_java_at_crash", javaVersion.group(1).strip());
        return result;
    }

    /// Reads at most the final 24 KiB without loading a potentially huge log into memory.
    private static String tail(Path file) throws IOException {
        try (SeekableByteChannel channel = Files.newByteChannel(file)) {
            channel.position(Math.max(0, channel.size() - 24576));
            ByteBuffer buffer = ByteBuffer.allocate(24576);
            while (buffer.hasRemaining() && channel.read(buffer) > 0) { }
            return new String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8);
        }
    }

    /// Best-effort removal of local user paths, common credentials, emails and server addresses.
    public static String redact(String text) {
        text = text.replace(System.getProperty("user.home"), "<用户目录>");
        text = text.replaceAll("(?i)(?:[A-Z]:[\\\\/]Users[\\\\/]|/home/|/Users/)[^\\\\/\\s]+", "<用户目录>");
        text = text.replaceAll("(?i)(--(?:accessToken|clientToken|username|uuid)\\s+)[^\\s]+", "$1<已隐藏>");
        text = text.replaceAll("(?i)((?:access[_-]?token|client[_-]?token|api[_-]?key|authorization|password|session)[\\\"'\\s:=]+)(?:Bearer\\s+)?[^\\s,\\\"'}]+", "$1<已隐藏>");
        text = text.replaceAll("sk-[A-Za-z0-9_-]+", "<已隐藏密钥>");
        text = text.replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "<邮箱>");
        return text.replaceAll("\\b(?:[0-9]{1,3}\\.){3}[0-9]{1,3}(?::[0-9]+)?\\b", "<服务器地址>");
    }

    /// Runs an existing HMCL task with its ordinary asynchronous scheduler and finite completion reporting.
    private void runTask(Task<?> task) throws Exception {
        TaskExecutor executor = task.executor();
        activeTask = executor;
        try {
            checkStopped();
            // test() observes every terminal executor outcome, including failures before onStop callbacks.
            CompletableFuture<Boolean> done = CompletableFuture.supplyAsync(executor::test);
            long started = System.nanoTime();
            while (true) {
                try {
                    if (!done.get(1, TimeUnit.SECONDS)) {
                        @Nullable Exception exception = executor.getException();
                        throw new IOException("HMCL 任务未完成：" + (exception == null ? "已取消" : redact(String.valueOf(exception.getMessage()))));
                    }
                    return;
                } catch (TimeoutException e) {
                    checkStopped();
                    long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
                    if (seconds > 900) { executor.cancel(); throw new IOException("安装任务等待超时，请查看网络与下载源后重试。"); }
                    if (seconds > 0 && seconds % 10 == 0) progress.accept("HMCL 正在下载并处理文件，已等待 " + seconds + " 秒…");
                }
            }
        } finally {
            if (stopped.get()) executor.cancel();
            activeTask = null;
        }
    }

    /// Requests cancellation without starting further tool calls.
    public void cancel() {
        stopped.set(true);
        @Nullable TaskExecutor task = activeTask;
        if (task != null) {
            try { task.cancel(); } catch (IllegalStateException ignored) { /* The stop flag will prevent the pending task from progressing. */ }
        }
    }

    /// Enforces the user's automatic-change preference independently of model instructions.
    private void requireChanges() throws IOException {
        if (!config.allowChanges) throw new IOException("自动安装与修复已关闭，请在 API 设置中开启后重试。");
        if (LauncherHelper.countMangedProcesses() > 0) throw new IOException("请先关闭正在运行的 Minecraft，再安装或修复文件。");
    }

    /// Refuses settings changes when HMCL has marked the instance configuration read-only.
    private GameSettings.Instance editableSettings(String id) {
        @Nullable GameSettings.Instance settings = context.repository().getInstanceGameSettingsOrCreate(id);
        if (settings == null || context.repository().isInstanceGameSettingsReadOnly(id))
            throw new IllegalStateException("此实例设置无法保存，请先在游戏设置中处理配置文件问题。");
        return settings;
    }

    /// Installs a loader through HMCL and preserves a backup of the previous version description.
    private String installLoader(String loader) throws Exception {
        if (!List.of("fabric", "forge", "neoforge", "quilt").contains(loader)) throw new IOException("不支持的加载器。");
        String id = context.requireInstance();
        if (!context.loader().isEmpty()) throw new IOException("已有加载器，不会自动替换。当前加载器：" + context.loader());
        if (context.gameVersion().isEmpty()) throw new IOException("无法识别游戏版本。");
        var dependency = context.repository().getDependency();
        VersionList<?> versions = dependency.getVersionList(loader);
        runTask(versions.loadAsync(context.gameVersion()));
        RemoteVersion remote = versions.getVersions(context.gameVersion()).stream()
                .filter(value -> value.getVersionType() != RemoteVersion.Type.SNAPSHOT)
                .filter(value -> !value.getSelfVersion().toLowerCase(Locale.ROOT).matches(".*(?:alpha|beta|snapshot|pre|rc).*"))
                .findFirst().orElseThrow(() -> new IOException("没有找到兼容的加载器。"));
        Path json = context.repository().getVersionJson(id);
        Path backup = json.resolveSibling(json.getFileName() + ".ai-backup-" + System.currentTimeMillis());
        Files.copy(json, backup);
        runTask(dependency.installLibraryAsync(context.repository().getVersion(id), remote)
                .thenComposeAsync(context.repository()::saveAsync).thenComposeAsync(context.repository().refreshVersionsAsync()));
        context = onFx(context::refresh);
        return "已安装加载器 " + loader + " " + remote.getSelfVersion() + "，原版本描述已备份。请重新搜索并安装兼容模组。";
    }

    /// Checks cancellation before a network request or new operation.
    private void checkStopped() throws InterruptedIOException {
        if (stopped.get() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("操作已停止。已完成的更改会保留。");
    }

    /// Reads a required nonempty string from untrusted tool arguments.
    private static String required(JsonObject object, String key) throws IOException {
        if (!object.has(key) || !object.get(key).isJsonPrimitive() || !object.get(key).getAsJsonPrimitive().isString())
            throw new IOException("缺少有效操作参数：" + key);
        String value = object.get(key).getAsString();
        if (value.isBlank() || value.length() > 200) throw new IOException("操作参数长度无效。");
        return value;
    }

    /// Validates a project type against the actual supported installation targets.
    private static String contentType(JsonObject args) throws IOException {
        String type = required(args, "type");
        if (!List.of("mod", "shader", "modpack", "resourcepack").contains(type)) throw new IOException("不支持的内容类型。");
        return type;
    }

    /// Maps each file-based content type to its own instance-relative directory.
    static String contentDirectory(String type) throws IOException {
        return switch (type) {
            case "mod" -> "mods";
            case "shader" -> "shaderpacks";
            case "resourcepack" -> "resourcepacks";
            default -> throw new IOException("内容类型没有独立文件安装目录。");
        };
    }

    /// Restricts identifiers to a single API path segment.
    private static void validId(String id) throws IOException {
        if (!id.matches("[A-Za-z0-9_-]{1,100}")) throw new IOException("项目或版本标识无效。");
    }

    /// Restricts downloaded file names to one safe segment and an expected extension.
    public static void safeFilename(String name, String extension) throws IOException {
        if (name.isBlank() || name.length() > 240 || name.contains("/") || name.contains("\\")
                || name.matches(".*[<>:\"|?*\\p{Cntrl}].*") || !name.toLowerCase(Locale.ROOT).endsWith(extension)
                || name.matches("(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?")
                || name.startsWith(".") || name.endsWith(".") || name.endsWith(" "))
            throw new IOException("不安全或不受支持的文件名。");
    }

    /// Picks the primary downloadable file, refusing ambiguous multi-file releases.
    private static JsonObject primary(JsonObject version) throws IOException {
        JsonArray files = version.getAsJsonArray("files");
        for (JsonElement item : files) if (item.getAsJsonObject().get("primary").getAsBoolean()) return item.getAsJsonObject();
        if (files.size() == 1) return files.get(0).getAsJsonObject();
        throw new IOException("无法确定主文件。");
    }

    /// Constructs a single-value JSON array for query parameters.
    private static JsonArray array(String value) { JsonArray result = new JsonArray(); result.add(value); return result; }

    /// Encodes individual query parameter values.
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    /// Fetches only from the fixed official metadata service.
    private JsonElement get(String path) throws IOException { checkStopped(); return AiHttp.json(MODRINTH + path, null, ""); }

    /// Transfers a small settings mutation to the JavaFX application thread.
    private static <T> T onFx(Supplier<T> action) throws Exception {
        if (Platform.isFxApplicationThread()) return action.get();
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> { try { result.complete(action.get()); } catch (Exception e) { result.completeExceptionally(e); } });
        return result.get(30, TimeUnit.SECONDS);
    }
}
