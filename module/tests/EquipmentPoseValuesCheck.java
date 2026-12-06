package org.ysm.bedrock;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Compare the cached and freshly compiled Default sword poses at different timeline values. */
public final class EquipmentPoseValuesCheck {
    private static JSONObject read(String path) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(Paths.get(path)),java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void require(boolean passed,String reason) {
        if (!passed) throw new AssertionError(reason);
    }

    private static double eval(String expression,Map<String,Double> inputs) {
        return PreviewExpression.compile(expression,n -> {
            Double value=inputs.get(n);
            return value==null ? null : (t,e)->value;
        }).at(0,0);
    }

    public static void main(String[] args) throws Exception {
        JSONObject desc=read(args[0]).getJSONObject("minecraft:client_entity").getJSONObject("description");
        JSONObject clips=read(args[1]).getJSONObject("animations");
        JSONArray frame=desc.getJSONObject("scripts").getJSONArray("pre_animation");
        int start=frame.length();
        String sum="(v.qh==1?(-76.30+v.random) : 0) + (v.qh==2?(35.4899+v.random) : 0) + (v.jump?(-7.4954) : 0)";
        String different="2 * "+sum;
        JSONArray fixture=new JSONArray().put(sum).put("2 * ("+sum+")").put(different)
                .put(sum.replace("v.jump","v.unknown"));
        JSONObject clip=new JSONObject().put("bones",new JSONObject().put("head",new JSONObject().put("rotation",fixture)));
        clips.put("animation.ysm.player.equipment_probe",clip);
        require(EquipmentPoseValues.bind(desc,clips),"legacy pack matching");
        require(fixture.getString(0).startsWith(EquipmentPoseValues.prefix),"standalone sum");
        require(fixture.getString(2).equals(different),"operator precedence");
        require(fixture.getString(3).contains("v.unknown"),"unowned variable");
        require(!clips.getJSONObject("animation.ysm.player.equipment_swing_sword").toString().contains("v.qh==1?"),
                "archive must also lower conditionals inside generated cubic keys");
        int checks=0;
        for (double qh:new double[]{0,1,2,3}) for(double jump:new double[]{0,1,-1})
            for(double random:new double[]{-30,-1,0,14.5,30}) {
                Map<String,Double> inputs=new HashMap<>();
                inputs.put("v.qh",qh); inputs.put("v.jump",jump); inputs.put("v.random",random);
                for(int i=start;i<frame.length();i++) {
                    String[] sides=frame.getString(i).split(" = ",2);
                    inputs.put(sides[0],eval(sides[1].substring(0,sides[1].length()-1),inputs));
                }
                double expected=eval(sum,inputs);
                require(Math.abs(eval(fixture.getString(0),inputs)-expected)<1e-8,"pose value");
                require(Math.abs(eval(fixture.getString(1),inputs)-2*expected)<1e-8,"nested pose value");
                checks+=2;
            }
        require(!EquipmentPoseValues.bind(desc,clips),"cache migration idempotent");
        System.out.println("PASS Default cached sword poses, "+(frame.length()-start)+" bounded frame assignments, "+checks+" scalar checks");
    }
}
