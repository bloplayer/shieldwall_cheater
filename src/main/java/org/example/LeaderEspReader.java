package org.example;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Read-only hero, capture-point and camera samples; never writes to the game. */
final class LeaderEspReader {
    record Vector(double x, double y, double z) {
        Vector plus(double dx, double dy, double dz) { return new Vector(x + dx, y + dy, z + dz); }
        double distance(Vector other) { return Math.sqrt(Math.pow(x - other.x, 2) + Math.pow(y - other.y, 2) + Math.pow(z - other.z, 2)); }
    }
    record Camera(Vector location, float pitch, float yaw, float roll, float fov, float aspect,
                  boolean constrained, int axisConstraint, float offsetX, float offsetY) { }
    record Leader(long actor, int team, Vector position, float health, float maximum,
                  double radius, double halfHeight, double metres) { }
    record Flag(long actor, int id, int team, boolean friendly, Vector position, double metres) {
        String letter() { return id >= 0 && id < 26 ? Character.toString('A' + id) : Integer.toString(id + 1); }
    }
    record Frame(Camera camera, List<Leader> leaders, List<Flag> flags, long sampledAt) { }
    record Scene(CoordinatesReader.Position player, long brain, int team, long teamAddress, long brainAddress,
                 long world, long worldAddress, List<Leader> leaders, List<Flag> flags, long sampledAt) {
        boolean matches(MemoryReader memory, CoordinatesReader.Position current) throws IOException {
            return player.controller() == current.controller() && player.pawn() == current.pawn()
                    && memory.pointer(worldAddress, "游戏世界") == world
                    && memory.pointer(brainAddress, "玩家队伍") == brain
                    && MemoryReader.littleEndian(memory.read(teamAddress, 4)).getInt() == team;
        }
    }
    private record Array(long data, int count, byte[] header) { }
    private record Actors(List<Long> brains, List<Long> flags) { }

    private final MemoryReader memory;
    private final UnrealReflection reflection;
    private final UnitLimitReader units;
    private final EspCameraReader camera;
    private final long moduleBase;
    private final Map<Long, String> classNames = new HashMap<>();
    private final Map<Long, Boolean> flagClasses = new HashMap<>();
    private Actors actors = new Actors(List.of(), List.of());
    private long lastWorld;
    private long nextScan;
    private byte[] lastLevelsHeader;

    LeaderEspReader(MemoryReader memory, long moduleBase) {
        this.memory = memory;
        this.moduleBase = moduleBase;
        reflection = new UnrealReflection(memory, moduleBase);
        units = new UnitLimitReader(memory, moduleBase);
        camera = new EspCameraReader(memory, moduleBase);
    }

    Frame sample(CoordinatesReader.Position player) throws IOException {
        Scene scene = sampleScene(player);
        return new Frame(camera.sample(player), scene.leaders(), scene.flags(), scene.sampledAt());
    }

    Scene sampleScene(CoordinatesReader.Position player) throws IOException {
        return sampleScene(player, true, true);
    }

    Scene sampleScene(CoordinatesReader.Position player, boolean includeLeaders, boolean includeFlags) throws IOException {
        long startedAt = System.nanoTime();
        var owner = units.sample(player);
        long engine = memory.pointer(moduleBase + GameOffsets.GENGINE_RVA, "游戏引擎");
        long viewport = memory.pointer(engine + GameOffsets.ENGINE_GAME_VIEWPORT, "游戏视口");
        long world = memory.pointer(viewport + GameOffsets.VIEWPORT_WORLD, "游戏世界");
        var levelsProperty = reflection.require(world, "Levels", "ArrayProperty", 16);
        byte[] levelsHeader = memory.read(world + levelsProperty.offset(), 16);
        if (world != lastWorld || !java.util.Arrays.equals(lastLevelsHeader, levelsHeader) || System.nanoTime() >= nextScan) {
            actors = scanActors(world);
            lastWorld = world;
            lastLevelsHeader = levelsHeader;
            nextScan = System.nanoTime() + 500_000_000L;
        }
        var leaders = new ArrayList<Leader>();
        var seen = new HashSet<Long>();
        var origin = new Vector(player.x(), player.y(), player.z());
        for (long brain : includeLeaders ? actors.brains() : List.<Long>of()) {
            try {
                if (destroyed(brain) || !reflection.className(brain).equals("TeamBrain_C")) continue;
                int team = integer(brain, "Team");
                if (team < 0 || team == owner.team()) continue;
                var heroesProperty = reflection.require(brain, "MyHeroes", "ArrayProperty", 16);
                var heroes = array(brain + heroesProperty.offset(), 64);
                var inner = reflection.arrayInner(heroesProperty);
                if (!inner.objectReference() || inner.elementSize() != 8) throw new IOException("首领列表元素类型无效");
                var current = new ArrayList<Leader>();
                if (heroes.count() > 0) {
                    var data = MemoryReader.littleEndian(memory.read(heroes.data(), heroes.count() * 8));
                    for (int i = 0; i < heroes.count(); i++) {
                        long actor = data.getLong();
                        if (!UnrealReflection.validPointer(actor) || !seen.add(actor)) continue;
                        try {
                            Leader leader = leader(actor, brain, team, origin);
                            if (leader != null) current.add(leader);
                        } catch (IOException removed) { /* An individual hero may be respawning. */ }
                    }
                }
                if (java.util.Arrays.equals(heroes.header(), memory.read(brain + heroesProperty.offset(), 16))
                        && integer(brain, "Team") == team) leaders.addAll(current);
            } catch (IOException removed) { /* A team may be removed during a map change. */ }
        }
        var flags = new ArrayList<Flag>();
        if (includeFlags) {
            for (long actor : actors.flags()) {
                try {
                    Flag flag = flag(actor, owner.team(), origin);
                    if (flag != null) flags.add(flag);
                } catch (IOException removed) { /* One unloaded capture point must not hide other markers. */ }
            }
        }
        if (world != memory.pointer(viewport + GameOffsets.VIEWPORT_WORLD, "游戏世界")
                || !owner.sameTarget(units.sample(player))) throw new IOException("场景或角色正在切换");
        long teamAddress = player.pawn() + reflection.require(player.pawn(), "Team", "IntProperty", 4).offset();
        long brainAddress = player.pawn() + reflection.require(player.pawn(), "MyBrain", "ObjectProperty", 8).offset();
        return new Scene(player, owner.brain(), owner.team(), teamAddress, brainAddress, world,
                viewport + GameOffsets.VIEWPORT_WORLD, List.copyOf(leaders), List.copyOf(flags), startedAt);
    }

    private Actors scanActors(long world) throws IOException {
        var property = reflection.require(world, "Levels", "ArrayProperty", 16);
        var levels = array(world + property.offset(), 128);
        var found = new ArrayList<Long>();
        var flags = new ArrayList<Long>();
        if (levels.count() == 0) return new Actors(List.of(), List.of());
        var data = MemoryReader.littleEndian(memory.read(levels.data(), levels.count() * 8));
        for (int i = 0; i < levels.count(); i++) {
            long level = data.getLong();
            if (!UnrealReflection.validPointer(level)) continue;
            // ULevel::Actors is not reflected. +0x98 was verified against live level actors in this build.
            var actors = array(level + 0x98, 65536);
            if (actors.count() == 0) continue;
            var objects = MemoryReader.littleEndian(memory.read(actors.data(), actors.count() * 8));
            for (int n = 0; n < actors.count(); n++) {
                long object = objects.getLong();
                if (!UnrealReflection.validPointer(object)) continue;
                try {
                    long type = memory.pointer(object + 0x10, "对象类型");
                    String name = classNames.get(type);
                    if (name == null) { name = reflection.objectName(type); classNames.put(type, name); }
                    if (destroyed(object)) continue;
                    if (name.equals("TeamBrain_C")) found.add(object);
                    else if (flagClass(type)) flags.add(object);
                } catch (IOException removed) { /* Unloaded actor. */ }
            }
            if (!java.util.Arrays.equals(actors.header(), memory.read(level + 0x98, 16))) {
                throw new IOException("场景角色列表正在更新");
            }
        }
        if (!java.util.Arrays.equals(levels.header(), memory.read(world + property.offset(), 16))) {
            throw new IOException("游戏地图正在切换");
        }
        return new Actors(List.copyOf(new java.util.LinkedHashSet<>(found)),
                List.copyOf(new java.util.LinkedHashSet<>(flags)));
    }

    private boolean flagClass(long type) throws IOException {
        Boolean cached = flagClasses.get(type);
        if (cached != null) return cached;
        var visited = new HashSet<Long>();
        long current = type;
        while (UnrealReflection.validPointer(current) && visited.size() < 48 && visited.add(current)) {
            if (reflection.objectName(current).equals("Flag_BP_C")) { flagClasses.put(type, true); return true; }
            current = MemoryReader.littleEndian(memory.read(current + 0x40, 8)).getLong();
        }
        flagClasses.put(type, false);
        return false;
    }

    private Flag flag(long actor, int localTeam, Vector origin) throws IOException {
        long type = memory.pointer(actor + 0x10, "阵地类型");
        if (destroyed(actor) || !flagClass(type)) return null;
        // Flag_BP_C.Team and FlagID were checked against live capture-point actors.
        int team = integer(actor, "Team"), id = integer(actor, "FlagID");
        if (team < -1 || id < 0 || id > 1_000_000) throw new IOException("阵地归属或编号无效");
        long root = memory.pointer(actor + GameOffsets.ACTOR_ROOT_COMPONENT, "阵地位置");
        Vector position = vector(root + GameOffsets.COMPONENT_WORLD_POSITION);
        if (destroyed(actor) || memory.pointer(actor + 0x10, "阵地类型") != type
                || integer(actor, "Team") != team || integer(actor, "FlagID") != id
                || memory.pointer(actor + GameOffsets.ACTOR_ROOT_COMPONENT, "阵地位置") != root) return null;
        return new Flag(actor, id, team, team == localTeam, position, origin.distance(position) / 100.0);
    }

    private Leader leader(long actor, long brain, int team, Vector origin) throws IOException {
        if (destroyed(actor) || !reflection.bool(actor, reflection.require(actor, "Hero", "BoolProperty", 1))
                || integer(actor, "Team") != team || reference(actor, "MyBrain") != brain) return null;
        float health = number(actor, "Health");
        float maximum = number(actor, "HealthMax");
        if (health <= 0) return null;
        if (maximum <= 0) throw new IOException("首领血量上限无效");
        long root = memory.pointer(actor + GameOffsets.ACTOR_ROOT_COMPONENT, "首领位置");
        Vector location = vector(root + GameOffsets.COMPONENT_WORLD_POSITION);
        // FTransform: translation +0x10, scale +0x20; the verified world translation is +0x1D0.
        Vector scale = vector(root + GameOffsets.COMPONENT_WORLD_POSITION + 0x10);
        long capsule = reference(actor, "CapsuleComponent");
        double radius = number(capsule, "CapsuleRadius") * Math.max(Math.abs(scale.x()), Math.abs(scale.y()));
        double halfHeight = number(capsule, "CapsuleHalfHeight") * Math.abs(scale.z());
        if (radius <= 0 || radius > 2000 || halfHeight <= 0 || halfHeight > 4000) throw new IOException("首领包围盒无效");
        if (destroyed(actor) || integer(actor, "Team") != team || reference(actor, "MyBrain") != brain
                || memory.pointer(actor + GameOffsets.ACTOR_ROOT_COMPONENT, "首领位置") != root) return null;
        return new Leader(actor, team, location, health, maximum, radius, halfHeight, origin.distance(location) / 100.0);
    }

    private int integer(long object, String name) throws IOException {
        return reflection.number(object, reflection.require(object, name, "IntProperty", 4)).intValue();
    }
    private long reference(long object, String name) throws IOException {
        return reflection.objectReference(object, reflection.require(object, name, "ObjectProperty", 8));
    }
    private float number(long object, String name) throws IOException {
        float value = reflection.number(object, reflection.require(object, name, "FloatProperty", 4)).floatValue();
        if (!Float.isFinite(value)) throw new IOException("首领数值无效");
        return value;
    }
    private Vector vector(long address) throws IOException {
        var data = MemoryReader.littleEndian(memory.read(address, 12));
        float x = data.getFloat(), y = data.getFloat(), z = data.getFloat();
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) throw new IOException("透视坐标无效");
        return new Vector(x, y, z);
    }
    private boolean destroyed(long object) throws IOException {
        int flags = MemoryReader.littleEndian(memory.read(object + 8, 4)).getInt();
        return (flags & 0x18000) != 0; // RF_BeginDestroyed | RF_FinishDestroyed.
    }
    private Array array(long address, int limit) throws IOException {
        byte[] raw = memory.read(address, 16);
        var bytes = MemoryReader.littleEndian(raw);
        long data = bytes.getLong(); int count = bytes.getInt(), capacity = bytes.getInt();
        if (count < 0 || count > limit || capacity < count || capacity > limit * 4
                || (count > 0 && !UnrealReflection.validPointer(data))) throw new IOException("透视对象列表尚未就绪");
        return new Array(data, count, raw);
    }
}
