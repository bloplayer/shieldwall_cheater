package org.example;

import java.io.IOException;

final class SkillInspector {
    static void print(GameSession session, CoordinatesReader.Position player) throws IOException {
        var skills = session.skills.sample(player);
        System.out.printf("技能 %d/16 · Team=%d · Brain=0x%X%n", skills.count(), skills.team(), skills.brain());
        for (int i = 0; i < SkillReader.NAMES.size(); i++) {
            System.out.printf("  %2d [%s] %s%s%n", i, skills.unlocked().get(i) ? "已解锁" : "未解锁",
                    SkillReader.NAMES.get(i), i == SkillReader.MAIN_SIGN ? "（红 / 绿 / 蓝三选一）" : "（无额外选项）");
        }
        System.out.println("主徽章：" + (skills.hasSign()
                ? SkillReader.Sign.values()[skills.sign()].label : skills.canChooseSign() ? "待选择" : "尚未解锁"));
        BlueprintRequest.inspect(session.process, session.skills.reflection, skills.brain());
        System.out.println("技能效果更新入口：版本与 Tick 字节码校验通过（只读检查）");
    }

    private SkillInspector() {
    }
}
