import com.elfmcys.ysm.natives.NativeRuntime;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import org.apache.logging.log4j.Level;

import org.ysm.creator.MxcPublication;

/** Windows 命令行入口。源目录、目标路径和临时目录在这里解析，编译与发布交给共用实现。 */
public final class SourceToMxc {
    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("Expected native library, source directory, preview path or -, output MXC");
        }
        Path source = Path.of(args[1]).toRealPath();
        Path output = Path.of(args[3]).toAbsolutePath().normalize();
        if (!Files.isDirectory(source)) throw new IOException("Source must be an author directory");
        if (!output.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mxc")) {
            throw new IOException("Output filename must end with .mxc");
        }
        // 先解析现有祖先的真实路径，再补上尚未创建的末级目录，避免通过 Windows 目录联接写回作者源。
        Path ancestor = output.getParent();
        while (!Files.exists(ancestor)) ancestor = ancestor.getParent();
        output = ancestor.toRealPath().resolve(ancestor.relativize(output));
        if (output.startsWith(source) || Files.exists(output)) {
            throw new IOException("Choose a new output outside the source directory");
        }
        Files.createDirectories(output.getParent());
        NativeRuntime.load(Path.of(args[0]).toRealPath().toString());
        NativeRuntime.initialize(NativeRuntime.JavaConfig.fromLog4j(Level.INFO));

        Path work = Files.createTempDirectory(output.getParent(), ".ysm-author-");
        try {
            String identity = MxcPublication.publish(source, work, "local-author", work.resolve("verified.mxc"),
                    output, () -> readPreview(args[2]));
            System.out.println(identity + " -> " + output);
        } finally {
            try (var paths = Files.walk(work)) {
                for (Path child : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(child);
            }
        }
    }

    private static byte[] readPreview(String supplied) throws IOException {
        if (supplied.equals("-")) {
            throw new IOException("作者清单没有内置缩略图。请在游戏创作者工具中生成当前模型预览图，再传入 -Preview 指定该图。");
        }
        return Files.readAllBytes(Path.of(supplied));
    }
}
