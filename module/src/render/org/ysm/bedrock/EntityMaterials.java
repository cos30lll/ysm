package org.ysm.bedrock;



/** 为马、骡和投出的三叉戟配置带蒙皮的光照与透明绘制层。 */
final class EntityMaterials {
    private static final EntityModels.Kind[] kinds = {
        EntityModels.Kind.TRIDENT, EntityModels.Kind.HORSE, EntityModels.Kind.MULE
    };

    static String versionKey(EntityModels.Kind kind) {
        return "ysm_"
                + (kind == EntityModels.Kind.TRIDENT ? "trident" : kind.host)
                + "_material_version";
    }
}
