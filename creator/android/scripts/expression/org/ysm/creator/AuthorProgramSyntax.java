package org.ysm.creator;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import dev.semaweave.program.PortableProgramCodecs;
import dev.semaweave.program.ProgramNode;
import java.util.List;

/** 所有控制器使用相同的作者函数语法和 v1 便携程序编解码器，诊断保留原始资源路径。 */
final class AuthorProgramSyntax {
    private AuthorProgramSyntax() {}

    static List<ProgramNode> functionRoots(String source, String path) throws Exception {
        var program = new MolangFrontend().compile(
                source, MolangFrontend.SourceMode.USER_FUNCTION, new MolangFrontend.SourceLocation(path));
        return PortableProgramCodecs.v1().decode(program.program()).roots();
    }

    static String numberText(float value) {
        if (!Float.isFinite(value))
            throw new IllegalArgumentException("Non-finite author function result");
        // 单精度浮点在此范围内可精确表示整数，沿用整数写法可缩短生成的 Molang 表达式。
        if (Math.abs(value) < 16777216 && value == (int) value)
            return Integer.toString((int) value);
        return Float.toString(value);
    }

    // 相邻分支结果相同就折叠为一个值。索引选择和离散状态采样共享相同的二分规则。
    static String select(String field, List<String> values) {
        return selectRange(field, values, 0, values.size());
    }

    private static String selectRange(String field, List<String> values, int start, int end) {
        String low = values.get(start);
        if (values.subList(start, end).stream().allMatch(low::equals))
            return low;
        int split = (start + end) / 2;
        return "(" + field + " < " + split + " ? " + selectRange(field, values, start, split) + " : "
                + selectRange(field, values, split, end) + ")";
    }
}
