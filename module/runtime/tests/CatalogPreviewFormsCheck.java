package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class CatalogPreviewFormsCheck {
    private static void check(double expected, double actual) {
        if (expected != actual) throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) throws Exception {
        String route = "variable.roaming.glasses";
        int channel = ActionBindings.code(route);
        JSONObject form = new JSONObject().put("type", "range").put("value", route)
                .put("min", 0).put("max", 2).put("step", 1);
        JSONObject button = new JSONObject().put("config_forms", new JSONArray().put(form));
        JSONObject actions = new JSONObject().put("default_" + channel, 1)
                .put("extra_animation_buttons", new JSONArray().put(button));
        JSONObject metadata = new JSONObject().put("ysm_actions", actions);
        Map<String, Float> prefs = new HashMap<>();
        prefs.put("a/" + route, 2f);
        prefs.put("b/" + route, 0f);
        ModelActions.Selection first = ModelActions.savedForms(prefs, "a");
        ModelActions.Selection second = ModelActions.savedForms(prefs, "b");
        PreviewPoseInputs custom = new PreviewPoseInputs(metadata, first.forms);
        check(2, custom.compile("v.roaming.glasses").at(0, 0));
        check(2, custom.compile("v.roaming.glasses ?? 1").at(0, 0));
        check(2, custom.compile("v.ysm_form_" + channel).at(0, 0));
        check(0, new PreviewPoseInputs(metadata, second.forms).compile(route).at(0, 0));
        check(1, new PreviewPoseInputs(metadata, Collections.emptyMap()).compile(route).at(0, 0));
        check(1, new PreviewPoseInputs(metadata, Collections.singletonMap(channel, 12f)).compile(route).at(0, 0));
        if (MenuPreviewPoses.formKey(first).equals(MenuPreviewPoses.formKey(second)))
            throw new AssertionError("Changed settings reused the cached pose");
    }
}
