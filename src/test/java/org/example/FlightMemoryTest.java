package org.example;

import java.util.Arrays;

/** Executes the shared movement wrapper, with native input/mode functions simulated in owned memory. */
public final class FlightMemoryTest {
    public static void main(String[] args) throws Exception {
        var f = new MovementSpeedMemoryTest.Fixture(true);
        f.state.flying = true; f.state.enforce(); f.tick(f.player.pawnA);
        check(mode(f, f.movementA) == 5 && f.memory.getFloat(f.movementA + 0x198) == 420 && f.inputZ == 0, "Enable native flying with neutral input");
        check(f.memory.getFloat(f.movementA + 0x150) == 1, "Gravity settings stay intact");
        f.spaceDown = true; f.tick(f.player.pawnA); check(f.inputZ == 1, "Space rises");
        f.controlDown = true; f.tick(f.player.pawnA); check(f.inputZ == 1, "Opposite keys cancel");
        f.spaceDown = false; f.tick(f.player.pawnA); check(f.inputZ == 0, "Control descends");
        f.controlDown = false; f.tick(f.player.pawnA); check(f.inputZ == 0, "Release keys to hover");
        f.tick(f.player.pawnB); check(mode(f, f.movementB) == 1 && f.memory.getFloat(f.movementB + 0x198) == 600, "Other characters remain on the ground");
        f.state.tier = MovementSpeedReader.Tier.VERY_FAST; f.state.enforce(); f.tick(f.player.pawnA);
        check(f.memory.getFloat(f.movementA + 0x198) == 1050 && f.sample().maximum() == 1050, "Speed tiers apply to flying and walking together");
        f.state.flying = false; f.state.enforce(); f.tick(f.player.pawnA);
        check(mode(f, f.movementA) == 1 && f.memory.getFloat(f.movementA + 0x198) == 600
                && f.memory.getFloat(f.movementA + 0x1C0) == 0 && f.sample().maximum() == 1050, "Disable flying while retaining the chosen speed tier");
        f.state.flying = true; f.state.enforce(); f.tick(f.player.pawnA);
        f.player.select(f.player.pawnB); f.state.enforce(); f.tick(f.player.pawnB);
        check(mode(f, f.movementB) == 5, "Follow a respawned character");
        f.memory.putFloat(f.player.pawnB + 0x548, 0); f.state.enforce();
        check(Arrays.equals(f.originalHeader, f.memory.read(f.receive + 0x60, 16)), "A dead target cannot prevent wrapper cleanup");
        check(f.memory.getFloat(f.movementB + 0x198) == 600 && f.memory.getFloat(f.movementB + 0x1C0) == 0, "Restore owned flight settings even when the dead actor stops ticking");
        f.memory.buffer(f.movementB + 0x168).put((byte) 1); // A new life starts with the game's normal movement mode.
        f.memory.putFloat(f.player.pawnB + 0x548, 150); f.state.enforce(); f.tick(f.player.pawnB);
        f.state.flying = false; f.state.tier = MovementSpeedReader.Tier.NORMAL; f.state.enforce();
        check(Arrays.equals(f.originalHeader, f.memory.read(f.receive + 0x60, 16)), "Disabling both features restores the exact original update entry");
        var pending = new MovementSpeedMemoryTest.Fixture(true); pending.state.flying = true; pending.state.enforce(); pending.tick(pending.player.pawnA);
        pending.memory.buffer(pending.lastAllocation + 1).put((byte) 1); pending.memory.buffer(pending.lastAllocation + 3).put((byte) 1);
        pending.tick(pending.player.pawnB);
        check(pending.memory.read(pending.lastAllocation + 2, 1)[0] == 0 && mode(pending, pending.movementA) == 5, "Another actor cannot restore a live protagonist's mode mid-frame");
        pending.tick(pending.player.pawnA); pending.state.restore();
        check(mode(pending, pending.movementA) == 1 && Arrays.equals(pending.originalHeader, pending.memory.read(pending.receive + 0x60, 16)), "The protagonist restores its flight settings and script on its own thread");
        var invalid = new MovementSpeedMemoryTest.Fixture(true); invalid.state.flying = true;
        invalid.memory.putFloat(invalid.movementA + 0x198, Float.NaN);
        boolean rejected = false;
        try { invalid.state.enforce(); } catch (java.io.IOException expected) { rejected = true; }
        check(rejected && Arrays.equals(invalid.originalHeader, invalid.memory.read(invalid.receive + 0x60, 16)), "Reject invalid flight settings before publishing a script");
        pausedSwitch();
        recoverOldRequests();
        System.out.println("PASS: native flight, rise/descend/hover, opposite keys, speed compatibility, local actor guard, death/respawn and cleanup");
    }
    private static void pausedSwitch() throws Exception {
        var f = new MovementSpeedMemoryTest.Fixture(true);
        f.state.tier = MovementSpeedReader.Tier.FAST; f.state.enforce(); f.tick(f.player.pawnA);
        f.serviceCleanup = false; f.state.flying = true;
        f.state.enforce(); f.state.enforce();
        check(f.allocations == 1 && f.memory.read(f.lastAllocation + 1, 1)[0] == 1, "Paused switching retains the old request instead of trying to overwrite its Tick");
        f.tick(f.player.pawnA); f.serviceCleanup = true;
        f.state.enforce(); f.tick(f.player.pawnA);
        check(mode(f, f.movementA) == 5 && f.memory.getFloat(f.movementA + 0x198) == 630, "Resume automatically completes speed-to-flight switching");
        f.serviceCleanup = false; f.state.flying = false; f.state.enforce();
        f.state.flying = true; f.state.enforce();
        f.tick(f.player.pawnA); f.serviceCleanup = true; f.state.enforce(); f.tick(f.player.pawnA);
        check(mode(f, f.movementA) == 5, "The last requested flight state wins after repeated paused toggles");
        f.state.restore();
    }
    private static void recoverOldRequests() throws Exception {
        for (boolean flight : new boolean[]{false, true}) {
            var f = new MovementSpeedMemoryTest.Fixture(true); f.state.tier = MovementSpeedReader.Tier.FAST;
            f.state.flying = flight; f.state.enforce(); f.tick(f.player.pawnA);
            long abandoned = f.lastAllocation;
            f.memory.putLong(abandoned + 0x800, 0); // An active wrapper from the previous tool version.
            var replacement = f.newState(); replacement.flying = true; replacement.tier = MovementSpeedReader.Tier.VERY_FAST;
            replacement.enforce(); replacement.enforce(); f.tick(f.player.pawnA);
            check(mode(f, f.movementA) == 5 && f.memory.getFloat(f.movementA + 0x198) == 1050, "Recognise and recover the old " + (flight ? "flight" : "speed") + " request on the game thread");
            replacement.restore();
            check(mode(f, f.movementA) == 1 && f.memory.getFloat(f.movementA + 0x198) == 600, "Recovery retains the actual original flight settings");
        }
        var pending = new MovementSpeedMemoryTest.Fixture(true); pending.state.flying = true; pending.state.enforce(); pending.tick(pending.player.pawnA);
        pending.serviceCleanup = false; pending.state.restore();
        var resumed = pending.newState(); resumed.flying = true; resumed.enforce();
        check(pending.allocations == 1, "A reconnected tool waits for a pending restore without replacing Script.Data");
        pending.tick(pending.player.pawnA); pending.serviceCleanup = true; resumed.enforce(); pending.tick(pending.player.pawnA); resumed.restore();
        var unknown = new MovementSpeedMemoryTest.Fixture(true); unknown.state.flying = true; unknown.state.enforce(); unknown.tick(unknown.player.pawnA);
        long data = unknown.lastAllocation + BlueprintRequest.SCRIPT_OFFSET;
        unknown.memory.buffer(data + 800).put((byte) (unknown.memory.read(data + 800, 1)[0] ^ 1));
        var stranger = unknown.newState(); stranger.flying = true;
        boolean rejected = false;
        try { stranger.enforce(); } catch (java.io.IOException expected) { rejected = true; }
        check(rejected && unknown.memory.read(unknown.lastAllocation + 1, 1)[0] == 0, "Never recover unrecognised modified scripts");
        unknown.state.restore();
    }
    private static int mode(MovementSpeedMemoryTest.Fixture f, long movement) throws Exception { return Byte.toUnsignedInt(f.memory.read(movement + 0x168, 1)[0]); }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
