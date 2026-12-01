package org.example;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class SpearSpeedMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        var original = f.sample();
        check(original.nodes().size() == 3, "Discover loading, firing and recovery by their assets");
        f.state.enforce();
        check(f.written.size() == 3, "Write only the controlled hero's three throw rates");
        for (int i = 0; i < 20; i++) f.state.enforce();
        check(f.written.size() == 3, "Keep the original baseline without repeated multiplication or writes");
        for (var node : f.sample().nodes()) {
            float before = original.nodes().stream().filter(node::sameTarget).findFirst().orElseThrow().rate();
            check(node.rate() == before * 3, "Triple each original rate, including the normal 1.7 fire rate");
        }
        check(f.memory.getFloat(f.animA + 0x80) == 1, "Leave walking and global animation rates untouched");
        check(f.memory.getFloat(f.animB + 0x100 + 0x44) == 1, "Other heroes stay unchanged");
        f.state.restore(null); assertOriginal(f, f.animA);

        f.state.enforce(); f.player.select(f.player.pawnB); f.state.enforce();
        assertOriginal(f, f.animA);
        check(f.memory.getFloat(f.animB + 0x100 + 0x44) == 3, "Follow the selected hero");
        f.memory.putFloat(f.player.pawnB + 0x548, 0); f.state.enforce(); assertOriginal(f, f.animB);
        f.memory.putFloat(f.player.pawnB + 0x548, 150); f.state.enforce();
        check(f.memory.getFloat(f.animB + 0x100 + 0x44) == 3, "Resume after respawn");
        f.state.restore(null);

        Fixture swapped = new Fixture(); swapped.state.enforce();
        swapped.memory.putInt(swapped.animA + 0x0C, 99);
        swapped.state.restore(null);
        check(swapped.memory.getFloat(swapped.animA + 0x144) == 3, "Never restore an address reused by another object");

        Fixture replaced = new Fixture(); replaced.state.enforce();
        replaced.memory.putLong(replaced.meshA + 0x6A0, replaced.animB);
        replaced.state.enforce(); assertOriginal(replaced, replaced.animA);
        replaced.state.restore(null); assertOriginal(replaced, replaced.animB);

        Fixture denied = new Fixture(); denied.denyAt = denied.animA + 0x244;
        expectFailure(denied.state::enforce);
        denied.denyAt = 0; denied.state.restore(null); assertOriginal(denied, denied.animA);
        denied.state.enforce(); denied.denyAt = denied.animA + 0x144;
        expectFailure(() -> denied.state.restore(null));
        denied.denyAt = 0; denied.state.restore(null); assertOriginal(denied, denied.animA);

        Fixture stale = new Fixture();
        stale.memory.afterRead = address -> { if (address == stale.animA + 0x344) stale.player.select(stale.player.pawnB); };
        expectFailure(stale.state::enforce);
        check(stale.written.isEmpty(), "Reject a stale character before the first write");

        Fixture locked = new Fixture(); locked.memory.putInt(locked.player.pawnA + 0x7C0, 0);
        expectFailure(locked.state::enforce); check(locked.written.isEmpty(), "Do not unlock spear technology implicitly");
        Fixture invalid = new Fixture(); invalid.memory.putFloat(invalid.animA + 0x244, Float.NaN);
        expectFailure(invalid.state::enforce); check(invalid.written.isEmpty(), "Invalid rates never write");
        Fixture unavailable = new Fixture(); unavailable.state.enforce();
        unavailable.memory.putLong(unavailable.meshA + 0x6A0, 0);
        expectFailure(unavailable.state::enforce); assertOriginal(unavailable, unavailable.animA);
        Fixture gameChanged = new Fixture(); gameChanged.state.enforce();
        gameChanged.memory.putFloat(gameChanged.animA + 0x144, 2);
        gameChanged.state.restore(null);
        check(gameChanged.memory.getFloat(gameChanged.animA + 0x144) == 2, "Restore only values still owned by the override");
        System.out.println("PASS: private throw nodes, original rates, stable multiplier, hero/animation changes, death/respawn, stale/reused objects, failures and restore retries");
    }

    private static void assertOriginal(Fixture f, long anim) {
        check(f.memory.getFloat(anim + 0x144) == 1 && f.memory.getFloat(anim + 0x244) == 1.7f
                && f.memory.getFloat(anim + 0x344) == 1, "Restore all original throw rates");
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private interface IoCall { void run() throws IOException; }
    private static void expectFailure(IoCall action) throws Exception {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected failure");
    }

    static final class Fixture {
        final SpearCooldownMemoryTest.Fixture spear = new SpearCooldownMemoryTest.Fixture();
        final SkillMemoryTest.Fixture skills = spear.skills;
        final HealthMemoryTest.Fixture player = skills.player;
        final HealthMemoryTest.FakeMemory memory = skills.memory;
        final long animA, animB, meshA, meshB;
        final SpearSpeedReader reader;
        final SpearSpeedLock.State state;
        final List<Long> written = new ArrayList<>();
        long denyAt;

        Fixture() throws Exception {
            long structType = memory.allocate(8), floatType = memory.allocate(8);
            player.putName(structType, "StructProperty"); player.putName(floatType, "FloatProperty");
            long animClass = clazz("AnimBP_Base_C"), meshClass = clazz("SkeletalMeshComponent");
            long nodeType = clazz("AnimNode_BlendSpacePlayer");
            skills.field(nodeType, skills.objectType, "BlendSpace", 0x50, 8);
            skills.field(nodeType, floatType, "PlayRate", 0x44, 4);
            for (int i = 0; i < 3; i++) {
                long p = skills.field(animClass, structType, "AnimGraphNode_BlendSpacePlayer_" + i, 0x100 + i * 0x100, 0x100);
                memory.putLong(p + 0x78, nodeType);
            }
            skills.field(meshClass, skills.objectType, "AnimScriptInstance", 0x6A0, 8);
            skills.field(memory.pointer(player.pawnA + 0x10, "Hero class"), skills.objectType, "Mesh", 0x280, 8);
            meshA = object(meshClass, 0xB00); meshB = object(meshClass, 0xB00);
            animA = object(animClass, 0x500); animB = object(animClass, 0x500);
            memory.putLong(meshA + 0x6A0, animA); memory.putLong(meshB + 0x6A0, animB);
            memory.putLong(player.pawnA + 0x280, meshA); memory.putLong(player.pawnB + 0x280, meshB);
            String[] names = {"BS_Range_Loading", "BS_Range_Fire", "BS_Range_AfterFire"};
            for (int i = 0; i < names.length; i++) {
                long asset = memory.allocate(0x28); player.putName(asset + 0x18, names[i]);
                for (long anim : new long[]{animA, animB}) {
                    memory.putLong(anim + 0x150 + i * 0x100, asset);
                    memory.putFloat(anim + 0x144 + i * 0x100, i == 1 ? 1.7f : 1);
                    memory.putFloat(anim + 0x80, 1);
                }
            }
            reader = new SpearSpeedReader(memory, HealthMemoryTest.Fixture.MODULE);
            state = new SpearSpeedLock.State(memory, player.coordinates, reader, (address, value) -> {
                if (address == denyAt) throw new IOException("Write denied");
                written.add(address); memory.putFloat(address, value);
            });
        }
        long clazz(String name) { long type = memory.allocate(0x80); player.putName(type + 0x18, name); return type; }
        long object(long type, int size) { long object = memory.allocate(size); memory.putLong(object + 0x10, type); return object; }
        SpearSpeedReader.Speed sample() throws IOException { return reader.sample(player.coordinates.sample()); }
    }
}
