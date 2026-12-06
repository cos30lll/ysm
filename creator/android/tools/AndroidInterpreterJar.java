import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import jdk.internal.org.objectweb.asm.*;

/** Build-time adapter for the Java 17 registry's JPMS check on Android's class path. */
public final class AndroidInterpreterJar {
    public static void main(String[] args) throws IOException {
        String target = "dev/semaweave/registry/ExpressionRegistry$Builder.class";
        boolean replaced = false;
        try (var in = new ZipInputStream(Files.newInputStream(Path.of(args[0])));
             var out = new ZipOutputStream(Files.newOutputStream(Path.of(args[1])))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                out.putNextEntry(new ZipEntry(entry.getName()));
                if (entry.getName().equals(target)) {
                    var reader = new ClassReader(in.readAllBytes());
                    var writer = new ClassWriter(reader, 0);
                    boolean[] found = {false};
                    reader.accept(new ClassVisitor(Opcodes.ASM8, writer) {
                        public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                            MethodVisitor method = super.visitMethod(access, name, desc, signature, exceptions);
                            if (!name.equals("requirePublicAndExported") || !desc.equals("(Ljava/lang/Class;)V")) return method;
                            method.visitCode();
                            method.visitVarInsn(Opcodes.ALOAD, 0);
                            method.visitMethodInsn(Opcodes.INVOKESTATIC, "org/ysm/creator/AndroidClassVisibility", "requirePublic", desc, false);
                            method.visitInsn(Opcodes.RETURN);
                            method.visitMaxs(1,1);
                            method.visitEnd();
                            found[0] = true;
                            return null;
                        }
                    }, 0);
                    out.write(writer.toByteArray());
                    replaced = found[0];
                } else in.transferTo(out);
                out.closeEntry();
            }
        }
        if (!replaced) throw new IOException("Expected SemaWeave registry visibility check");
    }
}
