import java.io.IOException;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.nio.file.Files;
import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassVisitor;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.MethodVisitor;
import jdk.internal.org.objectweb.asm.Opcodes;

/** Retarget the pinned fork's single Java 13 ByteBuffer.get call for Android 12. */
public final class AdaptQuickBuffers {
    public static void main(String[] args) throws IOException {
        int[] replacements = {0};
        try (JarFile source = new JarFile(args[0]);
             JarOutputStream output = new JarOutputStream(Files.newOutputStream(Path.of(args[1])))) {
            for (var entries = source.entries(); entries.hasMoreElements();) {
                var entry = entries.nextElement();
                try (var in = source.getInputStream(entry)) {
                    var bytes = in.readAllBytes();
                    if (entry.getName().equals("us/hebi/quickbuf/ArraySink.class")) {
                        var reader = new ClassReader(bytes);
                        var writer = new ClassWriter(reader, 0);
                        reader.accept(new ClassVisitor(Opcodes.ASM8, writer) {
                            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                                     String signature, String[] exceptions) {
                                return new MethodVisitor(Opcodes.ASM8, super.visitMethod(access, name, descriptor,
                                                                                        signature, exceptions)) {
                                    @Override public void visitMethodInsn(int opcode, String owner, String method,
                                                                          String desc, boolean isInterface) {
                                        if (opcode == Opcodes.INVOKEVIRTUAL && owner.equals("java/nio/ByteBuffer")
                                                && method.equals("get") && desc.equals("(I[BII)Ljava/nio/ByteBuffer;")) {
                                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "org/ysm/creator/AndroidBuffers",
                                                    "get", "(Ljava/nio/ByteBuffer;I[BII)Ljava/nio/ByteBuffer;", false);
                                            replacements[0]++;
                                        } else super.visitMethodInsn(opcode, owner, method, desc, isInterface);
                                    }
                                };
                            }
                        }, 0);
                        bytes = writer.toByteArray();
                    }
                    output.putNextEntry(new JarEntry(entry.getName()));
                    output.write(bytes);
                    output.closeEntry();
                }
            }
        }
        if (replacements[0] != 1) throw new IOException("Unexpected QuickBuffers ABI");
    }
}
