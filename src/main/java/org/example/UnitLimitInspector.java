package org.example;

import java.io.IOException;
import java.util.Set;

/** Read-only diagnostics for the current player's confirmed unit-cap fields. */
final class UnitLimitInspector {
    static void print(GameSession session, CoordinatesReader.Position player) throws IOException {
        UnitLimitReader.Limit limit = session.units.sample(player);
        UnrealReflection reflection = new UnrealReflection(session.process, session.module.base());
        System.out.printf("UNIT OBJECT Pawn=0x%X MyBrain=0x%X Team=%d%n",
                player.pawn(), limit.brain(), limit.team());
        for (var property : reflection.properties(limit.brain())) {
            if (property.numeric() && Set.of("Team", "HeroesMax", "Soldiers", "SoldiersMax")
                    .contains(property.name())) {
                System.out.printf("  %s.%s +0x%X %s = %s%n", property.ownerClass(),
                        property.name(), property.offset(), property.type(),
                        reflection.number(limit.brain(), property));
            }
        }
        System.out.printf("  Soldiers=%d Maximum=%d Remaining=%d%n",
                limit.soldiers(), limit.maximum(), limit.remaining());
    }

    private UnitLimitInspector() {
    }
}
