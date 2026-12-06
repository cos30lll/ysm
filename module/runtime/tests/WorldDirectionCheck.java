package org.ysm.bedrock;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import com.elfmcys.ysm.expression.host.ExpressionIdentityHash;
import dev.semaweave.*;
import dev.semaweave.compilation.*;
import dev.semaweave.interpreter.*;
import dev.semaweave.program.*;
import dev.semaweave.registry.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipFile;
import org.json.*;
import static org.ysm.bedrock.GameSpringOracle.*;

/** Run on the directory of ART-converted .mcpack files using the author runtime's MoLang evaluator. */
public final class WorldDirectionCheck {
    record Sample(double time, int ui, int yaw, int x, int z, int forward, int sideways) {}
    static final List<Sample> SAMPLES=List.of(
            new Sample(10,0,0,5,5,0,0), new Sample(10.05,0,0,5,6,1,0),
            new Sample(10.05,1,90,0,0,1,0), new Sample(10.05,1,180,0,0,1,0),
            new Sample(10.025,0,180,5,5,1,0), new Sample(10.10,0,0,6,6,0,-1),
            new Sample(10.10,0,180,60,60,0,-1), new Sample(10.15,0,0,6,6,0,0),
            new Sample(.1,0,180,80,80,0,0), new Sample(.15,0,180,80,79,1,0));

    static String directions(JSONArray entries) throws Exception {
        StringBuilder code=new StringBuilder();
        for(int i=0;i<entries.length();i++){
            String line=entries.getString(i);
            if(line.startsWith("variable.ysm_view_yaw =") || line.startsWith("t.world =")
                    || line.startsWith("variable.ysm_step_length =") || line.startsWith("variable.ysm_forward_step =")
                    || line.startsWith("variable.ysm_input_vertical =") || line.startsWith("variable.ysm_input_horizontal ="))
                code.append(line);
        }
        return code.toString();
    }

    static float replay(String code,String reset,String bone,boolean old) throws Throwable {
        var hash=ExpressionIdentityHash.SHA_256;
        var registry=ExpressionRegistry.builder(ContextTypes.create("ysm:direction-test",1,Inputs.class,hash),hash).freeze();
        try(var env=new InterpreterEnvironment<>(registry,BindingPlan.identity(),CompilerOptions.DEFAULT,new MathBindings(),functions);
            var vm=env.newInstance(ProviderInstanceTable.create(registry,Map.of()),
                    env.newRoamingState(RoamingRole.PRODUCER),InterpreterDiagnostics.NONE)){
            StringBuilder session=new StringBuilder(reset);
            session.append("v.error=0;");
            for(int i=0;i<SAMPLES.size();i++){
                Sample s=SAMPLES.get(i);
                session.append(code.replace("query.head_y_rotation(0)",String.valueOf(s.yaw))
                        .replace("query.is_local_player","1").replace("query.is_in_ui",String.valueOf(s.ui))
                        .replace("query.life_time",String.valueOf(s.time)).replace("query.position(0)",String.valueOf(s.x))
                        .replace("query.position(2)",String.valueOf(s.z)));
                session.append("v.error=v.error+math.abs(v.ysm_input_vertical-(").append(s.forward)
                        .append("))+math.abs(v.ysm_input_horizontal-(").append(s.sideways).append("));");
                if(i==3)session.append("v.portrait_angle=").append(bone.replace("query.ground_speed","4")).append(';');
            }
            session.append("return ").append(old ? "v.portrait_angle;" : "v.error>0.0001?999:v.portrait_angle;");
            var model=new MolangFrontend().compile(session.toString(),MolangFrontend.SourceMode.EXPRESSION,
                    new MolangFrontend.SourceLocation("direction"));
            List<LocalName> vars=new ArrayList<>();
            for(var ref:model.referencedSymbols())if(ref.domain()==ProgramNode.SymbolDomain.LOCAL)vars.add(new LocalName(ref.name()));
            var sig=new TopLevelEntrySignature(ProgramShape.F32,new EntryResult.Value(BuiltinType.F32),List.of(),vars);
            var entry=env.prepare(new InterpreterSource(key("direction"),model.program(),sig,
                    new DiagnosticLocation("direction"),EntryPermissions.CONTEXT,Map.of()));
            return vm.executeFloat(entry,new Inputs(),new SubjectBinding(){},frame,List.of());
        }
    }

    static JSONObject read(ZipFile pack,String name)throws Exception {
        try(var input=pack.getInputStream(pack.getEntry(name))){
            return new JSONObject(new String(input.readAllBytes(),StandardCharsets.UTF_8));
        }
    }

    public static void main(String[] args)throws Throwable{
        int checked=0,directional=0,bones=0;
        try(var paths=Files.walk(Path.of(args[0]))){
            for(Path path:paths.filter(p->p.toString().endsWith(".mcpack")).toList())try(var pack=new ZipFile(path.toFile())){
                checked++;
                JSONObject scripts=read(pack,"entity/player.entity.json").getJSONObject("minecraft:client_entity")
                        .getJSONObject("description").getJSONObject("scripts");
                JSONArray pre=scripts.getJSONArray("pre_animation");
                String before=directions(pre);
                EntityBindings.player(pre);
                String after=directions(pre),once=pre.toString();
                EntityBindings.player(pre);
                if(!pre.toString().equals(once))throw new AssertionError("Repeated preparation: "+path);
                if(!before.contains("variable.ysm_forward_step ="))continue;
                String reset="";
                JSONArray init=scripts.getJSONArray("initialize");
                for(int i=0;i<init.length();i++)if(init.getString(i).startsWith("variable.ysm_step_clock = -1;"))reset=init.getString(i);
                if(reset.isEmpty())throw new AssertionError("Missing lifecycle reset: "+path);
                JSONObject clips=read(pack,"animations/ysm_player.animation.json").getJSONObject("animations");
                JSONObject runBones=clips.getJSONObject("animation.ysm.player.run").optJSONObject("bones");
                JSONObject body=runBones==null?null:runBones.optJSONObject("MAllbody");
                JSONArray rotation=body==null?null:body.optJSONArray("rotation");
                String angle=rotation==null?"0":rotation.optString(0);
                boolean magical=angle.contains("variable.ysm_input_vertical<-0.05?-1:1");
                if(!magical)angle="0";
                float prior=replay(before,reset,angle,true),current=replay(after,reset,angle,false);
                if(current!=(magical?36:0) || (magical && prior!=-36))throw new AssertionError(path+" "+prior+" -> "+current);
                directional++;
                if(magical)bones++;
            }
        }
        if(checked!=44 || directional!=11 || bones!=6)throw new AssertionError(List.of(checked,directional,bones));
        System.out.printf("PASS %d appearances, %d direction rigs x %d frames, %d author torso checks at -36 -> +36 degrees%n",
                checked,directional,SAMPLES.size(),bones);
    }
}
