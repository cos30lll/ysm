package org.ysm.creator;

import dev.semaweave.program.ProgramNode;
import java.util.List;

/** 解析作者倒计时和整数随机选择，输出两种单次播放请求。 */
final class CountdownController {
    static String[] compile(String source, String path) throws Exception {
        var roots = AuthorProgramSyntax.functionRoots(source, path);
        if (roots.size() != 1 || !(roots.get(0) instanceof ProgramNode.Conditional counted))
            throw unsupported();
        var positive = binary(counted.condition(), ProgramNode.BinaryOperator.GT);
        String counter = variable(positive.left());
        if (integer(positive.right()) != 0)
            throw unsupported();
        var step = block(counted.ifTrue(), 2);
        var subtract = binary(write(step.get(0), counter), ProgramNode.BinaryOperator.SUB);
        if (!counter.equals(variable(subtract.left())) || integer(subtract.right()) != 1)
            throw unsupported();
        result(step.get(1), "ctrl:state_continue");
        var choose = block(counted.ifFalse(), 4);
        var refresh = guard(choose.get(0));
        symbol(refresh.condition(), "query:all_animations_finished", ProgramNode.AccessForm.READ, 0);
        var draws = block(refresh.ifTrue(), 2);
        var branch = guard(choose.get(1));
        String selector = variable(branch.condition());
        if (counter.equals(selector))
            throw unsupported();
        var interval = random(write(draws.get(0), counter));
        var selection = random(write(draws.get(1), selector));
        var yes = block(branch.ifTrue(), 2);
        String yesClip = request(yes.get(0), yes.get(1)), noClip = request(choose.get(2), choose.get(3));
        if (interval[0] < 1 || yesClip.equals(noClip))
            throw unsupported();
        return new String[] {"variable." + counter, "variable." + selector, Integer.toString(interval[0]),
                Integer.toString(interval[1]), Integer.toString(selection[0]), Integer.toString(selection[1]),
                noClip, yesClip};
    }

    private static String request(ProgramNode call, ProgramNode end) {
        result(end, "ctrl:state_stop");
        var args = symbol(call, "ctrl:set_animation", ProgramNode.AccessForm.INVOKE, 1);
        if (args.get(0) instanceof ProgramNode.StringLiteral value && !value.value().isEmpty())
            return value.value();
        throw unsupported();
    }

    private static void result(ProgramNode node, String name) {
        if (!(node instanceof ProgramNode.Control c) || c.operator() != ProgramNode.ControlOperator.RETURN)
            throw unsupported();
        symbol(c.value().orElse(null), name, ProgramNode.AccessForm.READ, 0);
    }

    private static ProgramNode.Conditional guard(ProgramNode node) {
        if (node instanceof ProgramNode.Conditional c && c.ifFalse() instanceof ProgramNode.Unset)
            return c;
        throw unsupported();
    }

    private static List<ProgramNode> block(ProgramNode node, int count) {
        if (node instanceof ProgramNode.Block b && b.children().size() == count)
            return b.children();
        throw unsupported();
    }

    private static String variable(ProgramNode node) {
        if (node instanceof ProgramNode.Symbol s && s.ref().domain() == ProgramNode.SymbolDomain.INSTANCE
                && s.accessForm() == ProgramNode.AccessForm.READ && s.arguments().isEmpty()
                && s.ref().name().matches("[a-z_][a-z_0-9]*") && !s.ref().name().startsWith("ysm_"))
            return s.ref().name();
        throw unsupported();
    }

    private static ProgramNode write(ProgramNode node, String name) {
        if (node instanceof ProgramNode.Assignment a && name.equals(variable(a.target())))
            return a.value();
        throw unsupported();
    }

    private static ProgramNode.Binary binary(ProgramNode node, ProgramNode.BinaryOperator op) {
        if (node instanceof ProgramNode.Binary b && b.operator() == op)
            return b;
        throw unsupported();
    }

    private static List<ProgramNode> symbol(
            ProgramNode node, String name, ProgramNode.AccessForm form, int count) {
        if (node instanceof ProgramNode.Symbol s && s.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && s.ref().name().equals(name) && s.accessForm() == form && s.arguments().size() == count)
            return s.arguments();
        throw unsupported();
    }

    private static int integer(ProgramNode node) {
        if (node instanceof ProgramNode.F32 n && Math.abs(n.value()) < 16777216 && n.value() == (int) n.value())
            return (int) n.value();
        throw unsupported();
    }

    private static int[] random(ProgramNode node) {
        var limits = symbol(node, "math:random_integer", ProgramNode.AccessForm.INVOKE, 2);
        int min = integer(limits.get(0)), max = integer(limits.get(1));
        if (min > max)
            throw unsupported();
        return new int[] {min, max};
    }

    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("不支持的倒计时选片控制器");
    }
}
