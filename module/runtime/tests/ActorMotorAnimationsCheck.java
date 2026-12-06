package org.ysm.bedrock;

import com.elfmcys.ysm.expression.frontend.MolangFrontend;
import com.elfmcys.ysm.client.animation.physics.SecondOrder;
import com.elfmcys.ysm.expression.host.ExpressionIdentityHash;
import dev.semaweave.*;
import dev.semaweave.compilation.*;
import dev.semaweave.interpreter.*;
import dev.semaweave.program.*;
import dev.semaweave.registry.*;
import java.util.*;
import org.json.*;

/** Feed identical ride frames to the compiled MoLang and the old renderer's synthesizer. */
final class ActorMotorAnimationsCheck {
    public static void main(String[] args) throws Throwable {
        JSONObject actor=new JSONObject().put("identifier","minecraft:boat").put("animations",new JSONObject());
        JSONArray pre=new JSONArray().put("v.ysm_mount_motor_input=v.rpm;");
        actor.put("scripts",new JSONObject().put("pre_animation",pre).put("animate",new JSONArray()));
        JSONObject card=new JSONObject().put(MountMotor.card,new JSONObject().put("event","test")
                .put("targets",new JSONArray().put("minecraft:boat")));
        ActorMotorAnimations.bind(actor,card);
        String first=actor.toString();
        ActorMotorAnimations.bind(actor,card);
        if(!first.equals(actor.toString()))throw new AssertionError("motor cache restaging");
        pre=actor.getJSONObject("scripts").getJSONArray("pre_animation");
        if(!pre.getString(0).equals("v.rpm=v.rpm??0;") || !pre.getString(1).equals("v.ysm_mount_motor_input=v.rpm;"))
            throw new AssertionError("throttle must exist before legacy input copy");
        StringBuilder program=new StringBuilder();
        for(int i=0;i<pre.length();i++)program.append(pre.getString(i));
        String source=program.toString().replace("q.life_time","v.clock").replace("q.ground_speed","v.speed")
                .replace("q.position(0)","v.px").replace("q.position(2)","v.pz")
                .replace("q.delta_time","v.interval").replace("q.average_frame_time(9)","v.period")
                .replace("q.has_any_family('ysm:motor')","0").replace("q.debug_output(v.ysm_motor_pitch)","0");
        var hash=ExpressionIdentityHash.SHA_256;
        var registry=ExpressionRegistry.builder(ContextTypes.create("ysm:motor",1,GameSpringOracle.Inputs.class,hash),hash).freeze();
        var frontend=new MolangFrontend();
        try(var env=new InterpreterEnvironment<>(registry,BindingPlan.identity(),CompilerOptions.DEFAULT,
                new GameSpringOracle.MathBindings(),GameSpringOracle.functions)){
            for(float throttle:new float[]{0,2.5f})for(int fps:new int[]{30,60,144})for(String output:new String[]{"rpm","wheel","pitch"}){
                MotorReference motor=new MotorReference();
                try(var instance=env.newInstance(ProviderInstanceTable.create(registry,Map.of()),
                        env.newRoamingState(RoamingRole.PRODUCER),InterpreterDiagnostics.NONE)){
                    int starts=0;double max=0;
                    for(int i=0;i<fps*2;i++){
                        int f=i/2;
                        float clock=f/(float)fps,speed=f<fps/3?0:12,x=Math.max(0,f-fps/3)*.2f;
                        List<Float> fired=new ArrayList<>();
                        long pose=motor.frame(clock,speed,throttle,x,0,fps,fired::add);
                        String result=output.equals("rpm")?"ysm_mount_motor_result":output.equals("wheel")?"ysm_mount_motor_wheel":"ysm_motor_pitch";
                        // Seed existing actor state just once. Each subsequent frame must
                        // preserve this input, including a second evaluation at the same time.
                        String seed=i==0 && throttle!=0?"v.rpm="+throttle+";":"";
                        String script=seed+"v.clock="+clock+";v.speed="+speed+";v.px="+x+";v.pz=0;v.interval="+(1f/fps)+
                                ";v.period="+(1f/fps)+";v.ysm_vehicle_rider=1;"+source+"return v."+result+";";
                        var model=frontend.compile(script,MolangFrontend.SourceMode.EXPRESSION,new MolangFrontend.SourceLocation("motor"));
                        List<LocalName> locals=new ArrayList<>();
                        for(var ref:model.referencedSymbols())if(ref.domain()==ProgramNode.SymbolDomain.LOCAL)locals.add(new LocalName(ref.name()));
                        var signature=new TopLevelEntrySignature(ProgramShape.F32,new EntryResult.Value(BuiltinType.F32),List.of(),locals);
                        var expression=env.prepare(new InterpreterSource(GameSpringOracle.key(output+fps+"-"+i),model.program(),signature,
                                new DiagnosticLocation("motor"),EntryPermissions.CONTEXT,Map.of()));
                        float actual=instance.executeFloat(expression,new GameSpringOracle.Inputs(),new SubjectBinding(){},GameSpringOracle.frame,List.of());
                        float expected=result.endsWith("pitch")?(fired.isEmpty()?0:fired.get(0)):
                                Float.intBitsToFloat(result.endsWith("wheel")?(int)pose:(int)(pose>>>32));
                        starts+=fired.size();
                        double err=Math.abs(actual-expected);max=Math.max(err,max);
                        if(!(err<=0.002*Math.max(1,Math.abs(expected))))throw new AssertionError(output+" "+fps+" frame "+i+" expected "+expected+" observed "+actual);
                    }
                    System.out.println("input "+throttle+" "+output+" "+fps+" Hz: max error "+max+", pulses "+starts);
                }
            }
        }
    }
    /** 复现参考模型的时间和油门输入，用于逐帧核对当前生成的游戏表达式。 */
    static final class MotorReference {

    interface Output {

        void play(float pitch);

    }



    private static final float period = .0083f, transition = .1f / 20;

    private final ReferenceSprings springs = new ReferenceSprings();

    private float initial = Float.NaN, offset, last = Float.NaN, x, z, turn, rpm, tickLeft;

    private boolean first = true;

    private long pose;



    long frame(float clock, float speed, float input, float px, float pz, int fps, Output sound) {

        if (!Float.isFinite(clock)

                || !Float.isFinite(speed)

                || !Float.isFinite(input)

                || !Float.isFinite(px)

                || !Float.isFinite(pz)

                || clock == last) return pose;

        if (Float.isNaN(initial)) {

            initial = clock;

            offset = transition;

            x = px;

            z = pz;

        }

        float time = clock - initial;

        springs.advance(time);

        // pre_parallel0 samples the preceding ride layer's values, before the timeline executes.

        pose =

                ((long) Float.floatToRawIntBits(rpm) << 32)

                        | (Float.floatToRawIntBits(turn) & 0xffffffffL);

        float phase = time - offset;

        if (phase >= 0 && (first || phase > period)) {

            first = false;

            if (phase > period) offset = time - phase % period;

            // Engine synthesizer authored by 羊毛 (MIT-0), from functions/motorSynth.molang.

            float drive = Math.min(5000, Math.max(0, input + speed * 200));

            float firstRpm = 200 + springs.sample("rpmsystem", drive, .1f, 1.1f, 0) % 700;

            float target = firstRpm + 300 * (float) Math.floor(input + speed * 200 / 700);

            rpm = springs.sample("realrpmsystem", target, 2, 1.2f, 0);

            tickLeft = Math.max(0, Math.min(5000, tickLeft - rpm));

            if (tickLeft < .1f) {

                sound.play(.5f + rpm / 1000);

                tickLeft = 5000;

            }

            // fn.move uses the subject's interpolated distance / frame interval, then divides by

            // display FPS.

            float dt = clock - last;

            if (fps > 0 && dt > 0) {

                float dx = px - x, dz = pz - z;

                float next = (turn - (float) Math.sqrt(dx * dx + dz * dz) / dt / fps * 60) % 360;

                turn = next >= 180 ? next - 360 : next < -180 ? next + 360 : next;

            }

        }

        last = clock;

        x = px;

        z = pz;

        return pose;

    }

}


private static final class ReferenceSprings {
    static final String clock = "variable.ysm_debug_clock";
    private final Map<String, SecondOrder> channels = new HashMap<>();
    private float lastTime = Float.NaN;

    void advance(float seconds) {
        if (!Float.isFinite(seconds)) return;
        if (seconds < lastTime) channels.clear();
        if (lastTime > 0 && seconds > lastTime) {
            float interval = seconds - lastTime;
            for (SecondOrder channel : channels.values()) channel.update(interval);
        }
        lastTime = seconds;
    }

    float sample(String name, float input, float frequency, float damping, float response) {
        if (name.isEmpty()) return 0;
        if (!Float.isFinite(input)
                || !Float.isFinite(frequency)
                || !Float.isFinite(damping)
                || !Float.isFinite(response)) return 0;
        SecondOrder channel = channels.get(name);
        if (channel == null) {
            channels.put(name, new SecondOrder(input, frequency, damping, response));
            return input;
        }
        channel.setArgs(input, frequency, damping, response);
        return channel.getValue();
    }
}

}
