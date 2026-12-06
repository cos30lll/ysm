import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

/** Adapts newer JDK calls in the pinned author and expression bytecode before D8. */
public final class AndroidJdkCalls {
    private static final String SHIM = "org/ysm/creator/AndroidJdk";
    private static final Remapper HEX = new SimpleRemapper("java/util/HexFormat", SHIM + "$Hex");

    public static void main(String[] args) throws IOException {
        for (int i = 0; i < args.length; i += 2) {
            try (var in = new ZipInputStream(Files.newInputStream(Path.of(args[i])));
                 var out = new ZipOutputStream(Files.newOutputStream(Path.of(args[i + 1])))) {
                for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                    out.putNextEntry(new ZipEntry(entry.getName()));
                    if (entry.getName().endsWith(".class")) out.write(adapt(in.readAllBytes()));
                    else in.transferTo(out);
                    out.closeEntry();
                }
            }
        }
    }

    private static byte[] adapt(byte[] data) {
        ClassReader reader = new ClassReader(data);
        ClassWriter writer = new ClassWriter(0);
        ClassRemapper calls = new ClassRemapper(writer, HEX) {
            @Override protected MethodVisitor createMethodRemapper(MethodVisitor next) {
                return new MethodRemapper(next, HEX) {
                    @Override public void visitMethodInsn(int op, String owner, String method, String desc, boolean itf) {
                        if (owner.equals("java/lang/ref/Reference") && method.equals("reachabilityFence")
                                && desc.equals("(Ljava/lang/Object;)V")) {
                            super.visitMethodInsn(op, SHIM, method, desc, false);
                        } else if (owner.equals("java/util/Arrays") && method.equals("compareUnsigned")
                                && desc.equals("([B[B)I")) {
                            super.visitMethodInsn(op, SHIM, method, desc, false);
                        } else if (owner.equals("java/nio/file/Path") && method.equals("of")) {
                            super.visitMethodInsn(op, "java/nio/file/Paths", "get", desc, false);
                        } else {
                            super.visitMethodInsn(op, owner, method, desc, itf);
                        }
                    }
                };
            }
        };
        reader.accept(calls, 0);
        return writer.toByteArray();
    }
}
