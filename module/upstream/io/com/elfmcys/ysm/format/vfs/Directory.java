/* SPDX-License-Identifier: Apache-2.0
 * Port of YesSteveModel/YesSteveModel 3ec7068136f9a6a07d0eb227d69b20b8bcc00d85.
 * Android port: Java 8 syntax, owned bounded byte[] per read in place of YSM native buffers,
 * no Forge classes or nullability annotations. Source identity/NOFOLLOW checks are retained.
 */
package com.elfmcys.ysm.format.vfs;


import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.Channels;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public class Directory implements AutoCloseable {
    private final Path dir;
    private final Path root;
    private final Map<Path, DirectoryIdentity> directories;
    private boolean closed;

    public Directory(Path dir) {
        try {
            this.dir = dir.toRealPath();
            root = this.dir;
            directories = new HashMap<>();
            checkDirectory(root);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private Directory(Path dir, Path root, Map<Path, DirectoryIdentity> directories) {
        this.dir = dir;
        this.root = root;
        this.directories = directories;
    }

    public Directory directoryView(String path) {
        Path subDir = prependPath(path);
        if (subDir == null) {
            throw new IllegalArgumentException("Illegal sub path: " + path);
        }
        try {
            checkDirectory(subDir);
            return new Directory(subDir, root, directories);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private Path prependPath(String path) {
        checkOpen();
        if (path == null) {
            return this.dir;
        }
        Path newPath = this.dir.resolve(path).normalize();
        if (!newPath.startsWith(this.dir)) {
            return null;
        }
        return newPath;
    }

    public String[] listFiles(String path) {
        return list(path, false);
    }

    public String[] listDirectories(String path) {
        return list(path, true);
    }

    public boolean hasFile(String fileName) {
        Path file = prependPath(fileName);
        if (file == null) {
            return false;
        }
        try {
            checkDirectory(file.getParent());
            return fileAttributes(file) != null;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public byte[] getFile(String fileName) {
        Path file = prependPath(fileName);
        if (file == null) {
            return null;
        }
        try {
            checkDirectory(file.getParent());
            BasicFileAttributes before = fileAttributes(file);
            if (before == null) {
                return null;
            }
            try (ReadableByteChannel channel = openChannel(file)) {
                long size = before.size();
                if (size > 32L * 1024 * 1024) {
                    throw new IllegalArgumentException("File is too large: " + file);
                }
                ByteBuffer buffer = ByteBuffer.allocate((int)size);
                readFully(channel, buffer, file);
                checkDirectory(file.getParent());
                BasicFileAttributes after = fileAttributes(file);
                if (after == null || !sameFile(before, after)
                    || channel instanceof SeekableByteChannel && ((SeekableByteChannel)channel).size() != size) {
                    throw new IOException("File changed while reading: " + file);
                }
                return buffer.array();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ReadableByteChannel openChannel(Path file) throws IOException {
        if (file.getFileSystem().equals(FileSystems.getDefault())) {
            return Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        }
        // Forge's read-only resource provider exposes streams but does not implement byte channels.
        return Channels.newChannel(Files.newInputStream(file));
    }

    public void close() {
        if (!closed) {
            closed = true;
        }
    }

    private String[] list(String path, boolean directories) {
        Path target = prependPath(path);
        if (target == null) {
            throw new IllegalArgumentException("Illegal sub path: " + path);
        }
        try {
            if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                checkDirectory(target.getParent());
                return new String[0];
            }
            checkDirectory(target);
            ArrayList<String> result = new ArrayList<String>();
            try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(target)) {
                for (Path child : stream) {
                    BasicFileAttributes attributes = attributes(child);
                    if (!attributes.isDirectory() && !attributes.isRegularFile()) {
                        throw new IOException("Unsupported raw source entry: " + child);
                    }
                    if (attributes.isDirectory() == directories) {
                        result.add(child.getFileName().toString());
                    }
                }
            }
            checkDirectory(target);
            result.sort(Comparator.naturalOrder());
            return result.toArray(new String[0]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void checkOpen() {
        if (closed) {
            throw new IllegalStateException("Directory has been closed");
        }
    }

    private static void readFully(ReadableByteChannel channel, ByteBuffer dst, Path file) throws IOException {
        while (dst.hasRemaining()) {
            checkInterrupted();
            if (channel.read(dst) < 0) {
                throw new EOFException("File changed while reading: " + file);
            }
        }
    }

    private void checkDirectory(Path directory) throws IOException {
        Path current = root;
        checkDirectoryIdentity(current);
        for (Path segment : root.relativize(directory)) {
            if (!segment.toString().isEmpty()) {
                current = current.resolve(segment);
                checkDirectoryIdentity(current);
            }
        }
    }

    private void checkDirectoryIdentity(Path directory) throws IOException {
        BasicFileAttributes attributes = attributes(directory);
        if (!attributes.isDirectory()) {
            throw new IOException("Raw source directory was replaced: " + directory);
        }
        DirectoryIdentity identity = new DirectoryIdentity(attributes.fileKey(), attributes.creationTime());
        DirectoryIdentity previous = directories.putIfAbsent(directory, identity);
        if (previous != null && !previous.equals(identity)) {
            throw new IOException("Raw source directory changed while reading: " + directory);
        }
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        checkInterrupted();
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther()
            || path.getFileSystem().equals(FileSystems.getDefault()) && !path.toRealPath().equals(path)) {
            throw new IOException("Links and special entries are forbidden inside raw sources: " + path);
        }
        return attributes;
    }

    private static BasicFileAttributes fileAttributes(Path path) throws IOException {
        try {
            BasicFileAttributes attributes = attributes(path);
            return attributes.isRegularFile() ? attributes : null;
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    private static boolean sameFile(BasicFileAttributes before, BasicFileAttributes after) {
        return Objects.equals(before.fileKey(), after.fileKey()) && before.size() == after.size()
            && before.lastModifiedTime().equals(after.lastModifiedTime())
            && before.creationTime().equals(after.creationTime());
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Raw source capture cancelled");
        }
    }

    private static final class DirectoryIdentity {
        final Object fileKey;
        final java.nio.file.attribute.FileTime creationTime;
        DirectoryIdentity(Object fileKey, java.nio.file.attribute.FileTime creationTime) {
            this.fileKey = fileKey;
            this.creationTime = creationTime;
        }
        @Override public boolean equals(Object value) {
            if (!(value instanceof DirectoryIdentity)) return false;
            DirectoryIdentity other = (DirectoryIdentity)value;
            return Objects.equals(fileKey, other.fileKey) && creationTime.equals(other.creationTime);
        }
        @Override public int hashCode() { return Objects.hash(fileKey, creationTime); }
    }
}
