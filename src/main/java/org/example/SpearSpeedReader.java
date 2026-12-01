package org.example;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Finds the controlled hero's private throw animation nodes through reflected metadata. */
final class SpearSpeedReader {
    static final float MULTIPLIER = 3f;
    private static final Set<String> THROW_ASSETS = Set.of("BS_Range_Loading", "BS_Range_Fire", "BS_Range_AfterFire");
    record Node(String asset, long assetObject, long assetAddress, long rateAddress, float rate) {
        boolean sameTarget(Node other) {
            return assetObject == other.assetObject && assetAddress == other.assetAddress && rateAddress == other.rateAddress;
        }
    }
    record Speed(float health, boolean unlocked, long pawn, long brain, int team, long mesh, long animation, List<Node> nodes) {
        boolean sameTarget(Speed other) {
            return pawn == other.pawn && brain == other.brain && team == other.team
                    && mesh == other.mesh && animation == other.animation;
        }
    }
    private final MemoryReader memory;
    private final UnitLimitReader units;
    private final UnrealReflection reflection;

    SpearSpeedReader(MemoryReader memory, long module) {
        this.memory = memory;
        units = new UnitLimitReader(memory, module);
        reflection = new UnrealReflection(memory, module);
    }

    Speed sample(CoordinatesReader.Position point) throws IOException {
        var owner = units.sample(point);
        long pawn = point.pawn();
        float health = reflection.number(pawn, reflection.require(pawn, "Health", "FloatProperty", 4)).floatValue();
        int capacity = reflection.number(pawn, reflection.require(pawn, "MissilesAmountMax", "IntProperty", 4)).intValue();
        if (!Float.isFinite(health) || capacity < 0 || capacity > 1000) throw new IOException("投矛角色状态无效");
        long mesh = reference(pawn, "Mesh"), animation = reference(mesh, "AnimScriptInstance");
        var nodes = new ArrayList<Node>();
        for (var property : reflection.properties(animation)) {
            if (!property.name().startsWith("AnimGraphNode_BlendSpacePlayer") || !property.type().equals("StructProperty")) continue;
            long type = reflection.structType(property);
            if (!reflection.objectName(type).equals("AnimNode_BlendSpacePlayer")) continue;
            UnrealReflection.Property asset = null, rate = null;
            for (var member : reflection.structureProperties(type)) {
                if (member.name().equals("BlendSpace") && member.objectReference() && member.elementSize() == 8) asset = member;
                if (member.name().equals("PlayRate") && member.type().equals("FloatProperty") && member.elementSize() == 4) rate = member;
            }
            if (asset == null || rate == null || asset.offset() + 8 > property.elementSize()
                    || rate.offset() + 4 > property.elementSize()) throw new IOException("投矛动画节点布局无效");
            long node = animation + property.offset();
            long assetObject = reflection.objectReference(node, asset);
            String name = reflection.objectName(assetObject);
            if (!THROW_ASSETS.contains(name)) continue;
            float value = reflection.number(node, rate).floatValue();
            if (!Float.isFinite(value) || value <= 0 || value > 100) throw new IOException("投矛动画速度无效");
            nodes.add(new Node(name, assetObject, node + asset.offset(), node + rate.offset(), value));
        }
        if (nodes.size() != THROW_ASSETS.size()
                || !nodes.stream().map(Node::asset).collect(java.util.stream.Collectors.toSet()).equals(THROW_ASSETS)) {
            throw new IOException("当前角色未包含完整的投矛动画");
        }
        if (!owner.sameTarget(units.sample(point)) || reference(pawn, "Mesh") != mesh
                || reference(mesh, "AnimScriptInstance") != animation) throw new IOException("投矛角色或动画正在切换");
        return new Speed(health, capacity > 0, pawn, owner.brain(), owner.team(), mesh, animation, List.copyOf(nodes));
    }

    private long reference(long object, String name) throws IOException {
        return reflection.objectReference(object, reflection.require(object, name, "ObjectProperty", 8));
    }
}
