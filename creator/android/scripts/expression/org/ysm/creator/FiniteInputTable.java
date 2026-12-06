package org.ysm.creator;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** 将仅依赖离散输入的函数采样成查询树。只枚举模型用到的维度，合并返回值相同的分支。 */
final class FiniteInputTable {
    private FiniteInputTable() {}

    static String compile(PlayerPrograms interpreter, Set<String> inputs) throws Throwable {
        List<Dimension> dimensions = new ArrayList<>();
        for (Dimension dimension : Dimension.values()) {
            if (dimension.used(inputs))
                dimensions.add(dimension);
        }
        return sampleBranches(interpreter, dimensions, 0, 0, 0, 0);
    }

    enum Dimension {
        FOOD("variable.ysm_food_level", 21, "ysm:food_level"),
        LEFT("variable.ysm_left_shoulder_colour", 6, "ysm:has_left_shoulder_parrot",
                "ysm:left_shoulder_parrot_variant"),
        RIGHT("variable.ysm_right_shoulder_colour", 6, "ysm:has_right_shoulder_parrot",
                "ysm:right_shoulder_parrot_variant"),
        MAIN("variable.ysm_mainhand_charged_crossbow", 2, "ysm:mainhand_charged_crossbow"),
        OFF("variable.ysm_offhand_charged_crossbow", 2, "ysm:offhand_charged_crossbow"),
        FISH("variable.ysm_is_fishing", 2, "ysm:is_fishing");
        final String field;
        final int count;
        final List<String> names;
        Dimension(String field, int count, String... names) {
            this.field = field;
            this.count = count;
            this.names = List.of(names);
        }
        boolean used(Set<String> refs) {
            return !Collections.disjoint(names, refs);
        }
    }

    private static String sampleBranches(PlayerPrograms model, List<Dimension> dimensions, int dimensionIndex,
            int food, int shoulders, int flags) throws Throwable {
        if (dimensionIndex == dimensions.size()) {
            float[] result = {0};
            model.sample(0, food, shoulders, flags, result);
            return AuthorProgramSyntax.numberText(result[0]);
        }
        var dimension = dimensions.get(dimensionIndex);
        var branches = new ArrayList<String>(dimension.count);
        for (int i = 0; i < dimension.count; i++) {
            int birds = shoulders, items = flags;
            switch (dimension) {
                case LEFT -> birds |= i;
                case RIGHT -> birds |= i << 4;
                case MAIN -> items |= i;
                case OFF -> items |= i << 1;
                case FISH -> items |= i << 2;
                default -> {
                }
            }
            branches.add(sampleBranches(
                    model, dimensions, dimensionIndex + 1, dimension == Dimension.FOOD ? i : food, birds, items));
        }
        return AuthorProgramSyntax.select(dimension.field, branches);
    }

}
