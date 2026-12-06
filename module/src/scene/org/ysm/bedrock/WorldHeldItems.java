package org.ysm.bedrock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 将游戏手持物骨骼连接到作者动画中的手部握点。 */
final class WorldHeldItems {
    static final String version = "ysm_world_item_bones_version";

    static boolean bind(JSONArray bones) throws JSONException {
        return bind(bones, true);
    }

    static boolean bind(JSONArray bones, boolean normalizeExistingNames) throws JSONException {
        boolean right = attach(bones, "rightItem", "RightHandLocator", normalizeExistingNames);
        boolean left = attach(bones, "leftItem", "LeftHandLocator", normalizeExistingNames);
        return right || left;
    }

    private static boolean attach(
            JSONArray bones, String hostName, String locatorName, boolean normalizeExistingNames)
            throws JSONException {
        JSONObject locator = null, numbered = null;
        for (int i = 0; i < bones.length(); i++) {
            JSONObject bone = bones.getJSONObject(i);
            String name = bone.getString("name");
            if (name.equalsIgnoreCase(hostName)) {
                if (!normalizeExistingNames || name.equals(hostName)) return false;
                // Some authors already export this vanilla bone as e.g. RightItem.
                bone.put("name", hostName);
                for (int j = 0; j < bones.length(); j++) {
                    JSONObject child = bones.getJSONObject(j);
                    if (name.equalsIgnoreCase(child.optString("parent")))
                        child.put("parent", hostName);
                }
                return true;
            }
            if (name.equals(locatorName)) locator = bone;
            else if (numbered == null
                    && name.startsWith(locatorName)
                    && name.substring(locatorName.length()).matches("[0-9]+")) numbered = bone;
        }
        if (locator == null) locator = numbered;
        if (locator == null) return false;
        JSONArray pivot = locator.optJSONArray("pivot");
        if (pivot == null) pivot = new JSONArray().put(0).put(0).put(0);
        // The child inherits the locator's bind rotation and every author animation.
        bones.put(
                new JSONObject()
                        .put("name", hostName)
                        .put("parent", locator.getString("name"))
                        .put("pivot", pivot));
        return true;
    }
}
