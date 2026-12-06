package org.ysm.bedrock;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.ResultReceiver;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** 在模组正常 Android 进程中接收系统文档授权，将文档交给请求方。 */
public final class SystemDocumentActivity extends Activity {
    static final String callbackExtra = "callback", folderExtra = "folder";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String caller = getCallingPackage();
        if (!("top.niunaijun.blackboxa64".equals(caller)
                        || "org.ysm.launcher".equals(caller)
                        || "com.mojang.minecraftpe".equals(caller))
                || getIntent().getParcelableExtra(callbackExtra) == null) {
            finish();
            return;
        }
        if (state != null) return;
        boolean folder = getIntent().getBooleanExtra(folderExtra, false);
        boolean save = Intent.ACTION_CREATE_DOCUMENT.equals(getIntent().getAction());
        Intent pick =
                new Intent(
                        save
                                ? Intent.ACTION_CREATE_DOCUMENT
                                : folder
                                        ? Intent.ACTION_OPEN_DOCUMENT_TREE
                                        : Intent.ACTION_OPEN_DOCUMENT);
        if (save)
            pick.addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(getIntent().getType())
                    .putExtra(Intent.EXTRA_TITLE, getIntent().getStringExtra(Intent.EXTRA_TITLE));
        else if (!folder) pick.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(pick, 1);
        } catch (android.content.ActivityNotFoundException unavailable) {
            report(unavailable.toString());
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 1) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            ResultReceiver callback = getIntent().getParcelableExtra(callbackExtra);
            if (callback != null) callback.send(RESULT_CANCELED, Bundle.EMPTY);
            finish();
            return;
        }
        Uri document = data.getData();
        new Thread(
                        () -> {
                            File temp = null;
                            try {
                                ResultReceiver callback =
                                        getIntent().getParcelableExtra(callbackExtra);
                                if (Intent.ACTION_CREATE_DOCUMENT.equals(getIntent().getAction())) {
                                    try (ParcelFileDescriptor fd =
                                            getContentResolver()
                                                    .openFileDescriptor(document, "wt")) {
                                        if (fd == null) throw new IOException("系统文档未提供可写文件");
                                        Bundle target = new Bundle();
                                        target.putParcelable("file", fd);
                                        callback.send(RESULT_OK, target);
                                    }
                                    return;
                                }
                                temp =
                                        Files.createTempDirectory(
                                                        getCacheDir().toPath(), "selected-")
                                                .toFile();
                                boolean folder = getIntent().getBooleanExtra(folderExtra, false);
                                ContentResolver resolver = getContentResolver();
                                File spool = new File(temp, "selected.bin");
                                Uri root =
                                        folder
                                                ? DocumentsContract.buildDocumentUriUsingTree(
                                                        document,
                                                        DocumentsContract.getTreeDocumentId(
                                                                document))
                                                : document;
                                String name = DocumentFiles.displayName(resolver, root);
                                if (folder) {
                                    File tree = new File(temp, "tree");
                                    Files.createDirectory(tree.toPath());
                                    DocumentFiles.copyTree(
                                            resolver,
                                            document,
                                            DocumentsContract.getTreeDocumentId(document),
                                            tree);
                                    try (ZipOutputStream zip =
                                            new ZipOutputStream(new FileOutputStream(spool))) {
                                        pack(tree, "", zip);
                                    }
                                } else {
                                    DocumentFiles.copy(resolver, document, spool);
                                    if (!DocumentFiles.modelFilename(name))
                                        name += DocumentFiles.detectExtension(spool);
                                }
                                try (ParcelFileDescriptor descriptor =
                                        ParcelFileDescriptor.open(
                                                spool, ParcelFileDescriptor.MODE_READ_ONLY)) {
                                    Bundle delivery = new Bundle();
                                    delivery.putParcelable("file", descriptor);
                                    delivery.putString("name", name);
                                    delivery.putString("uri", document.toString());
                                    callback.send(RESULT_OK, delivery);
                                }
                            } catch (Exception error) {
                                report(error.toString());
                            } finally {
                                if (temp != null) DocumentFiles.remove(temp);
                                runOnUiThread(this::finish);
                            }
                        },
                        "YSM selected document")
                .start();
    }

    private void report(String message) {
        Bundle failure = new Bundle();
        failure.putString("error", message);
        ResultReceiver callback = getIntent().getParcelableExtra(callbackExtra);
        if (callback != null) callback.send(RESULT_FIRST_USER, failure);
    }

    private static void pack(File directory, String prefix, ZipOutputStream zip)
            throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("无法读取已选目录");
        for (File child : children) {
            String path = prefix + child.getName();
            if (child.isDirectory()) pack(child, path + "/", zip);
            else {
                zip.putNextEntry(new ZipEntry(path));
                Files.copy(child.toPath(), zip);
                zip.closeEntry();
            }
        }
    }

    static void unpack(InputStream input, File root) throws IOException {
        Files.createDirectory(root.toPath());
        try (ZipInputStream zip = new ZipInputStream(input)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int count = 0;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String path = entry.getName();
                File target = root;
                for (String part : path.split("/", -1)) target = DocumentFiles.child(target, part);
                if (++count > 4096) throw new IOException("作者目录超过 4096 个文件");
                Files.createDirectories(target.getParentFile().toPath());
                try (java.io.OutputStream out =
                        Files.newOutputStream(
                                target.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW)) {
                    for (int n; (n = zip.read(buffer)) != -1; ) {
                        if ((total += n) > 128L * 1024 * 1024)
                            throw new IOException("作者目录超过 128 MiB");
                        out.write(buffer, 0, n);
                    }
                }
            }
        }
    }
}
