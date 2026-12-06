package org.ysm.creator;

import dev.semaweave.program.ProgramNode;
import java.util.List;

/** 同时匹配车轮、鸣笛和同步接收函数，确保它们属于同一控制逻辑。 */
public final class CarHornProgram {
    private static final ControllerBranch.Template VISIBILITY =
            new ControllerBranch.Template("/6T+UMZ5VSNCUxxJ7uCZ4f7aj/uI2G9I6zO8I6U9vCs=");
    private static final ControllerBranch.Template KEY =
            new ControllerBranch.Template("nzy/oszEnaClEipTWrdDDNWZyNrKxqB23+lHlw8bbpk=");
    private static final ControllerBranch.Template SOUND =
            new ControllerBranch.Template("vNeVUi6Csxn1RjLK1K5KjT3UGaVDAavqJM8DFYL9E2Q=", 112, 0, 19, 21);
    private static final ControllerBranch.Template SUBSCRIBER =
            new ControllerBranch.Template("g/ddfcK4HOK8Db53+7F01/vplRYvNcRMTs9cgcjao8w=");

    public static String[] read(String source, String path, String receiver, String receiverPath)
            throws Exception {
        var program = AuthorProgramSyntax.functionRoots(source, path);
        String[] wheel = ControllerBranch.distanceWheel(source, path),
                 cue = AutomaticHornProgram.read(source, path);
        if (program.size() != 4 || !wheel[0].equals("variable.show_car")
                || !(program.get(1) instanceof ProgramNode.Conditional moving)
                || !(moving.ifTrue() instanceof ProgramNode.Block body) || body.children().size() != 3)
            throw unsupported();

        var edge = program.get(3);
        if (!VISIBILITY.matches(List.of(program.get(0))) || !KEY.matches(List.of(program.get(2)))
                || !(edge instanceof ProgramNode.Conditional changed)
                || !(changed.ifTrue() instanceof ProgramNode.Block block) || block.children().size() != 2
                || !(block.children().get(0) instanceof ProgramNode.Conditional down)
                || !(down.ifTrue() instanceof ProgramNode.Block effects) || effects.children().size() != 2
                || !(effects.children().get(0) instanceof ProgramNode.Symbol play) || play.arguments().size() != 2)
            throw unsupported();
        String id = literal(play.arguments().get(0)), asset = literal(play.arguments().get(1));
        var manualId = play.arguments().get(0);
        var autoId = new ProgramNode.StringLiteral(cue[0]);
        if (!SOUND.matches(List.of(edge), manualId, play.arguments().get(1), autoId, manualId)
                || !SUBSCRIBER.matches(AuthorProgramSyntax.functionRoots(receiver, receiverPath)))
            throw unsupported();
        return new String[] {cue[0], cue[1], cue[2], cue[3], cue[4], cue[5], cue[6], id, asset};
    }

    private static String literal(ProgramNode node) {
        if (node instanceof ProgramNode.StringLiteral s && s.value().matches("[a-zA-Z0-9_-]+"))
            return s.value();
        throw unsupported();
    }
    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("未识别车辆鸣笛及其同步接收脚本");
    }
}
