package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 把作者的二阶弹簧调用编译为实体局部的 Molang。世界与小人分别保存步进状态，适配不同采样时钟。 */
final class PlayerSpringBindings {
    // 较早的导入包可能只有共享求解器，也可能每个视角各有一个。
    private static final Pattern playerCallPattern =
            Pattern.compile(
                    "variable\\.ysm_(bone_)?spring_([0-9]+) = variable\\.ysm_phy_step;|t\\.ysnew=\\(v\\.ysm_s([0-9]+)t\\?\\?-1\\)<0"
                            + "|q\\.is_in_ui\\?\\{t\\.ysnew=\\(v\\.ysm_u([0-9]+)t\\?\\?-1\\)<0");

    private PlayerSpringBindings() {}

    static boolean bind(JSONObject scripts) throws JSONException {
        Set<String> channels = new LinkedHashSet<>();
        for (String section : new String[] {"initialize", "pre_animation"}) {
            JSONArray entries = scripts.optJSONArray(section);
            if (entries == null) continue;
            for (int i = 0; i < entries.length(); i++) {
                String expression = entries.getString(i);
                Matcher match = playerCallPattern.matcher(expression);
                StringBuilder updated = new StringBuilder();
                int end = 0;
                while (match.find()) {
                    boolean bone = match.group(1) != null;
                    String id = match.group(2);
                    int next = match.end();
                    if (id == null) {
                        boolean separateViews = match.group(4) != null;
                        id = separateViews ? match.group(4) : match.group(3);
                        String previous = separateViews ? playerProgram(id, false) : program(id);
                        // 作者表达式也可能采用旧程序的前缀，只有结构匹配时才替换。
                        if (!expression.startsWith(previous, match.start())) continue;
                        next = match.start() + previous.length();
                    }
                    updated.append(expression, end, match.start()).append(playerProgram(id, true));
                    if (bone) {
                        updated.append("v.ysm_bone_spring_").append(id)
                                .append("=(t.ysnew||!t.ysok)?v.ysm_spring_").append(id)
                                .append(":(q.is_in_ui?v.ysm_u").append(id).append("x:v.ysm_w")
                                .append(id).append("x);");
                    }
                    channels.add(id);
                    end = next;
                    match.region(end, expression.length());
                }
                if (end > 0)
                    entries.put(i, updated.append(expression, end, expression.length()).toString());
            }
        }
        if (channels.isEmpty()) return false;
        // 多个酒狐模型使用相同通道名。激活新模型时需为两个视角分别初始化弹簧状态。
        StringBuilder reset = new StringBuilder();
        JSONArray init = scripts.optJSONArray("initialize");
        String existing = init == null ? "" : init.toString();
        for (String id : channels) {
            String pair = "v.ysm_w" + id + "t=-1;v.ysm_u" + id + "t=-1;";
            if (!existing.contains(pair)) reset.append(pair);
        }
        if (reset.length() == 0) return true;
        if (init != null) prepend(scripts, "initialize", init, 0, reset.toString());
        // 已有资源包包含较早的 initializeOnChange 副本。新导入的模型会在生成时复制这段重置。
        JSONArray pre = scripts.optJSONArray("pre_animation");
        if (pre != null)
            for (int i = 0; i < pre.length(); i++) {
                if (pre.optString(i).startsWith("variable.ysm_init_pending = ")) {
                    prepend(
                            scripts,
                            "pre_animation",
                            pre,
                            i + 1,
                            "v.ysm_init_pending?{" + reset + "};");
                    break;
                }
            }
        return true;
    }

    private static void prepend(
            JSONObject scripts, String name, JSONArray entries, int index, String line)
            throws JSONException {
        JSONArray result = new JSONArray();
        for (int i = 0; i < index; i++) result.put(entries.get(i));
        result.put(line);
        for (int i = index; i < entries.length(); i++) result.put(entries.get(i));
        scripts.put(name, result);
    }

    private static String playerProgram(String id, boolean retainOutput) {
        // HUD 的 20 Hz 时钟与世界的插值时钟共享实体，混用两条时间线会令弹簧几乎每刻重置。
        return "q.is_in_ui?{"
                + program(id, "v.ysm_u" + id, retainOutput)
                + "}:{"
                + program(id, "v.ysm_w" + id, retainOutput)
                + "};";
    }

    static String program(String id) {
        return program(id, "v.ysm_s" + id, false);
    }

    private static String program(String id, String p, boolean retainOutput) {
        String input = "v.ysm_phy_step", clock = "v.ysm_phy_clock";
        String remember =
                p
                        + "i="
                        + input
                        + ";"
                        + p
                        + "f=math.clamp(v.ysm_phy_frequency,0.0001,5);"
                        + p
                        + "d=math.clamp(v.ysm_phy_damping,0,1);"
                        + p
                        + "r=v.ysm_phy_response;";
        String output =
                "v.ysm_spring_" + id + "=(!t.ysok||(t.ysevt&&t.ysnew))?" + input + ":" + p + "x;";
        if (retainOutput) {
            // 重复绘制时差值可以为零，而原始目标已变化。此时沿用本视角上一次模拟得到的姿势。
            output =
                    "(t.ysok&&(t.ysnew||t.ysadv))?{"
                            + p
                            + "o=(t.ysevt&&t.ysnew)?"
                            + input
                            + ":"
                            + p
                            + "x;};"
                            + "v.ysm_spring_"
                            + id
                            + "=(v.ysm_phy_frequency<=0||(t.ysnew&&!t.ysok))?"
                            + input
                            + ":("
                            + p
                            + "o??"
                            + input
                            + ");";
        }
        return "t.ysnew=("
                + p
                + "t??-1)<0||"
                + clock
                + "<("
                + p
                + "t??-1);"
                + "t.ysevt=v.ysm_phy_channel<0;t.ysok=v.ysm_phy_frequency>0&&(t.ysevt||v.ysm_phy_dt>0);"
                + "(t.ysok&&t.ysnew)?{"
                + p
                + "x=0;"
                + p
                + "v=0;"
                + p
                + "u=0;"
                + remember
                + "};"
                + "t.ysadv=t.ysok&&(t.ysevt?!t.ysnew&&"
                + clock
                + ">"
                + p
                + "t:t.ysnew||"
                + clock
                + "!="
                + p
                + "t);"
                + "(!t.ysevt&&t.ysadv)?{"
                + remember
                + "};"
                + "t.ysadv?{t.ysdt=math.min(0.25,t.ysevt?"
                + clock
                + "-"
                + p
                + "t:v.ysm_phy_dt);"
                + "t.ysinv=1/(6.283185307*"
                + p
                + "f);t.ysk1=2*"
                + p
                + "d*t.ysinv;t.ysk2=t.ysinv*t.ysinv;"
                + "t.ysk3="
                + p
                + "r*"
                + p
                + "d*t.ysinv;t.ysdu=("
                + p
                + "i-"
                + p
                + "u)/t.ysdt;"
                + p
                + "u="
                + p
                + "i;"
                + "t.ysn=math.max(1,math.ceil(t.ysdt/(math.sqrt(4*t.ysk2+t.ysk1*t.ysk1)-t.ysk1)));"
                + "t.ysh=t.ysdt/t.ysn;loop(t.ysn,{"
                + p
                + "x="
                + p
                + "x+t.ysh*"
                + p
                + "v;"
                + p
                + "v="
                + p
                + "v+t.ysh*(t.ysk3*t.ysdu+"
                + p
                + "i-"
                + p
                + "x-t.ysk1*"
                + p
                + "v)/t.ysk2;});};"
                + "(t.ysevt&&t.ysok)?{"
                + remember
                + "};t.ysok?{"
                + p
                + "t="
                + clock
                + ";};"
                + output;
    }
}
