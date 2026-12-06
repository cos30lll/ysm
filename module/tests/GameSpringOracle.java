package org.ysm.bedrock;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import com.elfmcys.ysm.client.animation.physics.SecondOrder;
import com.elfmcys.ysm.expression.host.ExpressionIdentityHash;
import com.elfmcys.ysm.expression.host.MathDeclarations;
import dev.semaweave.*;
import dev.semaweave.compilation.*;
import dev.semaweave.interpreter.*;
import dev.semaweave.program.*;
import dev.semaweave.registry.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.ZipFile;
import java.util.function.Function;
import org.json.*;

/** Execute the actual generated program in the bundled YSM Molang frontend and Semaweave interpreter. */
public final class GameSpringOracle {
    public static final class Inputs {}
    static ProgramKey key(String name){return new ProgramKey(ReadOnlyBytes.copyOf(name.getBytes(StandardCharsets.UTF_8)));}
    static final class MathBindings implements InterpreterBindings<Inputs>{
        public ChildContext<Inputs> derive(Invocation<Inputs> context,InterpretedValue value){throw new AssertionError();}
        public Access<Inputs> bind(SymbolKey key,ProgramNode.AccessForm form,int n){
            // This older bundled frontend names its ceiling intrinsic differently.
            // Supply the 1.19.70 math.ceil name as an ordinary numeric host function.
            if(key.canonical().equals("math:ceil") && n==1)return new Access<Inputs>(){
                public boolean allowed(Invocation<Inputs> ctx){return true;}
                public InterpretedValue rejected(){return InterpretedValue.unset();}
                public <S> Expression<S> bind(List<Expression<S>> args,Function<S,Invocation<Inputs>> invocation){
                    return state->InterpretedValue.ofFloat((float)Math.ceil(args.get(0).number(state)));
                }
            };
            for(var declaration:MathDeclarations.ALL)if(declaration.key().equals(key)&& declaration.operation().arity()==n)
                return new Access<Inputs>(){
                    public boolean allowed(Invocation<Inputs> ctx){return true;}
                    public InterpretedValue rejected(){return InterpretedValue.unset();}
                    public Optional<MathIntrinsic> mathIntrinsic(){return Optional.of(declaration.operation());}
                    public <S> Expression<S> bind(List<Expression<S>> args,Function<S,Invocation<Inputs>> invocation){throw new AssertionError();}
                };
            throw new IllegalArgumentException("Not a math intrinsic: "+key);
        }
    }
    static final ExecutionFrame frame=new ExecutionFrame(){
        public boolean actionAllowed(){return false;}
        public void beginTopLevel(boolean allowed){}
        public void endTopLevel(){}
        public void enterUserFunction(){}
        public void exitUserFunction(){}
    };
    static final InterpreterFunctions functions=new InterpreterFunctions(){
        public Reference bind(ProgramKey caller,SymbolKey name,int count){throw new AssertionError(name);}
        public Result acquire(Known ref){throw new AssertionError(ref);}
    };
    public static void main(String[] args)throws Throwable{
        String authorCode="t.ysnew=(v.ysm_s7t??-1)<0;v.tail_custom=t.ysnew;";
        JSONArray migration=new JSONArray().put(authorCode+PlayerSpringBindings.program("9")+authorCode);
        JSONObject mixed=new JSONObject().put("pre_animation",migration);
        if(!PlayerSpringBindings.bind(mixed) || !migration.getString(0).startsWith(authorCode+"q.is_in_ui")
                || !migration.getString(0).endsWith(authorCode) || PlayerSpringBindings.bind(mixed))
            throw new AssertionError("Old spring migration changed an authored expression sharing its prefix");
        var hash=ExpressionIdentityHash.SHA_256;
        var registry=ExpressionRegistry.builder(ContextTypes.create("ysm:spring-test",1,Inputs.class,hash),hash).freeze();
        var environment=new InterpreterEnvironment<>(registry,BindingPlan.identity(),CompilerOptions.DEFAULT,new MathBindings(),functions);
        JSONArray pre=new JSONArray().put("variable.ysm_spring_37 = variable.ysm_phy_step;");
        PlayerSpringBindings.bind(new JSONObject().put("pre_animation",pre));
        var frontend=new MolangFrontend();
        float[][] frames={
                {0,.05f,3,2,.5f,0},{0,0,30,2,.5f,0},{.05f,.05f,8,2,.5f,.2f},{.05f,.05f,12,4,1,.75f},
                {.10f,.05f,5,4,1,.75f},{.15f,.05f,-7,1,0,1},{.55f,.4f,4,5,.3f,2},
                {.55f,0,-2,5,.3f,2},{.60f,.05f,6,0,1,1},{.70f,.1f,-2,3,.9f,0},
                {.01f,.05f,20,2,.5f,0},{.06f,.05f,0,2,.5f,0},{.11f,.05f,0,2,.5f,0},
                {.01f,0,19,0,.5f,1},{.16f,.05f,0,2,.5f,0}};
        int checked=0;float max=0;
        for(int sign:new int[]{37,-38}){
            SpringReference.reset();
            float[] published={0,0}, lastTime={-1,-1};
            try(var instance=environment.newInstance(ProviderInstanceTable.create(registry,Map.of()),
                    environment.newRoamingState(RoamingRole.PRODUCER),InterpreterDiagnostics.NONE)){
                for(int n=0;n<frames.length*2;n++){
                    boolean portrait=(n&1)==1;
                    float[] f=frames[n/2].clone();
                    if(portrait) {
                        f[0]=(float)(Math.ceil(f[0]*20)/20+.025);
                        f[2]=25-f[2];
                    }
                    String script="v.ysm_phy_clock="+f[0]+";v.ysm_phy_dt="+f[1]+";v.ysm_phy_step="+f[2]+
                            ";v.ysm_phy_frequency="+f[3]+";v.ysm_phy_damping="+f[4]+";v.ysm_phy_response="+f[5]+
                            ";v.ysm_phy_channel="+sign+";"+pre.getString(0).replace("q.is_in_ui",portrait?"1":"0")+"return v.ysm_spring_37;";
                    var model=frontend.compile(script,MolangFrontend.SourceMode.EXPRESSION,new MolangFrontend.SourceLocation("spring"));
                    List<LocalName> locals=new ArrayList<>();
                    for(var ref:model.referencedSymbols())if(ref.domain()==ProgramNode.SymbolDomain.LOCAL)locals.add(new LocalName(ref.name()));
                    var signature=new TopLevelEntrySignature(ProgramShape.F32,new EntryResult.Value(BuiltinType.F32),List.of(),locals);
                    var expression=environment.prepare(new InterpreterSource(key("frame"+checked),model.program(),signature,
                            new DiagnosticLocation("spring"),EntryPermissions.CONTEXT,Map.of()));
                    float actual=instance.executeFloat(expression,new Inputs(),new SubjectBinding(){},frame,List.of());
                    float expected=SpringReference.step(portrait?72:71,sign,f[0],f[1],f[2],f[3],f[4],f[5]);
                    // Integrate normal steps with the upstream solver. Repeating a published
                    // frame (or lacking a positive interval) must display its saved sample.
                    int view=portrait?1:0;
                    if(f[3]>0) {
                        boolean valid=sign<0 || f[1]>0;
                        if(lastTime[view]>=0 && (f[0]==lastTime[view] || (!valid && f[0]>lastTime[view])))
                            expected=published[view];
                        if(valid){lastTime[view]=f[0];published[view]=expected;}
                    }
                    float error=Math.abs(actual-expected);max=Math.max(max,error);
                    System.out.printf(Locale.ROOT,"%d %d %.3f %.8f %.8f%n",sign,checked,f[0],expected,actual);
                    if(!(error<=.0002f*Math.max(1,Math.abs(expected))))throw new AssertionError("spring mismatch "+error);
                    checked++;
                }
            }
        }
        environment.close();
        System.out.println("Passed "+checked+" frames, max absolute error "+max);
        if(args.length>=2)catalog(Paths.get(args[0]),Paths.get(args[1]),checked,max,
                args.length>2?Paths.get(args[2]):Paths.get("evidence/shared-player-scene/bedrock-11970-spring-oracle.json"));
    }

    static void catalog(Path list,Path root,int frames,float error,Path output)throws Exception{
        JSONArray sources=new JSONArray(Files.readString(list)),results=new JSONArray();
        Pattern old=Pattern.compile("variable\\.ysm_spring_([0-9]+) = variable\\.ysm_phy_step;");
        Pattern previousProgram=Pattern.compile("t\\.ysnew=\\(v\\.ysm_s([0-9]+)t\\?\\?-1\\)<0");
        Pattern splitProgram=Pattern.compile("q\\.is_in_ui\\?\\{t\\.ysnew=\\(v\\.ysm_u([0-9]+)t\\?\\?-1\\)<0");
        Pattern program=Pattern.compile("v\\.ysm_spring_([0-9]+)=\\(v\\.ysm_phy_frequency<=0");
        int variants=0,models=0,affected=0,sites=0;
        for(int i=0;i<sources.length();i++){
            JSONObject row=sources.getJSONObject(i);String source=row.getString("source");
            JSONArray packs=row.getJSONArray("packs");boolean hasCalls=false;
            for(int j=0;j<packs.length();j++){
                JSONObject pack=packs.getJSONObject(j);String f=pack.getString("file");
                try(ZipFile zip=new ZipFile(root.resolve(f.substring(f.indexOf("/outputs/")+"/outputs/".length())).toFile())){
                    JSONObject file=new JSONObject(new String(zip.getInputStream(zip.getEntry("entity/player.entity.json")).readAllBytes(),StandardCharsets.UTF_8));
                    JSONObject scripts=file.getJSONObject("minecraft:client_entity").getJSONObject("description").getJSONObject("scripts");
                    String before=scripts.toString();PlayerSpringBindings.bind(scripts);String after=scripts.toString();
                    List<String> prior=old.matcher(before).results().map(m->m.group(1)).toList();
                    if(prior.isEmpty())prior=previousProgram.matcher(before).results().map(m->m.group(1)).toList();
                    if(prior.isEmpty())prior=splitProgram.matcher(before).results().map(m->m.group(1)).toList();
                    List<String> resultsByPass=program.matcher(after).results().map(m->m.group(1)).toList();
                    List<String> now=new ArrayList<>();
                    for(int at=0;at<resultsByPass.size();at+=2) {
                        String id=resultsByPass.get(at);
                        if(!id.equals(resultsByPass.get(at+1)))throw new AssertionError(source+" different output by view");
                        now.add(id);
                    }
                    if(PlayerSpringBindings.bind(scripts) || !after.equals(scripts.toString()))throw new AssertionError(source+" repeated migration");
                    if(!prior.equals(now) || old.matcher(after).find())throw new AssertionError(source+" missing bindings");
                    results.put(new JSONObject().put("source",source).put("texture",pack.getString("texture"))
                            .put("callSites",now.size()).put("distinctChannels",new HashSet<>(now).size()));
                    sites+=now.size();variants++;if(!now.isEmpty()){affected++;hasCalls=true;}
                }
            }
            if(hasCalls)models++;
        }
        JSONObject result=new JSONObject().put("reference","Bundled YSM MolangFrontend and Semaweave VM vs BedrockActionRuntime.step. Only the documented 1.19 math.ceil name required a Java host intrinsic.")
                .put("frames",frames).put("maximumAbsoluteError",error).put("scenarios","Separate interpolated world and quantized portrait samples on one actor, with independent reference states. Both channel signs; cold, advancing, duplicate clock, changed parameters, clamped large dt, zero frequency, zero dt, clock rollback and invalid sample on rolled-back clock.")
                .put("catalogScope","Applied production PlayerSpringBindings.bind to each real ART-converted player definition. Compared every original result id to the resulting program id in order.")
                .put("sources",sources.length()).put("sourcesWithSprings",models).put("variants",variants)
                .put("variantsWithSprings",affected).put("totalCallSites",sites).put("byTexture",results);
        System.out.println("Catalog "+models+"/"+sources.length()+" authors, "+affected+"/"+variants+" variants, "+sites+" call sites");
        Files.writeString(output,result.toString(2)+"\n");
    }
    /** 用作者弹簧积分器独立计算期望输出，再与游戏端生成的表达式逐帧核对。 */
    private static final class SpringReference {
    private static final class Spring {
        final SecondOrder simulation;
        float lastTime = -1;
        float input;

        Spring(float input, float frequency, float damping, float response) {
            simulation = new SecondOrder(input, frequency, damping, response);
        }
    }

    private static final Map<Long, Map<Integer, Spring>> actors =
            new LinkedHashMap<Long, Map<Integer, Spring>>(16, .75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, Map<Integer, Spring>> entry) {
                    return size() > 256;
                }
            };


    public static synchronized float step(
            long actor,
            int id,
            float clock,
            float dt,
            float input,
            float frequency,
            float damping,
            float response) {
        if (!Float.isFinite(input)
                || !Float.isFinite(clock)
                || !Float.isFinite(dt)
                || !Float.isFinite(frequency)
                || !Float.isFinite(damping)
                || !Float.isFinite(response)
                || frequency <= 0
                || (id >= 0 && dt <= 0)) return input;
        boolean playerEvent = id < 0;
        if (playerEvent) id = -1 - id;
        Map<Integer, Spring> channels = actors.get(actor);
        if (channels == null) {
            channels = new HashMap<>();
            actors.put(actor, channels);
        }
        Spring spring = channels.get(id);
        boolean newChannel = spring == null || clock < spring.lastTime;
        if (newChannel) {
            spring = new Spring(input, frequency, damping, response);
            channels.put(id, spring);
        }
        if (playerEvent) {
            // Upstream PhysicsManager.update runs before player_init/player_update.
            // Advance the previous frame's input once, then retain every ordered write.
            if (!newChannel && clock > spring.lastTime)
                spring.simulation.update(Math.min(clock - spring.lastTime, .25f));
            spring.simulation.setArgs(input, frequency, damping, response);
            spring.lastTime = clock;
            spring.input = input;
        } else if (clock != spring.lastTime) {
            spring.simulation.setArgs(input, frequency, damping, response);
            spring.simulation.update(Math.min(dt, .25f));
            spring.lastTime = clock;
            spring.input = input;
        }
        float output = playerEvent && newChannel ? input : spring.simulation.getValue();
        return output;
    }

    public static synchronized void reset() {
        actors.clear();

    }

    }
}
