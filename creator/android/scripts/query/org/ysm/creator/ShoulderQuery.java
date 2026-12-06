package org.ysm.creator;

import dev.semaweave.interpreter.InterpretedValue;
import dev.semaweave.program.ProgramNode;
import java.util.List;

/** 游戏以 0 表示肩上没有鹦鹉，以 1 到 5 表示五种原版颜色。 */
enum ShoulderQuery {
    HAS_LEFT("ysm:has_left_shoulder_parrot", 0, false),
    HAS_RIGHT("ysm:has_right_shoulder_parrot", 4, false),
    LEFT_VARIANT("ysm:left_shoulder_parrot_variant", 0, true),
    RIGHT_VARIANT("ysm:right_shoulder_parrot_variant", 4, true);

    private static final List<String> COLORS =
            List.of("empty", "red_blue", "blue", "green", "yellow_blue", "gray");
    final String name;
    final int shift;
    final boolean variant;

    ShoulderQuery(String name, int shift, boolean variant) {
        this.name = name;
        this.shift = shift;
        this.variant = variant;
    }

    static ShoulderQuery named(String name) {
        for (ShoulderQuery query : values())
            if (query.name.equals(name))
                return query;
        return null;
    }

    private static ShoulderQuery read(ProgramNode node) {
        if (node instanceof ProgramNode.Symbol s && s.ref().domain() == ProgramNode.SymbolDomain.EXTERNAL
                && s.arguments().isEmpty()
                && (s.accessForm() == ProgramNode.AccessForm.READ
                        || s.accessForm() == ProgramNode.AccessForm.INVOKE))
            return named(s.ref().name());
        return null;
    }

    InterpretedValue value(int packed) {
        int id = (packed >> shift) & 15;
        if (id >= COLORS.size())
            id = 0;
        return variant ? InterpretedValue.ofString(COLORS.get(id)) : InterpretedValue.ofBoolean(id != 0);
    }

    private String field() {
        return shift == 0 ? "variable.ysm_left_shoulder_colour" : "variable.ysm_right_shoulder_colour";
    }

    private static String comparisonValue(ProgramNode operand) {
        if (operand instanceof ProgramNode.StringLiteral literal)
            return Integer.toString(COLORS.indexOf(literal.value()));
        ShoulderQuery query = read(operand);
        return query != null && query.variant ? query.field() : null;
    }

    static String bedrockScalar(ProgramNode node) {
        ShoulderQuery query = read(node);
        if (query != null && !query.variant)
            return "(" + query.field() + " > 0)";
        if (!(node instanceof ProgramNode.Binary b)
                || (b.operator() != ProgramNode.BinaryOperator.EQ
                        && b.operator() != ProgramNode.BinaryOperator.NEQ))
            return null;
        ShoulderQuery left = read(b.left()), right = read(b.right());
        if ((left == null || !left.variant) && (right == null || !right.variant))
            return null;
        String a = comparisonValue(b.left()), c = comparisonValue(b.right());
        if (a == null || c == null)
            return null;
        return "(" + a + (b.operator() == ProgramNode.BinaryOperator.EQ ? " == " : " != ") + c + ")";
    }
}
