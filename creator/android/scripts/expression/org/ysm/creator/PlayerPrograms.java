package org.ysm.creator;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import com.elfmcys.ysm.expression.frontend.MolangNames;
import com.elfmcys.ysm.expression.host.ExpressionIdentityHash;
import com.elfmcys.ysm.expression.host.MathDeclarations;
import dev.semaweave.*;
import dev.semaweave.compilation.*;
import dev.semaweave.interpreter.*;
import dev.semaweave.program.*;
import dev.semaweave.registry.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.function.BiFunction;

/** 持有这一代模型的纯函数解释器。更换模型时关闭，以释放已绑定的采样程序。 */
public final class PlayerPrograms implements AutoCloseable {
    public static final class Inputs {
        float food;
        float time;
        int shoulders;
        int equipmentFlags;
    }

    private final Inputs inputs = new Inputs();
    private final Map<ProgramKey, InterpreterProgram> functions = new HashMap<>();
    private final InterpreterEnvironment<Inputs> environment;
    private final InterpreterInstance<Inputs> instance;
    private final InterpreterProgram[] samples;
    private final Frame frame = new Frame();
    private final SubjectBinding subject = new SubjectBinding() {};

    private static final class Frame implements ExecutionFrame {
        private int depth;
        public boolean actionAllowed() {
            return false;
        }
        public void beginTopLevel(boolean allowed) {
            depth = 0;
        }
        public void endTopLevel() {
            depth = 0;
        }
        public void enterUserFunction() {
            if (depth >= ExecutionLimits.DEFAULT.maxUserFunctionDepth())
                throw new IllegalArgumentException("Model function nesting limit");
            depth++;
        }
        public void exitUserFunction() {
            depth--;
        }
    }

    private static ProgramKey key(String name) {
        return new ProgramKey(ReadOnlyBytes.copyOf(name.getBytes(StandardCharsets.UTF_8)));
    }

    public PlayerPrograms(String[] names, String[] bodies, String[] calls) throws Exception {
        this(names, bodies, calls, null);
    }

    /** A stationary catalog subject, with its own world clock and named physics channels. */
    public PlayerPrograms(String[] names, String[] bodies, String[] calls,
            BiFunction<String, float[], Float> previewSpring) throws Exception {
        if (names.length != bodies.length)
            throw new IllegalArgumentException("Mismatched model functions");
        var hash = ExpressionIdentityHash.SHA_256;
        var registry = ExpressionRegistry
                               .builder(ContextTypes.create("bedrock:local-player", 1, Inputs.class, hash), hash)
                               .freeze();
        Map<String, String> sources = new LinkedHashMap<>();
        for (int i = 0; i < names.length; i++) {
            if (sources.put(MolangNames.userFunctionSymbol(names[i]), bodies[i]) != null)
                throw new IllegalArgumentException("Duplicate model function " + names[i]);
        }
        var bindings = new InterpreterFunctions() {
            public Reference bind(ProgramKey caller, SymbolKey name, int argumentCount) {
                if (!sources.containsKey(name.canonical()))
                    throw new IllegalArgumentException("Unknown " + name);
                return new Known(
                        key(name.canonical()), new DiagnosticLocation(name.canonical()), Optional.empty());
            }
            public Result acquire(Known reference) {
                return new Available(Objects.requireNonNull(functions.get(reference.key())));
            }
        };
        environment = new InterpreterEnvironment<>(
                registry, BindingPlan.identity(), CompilerOptions.DEFAULT, new Queries(previewSpring), bindings);
        var compiler = new MolangFrontend();
        var scalar =
                new UnionType(List.of(BuiltinType.UNSET, BuiltinType.BOOL, BuiltinType.F32, BuiltinType.STRING));
        samples = new InterpreterProgram[calls.length];
        var callSignature = new TopLevelEntrySignature(
                ProgramShape.F32, new EntryResult.Value(BuiltinType.F32), List.of(), List.of());
        var pending = new ArrayDeque<String>();
        for (int i = 0; i < calls.length; i++) {
            var model = compiler.compile(
                    calls[i], MolangFrontend.SourceMode.EXPRESSION, new MolangFrontend.SourceLocation(calls[i]));
            for (var ref : model.referencedSymbols())
                if (ref.domain() == ProgramNode.SymbolDomain.USER_FUNCTION)
                    pending.add(ref.name());
            samples[i] = environment.prepare(new InterpreterSource(key("sample/" + i), model.program(),
                    callSignature, new DiagnosticLocation(calls[i]), EntryPermissions.CONTEXT, Map.of()));
        }
        while (!pending.isEmpty()) {
            String symbol = pending.removeFirst();
            if (functions.containsKey(key(symbol)))
                continue;
            String body = sources.get(symbol);
            if (body == null)
                throw new IllegalArgumentException("Missing author function " + symbol);
            var model = compiler.compile(
                    body, MolangFrontend.SourceMode.USER_FUNCTION, new MolangFrontend.SourceLocation(symbol));
            var locals = new TreeSet<String>();
            for (var ref : model.referencedSymbols()) {
                if (ref.domain() == ProgramNode.SymbolDomain.LOCAL && !ref.name().equals("args"))
                    locals.add(ref.name());
                if (ref.domain() == ProgramNode.SymbolDomain.USER_FUNCTION)
                    pending.add(ref.name());
                if (ref.domain() == ProgramNode.SymbolDomain.INSTANCE)
                    throw new IllegalArgumentException(symbol + " requires shared model variable " + ref.name());
            }
            var slots = new ArrayList<LocalName>();
            for (String local : locals) slots.add(new LocalName(local));
            var signature = UserFunctionEntrySignature.inferred(
                    new SymbolKey(symbol), new LocalName("args"), scalar, slots);
            var source = new InterpreterSource(key(symbol), model.program(), signature,
                    new DiagnosticLocation(symbol), EntryPermissions.CONTEXT, Map.of());
            functions.put(source.key(), environment.prepare(source));
        }
        instance = environment.newInstance(ProviderInstanceTable.create(registry, Map.of()),
                environment.newRoamingState(RoamingRole.PRODUCER), InterpreterDiagnostics.NONE);
    }

    public void sample(float time, float food, float[] results) throws Throwable {
        sample(time, food, 0, results);
    }

    public void sample(float time, float food, int shoulders, float[] results) throws Throwable {
        sample(time, food, shoulders, 0, results);
    }

    public void sample(float time, float food, int shoulders, int equipmentFlags, float[] results)
            throws Throwable {
        if (results.length != samples.length)
            throw new IllegalArgumentException("Wrong number of bone samples");
        inputs.time = time;
        inputs.food = food;
        inputs.shoulders = shoulders;
        inputs.equipmentFlags = equipmentFlags;
        for (int i = 0; i < results.length; i++)
            results[i] = instance.executeFloat(samples[i], inputs, subject, frame, List.of());
    }

    public void close() {
        instance.close();
        environment.close();
    }

    /** 将使用常量实参的骨骼函数调用编译为基岩版资源包表达式。 */
    public static String[] bedrockBoneExpression(String[] names, String[] bodies, String call) throws Throwable {
        return new BedrockBoneExpression(names, bodies, call).compile();
    }

    public static String[] bedrockMotionExpression(String[] names, String[] bodies, String call,
            Function<String, String[]> spring) throws Exception {
        return new BedrockBoneExpression(names, bodies, call).motionExpression(spring);
    }

    public static String[] conditionalController(String source, String path) throws Exception {
        return ControllerBranch.compile(source, path);
    }

    public static String[] countdownController(String source, String path) throws Exception {
        return CountdownController.compile(source, path);
    }

    public static String[][] orderedController(String source, String path) throws Exception {
        return ControllerBranch.choices(source, path);
    }

    public static String[][] vanillaSwordSwing(String source, String path) throws Exception {
        return ControllerBranch.swordSwing(source, path);
    }

    public static String[][] useController(String source, String path) throws Exception {
        return UseControllerProgram.compile(source, path);
    }

    public static String[] controllerLeadingAssignment(String source, String path) throws Exception {
        return ControllerBranch.firstAssignment(source, path);
    }

    public static String[] controllerDistanceWheel(String source, String path) throws Exception {
        return ControllerBranch.distanceWheel(source, path);
    }

    private static final class Queries implements InterpreterBindings<Inputs> {
        private final BiFunction<String, float[], Float> previewSpring;

        Queries(BiFunction<String, float[], Float> previewSpring) {
            this.previewSpring = previewSpring;
        }
        public ChildContext<Inputs> derive(Invocation<Inputs> context, InterpretedValue target) {
            throw new IllegalArgumentException("Bone function requires another entity");
        }
        public Access<Inputs> bind(SymbolKey symbol, ProgramNode.AccessForm form, int count) {
            String name = symbol.canonical();
            Optional<MathIntrinsic> math = Optional.empty();
            if (form == ProgramNode.AccessForm.INVOKE) {
                for (var declaration : MathDeclarations.ALL)
                    if (declaration.key().equals(symbol) && declaration.operation().arity() == count) {
                        math = Optional.of(declaration.operation());
                        break;
                    }
            }
            final Optional<MathIntrinsic> intrinsic = math;
            boolean read = form == ProgramNode.AccessForm.READ && count == 0;
            boolean playerQuery = count == 0 && (read || form == ProgramNode.AccessForm.INVOKE);
            boolean previewClock = previewSpring != null && playerQuery && name.equals("query:time_stamp");
            boolean stationary = previewSpring != null && playerQuery && switch (name) {
                case "query:vertical_speed", "query:yaw_speed", "ysm:head_pitch", "ysm:head_yaw",
                        "ysm:input_vertical", "ysm:input_horizontal", "ysm:ground_speed2" -> true;
                default -> false;
            };
            boolean spring = previewSpring != null && name.equals("ysm:second_order")
                    && count == 5 && form == ProgramNode.AccessForm.INVOKE;
            ShoulderQuery shoulder = playerQuery ? ShoulderQuery.named(name) : null;
            PlayerItemQuery playerItem = playerQuery ? PlayerItemQuery.named(name) : null;
            if (intrinsic.isEmpty() && shoulder == null && playerItem == null && !previewClock && !stationary && !spring
                    && !(read && (name.equals("query:life_time") || name.equals("ysm:food_level"))))
                throw new IllegalArgumentException("Unsupported bone function query " + name);
            return new Access<Inputs>() {
                public boolean allowed(Invocation<Inputs> context) {
                    return true;
                }
                public InterpretedValue rejected() {
                    return InterpretedValue.unset();
                }
                public Optional<MathIntrinsic> mathIntrinsic() {
                    return intrinsic;
                }
                public <S> Expression<S> bind(
                        List<Expression<S>> args, Function<S, Invocation<Inputs>> invocation) {
                    if (intrinsic.isPresent())
                        throw new IllegalStateException("Expected an interpreter math node");
                    return state -> {
                        Inputs values = invocation.apply(state).context();
                        if (previewClock) return InterpretedValue.ofFloat((float) Math.floor(values.time * 20f));
                        if (stationary) return InterpretedValue.ofFloat(0);
                        if (spring) {
                            String channel = args.get(0).value(state).asString();
                            float[] params = new float[4];
                            for (int i = 0; i < params.length; i++) params[i] = args.get(i+1).number(state);
                            return InterpretedValue.ofFloat(previewSpring.apply(channel, params));
                        }
                        if (shoulder != null)
                            return shoulder.value(values.shoulders);
                        if (playerItem != null)
                            return InterpretedValue.ofBoolean((values.equipmentFlags & playerItem.mask) != 0);
                        return InterpretedValue.ofFloat(
                                name.equals("query:life_time") ? values.time : values.food);
                    };
                }
            };
        }
    }
}
