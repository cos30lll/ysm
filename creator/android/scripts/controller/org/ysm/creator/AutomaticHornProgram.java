package org.ysm.creator;

import dev.semaweave.program.ProgramNode;
import java.util.List;

/** 识别作者并行控制器中的周期音效，保留条件、随机区间和声音标识。 */
public final class AutomaticHornProgram {
    private static final ControllerBranch.Template MOVEMENT =
            new ControllerBranch.Template("SHd6uc0lhqEfocxYxYRkBBfELKTOaOifLV7Vscwrq4Q=");
    private static final ControllerBranch.Template HORN_GATE =
            new ControllerBranch.Template("JvQawRczqNRTjs00Ub/MVWrRR1rVwUSGyCEAWMbg0yQ=", 105, 0, 138, 0, 19, 21, 0);

    public static String[] read(String source, String path) throws Exception {
        var tree = AuthorProgramSyntax.functionRoots(source, path);
        for (var root : tree) {
            if (!(root instanceof ProgramNode.Conditional move) || !MOVEMENT.matches(List.of(move.condition()))
                    || !(move.ifFalse() instanceof ProgramNode.Unset)
                    || !(move.ifTrue() instanceof ProgramNode.Block body))
                continue;
            for (var node : body.children()) {
                if (!(node instanceof ProgramNode.Conditional gate)
                        || !(gate.ifTrue() instanceof ProgramNode.Block block) || block.children().size() != 1
                        || !(block.children().get(0) instanceof ProgramNode.Conditional interval))
                    continue;
                // 进入候选分支后继续核对全部语句，确保不会丢弃未识别的作者逻辑。
                if (!(interval.condition() instanceof ProgramNode.Binary range)
                        || !(range.left() instanceof ProgramNode.Symbol clock) || clock.arguments().size() != 2
                        || !(interval.ifFalse() instanceof ProgramNode.Block high) || high.children().size() != 3)
                    continue;
                var edge = condition(high.children().get(1));
                var updates = children(edge.ifTrue(), 2);
                if (!(updates.get(0) instanceof ProgramNode.Assignment counter)
                        || !(counter.value() instanceof ProgramNode.Binary sum)
                        || !(sum.right() instanceof ProgramNode.Symbol random) || random.arguments().size() != 2)
                    continue;
                var trigger = condition(updates.get(1));
                if (!(trigger.condition() instanceof ProgramNode.Binary limit))
                    continue;
                var effects = children(trigger.ifTrue(), 2);
                if (!(effects.get(0) instanceof ProgramNode.Symbol sound) || sound.arguments().size() != 2)
                    continue;
                String id = literal(sound.arguments().get(0)), asset = literal(sound.arguments().get(1));
                float period = number(clock.arguments().get(1)), split = number(range.right()),
                      threshold = number(limit.right());
                float low = number(random.arguments().get(0)), upper = number(random.arguments().get(1));
                if (!(period > 0 && split >= 0 && split < period && low >= 0 && upper >= low && threshold > 0)
                        || low != Math.rint(low) || upper != Math.rint(upper))
                    throw unsupported();
                if (!HORN_GATE.matches(List.of(gate), clock.arguments().get(1), range.right(),
                        random.arguments().get(0), random.arguments().get(1), limit.right(),
                        sound.arguments().get(0), sound.arguments().get(1)))
                    throw unsupported();
                return new String[] {id, asset, Float.toString(period), Float.toString(split),
                        Integer.toString((int) low), Integer.toString((int) upper), Float.toString(threshold)};
            }
        }
        throw unsupported();
    }

    private static ProgramNode.Conditional condition(ProgramNode node) {
        if (node instanceof ProgramNode.Conditional c)
            return c;
        throw unsupported();
    }
    private static List<ProgramNode> children(ProgramNode node, int expected) {
        if (node instanceof ProgramNode.Block b && b.children().size() == expected)
            return b.children();
        throw unsupported();
    }
    private static float number(ProgramNode node) {
        if (node instanceof ProgramNode.F32 f && Float.isFinite(f.value()))
            return f.value();
        throw unsupported();
    }
    private static String literal(ProgramNode node) {
        if (node instanceof ProgramNode.StringLiteral s && s.value().matches("[a-zA-Z0-9_-]+"))
            return s.value();
        throw unsupported();
    }
    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("未识别定时音效触发条件");
    }
}
