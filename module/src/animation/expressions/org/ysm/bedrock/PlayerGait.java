package org.ysm.bedrock;



/** 将作者使用的 walkAnimation.speed(partialTick) 步态映射为 1.16 的 modified_move_speed 输入。 */
final class PlayerGait {
    static final String moving = "math.abs(query.modified_move_speed) > 0.05";
}
