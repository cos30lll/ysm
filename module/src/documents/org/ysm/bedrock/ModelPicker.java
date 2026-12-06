package org.ysm.bedrock;

import android.app.Activity;
import android.app.Fragment;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

/** The game receives only the file descriptor returned for the user-selected document. */
@SuppressWarnings("deprecation")
/** 接收用户通过系统选择器授权的文档或目录，交给模型导入与导出流程。 */
public final class ModelPicker extends Fragment {
    private static final int document = 413, folder = 414;
    private static final int saveRequest = 415;
    private static final int bridge = 416;
    private static final String host = "org.ysm.launcher";
    private static final String legacyDocuments = "org.ysm.bedrock.documents";
    private File output;
    private java.util.function.Consumer<String> saveFinished;

    interface Receiver {
        void importFile(File source, String identity, Runnable cleanup);
    }

    private Receiver receiver;
    private java.util.function.Consumer<String> nativeError;

    private static ModelPicker attach(Activity game) {
        ModelPicker picker =
                (ModelPicker) game.getFragmentManager().findFragmentByTag("ysm-document-picker");
        if (picker == null) {
            picker = new ModelPicker();
            game.getFragmentManager()
                    .beginTransaction()
                    .add(picker, "ysm-document-picker")
                    .commitNow();
        }
        return picker;
    }

    static void save(
            Activity game, File source, String mime, java.util.function.Consumer<String> finished) {
        ModelPicker picker = attach(game);
        picker.output = source;
        picker.saveFinished = finished;
        Intent intent =
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime)
                        .putExtra(Intent.EXTRA_TITLE, source.getName());
        android.os.ResultReceiver callback =
                new android.os.ResultReceiver(new android.os.Handler(game.getMainLooper())) {
                    @Override
                    protected void onReceiveResult(int code, android.os.Bundle data) {
                        if (code == Activity.RESULT_CANCELED) {
                            finished.accept("已取消另存");
                            return;
                        }
                        ParcelFileDescriptor descriptor =
                                data == null ? null : data.getParcelable("file");
                        if (code != Activity.RESULT_OK || descriptor == null) {
                            finished.accept(
                                    "另存失败 · "
                                            + (data == null
                                                    ? "未能打开目标文件"
                                                    : data.getString("error", "未能打开目标文件")));
                            return;
                        }
                        new Thread(
                                        () -> {
                                            String result;
                                            try (java.io.OutputStream out =
                                                    new ParcelFileDescriptor.AutoCloseOutputStream(
                                                            descriptor)) {
                                                Files.copy(source.toPath(), out);
                                                result = "已保存 " + source.getName();
                                            } catch (IOException e) {
                                                result = "另存失败 · " + e.getMessage();
                                            }
                                            String message = result;
                                            game.runOnUiThread(() -> finished.accept(message));
                                        },
                                        "YSM save selected document")
                                .start();
                    }
                };
        Intent companion =
                companion(callback)
                        .setAction(Intent.ACTION_CREATE_DOCUMENT)
                        .setType(mime)
                        .putExtra(Intent.EXTRA_TITLE, source.getName());
        if (!picker.startDocumentBridge(game, companion)) {
            try {
                picker.startActivityForResult(intent, saveRequest);
            } catch (ActivityNotFoundException unavailable) {
                finished.accept("请从 " + source.getParent() + " 取出文件");
            }
        }
    }

    static void open(
            Activity game,
            boolean folder,
            Receiver receiver,
            java.util.function.Consumer<String> nativeError) {
        ModelPicker picker = attach(game);
        picker.receiver = receiver;
        picker.nativeError = nativeError;
        Intent intent =
                new Intent(folder ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
        if (!folder) intent.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        android.os.ResultReceiver callback =
                new android.os.ResultReceiver(new android.os.Handler(game.getMainLooper())) {
                    @Override
                    protected void onReceiveResult(int code, android.os.Bundle data) {
                        if (code == Activity.RESULT_CANCELED) {
                            if (nativeError != null) nativeError.accept("已取消选择");
                            return;
                        }
                        if (code != Activity.RESULT_OK || data == null) {
                            picker.unreadable(
                                    game,
                                    folder,
                                    receiver,
                                    data == null ? "文件传输失败" : data.getString("error", "文件传输失败"));
                            return;
                        }
                        ParcelFileDescriptor fd = data.getParcelable("file");
                        if (fd == null) {
                            picker.unreadable(game, folder, receiver, "未收到文件");
                            return;
                        }
                        new Thread(
                                        () -> {
                                            File stage = null;
                                            try (InputStream stream =
                                                    new ParcelFileDescriptor.AutoCloseInputStream(
                                                            fd)) {
                                                stage =
                                                        Files.createTempDirectory(
                                                                        game.getCacheDir().toPath(),
                                                                        "ysm-document-")
                                                                .toFile();
                                                File source =
                                                        DocumentFiles.child(
                                                                stage, data.getString("name"));
                                                if (folder)
                                                    SystemDocumentActivity.unpack(stream, source);
                                                else
                                                    new DocumentFiles.CopyBudget()
                                                            .write(stream, source);
                                                File owned = stage;
                                                game.runOnUiThread(
                                                        () -> {
                                                            if (game.isDestroyed()
                                                                    || game.isFinishing())
                                                                DocumentFiles.remove(owned);
                                                            else
                                                                receiver.importFile(
                                                                        source,
                                                                        data.getString("uri"),
                                                                        () ->
                                                                                DocumentFiles
                                                                                        .remove(
                                                                                                owned));
                                                        });
                                            } catch (Exception e) {
                                                if (stage != null) DocumentFiles.remove(stage);
                                                game.runOnUiThread(
                                                        () ->
                                                                picker.unreadable(
                                                                        game,
                                                                        folder,
                                                                        receiver,
                                                                        e.toString()));
                                            }
                                        },
                                        "YSM receive selected document")
                                .start();
                    }
                };
        Intent companion = companion(callback).putExtra(SystemDocumentActivity.folderExtra, folder);
        if (!picker.startDocumentBridge(game, companion)) {
            try {
                picker.startActivityForResult(intent, folder ? ModelPicker.folder : document);
            } catch (ActivityNotFoundException unavailable) {
                if (nativeError != null) nativeError.accept("系统文件选择器不可用，可从游戏存储导入");
                else openGameStorage(game, folder, receiver);
            }
        }
    }

    private boolean startDocumentBridge(Activity game, Intent intent) {
        // The host package is visible to the guest's PackageManager. Its private activity runs
        // outside the guest and receives the SAF grant under the launcher's real Android UID.
        ComponentName hostActivity =
                new ComponentName(host, SystemDocumentActivity.class.getName());
        try {
            game.getPackageManager().getActivityInfo(hostActivity, 0);
            startActivityForResult(intent.setComponent(hostActivity), bridge);
            return true;
        } catch (PackageManager.NameNotFoundException
                | ActivityNotFoundException
                | SecurityException legacyHost) {
            // A separately installed 1.16/1.19 module can still use the original companion.
        }
        try {
            startActivityForResult(
                    intent.setClassName(legacyDocuments, SystemDocumentActivity.class.getName()),
                    bridge);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private static Intent companion(android.os.ResultReceiver callback) {
        // Pass the framework parcelable class across processes. The BlackBox
        // activity manager cannot load the module's anonymous callback subclass.
        android.os.Parcel parcel = android.os.Parcel.obtain();
        android.os.ResultReceiver remote;
        try {
            callback.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            remote = android.os.ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
        return new Intent().putExtra(SystemDocumentActivity.callbackExtra, remote);
    }

    private static void openGameStorage(Activity game, boolean folder, Receiver receiver) {
        new ModelFileChooser(
                        game,
                        folder,
                        file -> receiver.importFile(file, file.getAbsolutePath(), () -> {}))
                .open(ModelDiscovery.sharedInbox());
    }

    @Override
    public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == saveRequest) {
            File source = output;
            java.util.function.Consumer<String> finished = saveFinished;
            output = null;
            saveFinished = null;
            if (finished == null) return;
            if (result == Activity.RESULT_CANCELED) {
                finished.accept("已取消另存");
                return;
            }
            final Activity game = getActivity();
            if (source != null
                    && game != null
                    && result == Activity.RESULT_OK
                    && data != null
                    && data.getData() != null) {
                Uri target = data.getData();
                new Thread(
                                () -> {
                                    String resultText;
                                    try (java.io.OutputStream destination =
                                            game.getContentResolver()
                                                    .openOutputStream(target, "wt")) {
                                        if (destination == null) throw new IOException("无法打开目标文档");
                                        Files.copy(source.toPath(), destination);
                                        resultText = "已保存 " + source.getName();
                                    } catch (Exception error) {
                                        resultText = "写入失败 · " + error.getMessage();
                                    }
                                    final String message = resultText;
                                    game.runOnUiThread(() -> finished.accept(message));
                                },
                                "YSM save document")
                        .start();
            }
            return;
        }
        if (request != document && request != ModelPicker.folder) return;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) {
            if (nativeError != null) nativeError.accept("已取消选择");
            return;
        }
        final Activity activity = getActivity();
        final Receiver target = receiver;
        final Uri uri = data.getData();
        if (activity == null || target == null) return;
        new Thread(
                        () -> {
                            File stage = null;
                            try {
                                stage =
                                        Files.createTempDirectory(
                                                        activity.getCacheDir().toPath(),
                                                        "ysm-document-")
                                                .toFile();
                                File source;
                                ContentResolver resolver = activity.getContentResolver();
                                if (request == ModelPicker.folder) {
                                    Uri root =
                                            DocumentsContract.buildDocumentUriUsingTree(
                                                    uri, DocumentsContract.getTreeDocumentId(uri));
                                    source =
                                            DocumentFiles.child(
                                                    stage,
                                                    DocumentFiles.displayName(resolver, root));
                                    Files.createDirectory(source.toPath());
                                    DocumentFiles.copyTree(
                                            resolver,
                                            uri,
                                            DocumentsContract.getTreeDocumentId(uri),
                                            source);
                                } else {
                                    String name = DocumentFiles.displayName(resolver, uri);
                                    File copied = DocumentFiles.child(stage, name);
                                    DocumentFiles.copy(resolver, uri, copied);
                                    if (DocumentFiles.modelFilename(name)) {
                                        source = copied;
                                    } else {
                                        source =
                                                DocumentFiles.child(
                                                        stage,
                                                        name
                                                                + DocumentFiles.detectExtension(
                                                                        copied));
                                        Files.move(copied.toPath(), source.toPath());
                                    }
                                }
                                final File owned = stage;
                                activity.runOnUiThread(
                                        () -> {
                                            if (activity.isFinishing() || activity.isDestroyed())
                                                DocumentFiles.remove(owned);
                                            else
                                                target.importFile(
                                                        source,
                                                        uri.toString(),
                                                        () -> DocumentFiles.remove(owned));
                                        });
                            } catch (Exception e) {
                                if (stage != null) DocumentFiles.remove(stage);
                                android.util.Log.w(
                                        Entry.logTag, "Cannot read selected model document", e);
                                activity.runOnUiThread(
                                        () ->
                                                unreadable(
                                                        activity,
                                                        request == ModelPicker.folder,
                                                        target,
                                                        e.toString()));
                            }
                        },
                        "YSM document import")
                .start();
    }

    private void unreadable(Activity activity, boolean folder, Receiver target, String message) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        String detail = "系统文档无法读取 · " + message;
        activity.getSharedPreferences("YsmBedrockModels", Activity.MODE_PRIVATE)
                .edit()
                .putString("import_errors", detail)
                .apply();
        if (nativeError != null) {
            nativeError.accept(detail);
            return;
        }
        new android.app.AlertDialog.Builder(activity)
                .setTitle("所选文档无法读取")
                .setMessage(detail)
                .setPositiveButton("从游戏存储选择", (d, w) -> openGameStorage(activity, folder, target))
                .setNegativeButton("返回", null)
                .show();
    }
}
