package org.ysm.creator;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import dev.semaweave.program.*;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;

/** 提取播放固定动画的控制器分支，以及未命中时的过渡时长。 */
final class ControllerBranch {
    private static final Template DISTANCE_WHEEL =
            new Template("TuU9977lekVULGatL/njR6LBES+Cr3qUVA98NET5x3g=", 2, 121, 33, 21, 0, 3, 21, 0);

    /**
     * 使用上游固定版本的 v1 编解码器进行结构比较。每个长度是下一个可变节点前的固定字节数，
     * SHA-256 覆盖所有固定字节。调用者依次提供提取到的参数，重复参数的每一次使用均单独验证。
     */
    static final class Template {
        private final byte[] digest;
        private final int[] fixedLengths;

        Template(String digest, int... fixedLengths) {
            this.digest = Base64.getDecoder().decode(digest);
            this.fixedLengths = fixedLengths;
        }

        boolean matches(List<ProgramNode> roots, ProgramNode... parameters) throws Exception {
            if (parameters.length != fixedLengths.length)
                throw new IllegalArgumentException("Parameter count differs from template");
            var codec = PortableProgramCodecs.v1();
            byte[] program = codec.encode(() -> roots).payload().toByteArray();
            var hash = MessageDigest.getInstance("SHA-256");
            int offset = 0;
            for (int i = 0; i < parameters.length; i++) {
                var single = List.of(parameters[i]);
                byte[] parameter = codec.encode(() -> single).payload().toByteArray();
                int fixed = fixedLengths[i];
                // 单节点编码的首字节是根节点数 1。嵌套位置只含后面的节点本体。
                if (fixed > program.length - offset || parameter.length - 1 > program.length - offset - fixed)
                    return false;
                hash.update(program, offset, fixed);
                offset += fixed;
                for (int n = 1; n < parameter.length; n++) {
                    if (program[offset++] != parameter[n])
                        return false;
                }
            }
            hash.update(program, offset, program.length - offset);
            return MessageDigest.isEqual(digest, hash.digest());
        }
    }

    private static final Map<ProgramNode.BinaryOperator, String> OPS =
            Map.of(ProgramNode.BinaryOperator.AND, "&&", ProgramNode.BinaryOperator.OR, "||",
                    ProgramNode.BinaryOperator.EQ, "==", ProgramNode.BinaryOperator.NEQ,
                    "!=", ProgramNode.BinaryOperator.LT, "<", ProgramNode.BinaryOperator.LTE,
                    "<=", ProgramNode.BinaryOperator.GT, ">", ProgramNode.BinaryOperator.GTE, ">=");

    static String[] compile(String source, String path) throws Exception {
        var roots = AuthorProgramSyntax.functionRoots(source, path);
        if (roots.size() != 3 || !(roots.get(0) instanceof ProgramNode.Conditional choice)
                || !(choice.ifFalse() instanceof ProgramNode.Unset)
                || !(choice.ifTrue() instanceof ProgramNode.Block block))
            throw unsupported();
        var yes = block.children();
        if (yes.size() != 3 || !returns(yes.get(2), "ctrl:state_continue")
                || !returns(roots.get(2), "ctrl:state_bypass"))
            throw unsupported();
        String clip = null;
        Float startBlend = null;
        for (var statement : yes.subList(0, 2)) {
            if (call(statement, "ctrl:set_animation")) {
                if (!(argument(statement) instanceof ProgramNode.StringLiteral value))
                    throw unsupported();
                clip = value.value();
            } else
                startBlend = blend(statement);
        }
        if (clip == null || startBlend == null)
            throw unsupported();
        return new String[] {predicate(choice.condition()), clip, Float.toString(startBlend),
                Float.toString(blend(roots.get(1)))};
    }

    static String[][] choices(String source, String path) throws Exception {
        var roots = AuthorProgramSyntax.functionRoots(source, path);
        List<String[]> rows = new ArrayList<>();
        List<String[]> entry = new ArrayList<>(), exit = new ArrayList<>();
        int first = 0;
        while (first < roots.size() && roots.get(first) instanceof ProgramNode.Assignment a) {
            entry.add(assignment(a));
            first++;
        }
        int index = first;
        while (index < roots.size() && roots.get(index) instanceof ProgramNode.Conditional c) {
            flatten(c, "", rows);
            index++;
        }
        while (index < roots.size() && roots.get(index) instanceof ProgramNode.Assignment a) {
            exit.add(assignment(a));
            index++;
        }
        if (rows.isEmpty() || roots.size() - index != 2 || !returns(roots.get(index + 1), "ctrl:state_bypass"))
            throw unsupported();
        var result = new ArrayList<String[]>();
        for (var a : entry) result.add(new String[] {"entry", a[0], a[1]});
        result.addAll(rows);
        for (var a : exit) result.add(new String[] {"exit", a[0], a[1]});
        result.add(new String[] {"bypass", Float.toString(blend(roots.get(index)))});
        return result.toArray(String[][] ::new);
    }

    private static String[] assignment(ProgramNode.Assignment a) {
        if (!(a.target() instanceof ProgramNode.Symbol s) || s.ref().domain() != ProgramNode.SymbolDomain.INSTANCE
                || !s.ref().name().matches("[a-z_][a-z0-9_]*"))
            throw unsupported();
        return new String[] {"variable." + s.ref().name(), predicate(a.value())};
    }

    static String[] firstAssignment(String source, String path) throws Exception {
        var roots = AuthorProgramSyntax.functionRoots(source, path);
        if (roots.isEmpty() || !(roots.get(0) instanceof ProgramNode.Assignment a))
            throw unsupported();
        return assignment(a);
    }

    /** 识别水平位移对应的车轮步长，以及写入同一角度变量的正转与反转。 */
    static String[] distanceWheel(String source, String path) throws Exception {
        var frontend = new MolangFrontend();
        var location = new MolangFrontend.SourceLocation(path);
        var mode = MolangFrontend.SourceMode.USER_FUNCTION;
        var codec = PortableProgramCodecs.v1();
        var parsed = frontend.compile(source, mode, location);
        var roots = codec.decode(parsed.program()).roots();
        if (roots.size() < 2 || !(roots.get(0) instanceof ProgramNode.Assignment first)
                || !(roots.get(1) instanceof ProgramNode.Conditional moving)
                || !(moving.ifFalse() instanceof ProgramNode.Unset)
                || !(moving.ifTrue() instanceof ProgramNode.Block body) || body.children().size() < 2
                || !(body.children().get(0) instanceof ProgramNode.Assignment step)
                || !(step.target() instanceof ProgramNode.Symbol local)
                || local.ref().domain() != ProgramNode.SymbolDomain.LOCAL
                || !(step.value() instanceof ProgramNode.Binary product)
                || product.operator() != ProgramNode.BinaryOperator.MUL
                || !(product.right() instanceof ProgramNode.F32 factor) || !Float.isFinite(factor.value())
                || !(body.children().get(1) instanceof ProgramNode.Conditional direction)
                || !(direction.ifTrue() instanceof ProgramNode.Block reverse) || reverse.children().size() != 1
                || !(reverse.children().get(0) instanceof ProgramNode.Assignment angle)
                || !(angle.target() instanceof ProgramNode.Symbol target)
                || target.ref().domain() != ProgramNode.SymbolDomain.INSTANCE)
            throw unsupported();
        if (!target.ref().name().matches("[a-z_][a-z0-9_]*") || !local.ref().name().matches("[a-z_][a-z0-9_]*"))
            throw unsupported();
        var delta = new ProgramNode.Symbol(local.ref(), ProgramNode.AccessForm.READ, List.of());
        var wheel = new ProgramNode.Symbol(target.ref(), ProgramNode.AccessForm.READ, List.of());
        if (!DISTANCE_WHEEL.matches(body.children().subList(0, 2), delta, factor, wheel, wheel, delta,
                wheel, wheel, delta))
            throw unsupported();
        var enabled = assignment(first);
        List<String> remaining = new ArrayList<>();
        if (roots.size() > 2 || body.children().size() > 2) {
            for (var ref : parsed.referencedSymbols())
                if (ref.domain() == ProgramNode.SymbolDomain.EXTERNAL
                        && ref.name().matches("ysm:(keyboard|play_sound|stop_sound|sync)"))
                    remaining.add(ref.name().replace(':', '.'));
            if (remaining.isEmpty())
                remaining.add("其他作者脚本语句");
        }
        return new String[] {enabled[0], enabled[1], predicate(moving.condition()),
                "variable." + target.ref().name(), Float.toString(factor.value()), String.join("、", remaining)};
    }

    /** 读取依赖模组条件和手持物条件的挥击控制器中生效的原版分支。 */
    static String[][] swordSwing(String source, String path) throws Exception {
        var roots = AuthorProgramSyntax.functionRoots(source, path);
        if (roots.size() != 1 || !(roots.get(0) instanceof ProgramNode.Conditional mod)
                || !(mod.condition() instanceof ProgramNode.Binary test)
                || test.operator() != ProgramNode.BinaryOperator.GT
                || !(test.right() instanceof ProgramNode.F32 zero) || zero.value() != 0
                || !call(test.left(), "ysm:mod_version") || !literal(argument(test.left())).equals("bettercombat")
                || !(mod.ifFalse() instanceof ProgramNode.Block vanilla) || vanilla.children().size() != 2
                || !(vanilla.children().get(0) instanceof ProgramNode.Conditional gate)
                || !(gate.ifFalse() instanceof ProgramNode.Unset) || !call(gate.condition(), "ctrl:swing")
                || !(gate.ifTrue() instanceof ProgramNode.Block actions) || actions.children().size() < 2
                || !(vanilla.children().get(1) instanceof ProgramNode.Conditional end)
                || !(end.condition() instanceof ProgramNode.Symbol finished)
                || finished.accessForm() != ProgramNode.AccessForm.READ
                || !finished.ref().name().equals("query:all_animations_finished")
                || !(end.ifFalse() instanceof ProgramNode.Unset)
                || !(end.ifTrue() instanceof ProgramNode.Block done) || done.children().size() != 1
                || !call(done.children().get(0), "ctrl:indicate_reload")
                || !((ProgramNode.Symbol) done.children().get(0)).arguments().isEmpty())
            throw unsupported();
        var gateArgs = ((ProgramNode.Symbol) gate.condition()).arguments();
        if (gateArgs.size() != 2 || !literal(gateArgs.get(0)).equals("mainhand")
                || !literal(gateArgs.get(1)).equals("#minecraft:swords"))
            throw unsupported();
        var output = new ArrayList<String[]>();
        output.add(new String[] {Float.toString(blend(actions.children().get(0)))});
        for (int i = 1; i < actions.children().size(); i++) {
            if (!(actions.children().get(i) instanceof ProgramNode.Conditional branch))
                throw unsupported();
            // 阶段条件只允许比较同一标量，该值由动画时间轴推进。
            if (!(branch.condition() instanceof ProgramNode.Binary equality)
                    || equality.operator() != ProgramNode.BinaryOperator.EQ
                    || !(equality.left() instanceof ProgramNode.Symbol symbol)
                    || symbol.ref().domain() != ProgramNode.SymbolDomain.INSTANCE
                    || !symbol.ref().name().matches("[a-z_][a-z0-9_]*")
                    || !(equality.right() instanceof ProgramNode.F32))
                throw unsupported();
            output.add(swingLeaf(branch.ifTrue(), predicate(branch.condition())));
            if (i == actions.children().size() - 1)
                output.add(swingLeaf(branch.ifFalse(), "1"));
            else if (!(branch.ifFalse() instanceof ProgramNode.Unset))
                throw unsupported();
        }
        return output.toArray(String[][] ::new);
    }

    private static String[] swingLeaf(ProgramNode node, String predicate) {
        if (!(node instanceof ProgramNode.Block b) || b.children().size() != 3
                || !call(b.children().get(0), "ctrl:set_animation") || !call(b.children().get(1), "ysm:play_sound")
                || !returns(b.children().get(2), "ctrl:state_continue"))
            throw unsupported();
        var args = ((ProgramNode.Symbol) b.children().get(1)).arguments();
        if (args.size() != 3 || !(args.get(2) instanceof ProgramNode.Bool mode) || mode.value())
            throw unsupported();
        return new String[] {
                predicate, literal(argument(b.children().get(0))), literal(args.get(0)), literal(args.get(1))};
    }

    private static String literal(ProgramNode node) {
        if (node instanceof ProgramNode.StringLiteral value && !value.value().isEmpty())
            return value.value();
        throw unsupported();
    }

    private static void flatten(ProgramNode.Conditional c, String outer, List<String[]> rows) {
        if (!(c.ifFalse() instanceof ProgramNode.Unset) || !(c.ifTrue() instanceof ProgramNode.Block b))
            throw unsupported();
        String test = predicate(c.condition());
        String condition = outer.isEmpty() ? test : "(" + outer + " && " + test + ")";
        var body = b.children();
        if (!body.isEmpty() && body.get(0) instanceof ProgramNode.Conditional) {
            for (var stmt : body) {
                if (!(stmt instanceof ProgramNode.Conditional nested))
                    throw unsupported();
                flatten(nested, condition, rows);
            }
            return;
        }
        if (body.size() != 3 || !returns(body.get(2), "ctrl:state_continue"))
            throw unsupported();
        int animation = call(body.get(0), "ctrl:set_animation") ? 0 : 1;
        if (!call(body.get(animation), "ctrl:set_animation")
                || !(argument(body.get(animation)) instanceof ProgramNode.StringLiteral clip))
            throw unsupported();
        rows.add(new String[] {
                "continue", condition, clip.value(), Float.toString(blend(body.get(1 - animation)))});
    }

    private static boolean call(ProgramNode node, String name) {
        return node instanceof ProgramNode.Symbol sym && sym.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && sym.ref().name().equals(name) && sym.accessForm() == ProgramNode.AccessForm.INVOKE;
    }

    private static ProgramNode argument(ProgramNode node) {
        List<ProgramNode> args = ((ProgramNode.Symbol) node).arguments();
        if (args.size() != 1)
            throw unsupported();
        return args.get(0);
    }

    private static float blend(ProgramNode node) {
        if (!call(node, "ctrl:set_beginning_transition_length")
                || !(argument(node) instanceof ProgramNode.F32 seconds) || !(seconds.value() >= 0)
                || !Float.isFinite(seconds.value()))
            throw unsupported();
        return seconds.value();
    }

    private static boolean returns(ProgramNode node, String name) {
        return node instanceof ProgramNode.Control ctrl && ctrl.operator() == ProgramNode.ControlOperator.RETURN
                && ctrl.value().orElse(null) instanceof ProgramNode.Symbol sym && sym.ref().name().equals(name)
                && sym.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && sym.accessForm() == ProgramNode.AccessForm.READ;
    }

    private static String predicate(ProgramNode node) {
        String shoulder = ShoulderQuery.bedrockScalar(node);
        if (shoulder != null)
            return shoulder;
        String playerItem = PlayerItemQuery.bedrockScalar(node);
        if (playerItem != null)
            return playerItem;
        if (node instanceof ProgramNode.F32 n)
            return Float.toString(n.value());
        if (node instanceof ProgramNode.Bool b)
            return b.value() ? "1" : "0";
        if (node instanceof ProgramNode.Unary unary && unary.operator() == ProgramNode.UnaryOperator.LOGICAL_NOT)
            return "!(" + predicate(unary.operand()) + ")";
        if (node instanceof ProgramNode.Binary binary && OPS.containsKey(binary.operator()))
            return "(" + predicate(binary.left()) + " " + OPS.get(binary.operator()) + " "
                    + predicate(binary.right()) + ")";
        if (node instanceof ProgramNode.Symbol s && s.accessForm() == ProgramNode.AccessForm.READ
                && s.ref().domain() == ProgramNode.SymbolDomain.INSTANCE
                && s.ref().name().matches("[a-z_][a-z0-9_.]*"))
            return "variable." + s.ref().name();
        if (node instanceof ProgramNode.Symbol sym && sym.accessForm() == ProgramNode.AccessForm.READ
                && sym.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL) {
            String name = sym.ref().name();
            if (name.equals("ysm:input_vertical"))
                return "variable.ysm_input_vertical";
            if (name.equals("ysm:food_level"))
                return "variable.ysm_food_level";
            if (name.equals("ysm:rendering_in_inventory"))
                return "query.is_in_ui";
            if (name.matches("ctrl:[a-z_]+"))
                return name.replace(':', '.');
        }
        throw unsupported();
    }

    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("此编码控制器需要其他宿主操作");
    }
}
