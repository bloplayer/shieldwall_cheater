package org.example;

import java.io.IOException;
import java.util.Locale;

/** Optional read-only diagnostics for the controlled pawn's health properties. */
final class HealthInspector {
    static void print(GameSession session, CoordinatesReader.Position player) throws IOException {
        UnrealReflection reflection = new UnrealReflection(session.process, session.module.base());
        System.out.printf("HEALTH OBJECT 0x%X %s%n", player.pawn(), reflection.className(player.pawn()));
        for (UnrealReflection.Property property : reflection.properties(player.pawn())) {
            String name = property.name().toLowerCase(Locale.ROOT);
            if (!property.numeric() || (!property.type().equals("FloatProperty")
                    && !name.matches(".*(health|life|hp|hitpoint).*"))) {
                continue;
            }
            System.out.printf("  %s.%s +0x%X %s = %s%n", property.ownerClass(),
                    property.name(), property.offset(), property.type(),
                    reflection.number(player.pawn(), property));
        }
    }

    private HealthInspector() {
    }
}
