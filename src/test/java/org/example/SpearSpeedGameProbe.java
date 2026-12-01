package org.example;

import java.nio.file.Files;
import java.nio.file.Path;

/** Read-only by default; --live-cycle temporarily enables private throw rates and always restores them. */
public final class SpearSpeedGameProbe {
    public static void main(String[] args) throws Exception {
        var out = new StringBuilder();
        try (var game = GameSession.connect(0)) {
            var point = game.reader.sample();
            var before = game.spearSpeed.sample(point);
            out.append("Hero ").append(before).append('\n');
            if (args.length == 1 && args[0].equals("--live-cycle")) {
                if (!before.unlocked() || before.health() <= 0) throw new AssertionError("Needs a living hero with spear technology");
                var r = new UnrealReflection(game.process, game.module.base());
                long globalRate = before.mesh() + r.require(before.mesh(), "GlobalAnimRateScale", "FloatProperty", 4).offset();
                float originalGlobal = value(game, globalRate);
                try (var lock = new SpearSpeedLock(game)) {
                    lock.enforce();
                    for (int i = 0; i < 75; i++) {
                        Thread.sleep(20);
                        var sample = game.spearSpeed.sample(game.reader.sample());
                        if (!before.sameTarget(sample)) throw new AssertionError("Hero changed during live cycle");
                        for (var node : sample.nodes()) {
                            var original = before.nodes().stream().filter(node::sameTarget).findFirst().orElseThrow();
                            if (node.rate() != original.rate() * SpearSpeedReader.MULTIPLIER) throw new AssertionError("Game overwrote " + node.asset());
                        }
                        if (value(game, globalRate) != originalGlobal) throw new AssertionError("Global animation rate changed");
                    }
                    out.append("PASS: 75 independent samples retained 3x throw rates; global animation rate unchanged\n");
                }
                var restored = game.spearSpeed.sample(game.reader.sample());
                for (var node : restored.nodes()) {
                    var original = before.nodes().stream().filter(node::sameTarget).findFirst().orElseThrow();
                    if (node.rate() != original.rate()) throw new AssertionError("Rate did not restore: " + node.asset());
                }
                out.append("PASS: all original loading, firing and recovery rates restored\n");
            }
            var scene = new LeaderEspReader(game.process, game.module.base()).sampleScene(game.reader.sample(), false, true);
            for (var flag : scene.flags()) out.append("FlagID ").append(flag.id()).append(" -> ").append(flag.letter())
                    .append(" team=").append(flag.team()).append('\n');
        }
        Path output = Path.of("target", "analysis", "spear-speed-game.txt");
        Files.createDirectories(output.getParent()); Files.writeString(output, out);
        System.out.print(out);
    }

    private static float value(GameSession game, long address) throws Exception {
        return MemoryReader.littleEndian(game.process.read(address, 4)).getFloat();
    }
}
