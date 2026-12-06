package org.ysm.bedrock;

import java.io.File;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Check Kluonoa's authored windshield wiper, including its normal return after the clip finishes. */
public final class OfficialWeatherControllerCheck {
    public static void main(String[] args)throws Exception {
        File before=new File(args[0]),after=new File(args[1]);
        JSONObject meta=PreParallelAnimations.read(new File(after,"YSM-model-metadata.json"));
        JSONObject names=meta.getJSONObject("ysm_controllers"),file=PreParallelAnimations.read(new File(after,AuthorControllers.path));
        JSONObject states=null;
        for(java.util.Iterator<String> slots=names.keys();slots.hasNext();) {
            String key=slots.next();
            if("player.parallel_5".equals(names.getJSONObject(key).getString("name")))states=file.getJSONObject("animation_controllers")
                    .getJSONObject("controller.animation.ysm_author_controller_"+key).getJSONObject("states");
        }
        if(states==null || states.length()!=2)throw new AssertionError("wiper states");
        JSONObject edge=states.getJSONObject("default").getJSONArray("transitions").getJSONObject(0);
        String wiper=edge.keys().next(),enter=edge.getString(wiper);
        String leave=states.getJSONObject(wiper).getJSONArray("transitions").getJSONObject(0).getString("default");
        String pre=PreParallelAnimations.read(new File(after,"entity/player.entity.json")).getJSONObject("minecraft:client_entity")
                .getJSONObject("description").getJSONObject("scripts").getJSONArray("pre_animation").toString();
        Matcher car=Pattern.compile("variable\\.show_car = ([^;]+);").matcher(pre);
        if(!car.find() || !pre.contains("variable.ysm_weather = 0;") || !pre.contains("variable.ysm_is_open_air = 0;"))
            throw new AssertionError("car and weather input writes");
        Map<String,Double> fields=new HashMap<>();
        java.util.function.Function<String,PreviewExpression.Value> inputs=k->(t,e)->fields.get(k);
        PreviewExpression.Value show=PreviewExpression.compile(car.group(1),inputs),start=PreviewExpression.compile(enter,inputs),
                stop=PreviewExpression.compile(leave,inputs);
        int cases=0;
        for(int form=0;form<2;form++)for(int action=0;action<2;action++)for(int weather=0;weather<3;weather++)
            for(int sky=0;sky<2;sky++)for(int done=0;done<2;done++) {
                fields.put("variable.ysm_form_5718871",(double)form);fields.put("variable.ysm_act_id",(double)action);
                fields.put("variable.show_car",show.at(0,0));fields.put("variable.ysm_weather",(double)weather);
                fields.put("variable.ysm_is_open_air",(double)sky);fields.put("q.all_animations_finished",(double)done);
                fields.put("query.all_animations_finished",(double)done);
                boolean wiping=form!=0 && action==0 && weather>=1 && sky!=0;
                if(start.at(0,0)!=(wiping?1:0) || stop.at(0,0)!=(!wiping&&done!=0?1:0))throw new AssertionError(fields);
                cases++;
            }
        System.out.println("PASS "+cases+" Kluonoa car, action, weather, sky and finish combinations");
    }
}
