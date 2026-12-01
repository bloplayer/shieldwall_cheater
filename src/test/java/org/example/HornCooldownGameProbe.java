package org.example;

/** Opt-in live enable/disable cycle; restores original cooldown limits before returning. */
public final class HornCooldownGameProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].equals("--live-cycle")) {
            throw new IllegalArgumentException("Pass --live-cycle to verify zero cooldown and restoration in game");
        }
        try (GameSession session = GameSession.connect(0)) {
            var before = session.horn.sample(session.reader.sample());
            if (!before.unlocked()) throw new IllegalStateException("Unlock the standard technology first");
            System.out.printf("Before: base=%.1f, standard=0x%X, standardCooldown=%.1f%n",
                    before.cooldown(), before.standard(), before.standardCooldown());
            try (HornCooldownLock lock = new HornCooldownLock(session)) {
                var first = lock.enforce();
                var second = lock.enforce();
                if (first.cooldown() != 0 || second.cooldown() != 0
                        || (second.standard() != 0 && (second.standardCooldown() != 0 || second.remaining() > 0))) {
                    throw new AssertionError("Zero cooldown did not apply to the team and live standard");
                }
                System.out.printf("PASS: in-game zero cooldown: base=%.1f, standard=%.1f, remaining=%.3f%n",
                        second.cooldown(), second.standardCooldown(), Math.max(0, second.remaining()));
            }
            var after = session.horn.sample(session.reader.sample());
            if (before.sameTarget(after) && before.upgraded() == after.upgraded()
                    && (before.cooldown() != after.cooldown()
                    || before.standardCooldown() != after.standardCooldown())) {
                throw new AssertionError("Original cooldown limits were not restored");
            }
            System.out.printf("PASS: in-game disable restores cooldown limits: base=%.1f, standard=%.1f%n",
                    after.cooldown(), after.standardCooldown());
        }
    }
}
