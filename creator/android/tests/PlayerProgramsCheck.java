import java.nio.file.*;
import java.util.Arrays;
import org.ysm.creator.PlayerPrograms;
import org.ysm.creator.PlayerHandlerCompiler;

public final class PlayerProgramsCheck {
    private static void check(PlayerPrograms model, float time, float food, float... expected) throws Throwable {
        float[] actual = new float[expected.length];
        model.sample(time, food, actual);
        if (!Arrays.equals(expected, actual)) throw new AssertionError(Arrays.toString(actual));
    }
    public static void main(String[] args) throws Throwable {
        String halo = new String(Files.readAllBytes(Paths.get(args[0])), java.nio.charset.StandardCharsets.UTF_8);
        try (var model = new PlayerPrograms(new String[]{"halo_battery_indicator","nested"},
                new String[]{halo, "t.x = 0; loop(3, {t.x=t.x+1;}); return fn.halo_battery_indicator(t.x);"},
                new String[]{"fn.halo_battery_indicator(1)", "fn.halo_battery_indicator(2)",
                    "fn.nested()", "fn.halo_battery_indicator(4)"})) {
            check(model, 0, 20, 1,1,1,1);
            check(model, 0, 9, 1,1,1,0);
            check(model, 0, 7, 1,1,0,0);
            check(model, .3f, 4, 1,0,0,0);
            check(model, .8f, 4, 0,0,0,0);
            check(model, .3f, 1, 0,0,0,0);
            check(model, .6f, 1, 1,0,0,0);
        }
        System.out.println("PASS author halo, 7 clock/food pairs, nested call with local and loop");
        shoulders();
        chargedCrossbows();
    }

    private static void chargedCrossbows() throws Throwable {
        String main="ysm.mainhand_charged_crossbow",off="ysm.offhand_charged_crossbow";
        String[] calls={"fn.loaded() ? 1 : 0",off+"() ? 1 : 0","ysm.has_left_shoulder_parrot ? 1 : 0",
                "ysm.is_fishing ? 1 : 0","ysm.is_fishing() ? 1 : 0"};
        try(var model=new PlayerPrograms(new String[]{"loaded"},new String[]{"return "+main+";"},calls)) {
            float[] values=new float[calls.length];
            for(int mask=0;mask<8;mask++)for(int shoulder: new int[]{0,1,0x50,0x52}) {
                model.sample(3,19,shoulder,mask,values);
                float[] expected={mask&1,(mask>>1)&1,(shoulder&15)>0 ? 1 : 0,(mask>>2)&1,(mask>>2)&1};
                if(!Arrays.equals(values,expected))throw new AssertionError(Arrays.toString(values));
            }
        }
        String predicate=main+"() && !"+off+" && ysm.is_fishing()";
        String body=predicate+" ? {ctrl.set_animation('hold_loaded'); ctrl.set_beginning_transition_length(0.2);"
                +" return ctrl.state_continue;}; ctrl.set_beginning_transition_length(0.1); return ctrl.state_bypass;";
        String branch=PlayerPrograms.conditionalController(body,"crossbow-controller")[0];
        String handler=String.join(" ",PlayerHandlerCompiler.compile("v.loaded = "+predicate+";","crossbow-handler",s->null,(b,a)->null));
        for(String source:new String[]{branch,handler})
            if(!source.contains("variable.ysm_mainhand_charged_crossbow") || !source.contains("variable.ysm_offhand_charged_crossbow")
                    || !source.contains("variable.ysm_is_fishing") || !source.contains("&&") || !source.contains("!"))throw new AssertionError(source);
        System.out.println("PASS 32 crossbow, fishing and shoulder combinations, zero-argument call and read, nested function, handler and controller");
    }

    private static void shoulders() throws Throwable {
        String[] colors={"empty","red_blue","blue","green","yellow_blue","gray"};
        String left="ysm.left_shoulder_parrot_variant",right="ysm.right_shoulder_parrot_variant";
        String[] calls=new String[9];
        for(int i=0;i<colors.length;i++)calls[i]="fn.left_colour() == '"+colors[i]+"' ? 1 : 0";
        calls[6]=left+" == "+right+" ? 1 : 0";
        calls[7]="ysm.has_left_shoulder_parrot ? 1 : 0";
        calls[8]="ysm.has_right_shoulder_parrot ? 1 : 0";
        try(var model=new PlayerPrograms(new String[]{"left_colour"},new String[]{"t.colour = "+left+"; return t.colour;"},calls)) {
            float[] result=new float[calls.length];
            for(int l=0;l<6;l++)for(int r=0;r<6;r++) {
                model.sample(1,20,l|(r<<4),result);
                for(int i=0;i<6;i++)if(result[i]!=(i==l?1:0))throw new AssertionError(Arrays.toString(result));
                if(result[6]!=(l==r?1:0) || result[7]!=(l>0?1:0) || result[8]!=(r>0?1:0))
                    throw new AssertionError(Arrays.toString(result));
            }
        }
        String predicate="'gray' != "+left+" && "+left+" == "+right+" && ysm.has_right_shoulder_parrot";
        String body=predicate+" ? {ctrl.set_animation('perched'); ctrl.set_beginning_transition_length(0.2);"
                +" return ctrl.state_continue;}; ctrl.set_beginning_transition_length(0.1); return ctrl.state_bypass;";
        String condition=PlayerPrograms.conditionalController(body,"bird-controller")[0];
        if(!condition.contains("5 != variable.ysm_left_shoulder_colour") ||
                !condition.contains("variable.ysm_left_shoulder_colour == variable.ysm_right_shoulder_colour") ||
                !condition.contains("variable.ysm_right_shoulder_colour > 0"))throw new AssertionError(condition);
        String[] handler=PlayerHandlerCompiler.compile("v.perched = "+predicate+";","bird-handler",s->null,(b,a)->null);
        if(!String.join(" ",handler).contains("5 != variable.ysm_left_shoulder_colour"))throw new AssertionError(Arrays.toString(handler));
        System.out.println("PASS 36 pairs of live shoulder inputs, raw variant through a user function, handler and controller");
    }
}
