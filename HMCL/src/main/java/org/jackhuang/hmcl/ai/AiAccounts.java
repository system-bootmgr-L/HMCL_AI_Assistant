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
import org.jackhuang.hmcl.auth.Account;
import org.jackhuang.hmcl.auth.microsoft.MicrosoftAccount;
import org.jackhuang.hmcl.auth.offline.*;
import org.jackhuang.hmcl.auth.yggdrasil.TextureModel;
import org.jackhuang.hmcl.setting.*;
import org.jetbrains.annotations.NotNullByDefault;
import org.jetbrains.annotations.Nullable;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/// Native account operations with explicit public-field projection and lossless, content-addressed offline skin storage.
@NotNullByDefault
final class AiAccounts {
    /// Utility class.
    private AiAccounts() { }

    /// Lists profile names and account IDs without serializing credentials, login names, UUIDs or private caches.
    static JsonObject describe(List<Account> accounts, @Nullable Account selected) {
        JsonArray items = new JsonArray();
        for (Account account : accounts) {
            JsonObject item = new JsonObject(); item.addProperty("account_id", account.getAccountID().toString()); item.addProperty("name", account.getProfileName());
            item.addProperty("type", account instanceof OfflineAccount ? "offline" : account instanceof MicrosoftAccount ? "microsoft" : "external");
            item.addProperty("selected", account == selected); item.addProperty("can_set_skin", account instanceof OfflineAccount || account.canUploadSkin()); items.add(item);
        }
        JsonObject result = new JsonObject(); result.add("accounts", items); result.addProperty("instruction", "按名称找对应account_id；同名时先让用户选类型。只操作已有账号，不向AI提供邮箱、密码、令牌或账号私密数据。切换影响下次启动，不改变运行中游戏的身份。"); return result;
    }

    /// Requires an exact saved account identity instead of guessing between equal profile names.
    static Account resolve(List<Account> accounts, String id) throws IOException {
        for (Account account : accounts) if (account.getAccountID().toString().equals(id)) return account;
        throw new IOException("账号不存在或已移除，请重新读取账号列表。");
    }

    /// Uses ordinary Minecraft profile names; unusual names can still be handled by HMCL's native account dialog.
    static void validateName(String name) throws IOException {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) throw new IOException("离线用户名需要 1 至 16 位英文字母、数字或下划线。");
    }

    /// Creates through HMCL's factory and observable list, retaining existing accounts and their private files.
    static String create(String name, boolean select) throws IOException {
        validateName(name);
        if (Accounts.isAccountFilesReadOnly(false)) throw new IOException("账号配置处于只读状态，无法创建离线账号。");
        for (Account existing : Accounts.getAccounts()) if (existing instanceof OfflineAccount && existing.getProfileName().equalsIgnoreCase(name)) throw new IOException("已存在同名离线账号，请从账号列表切换，不重复创建。");
        if (select && SettingsManager.hasReadOnlyCoreSettings()) throw new IOException("启动器配置只读，无法保存当前账号选择。");
        OfflineAccount account = Accounts.FACTORY_OFFLINE.create(name, OfflineAccountFactory.getUUIDFromUserName(name));
        Accounts.getAccounts().add(account); if (select) Accounts.setSelectedAccount(account);
        return "已创建离线账号 " + name + "，account_id=" + account.getAccountID() + (select ? "，并设为当前账号，下次启动游戏生效。" : Accounts.getSelectedAccount() == account ? "。HMCL 自动选中了首个账号，下次启动生效。" : "。当前账号选择未改变。");
    }

    /// Applies the ordinary selected-account property, which HMCL observes and persists.
    static String select(String id) throws IOException {
        if (SettingsManager.hasReadOnlyCoreSettings()) throw new IOException("启动器配置只读，无法保存当前账号选择。");
        Account account = resolve(Accounts.getAccounts(), id); Accounts.setSelectedAccount(account);
        return "已切换当前账号为 " + account.getProfileName() + "。下次启动游戏使用此账号；运行中的游戏身份不会改变。";
    }

    /// Writes a new content-addressed PNG, refusing links or preexisting different content instead of overwriting files.
    static Path persistSkin(Path home, AiSkinStore.Asset asset) throws IOException {
        Files.createDirectories(home); Path realHome = home.toRealPath(); Path directory = home.resolve("ai-skins"); Files.createDirectories(directory);
        if (!directory.toRealPath().startsWith(realHome)) throw new IOException("皮肤缓存目录不能指向用户配置目录外。");
        byte[] png = asset.png(); Path destination = directory.resolve(AiSkinStore.hash(png) + ".png");
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(destination) || !Files.isRegularFile(destination) || Files.size(destination) > 1024 * 1024 || !Arrays.equals(Files.readAllBytes(destination), png)) throw new IOException("皮肤缓存文件冲突，未覆盖。");
            return destination;
        }
        Path temporary = Files.createTempFile(directory, "skin-", ".tmp");
        try { Files.write(temporary, png); Files.move(temporary, destination); return destination; }
        finally { Files.deleteIfExists(temporary); }
    }

    /// Uses only the existing authenticated account API and replaces remote failures with credential-free messages.
    static void upload(Account account, Path file, boolean slim, AtomicBoolean stopped) throws IOException {
        if (!account.canUploadSkin()) throw new IOException("此账号不支持皮肤上传。");
        try {
            if (stopped.get()) throw new IOException("皮肤操作已取消。");
            account.logIn();
            if (stopped.get()) throw new IOException("皮肤操作已取消。");
            account.uploadSkin(slim, file);
        } catch (Exception error) {
            if (stopped.get()) throw new IOException("皮肤操作已取消，尚未开始的上传不会执行。");
            throw new IOException("账号登录失效、服务权限不足或皮肤上传失败，请在原账号页面重新登录或检查服务后重试。");
        }
    }

    /// Retains an existing local cape while replacing only the offline account's skin and model.
    static void applyOffline(OfflineAccount account, Path skin, boolean slim) {
        @Nullable Skin previous = account.getSkin();
        account.setSkin(new Skin(Skin.Type.LOCAL_FILE, null, slim ? TextureModel.SLIM : TextureModel.WIDE, skin.toString(), previous == null ? null : previous.localCapePath()));
    }
}
