package org.example;

import java.io.IOException;

/** Reflected native flight properties and functions; captured before changing movement mode. */
record FlightSettings(long setMode, long addInput, long keyDown, long selectFloat, long subtract,
                      long maxFlySpeed, long braking, long keyTemplate, int spaceName, int controlName,
                      long controller, int originalMode, int originalCustomMode, float originalMaximum, float originalBraking) {
    static FlightSettings inspect(MemoryReader memory, UnrealReflection reflection, MovementSpeedReader.Speed target,
                                  long controller, long selectFloat, long subtract) throws IOException {
        long movement = target.movement();
        var mode = reflection.require(movement, "MovementMode", "ByteProperty", 1);
        var custom = reflection.require(movement, "CustomMovementMode", "ByteProperty", 1);
        var maximum = reflection.require(movement, "MaxFlySpeed", "FloatProperty", 4);
        var braking = reflection.require(movement, "BrakingDecelerationFlying", "FloatProperty", 4);
        int before = Byte.toUnsignedInt(memory.read(movement + mode.offset(), 1)[0]);
        int beforeCustom = Byte.toUnsignedInt(memory.read(movement + custom.offset(), 1)[0]);
        float beforeMaximum = reflection.number(movement, maximum).floatValue(), beforeBraking = reflection.number(movement, braking).floatValue();
        if (before > 6 || !Float.isFinite(beforeMaximum) || beforeMaximum < 0 || beforeMaximum > 1_000_000
                || !Float.isFinite(beforeBraking) || beforeBraking < 0 || beforeBraking > 1_000_000) throw new IOException("人物飞行参数无效");
        long keyDown = reflection.function(controller, "IsInputKeyDown"), key = 0;
        for (var p : reflection.structureProperties(keyDown)) {
            if (p.name().equals("Key") && p.type().equals("StructProperty") && p.elementSize() == 24
                    && reflection.objectName(reflection.structType(p)).equals("Key")) key = p.definition();
        }
        if (key == 0) throw new IOException("游戏按键接口与已分析版本不符");
        return new FlightSettings(reflection.function(movement, "SetMovementMode"), reflection.function(target.pawn(), "AddMovementInput"),
                keyDown, selectFloat, subtract, maximum.definition(), braking.definition(), key,
                reflection.existingName("SpaceBar"), reflection.existingName("LeftControl"), controller,
                before, beforeCustom, beforeMaximum, beforeBraking);
    }
}
