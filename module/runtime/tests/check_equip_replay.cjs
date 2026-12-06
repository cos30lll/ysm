// Run on a staged Default pack with @bridge-editor/molang 2.0.2 on NODE_PATH.
// node check_equip_replay.cjs <Default pack directory> [staged pack with an equipment timeline]
const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');
const { Molang } = require('@bridge-editor/molang');

function read(file) {
    return JSON.parse(fs.readFileSync(path.join(process.argv[2], file), 'utf8'));
}
const player = read('entity/player.entity.json')['minecraft:client_entity'].description;
const clips = read('animations/ysm_player.animation.json').animations;
const equip = read('animations/ysm_first_person_equip.animation.json').animations[player.animations.ysm_first_person_equip];
const scripts = player.scripts.pre_animation.filter(s => s.includes('t.item = q.get_equipped_item_name('));
assert.equal(scripts.length, 6);
const sword = clips[player.animations.ysm_equipment_hold_mainhand_sword];
const bow = clips[player.animations.ysm_equipment_hold_mainhand_bow];
assert.ok(sword.anim_time_update && bow.anim_time_update);

let time = 3, main = 'bow', off = '', displayedMain, height = 1, ui = 0, firstPerson = 1;
const molang = new Molang({
    query: {
        life_time: () => time, is_in_ui: () => ui, blocking: 0, anim_time: 99, delta_time: 0.016,
        get_equipped_item_name: (hand, rendered) => hand === 'main_hand'
            ? (rendered && displayedMain !== undefined ? displayedMain : main) : off
    },
    variable: { is_first_person: () => firstPerson, map_face_icon: 0, ysm_is_local: 1, player_arm_height: () => height },
    context: { player_offhand_arm_height: 1 }
});
function frame(seconds, mainHand = main, offHand = off) {
    time = seconds;
    main = mainHand;
    off = offHand;
    for (const script of scripts) molang.execute(script);
}
function expect(expression, value) {
    const actual = molang.execute(expression);
    assert.ok(Math.abs(actual - value) < 0.0002, [time, main, off, expression, value, actual].join(' | '));
}
const right = equip.bones.rightarm.position[1], left = equip.bones.leftarm.position[1];
frame(3);
expect(right, 0);
for (let index = 0; index < 8; index++) {
    const t = index * 10 + 4;
    const id = index % 2 === 0 ? 'iron_sword' : 'bow';
    const clip = index % 2 === 0 ? sword : bow;
    frame(t, id);
    expect(clip.anim_time_update, 0);
    frame(t + 0.05);
    expect(right, 0);
    expect(left, 0);
    expect(clip.anim_time_update, 0.05);
    frame(t + 0.15);
    expect(right, -5);
    frame(t + 0.20);
    expect(right, -10);
    frame(t + 0.27);
    expect(right, -5);
    frame(t + 5);
    expect(right, 0);
    expect(clip.anim_time_update, clip.animation_length - 0.05);
}
frame(90, 'iron_sword', 'shield');
height = 0.3;
frame(90.06);
expect(right, 0);
height = 1;
frame(90.15);
expect(right, 0);
expect(left, -5);
frame(90.18, 'diamond_sword');
expect(right, 0);
expect(sword.anim_time_update, 0);
displayedMain = 'iron_sword';
frame(90.20);
displayedMain = undefined;
frame(90.33);
expect(right, -5);
ui = 1;
frame(90.34, 'bow');
expect(bow.anim_time_update, 0);
ui = 0;
frame(90.35, 'diamond_sword');
expect(sword.anim_time_update, 0.17);
ui = 1;
frame(90.40, 'bow');
expect(bow.anim_time_update, 0.06);
for (let i = 0; i < 3; i++) {
    const t = 92 + i * 5;
    frame(t, 'iron_sword');
    expect(sword.anim_time_update, 0);
    frame(t + 0.1);
    expect(sword.anim_time_update, 0.1);
    frame(t + 1, 'bow');
    expect(bow.anim_time_update, 0);
    frame(t + 4);
    expect(bow.anim_time_update, bow.animation_length - 0.05);
}
ui = 0;
frame(112, 'diamond_sword');
expect(sword.anim_time_update, sword.animation_length - 0.05);
firstPerson = 0;
frame(113, 'iron_sword');
expect(sword.anim_time_update, 0);
frame(113.1, 'diamond_sword');
expect(sword.anim_time_update, 0);
firstPerson = 1;
frame(113.25);
expect(right, -5);
expect(sword.anim_time_update, 0.15);
frame(114);
expect(right, 0);

// Switching again at full dip must not teleport back up, even across a second draw at the same time.
frame(115, 'bow');
frame(115.20);
expect(right, -10);
frame(115.20, 'stone');
expect(right, -10);
frame(115.20);
expect(right, -10);
frame(115.27);
expect(right, -5);
frame(115.4);
expect(right, 0);

// Bedrock's stock right-arm swap is -10 * (1 - player_arm_height).
// At 60 Hz a late native lowering contributes only its share of the same displacement.
frame(116, 'iron_sword');
frame(116.2);
expect(right, -10);
height = 0.95;
frame(116.2 + 1/60);
expect(right + ' - 10 * (1 - v.player_arm_height)', -10 * (1 - 1/60/0.14));
height = 1;
frame(116.3);
expect(right, -10 * 0.04/0.14);

// An earlier interpolation sample on the same tick must not rewind the selected clip.
frame(117, 'bow');
frame(117.2);
expect(bow.anim_time_update, 0.2);
frame(117.175);
expect(bow.anim_time_update, 0.2);
expect(right, -10);
frame(117.2);
expect(right, -10);
frame(117.22);
expect(bow.anim_time_update, 0.22);
frame(2);
expect(bow.anim_time_update, 0);
expect(right, 0);
if (process.argv[3]) {
    const eventFile = path.join(process.argv[3], 'entity/player.entity.json');
    const pre = JSON.parse(fs.readFileSync(eventFile))['minecraft:client_entity'].description.scripts.pre_animation;
    const gate = pre.filter(line => line.includes('v.ysm_event_stamp'));
    assert.equal(gate.length, 2);
    const writes = pre.filter(line => /(?:variable\.ysm_equip_event_\d+_\w+ = |v\.\w+ = variable\.ysm_equip_event_\d+_fire \?)/.test(line)
        && !line.includes('init_pending'));
    assert.ok(writes.some(line => line.includes('math.random')));
    assert.ok(writes.every(line => line.startsWith('v.ysm_event_update ? {')));
    for (const [seconds, portrait, accepted] of [
        [20, 0, 1], [20, 0, 0], [20.01, 1, 0], [20.02, 0, 1],
        [20.01, 0, 0], [20.03, 1, 0], [20.04, 0, 1], [1, 0, 1]
    ]) {
        time = seconds;
        ui = portrait;
        for (const line of gate) molang.execute(line);
        expect('v.ysm_event_update', accepted);
    }
}
console.log('World and portrait replays, same-tick draws, fast swaps, native handoff and clock resets passed.');
