package org.ysm.bedrock;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** 处理系统文档读写与临时目录，统一校验源文件引用和目标目录边界。 */
final class DocumentFiles {
    static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor row =
                resolver.query(
                        uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row != null
                    && row.moveToFirst()
                    && row.getString(0) != null
                    && !row.getString(0).isEmpty()) return row.getString(0);
        } catch (RuntimeException unavailableMetadata) {
            android.util.Log.d("YsmBedrock", "Document provider omitted its display name");
        }
        String id = uri.getLastPathSegment();
        if (id == null) return "model";
        String leaf = id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
        return leaf.isEmpty() || leaf.equals(".") || leaf.equals("..") || leaf.contains("\\")
                ? "model"
                : leaf;
    }

    static boolean modelFilename(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".ysm")
                || lower.endsWith(".mxc")
                || lower.endsWith(".7z")
                || lower.endsWith(".zip");
    }

    static String detectExtension(File copy) throws IOException {
        byte[] header = new byte[10];
        try (DataInputStream bytes = new DataInputStream(Files.newInputStream(copy.toPath()))) {
            bytes.readFully(header);
        } catch (EOFException truncated) {
            throw new IOException("模型文件过短", truncated);
        }
        if (header[0] == 'P' && header[1] == 'K' && header[2] == 3 && header[3] == 4) return ".zip";
        if (header[0] == '7'
                && header[1] == 'z'
                && header[2] == (byte) 0xbc
                && header[3] == (byte) 0xaf
                && header[4] == 0x27
                && header[5] == 0x1c) return ".7z";
        if (header[0] == 'Y' && header[1] == 'S' && header[2] == 'G' && header[3] == 'P')
            return ".ysm";
        if (header[0] == (byte) 0xef
                && header[1] == (byte) 0xbb
                && header[2] == (byte) 0xbf
                && header[3] == 'Y'
                && header[4] == 'S'
                && header[5] == 'G'
                && header[6] == 'P') {
            if (header[7] == '2' && header[8] == '\n' && header[9] == '\n') return ".mxc";
            if (header[7] == '\r' && header[8] == '\n') return ".ysm";
        }
        throw new IOException("所选文档不含受支持的模型文件头");
    }

    static File child(File parent, String name) throws IOException {
        if (name == null
                || name.isEmpty()
                || name.equals(".")
                || name.equals("..")
                || name.contains("/")
                || name.contains("\\")) throw new IOException("无效的文档名称");
        return new File(parent, name);
    }

    static void copy(ContentResolver resolver, Uri uri, File destination) throws IOException {
        copy(resolver, uri, destination, new CopyBudget());
    }

    static final class CopyBudget {
        long bytes;
        int entries;
        final Set<String> visited = new HashSet<>();

        void write(InputStream input, File destination) throws IOException {
            byte[] buffer = new byte[8192];
            try (java.io.OutputStream out =
                    Files.newOutputStream(
                            destination.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW)) {
                for (int n; (n = input.read(buffer)) != -1; ) {
                    if ((bytes += n) > 128L * 1024 * 1024) throw new IOException("所选文件超过 128 MiB");
                    out.write(buffer, 0, n);
                }
            }
        }
    }

    private static void copy(ContentResolver resolver, Uri uri, File destination, CopyBudget budget)
            throws IOException {
        InputStream stream;
        try {
            stream = resolver.openInputStream(uri);
        } catch (IOException | SecurityException unavailable) {
            stream = null;
        }
        if (stream == null) {
            ParcelFileDescriptor fd = resolver.openFileDescriptor(uri, "r");
            if (fd == null) throw new IOException("系统文档未向游戏授予读取权限");
            stream = new ParcelFileDescriptor.AutoCloseInputStream(fd);
        }
        try (InputStream in = stream) {
            budget.write(in, destination);
        }
    }

    static void copyTree(ContentResolver resolver, Uri tree, String id, File parent)
            throws IOException {
        copyTree(resolver, tree, id, parent, new CopyBudget(), 0);
    }

    private static void copyTree(
            ContentResolver resolver,
            Uri tree,
            String id,
            File parent,
            CopyBudget budget,
            int depth)
            throws IOException {
        if (depth > 32 || !budget.visited.add(id)) throw new IOException("模型目录过深或存在循环");
        String[] columns = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            OpenableColumns.DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        try (Cursor rows = resolver.query(children, columns, null, null, null)) {
            if (rows == null) throw new IOException("无法读取模型目录");
            while (rows.moveToNext()) {
                if (++budget.entries > 4096) throw new IOException("作者目录超过 4096 项");
                String item = rows.getString(0);
                File target = child(parent, rows.getString(1));
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(rows.getString(2))) {
                    Files.createDirectory(target.toPath());
                    copyTree(resolver, tree, item, target, budget, depth + 1);
                } else
                    copy(
                            resolver,
                            DocumentsContract.buildDocumentUriUsingTree(tree, item),
                            target,
                            budget);
            }
        }
    }

    static void remove(File owned) {
        File[] children = owned.listFiles();
        if (children != null) for (File child : children) remove(child);
        if (!owned.delete() && owned.exists())
            android.util.Log.w("YsmBedrock", "Temporary document remains: " + owned.getName());
    }
}
