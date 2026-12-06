import dev.semaweave.program.EncodedProgram;
import dev.semaweave.program.PortableProgramCodec;
import dev.semaweave.program.PortableProgramCodecs;
import dev.semaweave.program.PortablePrograms;
import dev.semaweave.program.ProgramNode;
import java.util.Arrays;
import java.util.Base64;

/** Runs with the original codec on a desktop JVM or a D8-compiled Android ART test process. */
public class PortableCodecProbe {
    public static void main(String[] args) throws Exception {
        PortableProgramCodec codec = PortableProgramCodecs.v1();
        ProgramNode.Symbol time = new ProgramNode.Symbol(
                new ProgramNode.SymbolRef(ProgramNode.SymbolDomain.EXTERNAL, "query:anim_time"),
                ProgramNode.AccessForm.READ, Arrays.asList());
        ProgramNode.Binary angle = new ProgramNode.Binary(ProgramNode.BinaryOperator.MUL, ProgramNode.F32.of(90), time);
        ProgramNode.Math sine = new ProgramNode.Math(ProgramNode.MathOperator.SIN_DEGREES, Arrays.asList(angle));
        EncodedProgram encoded = codec.encode(PortablePrograms.ofRoots(Arrays.asList(sine)));
        String wire = Base64.getEncoder().encodeToString(encoded.payload().toByteArray());
        if (encoded.formatId() != 1 || !wire.equals("ARINAQkLAQAAtEIFAw9xdWVyeTphbmltX3RpbWUA")) {
            throw new AssertionError("Unexpected official wire vector");
        }
        if (!codec.decode(encoded).roots().get(0).equals(sine)) throw new AssertionError("Expression tree changed");
        System.out.println("OFFICIAL_CODEC_ROUNDTRIP " + wire);
    }
}

