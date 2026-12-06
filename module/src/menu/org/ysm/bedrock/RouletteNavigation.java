package org.ysm.bedrock;

import java.util.ArrayList;

/** 管理作者轮盘的子菜单路径与返回栈，供菜单重新显示时恢复页面。 */
final class RouletteNavigation {
    private final ArrayList<String> groups = new ArrayList<>();
    private final ArrayList<Integer> pages = new ArrayList<>();
    private String model;

    void select(String id) {
        if (id.equals(model)) return;
        model = id;
        groups.clear();
        pages.clear();
        groups.add("");
        pages.add(0);
    }

    String group() {
        return groups.get(groups.size() - 1);
    }

    String path() {
        return String.join(" > ", groups);
    }

    boolean enter(String group) {
        if (groups.size() > 5) return false;
        groups.add(group);
        pages.add(0);
        return true;
    }

    boolean back() {
        int last = groups.size() - 1;
        if (last == 0) return false;
        groups.remove(last);
        pages.remove(last);
        return true;
    }
}
