package org.ysm.bedrock;




/** 保存以中心为原点的 Java 物品网格，同一只手的多个活动定位点可复用它。 */
final class HeldItemMesh {
    // Some texture corner sequences run clockwise in Java item coordinates.

    static String locatorSuffix(String name, boolean left) {
        String prefix = left ? "LeftHandLocator" : "RightHandLocator";
        if (!name.startsWith(prefix)) return null;
        for (int i = prefix.length(); i < name.length(); i++)
            if (!Character.isDigit(name.charAt(i))) return null;
        return name.substring(prefix.length());
    }

    // FaceBakery corners ordered top-left, top-right, bottom-right, bottom-left.
    private static final int[][] blockCorners = {
        {3, 2, 0, 1}, {6, 7, 5, 4}, {2, 6, 4, 0}, {7, 3, 1, 5}, {2, 3, 7, 6}, {4, 5, 1, 0}
    };
}
