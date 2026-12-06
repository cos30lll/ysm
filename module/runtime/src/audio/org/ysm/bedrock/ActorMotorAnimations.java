package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

/** 将作者的发动机弹簧和车轮轨迹绑定到当前乘坐的车辆，生成实体的声音控制和动画片段。 */
final class ActorMotorAnimations {
    private ActorMotorAnimations() {}

    private static final String entryPrefix = "animation.ysm.mount_motor.";

    private static String idleStep(String id) {
        String channel = "v.ysm_s" + id;
        return "((!v.ysm_fire)&&v.ysm_madvance&&("
                + channel
                + "t??-1)>=0)?{"
                + "v.ysm_phy_clock=q.life_time;v.ysm_phy_dt=q.delta_time;v.ysm_phy_channel=-1;"
                + "v.ysm_phy_step="
                + channel
                + "i;v.ysm_phy_frequency="
                + channel
                + "f;"
                + "v.ysm_phy_damping="
                + channel
                + "d;v.ysm_phy_response="
                + channel
                + "r;"
                + PlayerSpringBindings.program(id)
                + "};";
    }

    static JSONObject clips() throws Exception {
        JSONObject clips = new JSONObject();
        for (int i = 0; i < 2; i++)
            clips.put(
                    entryPrefix + i,
                    new JSONObject()
                            .put("animation_length", 0.01)
                            .put(
                                    "sound_effects",
                                    new JSONObject()
                                            .put(
                                                    "0.0",
                                                    new JSONObject().put("effect", "ysm_motor"))));
        return new JSONObject().put("format_version", "1.8.0").put("animations", clips);
    }

    static void bind(JSONObject actor, JSONObject metadata) throws Exception {
        JSONObject motor = metadata.optJSONObject(MountMotor.card);
        if (motor == null) return;
        String identifier = actor.getString("identifier");
        JSONArray targets = motor.getJSONArray("targets");
        boolean matched = false;
        for (int i = 0; i < targets.length(); i++)
            if (identifier.equals(targets.getString(i))) matched = true;
        if (!matched) return;
        JSONObject scripts = actor.getJSONObject("scripts");
        JSONArray pre = scripts.getJSONArray("pre_animation"),
                animate = scripts.getJSONArray("animate");
        // 重绑已生成的车辆时引擎不会重放作者的初始化逻辑，在旧输入副本或合成器读取之前补齐弹簧的零值。
        String throttle = "v.rpm=v.rpm??0;";
        if (!throttle.equals(pre.optString(0))) {
            JSONArray guarded = new JSONArray().put(throttle);
            for (int i = 0; i < pre.length(); i++) guarded.put(pre.get(i));
            scripts.put("pre_animation", guarded);
            pre = guarded;
        }
        if (actor.getJSONObject("animations").has("ysm_motor_0")) return;
        pre.put(
                "v.ysm_mride=v.ysm_vehicle_rider; v.ysm_mtime=q.life_time; "
                        + "v.ysm_mnew=v.ysm_mride&&(!(v.ysm_motor_on??0)||v.ysm_mtime<(v.ysm_motor_time??0)); "
                        + "v.ysm_madvance=v.ysm_mride&&(v.ysm_mnew||v.ysm_mtime!=(v.ysm_motor_time??-1));");
        pre.put(
                "v.ysm_mnew?{v.ysm_motor_start=v.ysm_mtime;v.ysm_motor_offset=0.005;v.ysm_motor_first=1;"
                        + "v.ysm_motor_px=q.position(0);v.ysm_motor_pz=q.position(2);"
                        + "v.ysm_wheel=0;v.ysm_rpm=0;v.ysm_tickleft=0;v.ysm_pulse=0;"
                        + "v.ysm_s16777181t=-1;v.ysm_s16777182t=-1;};");
        pre.put(
                "v.ysm_madvance?{v.ysm_posewheel=v.ysm_wheel;v.ysm_poserpm=v.ysm_rpm;};"
                        + "v.ysm_mount_motor_wheel=v.ysm_mride?(v.ysm_posewheel??0):0;"
                        + "v.ysm_mount_motor_result=v.ysm_mride?(v.ysm_poserpm??0):0; "
                        + "v.ysm_phase=v.ysm_mride?v.ysm_mtime-(v.ysm_motor_start??v.ysm_mtime)-(v.ysm_motor_offset??0.005):-1;"
                        + "v.ysm_fire=v.ysm_madvance&&v.ysm_phase>=0&&((v.ysm_motor_first??0)||v.ysm_phase>0.0083);");
        // 每个新帧都推进物理，即使高刷新率显示器在作者的下一次 0.0083 秒时间轴事件前已经画了新帧。
        pre.put(idleStep("16777181"));
        pre.put(idleStep("16777182"));
        pre.put(
                "v.ysm_motor_pitch=0;v.ysm_fire?{v.ysm_motor_first=0;v.ysm_phase>0.0083?{"
                        + "v.ysm_motor_offset=v.ysm_mtime-v.ysm_motor_start-math.mod(v.ysm_phase,0.0083);};"
                        + "v.ysm_phy_clock=v.ysm_mtime;v.ysm_phy_dt=q.delta_time;v.ysm_phy_channel=-16777182;"
                        + "v.ysm_phy_frequency=0.1;v.ysm_phy_damping=1.1;v.ysm_phy_response=0;"
                        + "v.ysm_phy_step=math.clamp(v.rpm+q.ground_speed*200,0,5000);"
                        + PlayerSpringBindings.program("16777181")
                        + "};");
        pre.put(
                "v.ysm_fire?{v.ysm_phy_channel=-16777183;v.ysm_phy_frequency=2;v.ysm_phy_damping=1.2;"
                        + "v.ysm_phy_step=200+math.mod(v.ysm_spring_16777181,700)+300*math.floor(v.rpm+q.ground_speed*200/700);"
                        + PlayerSpringBindings.program("16777182")
                        + "v.ysm_rpm=v.ysm_spring_16777182;"
                        + "v.ysm_tickleft=math.clamp(v.ysm_tickleft-v.ysm_rpm,0,5000);"
                        + "(v.ysm_tickleft<0.1)?{v.ysm_tickleft=5000;v.ysm_pulse=1+math.mod(v.ysm_pulse,2);"
                        + "v.ysm_motor_pitch=0.5+v.ysm_rpm/1000;};"
                        + "t.ydx=q.position(0)-v.ysm_motor_px;t.ydz=q.position(2)-v.ysm_motor_pz;"
                        + "t.yinterval=v.ysm_mtime-v.ysm_motor_time;t.yavg=q.average_frame_time(9);"
                        + "(t.yinterval>0&&t.yavg>0)?{v.ysm_wheel=math.min_angle(v.ysm_wheel"
                        + "-60*math.sqrt(t.ydx*t.ydx+t.ydz*t.ydz)*t.yavg/t.yinterval);};};");
        pre.put(
                "v.ysm_madvance?{v.ysm_motor_time=q.life_time;v.ysm_motor_px=q.position(0);v.ysm_motor_pz=q.position(2);};"
                        + "v.ysm_motor_on=v.ysm_vehicle_rider;");
        pre.put(
                "v.ysm_android_motor=v.ysm_vehicle_rider&&q.has_any_family('ysm:motor');"
                        + "v.ysm_android_motor?{q.debug_output(v.ysm_motor_pitch);};");
        JSONObject sounds = actor.optJSONObject("sound_effects");
        if (sounds == null) {
            sounds = new JSONObject();
            actor.put("sound_effects", sounds);
        }
        sounds.put("ysm_motor", motor.getString("event"));
        for (int i = 0; i < 2; i++) {
            String alias = "ysm_motor_" + i;
            actor.getJSONObject("animations").put(alias, entryPrefix + i);
            animate.put(
                    new JSONObject()
                            .put(
                                    alias,
                                    "v.ysm_vehicle_rider&&!v.ysm_android_motor&&v.ysm_pulse=="
                                            + (i + 1)));
        }
    }
}
