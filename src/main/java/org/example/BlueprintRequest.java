package org.example;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Runs a short Blueprint request on the game's own actor-tick thread. No native
 * thread, executable allocation or guessed stat values are used. The request
 * restores the original tick header itself before continuing the original body.
 */
final class BlueprintRequest {
    static final int ALLOCATION_SIZE = 0x4000;
    static final int SCRIPT_OFFSET = 0x1000;

    @FunctionalInterface
    interface BytesWriter {
        void write(long address, byte[] bytes) throws IOException;
    }

    record Tick(long function, byte[] header, byte[] code) {
        long data() {
            return MemoryReader.littleEndian(header).getLong();
        }
    }

    static Tick inspect(MemoryReader memory, UnrealReflection reflection, long brain)
            throws IOException {
        long function = reflection.function(brain, "ReceiveTick");
        byte[] header = memory.read(function + 0x60, 16);
        var array = MemoryReader.littleEndian(header);
        long data = array.getLong();
        int size = array.getInt();
        int capacity = array.getInt();
        if (!UnrealReflection.validPointer(data) || size != 36 || capacity < size || capacity > 256) {
            throw new IOException("队伍 Tick 已被修改或与已分析版本不符");
        }
        byte[] code = memory.read(data, size);
        validateWrapper(code);
        if (!reflection.objectName(MemoryReader.littleEndian(code).getLong(19))
                .equals("ExecuteUbergraph_TeamBrain")) {
            throw new IOException("队伍 Tick 入口与技能版本不符");
        }
        return new Tick(function, header, code);
    }

    static void validateWrapper(byte[] code) throws IOException {
        // EX_LetValueOnPersistentFrame, LocalVariable, LocalFinalFunction,
        // IntConst(entry), EndFunctionParms, Return, Nothing, EndOfScript.
        // This wrapper has no relative branches, so it can follow our prefix.
        if (code.length != 36 || code[0] != 0x64 || code[9] != 0x00 || code[18] != 0x46
                || code[27] != 0x1D || code[32] != 0x16 || code[33] != 0x04
                || code[34] != 0x0B || code[35] != 0x53) {
            throw new IOException("队伍 Tick 字节码与已分析版本不符");
        }
    }

    static final class Builder {
        private final MemoryReader memory;
        private final long brain;
        private final long allocation;
        private final long boolTemplate;
        private final long intTemplate;
        private final ByteBuffer block = MemoryReader.littleEndian(new byte[ALLOCATION_SIZE]);
        private final ByteArrayOutputStream script = new ByteArrayOutputStream();
        private int nextField = 0x100;
        private boolean finished;
        private final long trueField;

        Builder(MemoryReader memory, long brain, long allocation, long boolTemplate, long intTemplate)
                throws IOException {
            this.memory = memory;
            this.brain = brain;
            this.allocation = allocation;
            this.boolTemplate = boolTemplate;
            this.intTemplate = intTemplate;
            trueField = field(boolTemplate, allocation, true);
            emitContext(boolAssignment(trueField, true)); // Started marker and true wildcard argument.
        }

        void boolField(UnrealReflection.Property property, boolean value) throws IOException {
            emitContext(boolAssignment(property.definition(), value));
        }

        void byteField(UnrealReflection.Property property, int value) throws IOException {
            if (value < 0 || value > 255) {
                throw new IOException("技能枚举值无效");
            }
            assign(property.definition(), new byte[]{0x24, (byte) value});
        }

        void copyFloatField(UnrealReflection.Property destination, UnrealReflection.Property source)
                throws IOException {
            if (!destination.type().equals("FloatProperty") || destination.elementSize() != 4
                    || !source.type().equals("FloatProperty") || source.elementSize() != 4) {
                throw new IOException("经验字段必须为 float32");
            }
            assign(destination.definition(), context(brain, instance(source.definition()), source.definition()));
        }

        void boolAt(long address, boolean value) throws IOException {
            emitContext(boolAssignment(field(boolTemplate, address, true), value));
        }

        void call(long function, byte... arguments) {
            callOn(brain, function, arguments);
        }

        void callOn(long object, long function, byte... arguments) {
            var expression = buffer(10 + arguments.length);
            expression.put((byte) 0x1C).putLong(function); // EX_FinalFunction
            expression.put(arguments).put((byte) 0x16);
            script.writeBytes(context(object, expression.array(), 0));
        }

        void localCallOn(long object, long function, byte... arguments) {
            var expression = buffer(10 + arguments.length);
            expression.put((byte) 0x46).putLong(function).put(arguments).put((byte) 0x16);
            script.writeBytes(context(object, expression.array(), 0));
        }

        void arraySetTrue(UnrealReflection.Property array, long library, long function, int index) {
            var expression = new ByteArrayOutputStream();
            expression.writeBytes(buffer(9).put((byte) 0x1C).putLong(function).array());
            // Array_Set's wildcard arguments must be addressable properties. Both
            // references explicitly select the player's brain even if another
            // team's tick is the first to execute this prefix.
            expression.writeBytes(context(brain, instance(array.definition()), array.definition()));
            expression.writeBytes(buffer(5).put((byte) 0x1D).putInt(index).array());
            expression.writeBytes(context(brain, instance(trueField), trueField));
            expression.write(0x27); // SizeToFit = true; the game allocator owns the array.
            expression.write(0x16);
            script.writeBytes(context(library, expression.toByteArray(), 0));
        }

        void arrayClear(UnrealReflection.Property array, long library, long function) {
            var expression = new ByteArrayOutputStream();
            expression.writeBytes(buffer(9).put((byte) 0x1C).putLong(function).array());
            expression.writeBytes(context(brain, instance(array.definition()), array.definition()));
            expression.write(0x16);
            script.writeBytes(context(library, expression.toByteArray(), 0));
        }

        byte[] finish(Tick tick) throws IOException {
            if (finished) {
                throw new IOException("技能请求已生成");
            }
            finished = true;
            // Restore on the same game thread, before any other team's tick can
            // see this request. The two pointer halves are written consecutively;
            // this prefix and the verified wrapper never jump through Script.Data.
            var original = MemoryReader.littleEndian(tick.header());
            intAt(tick.function() + 0x68, original.getInt(8));
            intAt(tick.function() + 0x6C, original.getInt(12));
            intAt(tick.function() + 0x60, (int) tick.data());
            intAt(tick.function() + 0x64, (int) (tick.data() >>> 32));
            boolAt(allocation + 1, true); // Complete, with the original header restored.
            script.writeBytes(tick.code());
            if (script.size() > ALLOCATION_SIZE - SCRIPT_OFFSET) {
                throw new IOException("技能请求过大");
            }
            block.position(SCRIPT_OFFSET).put(script.toByteArray());
            return block.array();
        }

        int scriptSize() {
            return script.size();
        }

        private void intAt(long address, int value) throws IOException {
            long property = field(intTemplate, address, false);
            assign(property, buffer(5).put((byte) 0x1D).putInt(value).array());
        }

        private void assign(long property, byte[] value) {
            byte[] destination = context(brain, instance(property), property);
            emitContext(buffer(9 + destination.length + value.length).put((byte) 0x0F).putLong(property)
                    .put(destination).put(value).array());
        }

        private long field(long template, long address, boolean bool) throws IOException {
            long offset = address - brain;
            if (offset < Integer.MIN_VALUE || offset > Integer.MAX_VALUE || nextField + 0x80 > SCRIPT_OFFSET) {
                throw new IOException("技能对象距离或属性数量超出已支持范围");
            }
            byte[] metadata = memory.read(template, 0x78);
            int position = nextField;
            block.position(position).put(metadata);
            block.putInt(position + 0x38, 1); // ArrayDim.
            block.putInt(position + 0x4C, (int) offset);
            if (bool) {
                // Native byte bool; keep every adjacent byte intact.
                block.put(position + 0x78, (byte) 1).put(position + 0x79, (byte) 0)
                        .put(position + 0x7A, (byte) 1).put(position + 0x7B, (byte) 0xFF);
            }
            nextField += 0x80;
            return allocation + position;
        }

        private byte[] boolAssignment(long property, boolean value) {
            // Assignment opcodes evaluate l-values through their frame object;
            // keep that reference explicit even inside another object's Context.
            byte[] destination = context(brain, instance(property), property);
            return buffer(2 + destination.length).put((byte) 0x14).put(destination)
                    .put(value ? (byte) 0x27 : (byte) 0x28).array();
        }

        private void emitContext(byte[] expression) {
            // Every expression explicitly targets the local player's brain,
            // regardless of which team's tick first services the request.
            script.writeBytes(context(brain, expression, 0));
        }

        private static byte[] instance(long property) {
            return buffer(9).put((byte) 0x01).putLong(property).array();
        }

        private static byte[] context(long object, byte[] expression, long resultProperty) {
            return buffer(22 + expression.length).put((byte) 0x19).put((byte) 0x20).putLong(object)
                    .putInt(expression.length).putLong(resultProperty).put(expression).array();
        }
    }

    static void execute(MemoryReader memory, BytesWriter writer, Tick tick, long allocation,
                        byte[] block, int scriptSize, IoCheck recheck) throws IOException {
        long headerAddress = tick.function() + 0x60;
        boolean activated = false;
        try {
            writer.write(allocation, block);
            recheck.run();
            if (!Arrays.equals(memory.read(headerAddress, 16), tick.header())) {
                throw new IOException("技能入口已变化，请重新连接");
            }
            writer.write(headerAddress + 8, buffer(8).putInt(scriptSize).putInt(scriptSize).array());
            activated = true;
            writer.write(headerAddress, buffer(8).putLong(allocation + SCRIPT_OFFSET).array());
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (memory.read(allocation + 1, 1)[0] == 0) {
                if (System.nanoTime() >= deadline) {
                    throw new IOException(memory.read(allocation, 1)[0] == 0
                            ? "游戏未处理技能请求，请恢复游戏后重试"
                            : "游戏正在处理技能请求，请等待状态刷新后再试");
                }
                try {
                    Thread.sleep(10);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("技能请求被中断", interrupted);
                }
            }
            if (!Arrays.equals(memory.read(headerAddress, 16), tick.header())) {
                throw new IOException("技能请求执行后入口未恢复，请重新连接");
            }
        } finally {
            if (activated) {
                long pointer = MemoryReader.littleEndian(memory.read(headerAddress, 8)).getLong();
                if (pointer == allocation + SCRIPT_OFFSET || pointer == tick.data()) {
                    // Also covers paused games and failed/partial activation.
                    writer.write(headerAddress, buffer(8).putLong(tick.data()).array());
                    writer.write(headerAddress + 8, Arrays.copyOfRange(tick.header(), 8, 16));
                }
            }
        }
        // Scratch is deliberately retained until the GAME process exits. A
        // suspended FFrame may still own a Code pointer after timeout/disconnect.
        // Never free or reuse that buffer while the target process is alive.
    }

    @FunctionalInterface
    interface IoCheck {
        void run() throws IOException;
    }

    private static ByteBuffer buffer(int size) {
        return MemoryReader.littleEndian(new byte[size]);
    }

    private BlueprintRequest() {
    }
}
