package org.ysm.creator;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import dev.semaweave.program.PortableProgramCodecs;
import dev.semaweave.program.ProgramNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/** 按作者编写的顺序，把玩家事件转换为基岩版客户端可执行的数值语句。 */
public final class PlayerHandlerCompiler {
    private final Function<String, String[]> spring;
    private final BiFunction<String, String, String> bone;
    private final Set<String> locals = new HashSet<>();
    private Function<String, String> opacityField, colorField;
    private boolean updatesOpacity;
    private int guardIndex;

    private PlayerHandlerCompiler(Function<String, String[]> spring, BiFunction<String, String, String> bone) {
        this.spring = spring;
        this.bone = bone;
    }

    public static String[] compile(String source, String file, Function<String, String[]> spring,
            BiFunction<String, String, String> bone) throws Exception {
        return compile(source, file, spring, bone, null);
    }

    public static String[] compile(String source, String file, Function<String, String[]> spring,
            BiFunction<String, String, String> bone, Function<String, String> opacityField) throws Exception {
        return compile(source, file, spring, bone, opacityField, null);
    }

    public static String[] compile(String source, String file, Function<String, String[]> spring,
            BiFunction<String, String, String> bone, Function<String, String> opacityField,
            Function<String, String> colorField) throws Exception {
        var parsed = new MolangFrontend().compile(
                source, MolangFrontend.SourceMode.USER_FUNCTION, new MolangFrontend.SourceLocation(file));
        var compiler = new PlayerHandlerCompiler(spring, bone);
        compiler.opacityField = opacityField;
        compiler.colorField = colorField;
        compiler.updatesOpacity = file.endsWith("@player_update.molang");
        for (var ref : parsed.referencedSymbols())
            if (ref.domain() == ProgramNode.SymbolDomain.LOCAL)
                compiler.locals.add(ref.name());
        List<String> statements = new ArrayList<>();
        int firstLocal = -1, lastLocal = -1;
        var roots = PortableProgramCodecs.v1().decode(parsed.program()).roots();
        for (int i = 0; i < roots.size(); i++) {
            var root = roots.get(i);
            // 事件分发器不消费处理函数的返回值。通过标量合法性检查后，
            // 可以省略结尾没有副作用的返回语句。
            if (i == roots.size() - 1 && root instanceof ProgramNode.Control end
                    && end.operator() == ProgramNode.ControlOperator.RETURN) {
                if (end.value().isPresent())
                    compiler.scalar(end.value().get());
                continue;
            }
            StringBuilder result = new StringBuilder();
            compiler.statement(root, "", result);
            if (result.indexOf("t.") >= 0) {
                if (firstLocal < 0)
                    firstLocal = statements.size();
                lastLocal = statements.size();
            }
            if (result.length() > 0)
                statements.add(result.toString());
        }
        // 基岩版在脚本数组的元素之间清空临时变量。需将同一变量的完整生命周期
        // 保留在一个表达式里，包含受条件控制的写入。
        if (firstLocal >= 0 && lastLocal > firstLocal) {
            var scope = statements.subList(firstLocal, lastLocal + 1);
            String merged = String.join(" ", scope);
            scope.clear();
            statements.add(firstLocal, merged);
        }
        return statements.toArray(new String[0]);
    }

    private void statement(ProgramNode node, String guard, StringBuilder out) {
        if (node instanceof ProgramNode.Block block) {
            for (var item : block.children()) statement(item, guard, out);
        } else if (node instanceof ProgramNode.Conditional choice) {
            String snapshot;
            do {
                snapshot = "ysm_block_guard_" + guardIndex++;
            } while (!locals.add(snapshot));
            String target = "t." + snapshot;
            assign(target, scalar(choice.condition()), guard, out);
            statement(choice.ifTrue(), and(guard, target), out);
            if (!(choice.ifFalse() instanceof ProgramNode.Unset))
                statement(choice.ifFalse(), and(guard, "!" + target), out);
        } else if (node instanceof ProgramNode.Assignment assignment) {
            String target = variable(assignment.target());
            var angle = angleInput(assignment.value());
            if (angle != null) {
                // 使用基岩版 math.mod 计算最短角差，保持作者脚本的 math.min_angle 语义。
                // 只计算一次余数，以保留接近 ±180 时的浮点边界。
                String slot;
                do {
                    slot = "ysm_angle_" + guardIndex++;
                } while (!locals.add(slot));
                String temp = "t." + slot;
                assign(temp, "math.mod(" + scalar(angle) + ",360)", guard, out);
                assign(target, wrapped(temp), guard, out);
            } else if (isSpring(assignment.value())) {
                assign(target, spring((ProgramNode.Symbol) assignment.value(), guard, out), "", out);
            } else {
                assign(target, scalar(assignment.value()), guard, out);
            }
        } else if (node instanceof ProgramNode.Symbol call
                && call.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && call.ref().name().equals("ysm:bone_transparency")
                && call.accessForm() == ProgramNode.AccessForm.INVOKE) {
            if (opacityField == null || call.arguments().size() != 2
                    || !(call.arguments().get(0) instanceof ProgramNode.StringLiteral name))
                throw new IllegalArgumentException("bone_transparency requires a literal bone name and an alpha");
            String value = scalar(call.arguments().get(1));
            String target = opacityField.apply(name.value());
            if (target != null) {
                String rounded = colorChannel(value, guard, out);
                assign(target, (updatesOpacity ? "511" : "255") + " - (" + rounded + ")", guard, out);
            }
        } else if (node instanceof ProgramNode.Symbol call
                && call.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && call.ref().name().equals("ysm:bone_color")
                && call.accessForm() == ProgramNode.AccessForm.INVOKE) {
            if (colorField == null || call.arguments().size() != 4
                    || !(call.arguments().get(0) instanceof ProgramNode.StringLiteral name))
                throw new IllegalArgumentException("bone_color requires a literal bone and three channels");
            String target = colorField.apply(name.value());
            if (target != null) {
                String[] channels = new String[3];
                for (int i = 0; i < 3; i++)
                    channels[i] = colorChannel(scalar(call.arguments().get(i + 1)), guard, out);
                String packed =
                        "((" + channels[0] + ") + 256 * (" + channels[1] + ") + 65536 * (" + channels[2] + "))";
                // 24 位 RGB 及有符号的初始化、更新数值都能由单精度浮点精确表示。
                assign(target, updatesOpacity ? "16777216 - " + packed : packed + " - 16777215", guard, out);
            }
        } else if (isSpring(node)) {
            spring((ProgramNode.Symbol) node, guard, out);
        } else {
            throw unsupported(node);
        }
    }

    private String colorChannel(String value, String guard, StringBuilder out) {
        String name;
        do {
            name = "ysm_bone_alpha_" + guardIndex++;
        } while (!locals.add(name));
        String raw = "t." + name;
        assign(raw, "math.clamp(" + value + ",0,255)", guard, out);
        String floor = "math.floor(" + raw + ")";
        return floor + " + ((" + raw + " - " + floor + ") >= 0.5)";
    }

    private static ProgramNode angleInput(ProgramNode node) {
        if (node instanceof ProgramNode.Math m && m.operator().name().equals("WRAP_DEGREES")
                && m.arguments().size() == 1)
            return m.arguments().get(0);
        if (node instanceof ProgramNode.Symbol s && s.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && s.ref().name().equals("math:min_angle") && s.accessForm() == ProgramNode.AccessForm.INVOKE
                && s.arguments().size() == 1)
            return s.arguments().get(0);
        return null;
    }

    private static String wrapped(String remainder) {
        return "(" + remainder + " + 360 * ((" + remainder + " < -180) - (" + remainder + " >= 180)))";
    }

    private static String and(String outer, String inner) {
        return outer.isEmpty() ? inner : "(" + outer + " && " + inner + ")";
    }

    private static void assign(String target, String value, String guard, StringBuilder out) {
        out.append(target).append(" = ");
        if (!guard.isEmpty())
            out.append('(').append(guard).append(") ? (").append(value).append(") : ").append(target);
        else
            out.append(value);
        out.append("; ");
    }

    private static boolean isSpring(ProgramNode node) {
        return node instanceof ProgramNode.Symbol symbol
                && symbol.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && symbol.ref().name().equals("ysm:second_order")
                && symbol.accessForm() == ProgramNode.AccessForm.INVOKE;
    }

    private String spring(ProgramNode.Symbol call, String guard, StringBuilder out) {
        if (!guard.isEmpty())
            throw new IllegalArgumentException("条件内的二阶物理调用需要条件执行环境");
        var args = call.arguments();
        if (args.size() != 5 || !(args.get(0) instanceof ProgramNode.StringLiteral key) || key.value().isEmpty()
                || key.value().contains("'") || key.value().contains("\\"))
            throw new IllegalArgumentException("二阶物理通道需要固定名称和四个数值参数");
        StringBuilder expression = new StringBuilder("ysm.second_order('").append(key.value()).append("'");
        for (int i = 1; i < args.size(); i++) expression.append(',').append(scalar(args.get(i)));
        String[] lowered = spring.apply(expression.append(')').toString());
        for (int i = 0; i < lowered.length - 1; i++) out.append(lowered[i]).append(' ');
        return lowered[lowered.length - 1];
    }

    private static String variable(ProgramNode node) {
        if (!(node instanceof ProgramNode.Symbol s) || s.accessForm() != ProgramNode.AccessForm.READ
                || !s.ref().name().matches("[a-z_][a-z0-9_]*"))
            throw unsupported(node);
        return switch (s.ref().domain()) {
            case INSTANCE ->
                s.ref().name().startsWith("__ysm_roaming_")
                        ? "v.ysm_roaming_" + s.ref().name().substring("__ysm_roaming_".length())
                        : "v." + s.ref().name();
            case LOCAL -> "t." + s.ref().name();
            default -> throw unsupported(node);
        };
    }

    private String scalar(ProgramNode node) {
        String shoulder = ShoulderQuery.bedrockScalar(node);
        if (shoulder != null)
            return shoulder;
        String playerItem = PlayerItemQuery.bedrockScalar(node);
        if (playerItem != null)
            return playerItem;
        if (node instanceof ProgramNode.F32 n && Float.isFinite(n.value()))
            return Float.toString(n.value());
        if (node instanceof ProgramNode.Bool b)
            return b.value() ? "1" : "0";
        if (node instanceof ProgramNode.Unary u) {
            String op = switch (u.operator()) {
                case NEGATE -> "-";
                case LOGICAL_NOT -> "!";
                case POSITIVE -> "";
            };
            return "(" + op + scalar(u.operand()) + ")";
        }
        if (node instanceof ProgramNode.Binary b) {
            if (b.operator() == ProgramNode.BinaryOperator.DIV && b.right() instanceof ProgramNode.Symbol clock
                    && clock.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                    && clock.ref().name().equals("ysm:fps") && clock.accessForm() == ProgramNode.AccessForm.READ)
                return "(v.ysm_frames_per_second > 0 ? (" + scalar(b.left()) + " / v.ysm_frames_per_second) : 0)";
            String op = switch (b.operator()) {
                case ADD -> "+";
                case SUB -> "-";
                case MUL -> "*";
                case DIV -> "/";
                case AND -> "&&";
                case OR -> "||";
                case LT -> "<";
                case LTE -> "<=";
                case GT -> ">";
                case GTE -> ">=";
                case EQ -> "==";
                case NEQ -> "!=";
            };
            return "(" + scalar(b.left()) + " " + op + " " + scalar(b.right()) + ")";
        }
        if (node instanceof ProgramNode.Conditional c && !(c.ifFalse() instanceof ProgramNode.Unset))
            return "(" + scalar(c.condition()) + " ? " + scalar(c.ifTrue()) + " : " + scalar(c.ifFalse()) + ")";
        if (node instanceof ProgramNode.Member m && m.member().matches("[xyz]")
                && m.target() instanceof ProgramNode.Symbol s
                && s.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL && s.ref().name().equals("ysm:bone_rot")
                && s.arguments().size() == 1 && s.arguments().get(0) instanceof ProgramNode.StringLiteral name)
            return bone.apply(name.value(), m.member());
        if (node instanceof ProgramNode.Symbol s) {
            if (s.ref().domain() != ProgramNode.SymbolDomain.EXTERNAL)
                return variable(node);
            String name = s.ref().name();
            if (s.accessForm() == ProgramNode.AccessForm.READ) {
                if (name.matches("query:(life_time|vertical_speed|ground_speed|yaw_speed|target_[xy]_rotation|"
                                 + "delta_time|is_on_ground|is_moving)"))
                    return "q." + name.substring(6);
                if (name.equals("ysm:head_pitch"))
                    return "q.target_x_rotation";
                if (name.equals("ysm:head_yaw"))
                    return "q.target_y_rotation";
                if (name.equals("ysm:ground_speed2"))
                    return "q.ground_speed";
                if (name.equals("ysm:fps"))
                    return "v.ysm_frames_per_second";
                if (name.equals("ysm:is_close_eyes"))
                    return "v.is_blinking";
            }
            if (s.accessForm() == ProgramNode.AccessForm.INVOKE && name.startsWith("math:"))
                return math(name.substring(5), s.arguments());
            throw new IllegalArgumentException("未适配的作者表达式 " + name);
        }
        if (node instanceof ProgramNode.Math m) {
            String name = switch (m.operator()) {
                case COS_DEGREES -> "cos";
                case SIN_DEGREES -> "sin";
                case REMAINDER -> "mod";
                default ->
                    m.operator().name().equals("WRAP_DEGREES")
                            ? "min_angle"
                            : m.operator().name().toLowerCase(java.util.Locale.ROOT);
            };
            return math(name, m.arguments());
        }
        throw unsupported(node);
    }

    private String math(String name, List<ProgramNode> arguments) {
        int arity = switch (name) {
            case "abs", "cos", "exp", "floor", "min_angle", "round", "sin", "sqrt" -> 1;
            case "min", "max", "mod", "pow" -> 2;
            case "clamp", "lerp" -> 3;
            default -> 0;
        };
        if (arity == 0 || arity != arguments.size())
            throw new IllegalArgumentException("未适配的数学调用 math." + name);
        var args = new ArrayList<String>();
        for (var arg : arguments) args.add(scalar(arg));
        if (name.equals("min_angle"))
            return wrapped("math.mod(" + args.get(0) + ",360)");
        return "math." + name + "(" + String.join(",", args) + ")";
    }

    private static IllegalArgumentException unsupported(ProgramNode node) {
        return new IllegalArgumentException("未适配的作者语法 " + node.getClass().getSimpleName());
    }
}
