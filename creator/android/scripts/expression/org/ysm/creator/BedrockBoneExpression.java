package org.ysm.creator;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import com.elfmcys.ysm.expression.frontend.MolangNames;
import dev.semaweave.ExecutionLimits;
import dev.semaweave.program.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/** 将骨骼采样函数编译为基岩版 pre_animation；其返回值和执行前置语句分别交给资源包生成器。 */
final class BedrockBoneExpression {
    private final String[] names, bodies;
    private final String call;
    private final Map<String, List<ProgramNode>> functions = new HashMap<>();
    private final Set<String> blocks = new HashSet<>();
    private final Set<String> inputs = new HashSet<>();
    private Function<String, String[]> spring;
    private static final Map<String, String> motionInputs = Map.of(
            "query:time_stamp", "query.time_stamp",
            "query:vertical_speed", "query.vertical_speed",
            "query:yaw_speed", "query.yaw_speed",
            "ysm:head_pitch", "query.target_x_rotation",
            "ysm:head_yaw", "query.target_y_rotation",
            "ysm:input_vertical", "variable.ysm_input_vertical",
            "ysm:input_horizontal", "variable.ysm_input_horizontal",
            "ysm:ground_speed2", "query.ground_speed");
    private static final String UNSET = "0.0";
    private static final String EMPTY_RECORD = "t.ysmfn_record";
    private static final String RECORD = "-0.5";
    private final Map<String, String> tags = new HashMap<>();
    private final Map<String, Set<Integer>> listTypes = new HashMap<>();
    private final Map<String, Set<String>> transfers = new HashMap<>();
    private record ListRead(String marker, String list, String index, String target) {}
    private final List<ListRead> reads = new ArrayList<>();
    private final Map<String, String> records = new HashMap<>();
    private final Map<String, Integer> members = new LinkedHashMap<>();
    private record RecordTest(String marker, String left, String right) {}
    private final List<RecordTest> recordTests = new ArrayList<>();
    private final List<String> strings =
            new ArrayList<>(List.of("", "empty", "red_blue", "blue", "green", "yellow_blue", "gray"));
    private final List<List<String>> lists = new ArrayList<>();
    private static final Pattern LIST_ARGUMENT =
            Pattern.compile("\\bargs\\b(?!\\s*\\[)", Pattern.CASE_INSENSITIVE);
    private final List<ProgramNode> roots;
    private int serial, depth, expandedCalls;
    private boolean depthCheck, tagged, recordMode;

    BedrockBoneExpression(String[] names, String[] bodies, String call) throws Exception {
        this.names = names;
        this.bodies = bodies;
        this.call = call;
        var source = new HashMap<String, String>();
        for (int i = 0; i < names.length; i++) source.put(MolangNames.userFunctionSymbol(names[i]), bodies[i]);
        var pending = new ArrayDeque<String>();
        roots = parse(call, MolangFrontend.SourceMode.EXPRESSION, call, pending);
        while (!pending.isEmpty()) {
            String name = pending.remove();
            if (!functions.containsKey(name))
                functions.put(name,
                        parse(Objects.requireNonNull(source.get(name), name),
                                MolangFrontend.SourceMode.USER_FUNCTION, name, pending));
        }
    }

    private List<ProgramNode> parse(
            String text, MolangFrontend.SourceMode mode, String location, Queue<String> pending) throws Exception {
        var program = new MolangFrontend().compile(text, mode, new MolangFrontend.SourceLocation(location));
        if (text.indexOf('{') >= 0)
            blocks.add(location);
        recordMode |= text.matches("(?is).*(?:\\b(?:t|temp)\\s*\\.\\s*[a-z_][a-z_0-9]*|\\))\\s*\\..*");
        tagged |= recordMode || text.indexOf('\'') >= 0 || text.indexOf('"') >= 0 || text.contains("??")
                || LIST_ARGUMENT.matcher(text).find();
        for (var ref : program.referencedSymbols()) {
            if (ref.domain() == ProgramNode.SymbolDomain.USER_FUNCTION)
                pending.add(ref.name());
            if (ref.domain() == ProgramNode.SymbolDomain.EXTERNAL) {
                inputs.add(ref.name());
                tagged |= ref.name().endsWith("_shoulder_parrot_variant");
            }
        }
        return PortableProgramCodecs.v1().decode(program.program()).roots();
    }

    String[] compile() throws Throwable {
        // 先用解释器检查可达的函数和查询，再决定使用离散输入查表或逐帧表达式。
        try (var interpreter = new PlayerPrograms(names, bodies, new String[] {call})) {
            if (!inputs.contains("query:life_time")) {
                return new String[] {"", FiniteInputTable.compile(interpreter, inputs)};
            }
            return inline();
        }
    }

    String[] motionExpression(Function<String, String[]> spring) {
        if (Collections.disjoint(inputs, motionInputs.keySet()) && !inputs.contains("ysm:second_order"))
            return null;
        this.spring = spring;
        return inline();
    }

    private String[] inline() {
        var code = new StringBuilder();
        String result = value(roots.get(0), new Scope(List.of()), code);
        String program = resolveRecords(resolveReads(code + "@result@" + result));
        int split = program.indexOf("@result@");
        String statements = program.substring(0, split);
        result = program.substring(split + 8);
        return depthCheck
                ? new String[] {"t.ysmfn_failed=0;" + statements, "(t.ysmfn_failed ? 0 : " + result + ")"}
                : new String[] {statements, result};
    }

    private String fresh() {
        return "t.ysmfn" + serial++;
    }

    // 数值与布尔使用标签 0，未定义为 -1，字符串使用正编号，参数列表从 -2 向下编号。
    // 标签与数据独立存储，避免类型编码改变浮点运算值。
    private String tag(String v) {
        return UNSET.equals(v) ? "-1" : tags.getOrDefault(v, "0");
    }
    private String record(String v) {
        return records.getOrDefault(v, EMPTY_RECORD);
    }

    private void copy(String to, String v, StringBuilder out) {
        out.append(to).append('=').append(v).append(';');
        if (tagged) {
            String type = tag(v), target = to + "_type";
            out.append(target).append('=').append(type).append(';');
            tags.put(to, target);
            rememberLists(to, v);
        }
        if (recordMode) {
            String target = to + "_record";
            out.append(target).append('=').append(record(v)).append(';');
            records.put(to, target);
        }
    }

    private void rememberLists(String to, String from) {
        if (to.equals(from))
            return;
        transfers.computeIfAbsent(from, k -> new HashSet<>()).add(to);
        for (int id : new ArrayList<>(listTypes.getOrDefault(from, Set.of()))) permit(to, id);
    }

    private void permit(String field, int id) {
        var pending = new ArrayDeque<String>();
        pending.add(field);
        while (!pending.isEmpty()) {
            String next = pending.removeFirst();
            if (listTypes.computeIfAbsent(next, k -> new HashSet<>()).add(id))
                pending.addAll(transfers.getOrDefault(next, Set.of()));
        }
    }

    private void storeLocal(String to, String v, StringBuilder out) {
        // 参数列表可能在此次调用结束后继续使用。赋值时要捕获列表元素，
        // 包括作为其他实参传递的嵌套列表。
        var types = listTypes.get(v);
        if (types == null || types.isEmpty()) {
            copy(to, v, out);
            return;
        }
        String source = fresh();
        copy(source, v, out);
        copy(to, source, out);
        for (int id : new TreeSet<>(types)) {
            var elements = new ArrayList<String>();
            out.append('(').append(tag(source)).append("==").append(-2 - id).append(")?{");
            for (String element : lists.get(id)) {
                String saved = fresh();
                storeLocal(saved, element, out);
                elements.add(saved);
            }
            int copy = lists.size();
            lists.add(elements);
            out.append(tag(to)).append('=').append(-2 - copy).append(";};");
            permit(to, copy);
        }
    }

    private String text(String numeric, String type, StringBuilder out) {
        String r = fresh();
        out.append(r).append('=').append(numeric).append(';');
        tags.put(r, type);
        return r;
    }
    private final class Scope {
        final List<String> args;
        final Map<String, String> locals = new HashMap<>();
        final String result = fresh(), done = fresh();
        boolean controlInValue;
        int list = -1;
        Scope(List<String> args) {
            this.args = args;
        }
        String local(String name) {
            return locals.computeIfAbsent(name, k -> fresh());
        }
    }

    private String invoke(ProgramNode.Symbol s, Scope caller, StringBuilder out) {
        var args = arguments(s.arguments(), caller, out);
        String name = s.ref().name();
        if (depth >= ExecutionLimits.DEFAULT.maxUserFunctionDepth()) {
            depthCheck = true;
            out.append("t.ysmfn_failed=1;");
            return "0";
        }
        if (++expandedCalls > 4096)
            throw unsupported("more than 4096 expanded function calls");
        if (depth > 0) {
            for (int i = 0; i < args.size(); i++) {
                String arg = args.get(i);
                if (arg.length() > 24) {
                    String at = fresh();
                    copy(at, arg, out);
                    args.set(i, at);
                }
            }
        }
        depth++;
        try {
            Scope scope = new Scope(args);
            var body = functions.get(name);
            if (body.size() == 1 && !blocks.contains(name) && body.get(0) instanceof ProgramNode.Control c
                    && c.operator() == ProgramNode.ControlOperator.RETURN && c.value().isPresent()) {
                var steps = new StringBuilder();
                String v = value(c.value().get(), scope, steps);
                for (String field : scope.locals.values()) copy(field, UNSET, out);
                out.append(steps);
                return v;
            }
            StringBuilder statements = new StringBuilder();
            sequence(body, scope, statements);
            // 同一调用点可能在循环中执行多次，每次都以独立的局部变量开始。
            for (String field : scope.locals.values()) copy(field, UNSET, out);
            out.append(scope.done).append("=0;");
            copy(scope.result, UNSET, out);
            out.append(statements);
            return scope.result;
        } finally {
            depth--;
        }
    }

    private void sequence(List<ProgramNode> body, Scope scope, StringBuilder out) {
        for (var node : body) {
            var steps = new StringBuilder();
            statement(node, scope, steps);
            if (steps.length() > 0)
                out.append("!").append(scope.done).append("?{").append(steps).append("};");
        }
    }

    private void statement(ProgramNode n, Scope scope, StringBuilder out) {
        if (n instanceof ProgramNode.Block b)
            sequence(b.children(), scope, out);
        else if (n instanceof ProgramNode.Control c) {
            if (c.operator() == ProgramNode.ControlOperator.RETURN) {
                String v = c.value().isPresent() ? value(c.value().get(), scope, out) : UNSET;
                if (scope.controlInValue)
                    out.append("!").append(scope.done).append("?{");
                copy(scope.result, v, out);
                out.append(scope.done).append("=1;");
                if (scope.controlInValue)
                    out.append("};");
            } else
                out.append(c.operator() == ProgramNode.ControlOperator.BREAK ? "break;" : "continue;");
        } else if (n instanceof ProgramNode.Conditional c) {
            String condition = value(c.condition(), scope, out);
            Float known = constant(condition);
            if (known != null) {
                statement(known != 0 ? c.ifTrue() : c.ifFalse(), scope, out);
                return;
            }
            var yes = new StringBuilder();
            var no = new StringBuilder();
            statement(c.ifTrue(), scope, yes);
            statement(c.ifFalse(), scope, no);
            if (yes.length() > 0 || no.length() > 0) {
                if (yes.length() == 0) out.append("!(").append(condition).append(")?{").append(no);
                else {
                    out.append(condition).append("?{").append(yes);
                    if (no.length() > 0) out.append("}:{").append(no);
                }
                out.append("};");
            }
        } else if (n instanceof ProgramNode.Loop loop) {
            String count = value(loop.count(), scope, out);
            out.append("loop(").append(count).append(",{");
            statement(loop.body(), scope, out);
            finishLoop(scope, out);
        } else if (n instanceof ProgramNode.ForEach loop) {
            if (arguments(loop.iterable()))
                each(scope.args, loop, scope, out);
            else {
                String iterable = value(loop.iterable(), scope, out), type = tag(iterable), saved = fresh();
                out.append(saved).append('=').append(type).append(';');
                for (int i : possibleLists(type, lists.size())) {
                    out.append('(').append(saved).append("==").append(-2 - i).append(")?{");
                    each(lists.get(i), loop, scope, out);
                    out.append("};");
                }
            }
        } else if (n instanceof ProgramNode.Assignment a && a.target() instanceof ProgramNode.Symbol s
                && s.ref().domain() == ProgramNode.SymbolDomain.LOCAL && !s.ref().name().equals("args")) {
            String v = value(a.value(), scope, out), local = scope.local(s.ref().name());
            if (scope.controlInValue)
                out.append("!").append(scope.done).append("?{");
            storeLocal(local, v, out);
            copy(scope.result, local, out);
            if (scope.controlInValue)
                out.append("};");
        } else if (n instanceof ProgramNode.Assignment a && a.target() instanceof ProgramNode.Member m) {
            String v = memberAssignment(m, a.value(), scope, out);
            copy(scope.result, v, out);
        } else {
            String v = value(n, scope, out);
            if (scope.controlInValue)
                out.append("!").append(scope.done).append("?{");
            copy(scope.result, v, out);
            if (scope.controlInValue)
                out.append("};");
        }
    }

    private void each(List<String> elements, ProgramNode.ForEach loop, Scope scope, StringBuilder out) {
        String at = fresh(), local = scope.local(loop.local().name());
        out.append(at).append("=0;loop(").append(elements.size()).append(",{");
        copy(local, index(elements, at), out);
        out.append(at).append('=').append(at).append("+1;");
        statement(loop.body(), scope, out);
        finishLoop(scope, out);
    }

    private void finishLoop(Scope s, StringBuilder out) {
        out.append(s.done).append("?break;});!").append(s.done).append("?{");
        copy(s.result, UNSET, out);
        out.append("};");
    }

    private static boolean arguments(ProgramNode n) {
        return n instanceof ProgramNode.Symbol s && s.ref().domain() == ProgramNode.SymbolDomain.LOCAL
                && s.ref().name().equals("args");
    }

    private List<String> arguments(List<ProgramNode> nodes, Scope scope, StringBuilder out) {
        var values = new ArrayList<String>();
        for (var node : nodes) {
            var steps = new StringBuilder();
            String v = value(node, scope, steps);
            if (steps.length() > 0) {
                for (int i = 0; i < values.size(); i++) {
                    String arg = values.get(i);
                    if (constant(arg) == null) {
                        String snap = fresh();
                        copy(snap, arg, out);
                        values.set(i, snap);
                    }
                }
                out.append(steps);
            }
            values.add(v);
        }
        return values;
    }

    private String index(List<String> args, String at) {
        if (args.isEmpty())
            return UNSET;
        String choice = AuthorProgramSyntax.select(at, args);
        String outside = at + " <= -1 || " + at + " >= " + args.size();
        String result = "(" + outside + " ? 0 : " + choice + ")";
        if (tagged) {
            var types = new ArrayList<String>();
            for (String arg : args) types.add(tag(arg));
            tags.put(result, "(" + outside + " ? -1 : " + AuthorProgramSyntax.select(at, types) + ")");
            for (String arg : args) rememberLists(result, arg);
        }
        return result;
    }

    private static List<Integer> possibleLists(String type, int count) {
        var possible = new ArrayList<Integer>();
        Float known = constant(type);
        for (int i = 0; i < count; i++)
            if (known == null || known == -2 - i)
                possible.add(i);
        return possible;
    }

    private String listIndex(String list, String at, StringBuilder out) {
        String selected = fresh();
        copy(selected, UNSET, out);
        String marker = "@list" + reads.size() + "@";
        reads.add(new ListRead(marker, list, at, selected));
        out.append(marker);
        for (int i : listTypes.getOrDefault(list, Set.of()))
            for (String arg : lists.get(i)) rememberLists(selected, arg);
        return selected;
    }

    private String resolveReads(String code) {
        // 本轮稍后的赋值可能决定下轮初始读取的列表，
        // 因此要收集完整的赋值和复制关系，再解析索引。
        for (int pass = 0; pass <= reads.size(); pass++)
            for (var read : reads)
                for (int id : new ArrayList<>(listTypes.getOrDefault(read.list, Set.of())))
                    for (String arg : lists.get(id)) rememberLists(read.target, arg);
        for (var read : reads) {
            var out = new StringBuilder();
            for (int id : new TreeSet<>(listTypes.getOrDefault(read.list, Set.of()))) {
                out.append('(').append(tag(read.list)).append("==").append(-2 - id).append(")?{");
                copy(read.target, index(lists.get(id), read.index), out);
                out.append("};");
            }
            code = code.replace(read.marker, out.toString());
        }
        return code;
    }

    private String memberAssignment(ProgramNode.Member member, ProgramNode rhs, Scope scope, StringBuilder out) {
        if (!(member.target() instanceof ProgramNode.Symbol s)
                || s.ref().domain() != ProgramNode.SymbolDomain.LOCAL || arguments(s))
            throw unsupported("non-local record assignment");
        String v = value(rhs, scope, out), owner = value(s, scope, out), field = record(owner);
        String key = "p" + members.computeIfAbsent(member.member(), k -> members.size());
        out.append('(')
                .append(tag(owner))
                .append("!=")
                .append(RECORD)
                .append(")?{")
                .append(field)
                .append('=')
                .append(EMPTY_RECORD)
                .append(";};");
        out.append(owner).append("=1;").append(tag(owner)).append('=').append(RECORD).append(';');
        out.append(field)
                .append('.')
                .append(key)
                .append("v=")
                .append(v)
                .append(';')
                .append(field)
                .append('.')
                .append(key)
                .append("k=")
                .append(tag(v))
                .append(';');
        return v;
    }

    private String member(ProgramNode.Member member, Scope scope, StringBuilder out) {
        String v = value(member.target(), scope, out);
        if (!recordMode)
            return UNSET;
        String r = fresh(),
               field = record(v) + ".p" + members.computeIfAbsent(member.member(), k -> members.size());
        out.append(r).append("=(").append(field).append("v ?? 0);");
        tags.put(r, "(" + field + "k ?? -1)");
        return r;
    }

    private String resolveRecords(String code) {
        if (!recordMode)
            return code;
        for (var test : recordTests) {
            var conditions = new ArrayList<String>();
            for (int i = 0; i < members.size(); i++) {
                String a = test.left + ".p" + i, b = test.right + ".p" + i;
                String at = "(" + a + "k ?? -1)", bt = "(" + b + "k ?? -1)";
                conditions.add("((" + at + " == -1 || " + bt + " == -1) ? " + at + " == " + bt + " : ((" + at
                        + " > 0 && " + bt + " > 0) ? " + at + " == " + bt + " : (" + a + "v ?? 0) == (" + b
                        + "v ?? 0)))");
            }
            code = code.replace(
                    test.marker, conditions.isEmpty() ? "1" : "(" + String.join(" && ", conditions) + ")");
        }
        return EMPTY_RECORD + ".init=0;" + code;
    }

    private String equals(String a, String b, int listCount) {
        String l = tag(a), r = tag(b), numeric = "(" + a + " == " + b + ")";
        if (l.equals("0") || r.equals("0"))
            return numeric;
        String same = "(" + l + " > 0 && " + r + " > 0 ? " + l + " == " + r + " : " + numeric + ")";
        if (recordMode) {
            String marker = "@record" + recordTests.size() + "@";
            recordTests.add(new RecordTest(marker, record(a), record(b)));
            same = "((" + l + " == " + RECORD + " && " + r + " == " + RECORD + ") ? " + marker + " : ((" + l
                    + " == " + RECORD + " && (" + r + " < -1 || " + r + " > 0) || " + r + " == " + RECORD
                    + " && (" + l + " < -1 || " + l + " > 0)) ? 0 : " + same + "))";
        }
        if (listCount == 0)
            return same;
        String listEquality = "0";
        for (int i : new TreeSet<>(listTypes.getOrDefault(a, Set.of())))
            for (int j : new TreeSet<>(listTypes.getOrDefault(b, Set.of()))) {
                if (i >= listCount || j >= listCount)
                    continue;
                var left = lists.get(i);
                var right = lists.get(j);
                if (left.size() != right.size())
                    continue;
                String contents = "1";
                if (i != j) {
                    List<String> equal = new ArrayList<>();
                    for (int k = 0; k < left.size(); k++)
                        equal.add(equals(left.get(k), right.get(k), Math.max(i, j)));
                    if (!equal.isEmpty())
                        contents = "(" + String.join(" && ", equal) + ")";
                }
                listEquality = "((" + l + " == " + (-2 - i) + " && " + r + " == " + (-2 - j) + ") ? " + contents
                        + " : " + listEquality + ")";
            }
        return "((" + l + " < -1 && " + r + " < -1) ? " + listEquality + " : ((" + l + " < -1 && " + r + " > 0 || "
                + r + " < -1 && " + l + " > 0) ? 0 : " + same + "))";
    }

    private static Float constant(String expression) {
        char first = expression.charAt(0);
        if (first != '-' && (first < '0' || first > '9'))
            return null;
        try {
            return Float.valueOf(expression);
        } catch (NumberFormatException notConstant) {
            return null;
        }
    }

    private String value(ProgramNode n, Scope scope, StringBuilder out) {
        if (n instanceof ProgramNode.Block b) {
            scope.controlInValue = true;
            sequence(b.children(), scope, out);
            String result = fresh();
            copy(result, scope.result, out);
            return result;
        }
        if (n instanceof ProgramNode.Assignment a && a.target() instanceof ProgramNode.Symbol s
                && s.ref().domain() == ProgramNode.SymbolDomain.LOCAL && !s.ref().name().equals("args")) {
            String v = value(a.value(), scope, out), local = scope.local(s.ref().name());
            storeLocal(local, v, out);
            String snapshot = fresh();
            copy(snapshot, local, out);
            return snapshot;
        }
        if (n instanceof ProgramNode.Assignment a && a.target() instanceof ProgramNode.Member m)
            return memberAssignment(m, a.value(), scope, out);
        if (n instanceof ProgramNode.F32 f)
            return AuthorProgramSyntax.numberText(f.value());
        if (n instanceof ProgramNode.Unset)
            return UNSET;
        if (n instanceof ProgramNode.Bool b)
            return b.value() ? "1" : "0";
        if (n instanceof ProgramNode.StringLiteral literal) {
            String content = literal.value();
            if (!strings.contains(content))
                strings.add(content);
            return text(content.isEmpty() ? "0" : "1", Integer.toString(1 + strings.indexOf(content)), out);
        }
        String shoulder = ShoulderQuery.bedrockScalar(n);
        if (shoulder != null)
            return shoulder;
        String item = PlayerItemQuery.bedrockScalar(n);
        if (item != null)
            return item;
        if (n instanceof ProgramNode.Index i && arguments(i.target())) {
            if (i.index() instanceof ProgramNode.F32 literal) {
                int at = (int) literal.value();
                return at < 0 || at >= scope.args.size() ? UNSET : scope.args.get(at);
            }
            String at = fresh(), expr = value(i.index(), scope, out);
            out.append(at).append('=').append(expr).append(';');
            return index(scope.args, at);
        }
        if (n instanceof ProgramNode.Index i) {
            String list = value(i.target(), scope, out), at = value(i.index(), scope, out);
            return listIndex(list, at, out);
        }
        if (n instanceof ProgramNode.Member m)
            return member(m, scope, out);
        if (n instanceof ProgramNode.Unary u) {
            String op = switch (u.operator()) {
                case POSITIVE -> "";
                case NEGATE -> "-";
                case LOGICAL_NOT -> "!";
            };
            String operand = value(u.operand(), scope, out);
            Float a = constant(operand);
            if (a != null)
                return AuthorProgramSyntax.numberText(switch (u.operator()) {
                    case POSITIVE -> a;
                    case NEGATE -> -a;
                    case LOGICAL_NOT -> a == 0 ? 1 : 0;
                });
            return "(" + op + operand + ")";
        }
        if (n instanceof ProgramNode.Binary b) {
            var op = switch (b.operator()) {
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
            String a = value(b.left(), scope, out);
            var branch = new StringBuilder();
            String next = value(b.right(), scope, branch);
            if (branch.length() > 0 && (op.equals("&&") || op.equals("||"))) {
                String r = fresh();
                out.append(r)
                        .append("=(")
                        .append(a)
                        .append("!=0);")
                        .append(op.equals("||") ? "!" : "")
                        .append(r)
                        .append("?{")
                        .append(branch)
                        .append(r)
                        .append("=(")
                        .append(next)
                        .append("!=0);};");
                return r;
            }
            if (branch.length() > 0 && constant(a) == null) {
                String snap = fresh();
                copy(snap, a, out);
                a = snap;
            }
            out.append(branch);
            if (tagged && (op.equals("==") || op.equals("!=")) && !tag(a).equals("0") && !tag(next).equals("0")) {
                String equal = equals(a, next, lists.size());
                return op.equals("==") ? equal : "(!" + equal + ")";
            }
            Float l = constant(a), r = constant(next);
            if (l != null && r != null) {
                float folded = switch (b.operator()) {
                    case ADD -> l + r;
                    case SUB -> l - r;
                    case MUL -> l* r;
                    case DIV -> l / r;
                    case AND -> l != 0 && r != 0 ? 1 : 0;
                    case OR -> l != 0 || r != 0 ? 1 : 0;
                    case LT -> l < r ? 1 : 0;
                    case LTE -> l <= r ? 1 : 0;
                    case GT -> l > r ? 1 : 0;
                    case GTE -> l >= r ? 1 : 0;
                    case EQ -> l.floatValue() == r.floatValue() ? 1 : 0;
                    case NEQ -> l.floatValue() != r.floatValue() ? 1 : 0;
                };
                if (Float.isFinite(folded))
                    return AuthorProgramSyntax.numberText(folded);
            }
            return "(" + a + " " + op + " " + next + ")";
        }
        if (n instanceof ProgramNode.Conditional c) {
            String test = value(c.condition(), scope, out);
            Float known = constant(test);
            if (known != null)
                return value(known != 0 ? c.ifTrue() : c.ifFalse(), scope, out);
            var yes = new StringBuilder();
            var no = new StringBuilder();
            String a = value(c.ifTrue(), scope, yes), b = value(c.ifFalse(), scope, no);
            return choice(test, yes, a, no, b, out);
        }
        if (n instanceof ProgramNode.Coalesce c) {
            String a = value(c.left(), scope, out), type = tag(a);
            if (type.equals("-1"))
                return value(c.right(), scope, out);
            if (constant(type) != null)
                return a;
            var no = new StringBuilder();
            String b = value(c.right(), scope, no);
            return choice(type + " != -1", new StringBuilder(), a, no, b, out);
        }
        if (n instanceof ProgramNode.Symbol s) {
            if (s.ref().domain() == ProgramNode.SymbolDomain.USER_FUNCTION)
                return invoke(s, scope, out);
            if (arguments(s)) {
                if (scope.list < 0) {
                    scope.list = lists.size();
                    lists.add(scope.args);
                }
                String v = text(scope.args.isEmpty() ? "0" : "1", Integer.toString(-2 - scope.list), out);
                permit(v, scope.list);
                return v;
            }
            if (s.ref().domain() == ProgramNode.SymbolDomain.LOCAL && !s.ref().name().equals("args")) {
                String local = scope.local(s.ref().name());
                if (tagged)
                    tags.put(local, local + "_type");
                if (recordMode)
                    records.put(local, local + "_record");
                return local;
            }
            ShoulderQuery bird = ShoulderQuery.named(s.ref().name());
            if (bird != null && bird.variant)
                return text("1",
                        "("
                                + (bird.shift == 0 ? FiniteInputTable.Dimension.LEFT
                                                   : FiniteInputTable.Dimension.RIGHT)
                                        .field
                                + "+2)",
                        out);
            if (s.ref().name().equals("query:life_time"))
                return "query.life_time";
            if (s.ref().name().equals("ysm:food_level"))
                return FiniteInputTable.Dimension.FOOD.field;
            String input = motionInputs.get(s.ref().name());
            if (input != null && s.arguments().isEmpty())
                return input;
            if (s.ref().name().equals("ysm:second_order") && spring != null)
                return sampleSpring(s.arguments(), scope, out);
            if (s.ref().name().startsWith("math:"))
                return math(s.ref().name().substring(5), s.arguments(), scope, out);
        }
        if (n instanceof ProgramNode.Math m) {
            String name = switch (m.operator()) {
                case COS_DEGREES -> "cos";
                case SIN_DEGREES -> "sin";
                case WRAP_DEGREES -> "min_angle";
                case REMAINDER -> "mod";
                default -> m.operator().name().toLowerCase(Locale.ROOT);
            };
            return math(name, m.arguments(), scope, out);
        }
        throw unsupported(n.getClass().getSimpleName());
    }

    private String sampleSpring(List<ProgramNode> args, Scope scope, StringBuilder out) {
        if (args.size() != 5 || !(args.get(0) instanceof ProgramNode.StringLiteral name)
                || name.value().isEmpty() || name.value().contains("'") || name.value().contains("\\"))
            throw unsupported("second_order requires a literal spring name and four numbers");
        List<String> values = arguments(args.subList(1, 5), scope, out);
        String expression = "ysm.second_order('" + name.value() + "'," + String.join(",", values) + ")";
        String[] instructions = spring.apply(expression);
        for (int i = 0; i < instructions.length - 1; i++) out.append(instructions[i]);
        // 后续操作可能再次使用相同名称。先保留本次返回值，再执行后续操作。
        String result = fresh();
        out.append(result).append('=').append(instructions[instructions.length - 1]).append(';');
        return result;
    }

    private String choice(
            String test, StringBuilder yes, String a, StringBuilder no, String b, StringBuilder out) {
        if (yes.length() == 0 && no.length() == 0 && (!tagged || tag(a).equals(tag(b)))) {
            String r = "(" + test + " ? " + a + " : " + b + ")";
            if (tagged) {
                tags.put(r, tag(a));
                rememberLists(r, a);
                rememberLists(r, b);
            }
            return r;
        }
        String r = fresh();
        out.append('(').append(test).append(")?{").append(yes);
        copy(r, a, out);
        out.append("}:{").append(no);
        copy(r, b, out);
        out.append("};");
        return r;
    }

    private String math(String name, List<ProgramNode> args, Scope scope, StringBuilder out) {
        var values = arguments(args, scope, out);
        if (name.equals("min_angle")) {
            String r = fresh();
            out.append(r).append("=math.mod(").append(values.get(0)).append(",360);");
            return "(" + r + " + 360 * ((" + r + " < -180) - (" + r + " >= 180)))";
        }
        return "math." + name + "(" + String.join(",", values) + ")";
    }

    private IllegalArgumentException unsupported(String why) {
        return new IllegalArgumentException("Bedrock 1.19 cannot compile " + call + " with " + why);
    }
}
