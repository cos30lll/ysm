package org.ysm.bedrock;

import android.app.*;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/** 协调菜单事件、模型选择与游戏资源重载。耗时的导入、解包和发布共用串行队列，状态刷新回到 Activity 主线程。 */
final class ModelLibraryController extends Entry.Selector {
    private static final ExecutorService worker =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "YSM models"));
    private final Activity game;
    private final SharedPreferences settings;
    private volatile List<ModelVariant> choices = Collections.emptyList();
    private final JSONArray bundled;
    private final JSONObject language;
    private final String compilerVersion;
    private final ActorMotorAudio motor = new ActorMotorAudio();
    private final ModelDebugConsole debug;
    private ModelVariant active;
    private String requestedModel;
    private boolean settingsChanged;
    private boolean ready, closed, debugRefresh;
    private int reloadTicket;
    private final GameMenu overlay;
    private final ActionWheelMenu wheel;
    private final MenuFileTools tools;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, File> localSources = new LinkedHashMap<>();
    private String notice = "", toolPage = "", wheelSource = "";
    private int statusGeneration;
    private File lastOutput;
    private boolean debugVisible;

    ModelLibraryController(Activity game) throws Exception {
        this.game = game;
        overlay = new GameMenu(game, this::event);
        wheel = new ActionWheelMenu(game);
        tools = new MenuFileTools(game);
        settings = game.getSharedPreferences("YsmModelSelection", Activity.MODE_PRIVATE);
        try (ZipFile z = new ZipFile(Entry.moduleFile());
                InputStream in = z.getInputStream(z.getEntry("assets/runtime/catalog.json"))) {
            compilerVersion = GameModelImporter.compilerVersion(z);
            bundled =
                    new JSONArray(
                            new String(ModelSourceFiles.readBytes(in), StandardCharsets.UTF_8));
            String locale = Locale.getDefault().getLanguage().equals("zh") ? "zh_cn" : "en_us";
            try (InputStream lang =
                    z.getInputStream(z.getEntry("assets/lang/" + locale + ".json"))) {
                language =
                        new JSONObject(
                                new String(
                                        ModelSourceFiles.readBytes(lang), StandardCharsets.UTF_8));
            }
        }
        debug =
                new ModelDebugConsole(
                        game,
                        language,
                        this::refreshDebug,
                        ResourceReload::readObservations,
                        ModelObservation::write);
    }

    @Override
    void showSelector() {
        worker.execute(this::initialize);
    }

    @Override
    void setResumed(boolean value) {
        overlay.resume(value);
    }

    private void initialize() {
        try (ZipFile module = new ZipFile(Entry.moduleFile())) {
            loadModelFormats(module);
            File resources = GameMenu.resources(game, module);
            main.post(() -> attachMenu(resources));
            ResourceReload.front = new java.lang.ref.WeakReference<>(this);
            if (!ResourceReload.attachChat()) Log.w(Entry.logTag, "游戏聊天入口未就绪");
            GameModelImporter.updateSavedSources(game, compilerVersion);
            choices = ModelLibraryIndex.load(game, bundled);
            ModelVariant current = restoreSelection();
            publish(current, current == null ? null : ModelActions.idle(game, current.family));
            active = current;
            Log.i(Entry.logTag, "YSM catalog ready: " + choices.size());
        } catch (Exception | LinkageError failure) {
            error(failure);
        } finally {
            main.post(
                    () -> {
                        ready = !choices.isEmpty();
                        applyPending();
                        sync();
                    });
        }
    }

    private void attachMenu(File resources) {
        if (closed) return;
        try {
            overlay.attach(resources);
            sync();
        } catch (Exception | LinkageError failure) {
            error(failure);
        }
    }

    private ModelVariant restoreSelection() {
        return ModelLibraryIndex.restore(settings.getString("id", "default_boy/default"), choices);
    }

    /** 目录和内置资源可独立打开。二进制作者源在格式库可用时启用。 */
    private void loadModelFormats(ZipFile module) {
        String path = "lib/arm64-v8a/libysm_formats.so";
        if (module.getEntry(path) == null) return;
        try {
            System.load(ModuleArchive.nativeLibrary(module, game, path).getAbsolutePath());
        } catch (IOException | UnsatisfiedLinkError failure) {
            Log.w(Entry.logTag, "无法加载模型格式库", failure);
        }
    }

    @Override
    void closedNormally() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        if (ResourceReload.front.get() == this) {
            ModelActions.stop();
            ResourceReload.front.clear();
        }
        debug.close();
        motor.close();
        overlay.close();
    }

    void chat(String command) {
        game.runOnUiThread(
                () -> {
                    if (closed) return;
                    debug.submit(command);
                    showDebug();
                });
    }

    private ModelVariant find(String id) {
        for (ModelVariant choice : choices) {
            if (choice.id.equals(id)) return choice;
        }
        return null;
    }

    private void loadWheel() throws Exception {
        if (active == null) {
            wheel.load("", new JSONObject());
            return;
        }
        File live = ResourcePackStore.active(ResourcePackStore.storage(game).get(0));
        File file = new File(live, "YSM-model-metadata.json");
        wheel.load(
                active.family,
                file.isFile() ? new JSONObject(ResourcePackStore.read(file)) : new JSONObject());
        wheelSource = active.id;
    }

    private void sync() {
        if (closed) return;
        try {
            JSONObject state = new JSONObject();
            JSONArray models = new JSONArray();
            SharedPreferences stars = game.getSharedPreferences("YsmBedrockModels", 0);
            Map<String, ?> stored = game.getSharedPreferences("YsmBedrockForms", 0).getAll();
            Map<String, ModelActions.Selection> byFamily = new HashMap<>();
            for (ModelVariant c : choices) {
                c.previewForms =
                        byFamily.computeIfAbsent(c.family, family -> ModelActions.savedForms(stored, family));
                c.display.put("poseForms", MenuPreviewPoses.formKey(c.previewForms));
                c.display.put("favorite", stars.getBoolean("star:" + c.family, false));
                models.put(c.display);
            }
            state.put("models", models)
                    .put("active", active == null ? "" : active.id)
                    .put("lang", CatalogSearch.languageCode(Locale.getDefault()))
                    .put("message", notice)
                    .put("wheelPath", wheel.navigation.path())
                    .put("show_model_id_first", stars.getBoolean("show_model_id_first", false))
                    .put("ready", ready)
                    .put("busy", !ready)
                    .put("locked", wheel.locked)
                    .put("settings", MenuSettingsRows.settings(settings))
                    .put("wheel", wheel.wheel())
                    .put("forms", wheel.forms())
                    .put("tools", toolRows());
            if (debugVisible) state.put("debug", debug.display());
            overlay.update(state.toString());
        } catch (Exception e) {
            Log.e(Entry.logTag, "Native menu data", e);
        }
    }

    private void showDebug() {
        debug.enter();
        debugVisible = true;
        overlay.show("debug");
        main.removeCallbacks(debugTimer);
        debugTimer.run();
    }

    private final Runnable debugTimer =
            new Runnable() {
                public void run() {
                    if (!closed && debugVisible) {
                        sync();
                        main.postDelayed(this, 300);
                    }
                }
            };

    private JSONArray toolRows() throws Exception {
        JSONArray rows = new JSONArray();
        if ("storage".equals(toolPage)) {
            for (Map.Entry<String, File> file : localSources.entrySet())
                rows.put(MenuSettingsRows.item(file.getKey(), file.getValue().getName()));
        } else {
            for (String[] spec :
                    new String[][] {
                        {"importFile", "导入模型文件"},
                        {"importDirectory", "导入作者目录"},
                        {"storage", "浏览游戏存储"},
                        {"ysm", "导出作者目录为 .ysm"},
                        {"zip", "导出作者目录为 .zip"},
                        {"mxc", "导出作者目录为 .mxc"},
                        {"preview", "导出当前模型预览"},
                        {"id", "查看作者 ModelId"},
                        {"debug", "本地命令与动画调试"}
                    }) rows.put(MenuSettingsRows.item(spec[0], spec[1]));
            if (lastOutput != null) rows.put(MenuSettingsRows.item("save", "另存上次导出的文件"));
        }
        return rows;
    }

    private void browseStorage() {
        worker.execute(
                () -> {
                    try {
                        File inbox = tools.downloadDirectory("YSM");
                        List<File> files = ModelDiscovery.scan(inbox).models;
                        File shared = ModelDiscovery.sharedInbox();
                        if (!shared.equals(inbox)) {
                            try {
                                // 切换系统存储策略后，虚拟下载目录仍可能可读；分别枚举两个来源。
                                if (shared.isDirectory() && shared.canRead())
                                    files.addAll(ModelDiscovery.scan(shared).models);
                            } catch (IOException | SecurityException unavailable) {
                                Log.i(
                                        Entry.logTag,
                                        "Cannot list shared YSM downloads: " + unavailable);
                            }
                        }
                        main.post(
                                () -> {
                                    if (closed) return;
                                    localSources.clear();
                                    for (File f : files)
                                        localSources.put("file/" + localSources.size(), f);
                                    toolPage = "storage";
                                    sync();
                                    overlay.show("tools");
                                    if (files.isEmpty())
                                        message(
                                                "可将模型放入 "
                                                        + inbox.getAbsolutePath()
                                                        + "，或从系统文件选择器导入");
                                });
                    } catch (Exception e) {
                        error(e);
                    }
                });
    }

    private void tool(String id, String modelId) {
        File source = localSources.get(id);
        if (source != null) {
            toolPage = "";
            importFile(source, source.getAbsolutePath(), () -> {});
            return;
        }
        if ("storage".equals(id)) {
            browseStorage();
            return;
        }
        if ("debug".equals(id)) {
            showDebug();
            return;
        }
        if ("importFile".equals(id) || "importDirectory".equals(id)) {
            ModelPicker.open(game, id.equals("importDirectory"), this::importFile, this::message);
            return;
        }
        MenuFileTools.Sink sink =
                (line, output) -> {
                    if (closed) return;
                    if (output != null) lastOutput = output;
                    message(line);
                };
        if ("save".equals(id)) {
            if (lastOutput != null) tools.save(lastOutput, sink);
            return;
        }
        if ("preview".equals(id)) {
            ModelVariant choice = find(modelId);
            if (choice == null) choice = active;
            if (choice == null) {
                message("请先选择一个模型");
                return;
            }
            tools.exportPreview(choice, sink);
            return;
        }
        if (Arrays.asList("ysm", "zip", "mxc", "id").contains(id)) tools.pickAndRun(id, sink);
    }

    private void event(String operation, String id, String value) {
        if (closed) return;
        try {
            switch (operation) {
                case "pose":
                    {
                        ModelVariant choice = find(id);
                        if (choice != null) MenuPreviewPoses.request(choice, value);
                        return;
                    }
                case "keyboard":
                    overlay.edit(value);
                    return;
                case "finishEditing":
                    overlay.finishEditing();
                    return;
                case "close":
                    debugVisible = false;
                    toolPage = "";
                    overlay.finishEditing();
                    return;
                case "open":
                    debugVisible = false;
                    toolPage = "";
                    if (ready && active != null && !active.id.equals(wheelSource)) loadWheel();
                    sync();
                    return;
                case "favorite":
                    {
                        ModelVariant choice = find(id);
                        if (choice != null)
                            game.getSharedPreferences("YsmBedrockModels", 0)
                                    .edit()
                                    .putBoolean(
                                            "star:" + choice.family,
                                            "true".equals(value) || "1".equals(value))
                                    .apply();
                        sync();
                        return;
                    }
                case "search":
                    return;
                case "select":
                    {
                        ModelVariant choice = find(id);
                        if (choice != null) {
                            requestedModel = id;
                            applyPending();
                        }
                        return;
                    }
                case "restore":
                    requestedModel = "";
                    applyPending();
                    return;
                case "link":
                    {
                        android.net.Uri url = android.net.Uri.parse(id);
                        if (("http".equalsIgnoreCase(url.getScheme())
                                        || "https".equalsIgnoreCase(url.getScheme()))
                                && url.getHost() != null)
                            game.startActivity(
                                    new android.content.Intent(
                                            android.content.Intent.ACTION_VIEW, url));
                        return;
                    }
                case "setting":
                    if (id.equals("show_model_id_first")) {
                        game.getSharedPreferences("YsmBedrockModels", 0)
                                .edit()
                                .putBoolean(id, Boolean.parseBoolean(value))
                                .apply();
                        sync();
                        return;
                    }
                    if (MenuSettingsRows.setting(settings, id, value)) {
                        if (!id.equals("loading_state_position")
                                && !id.equals("print_animation_roulette_msg")) {
                            settingsChanged = true;
                            applyPending();
                        }
                        sync();
                    }
                    return;
                case "importFile":
                case "importDirectory":
                    tool(operation, "");
                    return;
                case "tool":
                    tool(id, value);
                    return;
                case "command":
                case "debug":
                    debug.submit(value.isEmpty() ? id : value);
                    showDebug();
                    return;
                case "wheelBack":
                    if (!wheel.navigation.back()) overlay.show("browser");
                    sync();
                    return;
                case "form":
                    if (!ready || active == null) return;
                    if (value.isEmpty()) {
                        if (wheel.configure(id)) {
                            sync();
                            overlay.show("forms");
                        }
                    } else {
                        wheel.set(id, value);
                        select(active, ModelActions.idle(game, active.family));
                    }
                    return;
                case "wheel":
                    handleWheel(id, value);
                    return;
                default:
                    Log.w(Entry.logTag, "Unknown native menu event " + operation);
            }
        } catch (Exception | LinkageError failure) {
            error(failure);
        }
    }

    private void handleWheel(String id, String value) throws Exception {
        if (!ready || active == null) return;
        if (!active.id.equals(wheelSource)) loadWheel();
        if ("lock".equals(id)) {
            wheel.locked = !wheel.locked;
            sync();
            return;
        }
        if ("stop".equals(id)) {
            ModelActions.stop();
            overlay.show("closed");
            return;
        }
        if (id.isEmpty()) {
            sync();
            overlay.show("wheel");
            return;
        }
        if ("#return".equals(id)) {
            wheel.navigation.back();
            sync();
            return;
        }
        if (wheel.enter(id)) {
            sync();
            return;
        }
        if ("form".equals(value) || "config".equals(value)) {
            if (wheel.configure(id)) {
                sync();
                overlay.show("forms");
            }
            return;
        }
        if (wheel.play(id)) overlay.show("closed");
        else if (wheel.configure(id)) {
            sync();
            overlay.show("forms");
        }
    }

    // 同一时刻只发布一个舞台目录。忙碌期间保留最后一次选择，并合并设置变更。
    private void applyPending() {
        if (!ready || closed || (requestedModel == null && !settingsChanged)) return;
        ModelVariant choice = requestedModel == null ? active : find(requestedModel);
        boolean publish = requestedModel != null || choice != null;
        requestedModel = null;
        settingsChanged = false;
        if (publish) select(choice, choice == null ? null : ModelActions.idle(game, choice.family));
    }

    private void select(ModelVariant choice, ModelActions.Selection action) {
        if (!ready || closed) return;
        ready = false;
        sync();
        worker.execute(() -> publishSelection(choice, action));
    }

    /** 串行队列先发布资源再保存选择。只有提交成功后，主线程才用新模型刷新轮盘。 */
    private void publishSelection(ModelVariant choice, ModelActions.Selection action) {
        try {
            publish(choice, action);
            String id = choice == null ? "" : choice.id;
            if (!settings.edit().putString("id", id).commit()) {
                throw new IOException("无法保存模型选择");
            }
            int ticket = ResourceReload.request();
            File selected = ResourcePackStore.active(ResourcePackStore.storage(game).get(0));
            boolean newVehicleTexture = ResidentTexturePack.takeRestartNotice(selected);
            game.runOnUiThread(() -> onSelectionPublished(choice, ticket, newVehicleTexture));
        } catch (Exception | LinkageError failure) {
            error(failure);
            game.runOnUiThread(this::selectionSettled);
        }
    }

    private void onSelectionPublished(ModelVariant choice, int ticket, boolean newVehicleTexture) {
        if (closed) return;
        active = choice;
        wheelSource = "";
        reloadTicket = ticket;
        String name = choice == null ? "原版" : choice.label;
        if (ticket == 0) {
            selectionSettled();
            if (!newVehicleTexture) message("已选 " + name + "，保存退出并重进世界后生效");
        } else {
            if (!newVehicleTexture) message("已选 " + name + "，正在重载游戏资源");
            awaitReload(ticket, name);
        }
        if (newVehicleTexture) {
            message("已选 " + name + "。首次载入新的实体贴图，若显示为紫色，请保存并完整重启游戏一次。");
        }
    }

    private void selectionSettled() {
        ready = true;
        applyPending();
        if (!ready) return;
        try {
            loadWheel();
        } catch (Exception error) {
            Log.w(Entry.logTag, "Reading author wheel", error);
        }
        sync();
        debug.settled();
        if (debugRefresh) refreshDebug();
    }

    private void refreshDebug() {
        debugRefresh = !ready;
        if (ready && !closed && active != null)
            select(active, ModelActions.idle(game, active.family));
    }

    private void awaitReload(int ticket, String label) {
        if (closed || ticket != reloadTicket) return;
        int state = ResourceReload.status(ticket);
        if (state == ResourceReload.queued)
            game.getWindow().getDecorView().postDelayed(() -> awaitReload(ticket, label), 300);
        else {
            selectionSettled();
            if (state == ResourceReload.submitted)
                Log.i(Entry.logTag, "YSM host reloaded " + label);
            else message("已保存模型选择，保存退出并重进世界后生效");
        }
    }

    private void publish(ModelVariant choice, ModelActions.Selection action) throws Exception {
        PackViewSettings options = PackViewSettings.read(settings);
        File compiled = choice == null ? null : choice.compiled(game, compilerVersion);
        String revision =
                choice == null
                        ? "vanilla-v1"
                        : compilerVersion
                                + "/"
                                + choice.revision
                                + "/"
                                + compiled.getParentFile().getName()
                                + "/"
                                + compiled.getName()
                                + action.revisionSuffix()
                                + options.revision();
        List<File> roots = ResourcePackStore.storage(game);
        debug.selectModel(choice == null ? "" : choice.family);
        for (File root : roots)
            ResourcePackStore.select(
                    root,
                    revision,
                    compiled == null ? null : () -> new FileInputStream(compiled),
                    action,
                    options,
                    debug);
        File stage = ResourcePackStore.active(roots.get(0));
        ModelActions.stop();
        ActorFormState.select(game, stage, choice == null ? null : choice.family);
        ResourceReload.setActors(stage, choice != null);
        game.runOnUiThread(
                () -> {
                    if (!closed) motor.select(stage, settings, options.vehicles && choice != null);
                });
    }

    private void importFile(File source, String origin, Runnable cleanup) {
        ready = false;
        worker.execute(
                () -> {
                    try {
                        GameModelImporter.importSource(game, source, origin);
                        List<ModelVariant> updated = ModelLibraryIndex.load(game, bundled);
                        game.runOnUiThread(() -> onLibraryUpdated(updated));
                    } catch (Exception | LinkageError failure) {
                        error(failure);
                        game.runOnUiThread(
                                () -> {
                                    if (closed) return;
                                    ready = true;
                                    applyPending();
                                    sync();
                                });
                    } finally {
                        cleanup.run();
                    }
                });
    }

    /** 索引在后台重新生成，主线程一次接收快照。若当前材质有新修订，就走与手动选模相同的发布流程。 */
    private void onLibraryUpdated(List<ModelVariant> updated) {
        if (closed) return;
        choices = updated;
        ready = true;
        ModelVariant replacement = ModelLibraryIndex.replacementFor(active, choices);
        if (replacement != null) {
            if (replacement.id.equals(active.id) && replacement.revision.equals(active.revision)) {
                active = replacement;
            } else {
                select(replacement, ModelActions.idle(game, replacement.family));
            }
        }
        applyPending();
        sync();
        overlay.show("browser");
    }

    private void error(Throwable e) {
        Log.e(Entry.logTag, "YSM model selection", e);
        game.runOnUiThread(() -> message("YSM · " + e.getMessage()));
    }

    private void message(String s) {
        if (closed) return;
        notice = s;
        sync();
        int generation = ++statusGeneration;
        main.postDelayed(
                () -> {
                    if (!closed && statusGeneration == generation) {
                        notice = "";
                        sync();
                    }
                },
                5000);
    }
}
