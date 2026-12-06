package org.ysm.bedrock;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 编译并计算标量 Molang 表达式，允许动画会话提供自己的随机数来源。 */
final class PreviewExpression {
    interface Value {
        double at(double animationTime, double elapsed);
    }

    private final String source;
    private final java.util.function.Function<String, Value> variables;
    private final java.util.Random random;
    private int pos, nodes;

    private PreviewExpression(
            String source,
            java.util.function.Function<String, Value> variables,
            java.util.Random random) {
        this.source = source.toLowerCase(Locale.ROOT).trim();
        this.variables = variables;
        this.random = random;
    }

    static Value compile(String source, java.util.function.Function<String, Value> variables) {
        return compile(source, variables, null);
    }

    static Value compile(
            String source,
            java.util.function.Function<String, Value> variables,
            java.util.Random random) {
        if (source.length() > 4096)
            throw new IllegalArgumentException("Preview expression too long");
        PreviewExpression parser = new PreviewExpression(source, variables, random);
        Value value = parser.expression(0, 0);
        parser.space();
        if (parser.pos != parser.source.length()) throw parser.invalid();
        return value;
    }

    private IllegalArgumentException invalid() {
        return new IllegalArgumentException("Unsupported preview expression at " + pos);
    }

    private void space() {
        while (pos < source.length() && Character.isWhitespace(source.charAt(pos))) pos++;
    }

    private boolean take(String token) {
        space();
        if (!source.startsWith(token, pos)) return false;
        pos += token.length();
        return true;
    }

    private void expect(String token) {
        if (!take(token)) throw invalid();
    }

    private static final String[][] ops = {
        {"||"}, {"&&"}, {"==", "!="}, {"<=", ">=", "<", ">"}, {"+", "-"}, {"*", "/"}
    };

    private Value expression(int precedence, int depth) {
        if (depth > 40 || ++nodes > 480) throw invalid();
        if (precedence == ops.length) return atom(depth);
        Value left = expression(precedence + 1, depth);
        while (true) {
            String op = null;
            for (String candidate : ops[precedence]) {
                if (take(candidate)) {
                    op = candidate;
                    break;
                }
            }
            if (op == null) break;
            left = binary(op, left, expression(precedence + 1, depth));
        }
        if (precedence == 0 && take("?")) {
            Value test = left;
            Value yes = expression(0, depth + 1);
            Value no = take(":") ? expression(0, depth + 1) : (t, e) -> 0;
            return (t, e) -> test.at(t, e) != 0 ? yes.at(t, e) : no.at(t, e);
        }
        return left;
    }

    private Value atom(int depth) {
        if (depth > 40) throw invalid();
        if (take("-")) {
            Value v = atom(depth + 1);
            return (t, e) -> -v.at(t, e);
        }
        if (take("+")) return atom(depth + 1);
        if (take("!")) {
            Value v = atom(depth + 1);
            return (t, e) -> v.at(t, e) == 0 ? 1 : 0;
        }
        if (take("(")) {
            Value v = expression(0, depth + 1);
            expect(")");
            return v;
        }
        space();
        if (pos >= source.length()) throw invalid();
        int start = pos;
        char first = source.charAt(pos);
        if (first == '.' || Character.isDigit(first)) {
            while (pos < source.length()
                    && (source.charAt(pos) == '.' || Character.isDigit(source.charAt(pos)))) pos++;
            if (pos < source.length() && source.charAt(pos) == 'e') {
                pos++;
                if (pos < source.length()
                        && (source.charAt(pos) == '+' || source.charAt(pos) == '-')) pos++;
                while (pos < source.length() && Character.isDigit(source.charAt(pos))) pos++;
            }
            double n = Double.parseDouble(source.substring(start, pos));
            if (!Double.isFinite(n)) throw invalid();
            return (t, e) -> n;
        }
        while (pos < source.length()) {
            char ch = source.charAt(pos);
            if (!Character.isLetterOrDigit(ch) && ch != '.' && ch != '_') break;
            pos++;
        }
        String name = source.substring(start, pos);
        // Scalar queries accept both property syntax and an empty argument list.
        // Parameterized queries are resolved by the animation input binding before parsing.
        if ((name.startsWith("q.") || name.startsWith("query.")) && take("(")) expect(")");
        if (variables != null) {
            Value known = variables.apply(name);
            if (known != null) return known;
        }
        switch (name) {
            case "query.anim_time":
            case "q.anim_time":
                return (t, e) -> t;
            case "query.life_time":
            case "q.life_time":
                return (t, e) -> e;
            case "math.pi":
                return (t, e) -> Math.PI;
            case "o":
            case "global.o":
                // YSM EntityBuiltins.globalO is a zero-argument global binding.
                if (take("(")) expect(")");
                return (t, e) -> 0;
            case "true":
                return (t, e) -> 1;
            case "false":
                return (t, e) -> 0;
        }
        if (!name.startsWith("math.")) throw invalid();
        expect("(");
        List<Value> args = new ArrayList<>(3);
        do {
            if (args.size() == 3) throw invalid();
            args.add(expression(0, depth + 1));
        } while (take(","));
        expect(")");
        return function(name.substring(5), args);
    }

    private Value function(String name, List<Value> args) {
        Value a = args.get(0);
        if (random != null
                && args.size() == 2
                && (name.equals("random_integer") || name.equals("randomi"))) {
            Value b = args.get(1);
            return (t, e) -> randomInteger((int) (float) a.at(t, e), (int) (float) b.at(t, e));
        }
        if (random != null && name.equals("random") && (args.size() == 2 || args.size() == 3)) {
            Value b = args.get(1);
            Value unused = args.size() == 3 ? args.get(2) : null;
            return (t, e) -> {
                float x = (float) a.at(t, e), y = (float) b.at(t, e);
                if (unused != null) unused.at(t, e);
                float lo = Math.min(x, y), hi = Math.max(x, y);
                if (lo == hi) return lo;
                float fraction = random.nextFloat(), width = hi - lo;
                return Float.isFinite(width)
                        ? lo + fraction * width
                        : (float) (lo + (double) fraction * ((double) hi - lo));
            };
        }
        if (args.size() == 1) {
            switch (name) {
                case "sin":
                    return (t, e) -> Math.sin(Math.toRadians(a.at(t, e)));
                case "cos":
                    return (t, e) -> Math.cos(Math.toRadians(a.at(t, e)));
                case "abs":
                    return (t, e) -> Math.abs(a.at(t, e));
                case "sqrt":
                    return (t, e) -> Math.sqrt(a.at(t, e));
                case "exp":
                    return (t, e) -> Math.exp(a.at(t, e));
                case "floor":
                    return (t, e) -> Math.floor(a.at(t, e));
                case "ceil":
                    return (t, e) -> Math.ceil(a.at(t, e));
                case "round":
                    return (t, e) -> (float) Math.round((float) a.at(t, e));
                case "trunc":
                    return (t, e) -> (float) (int) (float) a.at(t, e);
                case "ln":
                    return (t, e) -> finiteFloat(Math.log((float) a.at(t, e)));
                // The YSM host returns radians for inverse trigonometric functions.
                case "acos":
                    return (t, e) -> finiteFloat(Math.acos((float) a.at(t, e)));
                case "asin":
                    return (t, e) -> finiteFloat(Math.asin((float) a.at(t, e)));
                case "atan":
                    return (t, e) -> finiteFloat(Math.atan((float) a.at(t, e)));
                case "hermite":
                case "hermite_blend":
                    return (t, e) -> hermite((float) a.at(t, e));
                case "min_angle":
                    return (t, e) -> ((a.at(t, e) + 180) % 360 + 360) % 360 - 180;
            }
        } else if (args.size() == 2) {
            Value b = args.get(1);
            switch (name) {
                case "min":
                    return (t, e) -> Math.min(a.at(t, e), b.at(t, e));
                case "max":
                    return (t, e) -> Math.max(a.at(t, e), b.at(t, e));
                case "pow":
                    return (t, e) -> Math.pow(a.at(t, e), b.at(t, e));
                case "mod":
                    return (t, e) -> a.at(t, e) % b.at(t, e);
                case "atan2":
                    return (t, e) -> HostAtan2.angle((float) a.at(t, e), (float) b.at(t, e));
            }
        } else {
            Value b = args.get(1), c = args.get(2);
            if ("clamp".equals(name))
                return (t, e) -> Math.min(Math.max(a.at(t, e), b.at(t, e)), c.at(t, e));
            if ("lerp".equals(name))
                return (t, e) -> {
                    double x = a.at(t, e);
                    return x + (b.at(t, e) - x) * c.at(t, e);
                };
            if ("lerprotate".equals(name))
                return (t, e) ->
                        lerpRotation((float) a.at(t, e), (float) b.at(t, e), (float) c.at(t, e));
        }
        throw invalid();
    }

    private static float finiteFloat(double raw) {
        float value = (float) raw;
        return Float.isFinite(value) ? value : 0;
    }

    // The author binding quantizes to the host's integer ceil/floor, including overflow.
    private static float hermite(float value) {
        int whole = (int) value;
        double x = value > (float) whole ? whole + 1 : whole;
        double blend = 3 * x * x - 2 * x * x * x;
        int result = (int) blend;
        return blend < result ? result - 1 : result;
    }

    // YSM calls Minecraft 1.20.1 Mth.atan2, whose lookup and residual differ from Math.atan2.
    private static final class HostAtan2 {
        private static final double bias = Double.longBitsToDouble(4805340802404319232L);
        private static final double[] asin = new double[257], cos = new double[257];

        static {
            for (int i = 0; i < asin.length; i++) {
                asin[i] = Math.asin(i / 256.0);
                cos[i] = Math.cos(asin[i]);
            }
        }

        static float angle(double y, double x) {
            double squared = x * x + y * y;
            if (!Double.isFinite(squared)) return 0;
            boolean negativeY = y < 0, negativeX = x < 0;
            if (negativeY) y = -y;
            if (negativeX) x = -x;
            boolean swapped = y > x;
            if (swapped) {
                double previous = x;
                x = y;
                y = previous;
            }
            double inverse =
                    Double.longBitsToDouble(
                            0x5fe6eb50c7b537aaL - (Double.doubleToRawLongBits(squared) >> 1));
            inverse *= 1.5 - .5 * squared * inverse * inverse;
            x *= inverse;
            y *= inverse;
            double rounded = bias + y;
            int i = (int) Double.doubleToRawLongBits(rounded);
            double residual = y * cos[i] - x * (rounded - bias);
            double angle = asin[i] + (6 + residual * residual) * residual * (1.0 / 6.0);
            if (swapped) angle = Math.PI / 2 - angle;
            if (negativeX) angle = Math.PI - angle;
            return (float) (negativeY ? -angle : angle);
        }
    }

    private static float wrapDegrees(float value) {
        value %= 360;
        if (value >= 180) return value - 360;
        if (value < -180) return value + 360;
        return value;
    }

    private static float lerpRotation(float from, float to, float amount) {
        from = wrapDegrees(from);
        to = wrapDegrees(to);
        float distance = from - to;
        if (Math.abs(distance) > 180) to = from + Math.copySign(360 - Math.abs(distance), distance);
        return finiteFloat(from + (to - from) * amount);
    }

    // YSM uses an exclusive upper bound and consumes no draw when both truncated bounds agree.
    private float randomInteger(int first, int second) {
        int lower = Math.min(first, second);
        long width = (long) Math.max(first, second) - lower;
        if (width == 0) return lower;
        if (width <= Integer.MAX_VALUE) return lower + random.nextInt((int) width);
        long bits, offset;
        do {
            bits = random.nextLong() >>> 1;
            offset = bits % width;
        } while (bits - offset + (width - 1) < 0);
        return (float) (lower + offset);
    }

    private static Value binary(String op, Value a, Value b) {
        switch (op) {
            case "+":
                return (t, e) -> a.at(t, e) + b.at(t, e);
            case "-":
                return (t, e) -> a.at(t, e) - b.at(t, e);
            case "*":
                return (t, e) -> a.at(t, e) * b.at(t, e);
            case "/":
                return (t, e) -> {
                    double numerator = a.at(t, e);
                    double denominator = b.at(t, e);
                    return denominator == 0 ? 0 : numerator / denominator;
                };
            case "==":
                return (t, e) -> a.at(t, e) == b.at(t, e) ? 1 : 0;
            case "!=":
                return (t, e) -> a.at(t, e) != b.at(t, e) ? 1 : 0;
            case "<":
                return (t, e) -> a.at(t, e) < b.at(t, e) ? 1 : 0;
            case "<=":
                return (t, e) -> a.at(t, e) <= b.at(t, e) ? 1 : 0;
            case ">":
                return (t, e) -> a.at(t, e) > b.at(t, e) ? 1 : 0;
            case ">=":
                return (t, e) -> a.at(t, e) >= b.at(t, e) ? 1 : 0;
            case "&&":
                return (t, e) -> a.at(t, e) != 0 && b.at(t, e) != 0 ? 1 : 0;
            case "||":
                return (t, e) -> a.at(t, e) != 0 || b.at(t, e) != 0 ? 1 : 0;
            default:
                throw new IllegalArgumentException(op);
        }
    }
}
