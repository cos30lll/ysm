package org.ysm.bedrock;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

public final class PlayerMovementBindingsCheck {
    public static void main(String[] args) {
        String plain="variable.ysm_locomotion = query.is_riding ? 6 : (query.is_wall_climbing ? 2 : 0);";
        String old=plain.replace("query.is_riding ? 6","query.is_riding ? (query.has_any_family('ysm:riding_boat') ? 5 : "
                + "(query.has_any_family('ysm:riding_pig') ? 4 : 6))");
        String current=PlayerMovementBindings.bind(plain);
        if (!current.equals(PlayerMovementBindings.bind(old)) || !current.equals(PlayerMovementBindings.bind(current))
                || !current.contains("ysm:flying") || !current.contains("ysm:riptide")
                || !current.contains("ysm:climbable") || !current.contains("ysm:riding_mount"))
            throw new AssertionError(current);
        for (String id : new String[]{"minecraft:minecart","minecraft:horse","example:custom/cart"}) {
            String field="variable.ysm_rider_"+HexFormat.of().formatHex(id.getBytes(StandardCharsets.UTF_8));
            String bound=PlayerMovementBindings.bind("v.before=3; "+field+" = -819.75; v.after=1;");
            if (!bound.equals("v.before=3; "+field+" = query.is_riding && query.has_any_family('ysm:ride/"+id+"'); v.after=1;")
                    || !PlayerMovementBindings.bind(bound).equals(bound))throw new AssertionError(bound);
        }
        System.out.println("Fresh conversion, existing packs, repeated staging and namespaced rider routes passed");
    }
}
