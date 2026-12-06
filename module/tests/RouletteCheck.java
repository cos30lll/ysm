package org.ysm.bedrock;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONObject;

public final class RouletteCheck {
    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        RouletteNavigation nav=new RouletteNavigation();
        nav.select("first");
        check(nav.enter("wardrobe"));
        check(nav.enter("eyes")); nav.select("first");
        check(nav.group().equals("eyes") && nav.path().equals(" > wardrobe > eyes"));
        check(nav.back() && nav.group().equals("wardrobe"));
        check(nav.back() && !nav.back());
        for (int i=0;i<5;i++) check(nav.enter("nested"));
        check(!nav.enter("too deep"));
        nav.select("second");
        check(nav.group().isEmpty());

        Map<String,Float> changes=RouletteForms.action("v.Option=2; variable.roaming.tint=v.option*3; v.Option=v.roaming.tint+1;", key->0f);
        check(changes.get("variable.option")==7 && changes.get("variable.roaming.tint")==6);
        check(RouletteForms.value("v.Option > 3 ? 1 : 0",changes::get)==1);
        check(RouletteForms.action("return;",k->0f).isEmpty());
        check(RouletteForms.route("v.Roaming.Eye").equals("variable.roaming.eye"));
        try {RouletteForms.action("v.first=10; unknown()",key->0f);throw new AssertionError();}
        catch (IllegalArgumentException expected) {}
        int options=0,assignments=0;
        for (String arg : args) {
            JSONObject manifest=new JSONObject(new String(Files.readAllBytes(Paths.get(arg)),StandardCharsets.UTF_8));
            JSONArray buttons=manifest.getJSONObject("properties").optJSONArray("extra_animation_buttons");
            if (buttons==null) continue;
            for (int i=0;i<buttons.length();i++) {
                JSONArray forms=buttons.getJSONObject(i).optJSONArray("config_forms");
                for (int j=0;forms!=null && j<forms.length();j++) {
                    JSONObject form=forms.getJSONObject(j);
                    if (!form.optString("type").equals("radio")) continue;
                    TreeSet<String> references=new TreeSet<>();
                    RouletteForms.collect(form,references);
                    JSONObject labels=form.getJSONObject("labels");
                    for (java.util.Iterator<String> it=labels.keys();it.hasNext();) {
                        String script=labels.getString(it.next());
                        Map<String,Float> values=new LinkedHashMap<>();
                        values.putAll(RouletteForms.action(script,key->0f));
                        check(references.containsAll(values.keySet()));
                        check(Float.isFinite(RouletteForms.value(form.optString("value"),key->values.getOrDefault(key,0f))));
                        assignments+=values.size(); options++;
                    }
                }
            }
        }
        System.out.println("Verified navigation, switches, form programs and "+options+" upstream options ("+assignments+" assignments)");
    }
}
