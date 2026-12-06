package org.ysm.creator;

import dev.semaweave.program.ProgramNode;
import java.util.*;

/**
 * 将物品使用事件转换为按顺序、有条件的数值写入。进入分支时只采样一次条件，
 * 避免分支内的写入改变同级分支的选择。
 */
final class UseControllerProgram {
    private static final String PREFIX = "variable.ysm_use_program_";
    private static final Map<ProgramNode.BinaryOperator, String> OPERATORS = Map.ofEntries(
            Map.entry(ProgramNode.BinaryOperator.ADD, "+"), Map.entry(ProgramNode.BinaryOperator.SUB, "-"),
            Map.entry(ProgramNode.BinaryOperator.MUL, "*"), Map.entry(ProgramNode.BinaryOperator.EQ, "=="),
            Map.entry(ProgramNode.BinaryOperator.NEQ, "!="), Map.entry(ProgramNode.BinaryOperator.LT, "<"),
            Map.entry(ProgramNode.BinaryOperator.LTE, "<="), Map.entry(ProgramNode.BinaryOperator.GT, ">"),
            Map.entry(ProgramNode.BinaryOperator.GTE, ">="), Map.entry(ProgramNode.BinaryOperator.AND, "&&"),
            Map.entry(ProgramNode.BinaryOperator.OR, "||"));
    private final List<String[]> rows = new ArrayList<>();
    private final Set<String> variables = new LinkedHashSet<>();
    private final Map<List<String>, String> items = new LinkedHashMap<>();
    private int branch;

    static String[][] compile(String source, String path) throws Exception {
        var roots = AuthorProgramSyntax.functionRoots(source, path);
        if (roots.isEmpty() || !(roots.get(roots.size() - 1) instanceof ProgramNode.Control))
            throw unsupported();
        var program = new UseControllerProgram();
        program.statements(roots, "1");
        for (String name : program.variables) program.rows.add(new String[] {"variable", name});
        program.items.forEach(
                (item, field) -> program.rows.add(new String[] {"item", field, item.get(0), item.get(1)}));
        return program.rows.toArray(String[][] ::new);
    }

    private void statements(List<ProgramNode> nodes, String parent) {
        boolean selected = false;
        for (var node : nodes) {
            if (node instanceof ProgramNode.Conditional c && c.ifTrue() instanceof ProgramNode.Block yes) {
                String gate = PREFIX + "branch_" + (++branch);
                rows.add(new String[] {"branch", parent, gate, scalar(c.condition())});
                statements(yes.children(), gate);
                if (c.ifFalse() instanceof ProgramNode.Block no)
                    statements(no.children(), "(" + parent + " && !" + gate + ")");
                else if (!(c.ifFalse() instanceof ProgramNode.Unset))
                    throw unsupported();
            } else if (node instanceof ProgramNode.Assignment a && a.target() instanceof ProgramNode.Symbol name) {
                rows.add(new String[] {"write", parent, field(name), scalar(a.value())});
            } else if (node instanceof ProgramNode.Symbol call && external(call, "ctrl:set_animation", 1)) {
                rows.add(new String[] {"clip", parent, literal(call.arguments().get(0))});
                selected = true;
            } else if (node instanceof ProgramNode.Symbol call && external(call, "ysm:play_sound", 3)) {
                var args = call.arguments();
                if (!(args.get(2) instanceof ProgramNode.F32 mode) || mode.value() != (int) mode.value()
                        || mode.value() < 0 || mode.value() > 7)
                    throw unsupported();
                rows.add(new String[] {"sound", parent, literal(args.get(0)), literal(args.get(1)),
                        Integer.toString((int) mode.value())});
            } else if (node instanceof ProgramNode.Control ctrl
                    && ctrl.operator() == ProgramNode.ControlOperator.RETURN
                    && ctrl.value().orElse(null) instanceof ProgramNode.Symbol state
                    && state.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                    && state.accessForm() == ProgramNode.AccessForm.READ) {
                String result = switch (state.ref().name()) {
                    case "ctrl:state_continue" -> {
                        if (!selected)
                            throw unsupported();
                        yield "2";
                    }
                    case "ctrl:state_stop" -> "3";
                    case "ctrl:state_bypass" -> "5";
                    default -> throw unsupported();
                };
                rows.add(new String[] {"return", parent, result});
            } else
                throw unsupported();
        }
    }

    private String scalar(ProgramNode node) {
        if (node instanceof ProgramNode.F32 n && Float.isFinite(n.value()))
            return Float.toString(n.value());
        if (node instanceof ProgramNode.Bool n)
            return n.value() ? "1" : "0";
        if (node instanceof ProgramNode.Unary u && u.operator() == ProgramNode.UnaryOperator.LOGICAL_NOT)
            return "!(" + scalar(u.operand()) + ")";
        if (node instanceof ProgramNode.Binary b && OPERATORS.containsKey(b.operator()))
            return "(" + scalar(b.left()) + " " + OPERATORS.get(b.operator()) + " " + scalar(b.right()) + ")";
        if (node instanceof ProgramNode.Symbol s) {
            if (external(s, "ctrl:use", 2)) {
                var pair = List.of(literal(s.arguments().get(0)), literal(s.arguments().get(1)));
                return items.computeIfAbsent(pair, k -> PREFIX + "item_" + items.size());
            }
            if (s.accessForm() == ProgramNode.AccessForm.READ)
                return field(s);
        }
        throw unsupported();
    }

    private String field(ProgramNode.Symbol s) {
        String name = s.ref().name();
        if (!name.matches("[a-z_][a-z_0-9]*") || name.startsWith("ysm_"))
            throw unsupported();
        String full = switch (s.ref().domain()) {
            case LOCAL -> PREFIX + "local_" + name;
            case INSTANCE -> "variable." + name;
            default -> throw unsupported();
        };
        variables.add(full);
        return full;
    }
    private static boolean external(ProgramNode.Symbol s, String name, int arity) {
        return s.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && s.accessForm() == ProgramNode.AccessForm.INVOKE && s.ref().name().equals(name)
                && s.arguments().size() == arity;
    }
    private static String literal(ProgramNode node) {
        if (node instanceof ProgramNode.StringLiteral s && !s.value().isEmpty())
            return s.value();
        throw unsupported();
    }
    private static IllegalArgumentException unsupported() {
        return new IllegalArgumentException("Unsupported use-controller operation");
    }
}
