# HMCL AI Assistant v13

This is an unofficial modification of the user-provided HMCL source. Original and third-party licenses are included.

1. Close the old launcher and replace its executable with `HMCL-AI.exe`. Keep your `.minecraft`, `.hmcl`, and existing configuration.
2. The AI page and API setup dialog have a language selector: **简体中文 / English**. Your choice is saved. Switching languages keeps the conversation, pending task, API key, and installation records.
3. API setup appears only on first launch. DeepSeek is the default provider. Enter your own API key and test the connection. Later changes are available under **API settings**.
4. Choose an instance at the top of the AI page, then ask to install mods, shaders, modpacks, create another instance, diagnose a crash, or change supported settings. Attachments and partial text copying are supported.

## Candidate links and browser gestures

Ambiguous installation searches show each candidate's title, platform and official project link. A local fallback fills missing Markdown links from actual Modrinth/CurseForge search identities; it does not use arbitrary model-generated destinations. Opening a page does not authorize installing it. The fallback displays at most 16 distinct destinations and asks you to narrow larger searches.

The default is **Ctrl + single left-click** to open a link in the system default browser. Plain clicks and drag selection still support copying text. Right-clicks, double-clicks and drags do not open links. Only HTTP(S) destinations are activated.

Under **AI Assistant → API settings → Open link shortcut**, hold Ctrl, Alt, Shift or Meta and click the shortcut field, or press modifier keys directly. Examples include Alt+Click, Shift+Click and Ctrl+Shift+Click. A plain click on the field sets Click. Reset shortcuts also restores Ctrl+Click.

Save applies immediately to already-rendered messages and their hover tooltips. Cancel preserves the active gesture. The preference survives restart and retains API, permission, language and composer settings. Hover a link to inspect its URL and current gesture.

v13 adds 15 tests, for 178 total. Actual JavaFX checks cover precise click gestures, selection and Ctrl+C, Shift-click, bilingual capture, save/cancel/reset and existing-message updates. A separate JVM confirms persistence. Browser dispatch was tested with a recording callback; production retains HMCL's native system-browser handler. No real browser was automatically opened and no paid API requests were made during this iteration.

## Disabling and re-enabling content

The existing API setting is now **Allow AI to remove/disable mods, resource packs, shaders and instances**. Its saved value is retained on upgrade; new settings default off. Removal, disabling and re-enabling require this permission and the automatic-action master switch. Save to apply from the next message.

Ask to disable Sodium, a named resource pack, a shader or an instance, or to re-enable it. AI lists actual local entries and their `enabled` states before passing a turn-local ID to the activation tool. Deletion is not substituted for disabling. Negative, tutorial, repair-only and opposite-direction requests do not grant activation permission.

JARs and ZIPs use HMCL's `.disabled` suffix. Manually added `.disable` suffixes can also be recognized and restored. Disabled JARs are excluded from active dependency scans. Unpacked resource and shader folders move outside active discovery into `.hmcl-ai-disabled/resourcepacks/` or `shaderpacks/` under the run directory; changing a folder suffix alone would not exclude it.

Entire instances move into `.hmcl-ai-disabled/instances/<name>/` under the game directory, keeping saves, mods and settings. Disabling an instance requires local confirmation; cancellation blocks further attempts that turn. Disabled instances leave the regular game list, but AI can discover and re-enable them across launcher restarts without chat history. Re-enabling does not overwrite an existing file or instance, and dependent parent/JAR-provider instances must be enabled first.

Enabled here means the file can be discovered, not that Minecraft loading was verified. Check resource-pack/shader selection in game. Disabling prerequisite mods may leave other mods with missing dependencies. Disabled files still use disk space. Shared-directory scope and the existing recoverable removal workflow remain unchanged; disabled content can also be removed explicitly.

v12 adds 19 tests, for a total of 163. Actual bilingual settings, full client/tool exchanges using simulated AI responses, real filesystem cycles, instance confirmation/cancellation, inherited-parent protection and existing deletion behavior were verified in isolated directories. A separate JVM rediscovered and restored a disabled instance with its save intact. No paid API requests or real user game/account changes were made in this iteration.

## Optional removal permission

In **AI Assistant → API settings**, enable **Allow AI to remove/disable mods, resource packs, shaders and instances** and save. It is off by default, including for upgraded settings. The existing automatic-action master switch must also be enabled. Changes apply from the next message and preserve credentials and other preferences.

Ask to remove a named mod, resource pack, shader or instance. AI first lists actual local entries and uses turn-local IDs, never arbitrary paths. Ambiguous names require selection. File-based content uses the bound instance's actual run directory; non-isolated content can be shared with other instances, which the list reports. Disabled JARs and unpacked resource/shader directories are supported.

Removing an entire instance always requires local confirmation showing its exact name, directory and scope. Saves and settings within that directory move with it; shared data outside it remains. Instances inherited by other versions or providing another version's game JAR are protected. Cancel is not a successful change and blocks further removal attempts in the same turn. Removing the bound instance clears the tool target and refreshes the version list.

Removal moves content into `.hmcl-ai-trash/<record-id>/content/` inside the game directory, without permanent erasure. The activity result reports the recovery path; `restore-info.json` records both locations. To restore, close the game and launcher, check the record and move the content back manually without overwriting existing files. Reopen the launcher after restoring an instance. Recovery storage is not cleaned automatically and continues to use disk space.

No separate world/account deletion or arbitrary filesystem tool is exposed. Repair alone does not authorize removal. Other dependency mods are not removed automatically; diagnose remaining dependencies after removing a prerequisite. Running games, linked paths, changed targets and unlisted IDs block removal.

v11 adds 16 automated tests, bringing the suite to 144. Actual JavaFX tests verify bilingual settings, default-off behavior, save/cancel, isolated file moves, a full client/tool exchange, instance cancellation, inheritance protection, list refresh and recoverable saves. v11 used no paid API calls and did not touch existing user games or accounts.

## Accounts and skins

Ask AI to list saved accounts, switch the current account, or create an offline account. Offline names use 1–16 letters, digits or underscores. Existing accounts are retained. Selection affects the next launch, not a running game. A game instance is not required. Account operations follow the saved automatic-action permission.

Only profile names, account types, internal account IDs and the current selection are exposed to the model. Passwords, login emails, tokens, Minecraft profile UUIDs and private account caches are excluded. Microsoft and external accounts still use HMCL's existing sign-in UI.

Attach a **64×64 or 64×32 PNG, no larger than 1 MB**, and ask to apply it to a named account. A local preview identifies the account and lets you choose Classic / Slim. Apply saves an offline skin or calls the existing online-account upload interface; Cancel leaves the account unchanged. Offline PNGs use content-addressed files under the HMCL user directory's `ai-skins`, preserving existing local capes and source files. Online session expiry or service restrictions are reported as failures, with no credentials echoed to AI.

Standard skin PNGs remain local, preserving exact ARGB pixels; they are not JPEG-compressed or sent as vision payload. The model receives only asset IDs and dimensions. Other attachments retain their existing behavior.

## Manual pixel editor and optional AI colors

Click **Skin editor** in the composer, or ask AI to open it. The direct button works without an API key and can use an attached skin before the message is sent. Local skins configured on an offline account can also be opened; current online skins are not automatically downloaded.

The manual editor provides a pixel grid, brush, continuous strokes, eraser, eyedropper, undo/redo, PNG export, blank skins, Classic / Slim and front/back previews. **Finish editing** adds a detached copy to the conversation; it does not upload or change an account. Applying the result requires the account preview. Export unfinished copies if you want to keep them after closing the launcher. The in-memory registry is limited to 24 assets and cleared with the conversation.

**AI Assistant → API settings → Allow AI to recolor skin copies when requested** is off by default. Save to apply it from the next message; it persists across restarts. Off still permits manual editing. On permits explicit RGB replacement requests such as `Change #FF0000 to #0000FF in the head region, producing a copy only`. Regions are all/head/body/arms/legs with tolerance 0–64. The model can request a limited dominant RGB/count summary only when this feature is enabled; full PNGs and per-pixel maps stay local.

AI color changes preserve alpha and originals and never automatically apply to an account. They are deterministic color replacements, not image generation or guaranteed semantic hair/clothing selection. Review the preview because equal colors in a region may change together. Enabling alone does not authorize a change; negative and tutorial requests are rejected by the color guard.

## Resource packs and custom shortcuts

Resource packs now have their own `resourcepack` tool type. Both Modrinth resourcepack links and CurseForge texture-packs links are supported. Installation targets the instance's effective `resourcepacks` directory, checks the exact Minecraft version, and does not filter by Fabric, Forge, NeoForge or Quilt. No loader or Iris installation is required. Downloads retain platform checksums and safe paths; root `pack.mcmeta` is checked without applying mod dependency scanning. Preview files still follow the saved preview switch.

Example: `Install this resource pack: https://www.curseforge.com/minecraft/texture-packs/xekr-redstone-display`. Enable the installed pack in Minecraft's Options → Resource Packs. The launcher does not change the active resource-pack order automatically.

The default is **Enter to send**, with **Shift+Enter / Ctrl+Enter for a newline**. To customize, open **AI Assistant → API settings**, click **Send shortcut / Newline shortcut 1 / Newline shortcut 2**, press the desired combination, and save. Function-key combinations are supported. Duplicate bindings are rejected without changing the previous saved settings. Cancel discards edits; reset restores defaults after saving. Bindings persist across restarts, and the composer displays the current combinations.

Chinese/English switching preserves edited bindings. Sending is suppressed while an input method has active composition. Shortcut changes preserve task history and API credentials.

## Preview release switch

Open **AI Assistant → API settings**, enable **Allow preview mods (beta / alpha)**, and click **Save**. Then return to the conversation and ask to continue installing JEI. The setting persists across restarts and applies from your next message; API credentials, language and the current task are preserved.

The switch defaults to off, including upgrades from older configuration files. Off permits stable releases only; chat approval cannot override it. On permits compatible beta / alpha content and necessary dependencies without individual confirmation. Stable releases remain preferred unless you explicitly request a preview. Both Modrinth and CurseForge follow this policy, including pinned dependencies. Compatibility, identity and checksum checks remain active. Turning the switch off does not remove previously installed previews. Cancel leaves the saved setting unchanged.

Photon identity resolution and paragraph / code / cross-paragraph Ctrl+C fixes from v7 are retained.

## Long tasks

Each batch permits up to 96 reasoning requests and 192 local tool calls. If the batch limit, a connection error, a truncated answer, or the Stop button interrupts the task, send **continue** or click **Continue task**.

The original checklist, actual target instance, successful operation receipts, and recent failures are retained in memory. Older conversation details are compacted as complete protocol groups. Continuation checks the instance first and uses completed receipts to avoid repeating finished work. Unexecuted calls are clearly marked and are never automatically replayed.

Task memory is limited to the current launcher process. Closing the launcher or clearing the conversation removes it. Manual instance switching also clears the old page conversation. Compatibility and project-identity checks remain active; incompatible files are not force-installed.

## Validation

178 automated tests pass with no main or test Checkstyle errors. Actual JavaFX checks cover Chinese/English manual painting, erasing, picking, undo/redo, original preservation, cancellation, direct editing of unsent attachments without API credentials, and saving/canceling the optional color switch.

The earlier v10 real API flow used isolated test accounts: create two offline accounts, switch to the first, cancel one skin preview, apply an exact PNG to the second while preserving its cape and the selected account, reject color edits while disabled, then enable and generate a copy-only color replacement. The successful final flow used 8 chat requests and 39,949 total tokens; development checks used additional requests. A separate JVM verified both accounts, selection, cached skin pixels, cape and switch after restart. No existing user accounts were modified.

Online upload was verified through a substitute Account implementing the native refresh/upload interface; no real Microsoft or third-party skin upload was performed. The private test key was entered through hidden input and is not included in source, settings, logs or artifacts.

This does not verify actual Minecraft gameplay. Shaders still require a compatible renderer such as Iris and must be enabled in game.

Your API key is stored in your local HMCL user configuration as plain text. Conversation and task history are kept in memory only. Test credentials and private configuration are not included in this package.
