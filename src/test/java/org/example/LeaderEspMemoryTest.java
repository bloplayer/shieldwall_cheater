package org.example;

import java.io.IOException;
import java.util.List;

public final class LeaderEspMemoryTest {
    public static void main(String[] args) throws Exception {
        Fixture f = new Fixture();
        var frame = f.sample();
        check(frame.leaders().size() == 2, "Read leaders across every other team");
        check(frame.leaders().getFirst().team() == 1 && frame.leaders().getLast().team() == 2,
                "Exclude the local team and non-hero soldiers");
        check(frame.leaders().getFirst().health() == 150 && frame.leaders().getFirst().maximum() == 150,
                "Use current/max health from each hero");
        check(Math.abs(frame.leaders().getFirst().metres() - 50) < .001, "Use protagonist distance, convert centimetres to metres");
        check(frame.leaders().getFirst().radius() == 42 && frame.leaders().getFirst().halfHeight() == 92,
                "Use each hero's actual capsule dimensions");
        f.memory.putFloat(f.hero1 + 0x548, 0);
        check(f.sample().leaders().size() == 1, "A dead leader disappears immediately");
        long replacement = f.hero(f.enemyBrain1, 1, 2500, 0);
        f.array(f.enemyBrain1 + 0x268, replacement);
        var respawn = f.sample();
        check(respawn.leaders().size() == 2 && respawn.leaders().getFirst().actor() == replacement,
                "A replacement hero is read from the fresh MyHeroes array without waiting for an actor rescan");
        f.memory.putFloat(replacement + 0x548, Float.NaN);
        check(f.sample().leaders().size() == 1, "Invalid individual health never hides other teams");
        f.memory.putFloat(replacement + 0x548, 100);
        f.memory.putInt(f.player.pawnA + 0x590, 1); f.memory.putInt(f.skills.brain + 0x258, 1);
        check(f.sample().leaders().size() == 1 && f.sample().leaders().getFirst().team() == 2,
                "Reevaluate the local team after a side change");
        f.memory.putInt(f.player.pawnA + 0x590, 0); f.memory.putInt(f.skills.brain + 0x258, 0);
        f.memory.putInt(f.enemyBrain2 + 8, 0x8000);
        check(f.sample().leaders().size() == 1, "Ignore teams being destroyed");
        f.memory.putInt(f.enemyBrain2 + 8, 0);
        f.memory.putInt(f.enemyBrain1 + 0x270, -1);
        check(f.sample().leaders().size() == 1, "A malformed hero array is bounded and isolated to that team");
        f.array(f.enemyBrain1 + 0x268, replacement);
        f.memory.putFloat(f.camera + 0x1AB0 + 24, 0);
        expectFailure(f::sample, "Invalid camera FOV");
        f.memory.putFloat(f.camera + 0x1AB0 + 24, 90);
        f.memory.putFloat(f.camera + 0x1AB0 + 12, Float.NaN);
        expectFailure(f::sample, "Invalid rotation");
        f.memory.putFloat(f.camera + 0x1AB0 + 12, 0);
        f.memory.afterRead = address -> {
            if (address == f.camera + 0x1AA0) f.player.select(f.player.pawnB);
        };
        expectFailure(f::sample, "Player replaced during sampling");
        f.memory.afterRead = address -> { };
        f.player.select(f.player.pawnA);
        long world2 = f.object(f.worldClass, 0x200), level2 = f.memory.allocate(0x200);
        f.array(level2 + 0x98, f.enemyBrain2);
        f.array(world2 + 0x138, level2);
        f.memory.putLong(f.viewport + GameOffsets.VIEWPORT_WORLD, world2);
        check(f.sample().leaders().size() == 1 && f.sample().leaders().getFirst().team() == 2,
                "Switch to a new world's team objects without retaining old map leaders");
        f.memory.putInt(world2 + 0x140, Integer.MAX_VALUE);
        expectFailure(f::sample, "Bound world level arrays before allocating or reading");
        System.out.println("PASS: all enemy teams, friendly/dead filtering, health, metres, respawn, team/map changes and stale data rejection");
    }

    static final class Fixture {
        final SkillMemoryTest.Fixture skills = new SkillMemoryTest.Fixture();
        final HealthMemoryTest.Fixture player = skills.player;
        final HealthMemoryTest.FakeMemory memory = skills.memory;
        final long floatType = memory.allocate(8), structType = memory.allocate(8);
        final long worldClass, world, viewport, camera, enemyBrain1, enemyBrain2, hero1, hero2;
        final long heroClass;
        final LeaderEspReader reader;
        Fixture() throws Exception {
            player.putName(floatType, "FloatProperty"); player.putName(structType, "StructProperty");
            long controllerClass = clazz("PC_Game_C"), localClass = clazz("LocalPlayer");
            long local = object(localClass, 0x100), cameraClass = clazz("PlayerCameraManager");
            camera = object(cameraClass, 0x2200);
            memory.putLong(player.controller + 0x10, controllerClass);
            field(controllerClass, skills.objectType, "PlayerCameraManager", 0x2B8, 8);
            field(controllerClass, skills.objectType, "Player", 0x298, 8);
            field(localClass, skills.byteType, "AspectRatioAxisConstraint", 0x70, 1);
            memory.buffer(local + 0x70).put((byte) 1);
            memory.putLong(player.controller + 0x2B8, camera); memory.putLong(player.controller + 0x298, local);
            long cacheClass = clazz("CameraCacheEntry"), povClass = clazz("MinimalViewInfo"), vectorClass = clazz("Vector");
            structure(cameraClass, "CameraCachePrivate", 0x1AA0, 1520, cacheClass);
            structure(cacheClass, "POV", 16, 1504, povClass);
            structure(povClass, "Location", 0, 12, vectorClass);
            structure(povClass, "Rotation", 12, 12, vectorClass);
            structure(povClass, "OffCenterProjectionOffset", 1424, 8, vectorClass);
            field(povClass, floatType, "FOV", 24, 4); field(povClass, floatType, "AspectRatio", 44, 4);
            field(povClass, skills.boolType, "bConstrainAspectRatio", 48, 1);
            field(povClass, skills.byteType, "ProjectionMode", 52, 1);
            memory.putFloat(camera + 0x1AB0 + 24, 90); memory.putFloat(camera + 0x1AB0 + 44, 16f / 9f);
            heroClass = memory.pointer(player.pawnA + 0x10, "Hero class");
            field(heroClass, skills.boolType, "Hero", 0x5DC, 1);
            field(heroClass, skills.objectType, "CapsuleComponent", 0x290, 8);
            long heroes = field(skills.brainClass, skills.arrayType, "MyHeroes", 0x268, 16);
            long inner = memory.allocate(0x80); player.field(inner, skills.objectType, "MyHeroes", 0, 0);
            memory.putInt(inner + 0x3C, 8); memory.putLong(heroes + 0x78, inner);
            enemyBrain1 = object(skills.brainClass, 0x600); enemyBrain2 = object(skills.brainClass, 0x600);
            memory.putInt(enemyBrain1 + 0x258, 1); memory.putInt(enemyBrain2 + 0x258, 2);
            hero1 = hero(enemyBrain1, 1, 3000, 4000); hero2 = hero(enemyBrain2, 2, 2000, -600);
            long soldier = hero(enemyBrain1, 1, 5000, 0); memory.buffer(soldier + 0x5DC).put((byte) 0);
            array(skills.brain + 0x268, player.pawnA);
            array(enemyBrain1 + 0x268, hero1, soldier); array(enemyBrain2 + 0x268, hero2);
            long engine = memory.allocate(0x1000); viewport = memory.allocate(0x100);
            memory.blocks.put(HealthMemoryTest.Fixture.MODULE + GameOffsets.GENGINE_RVA, new byte[8]);
            memory.putLong(HealthMemoryTest.Fixture.MODULE + GameOffsets.GENGINE_RVA, engine);
            memory.putLong(engine + GameOffsets.ENGINE_GAME_VIEWPORT, viewport);
            worldClass = clazz("World"); world = object(worldClass, 0x200);
            field(worldClass, skills.arrayType, "Levels", 0x138, 16);
            long level = memory.allocate(0x200);
            array(level + 0x98, skills.brain, enemyBrain1, enemyBrain2);
            array(world + 0x138, level); memory.putLong(viewport + GameOffsets.VIEWPORT_WORLD, world);
            reader = new LeaderEspReader(memory, HealthMemoryTest.Fixture.MODULE);
        }
        long hero(long brain, int team, float x, float y) throws Exception {
            long actor = object(heroClass, 0x800), capsuleClass = clazz("CapsuleComponent"), capsule = object(capsuleClass, 0x200);
            field(capsuleClass, floatType, "CapsuleRadius", 0x80, 4); field(capsuleClass, floatType, "CapsuleHalfHeight", 0x84, 4);
            memory.putFloat(capsule + 0x80, 42); memory.putFloat(capsule + 0x84, 92);
            memory.putFloat(capsule + 0x1D0, x); memory.putFloat(capsule + 0x1D4, y);
            memory.putFloat(capsule + 0x1E0, 1); memory.putFloat(capsule + 0x1E4, 1); memory.putFloat(capsule + 0x1E8, 1);
            memory.putLong(actor + 0x130, capsule); memory.putLong(actor + 0x290, capsule);
            memory.putLong(actor + 0x718, brain); memory.putInt(actor + 0x590, team);
            memory.buffer(actor + 0x5DC).put((byte) 1);
            memory.putFloat(actor + 0x548, 150); memory.putFloat(actor + 0x54C, 150);
            return actor;
        }
        long clazz(String name) { long type = memory.allocate(0x80); player.putName(type + 0x18, name); return type; }
        long object(long type, int size) { long object = memory.allocate(size); memory.putLong(object + 0x10, type); return object; }
        long field(long owner, long type, String name, int offset, int size) throws IOException { return skills.field(owner, type, name, offset, size); }
        void structure(long owner, String name, int offset, int size, long type) throws IOException {
            long definition = field(owner, structType, name, offset, size); memory.putLong(definition + 0x78, type);
        }
        void array(long address, long... objects) {
            long data = memory.allocate(Math.max(8, objects.length * 8));
            for (int i = 0; i < objects.length; i++) memory.putLong(data + i * 8L, objects[i]);
            memory.buffer(address).putLong(data).putInt(objects.length).putInt(objects.length);
        }
        LeaderEspReader.Frame sample() throws IOException { return reader.sample(player.coordinates.sample()); }
    }
    private interface Sample { LeaderEspReader.Frame get() throws Exception; }
    private static void expectFailure(Sample call, String message) throws Exception {
        try { call.get(); } catch (IOException expected) { return; } throw new AssertionError(message);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
