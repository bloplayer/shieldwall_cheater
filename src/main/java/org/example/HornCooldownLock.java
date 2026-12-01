package org.example;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Explicitly enabled zero-cooldown lock; all access is confined to the worker thread. */
final class HornCooldownLock implements AutoCloseable {
    private final WindowsProcess writable;
    private final State state;

    HornCooldownLock(GameSession session) throws IOException {
        writable = WindowsProcess.forWrite(session.process.pid());
        try {
            var module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base() || module.size() != session.module.size()) {
                throw new IOException("游戏进程已变化，请等待重新连接");
            }
            state = new State(writable, new CoordinatesReader(writable, module.base()),
                    new HornCooldownReader(writable, module.base()), writable::writeFloat);
        } catch (IOException | RuntimeException | Error failure) {
            writable.close();
            throw failure;
        }
    }

    HornCooldownReader.Horn enforce() throws IOException {
        return state.enforce();
    }

    @Override
    public void close() throws IOException {
        try {
            state.restore(0, 0);
        } finally {
            writable.close();
        }
    }

    static final class State {
        private record Saved(long object, byte[] identity, long brain, byte[] brainIdentity,
                             String property, float value, boolean upgraded) { }

        private final MemoryReader memory;
        private final CoordinatesReader coordinates;
        private final HornCooldownReader reader;
        private final HealthLock.FloatWriter writer;
        private final Map<Long, Saved> saved = new LinkedHashMap<>();

        State(MemoryReader memory, CoordinatesReader coordinates, HornCooldownReader reader,
              HealthLock.FloatWriter writer) {
            this.memory = memory;
            this.coordinates = coordinates;
            this.reader = reader;
            this.writer = writer;
        }

        HornCooldownReader.Horn enforce() throws IOException {
            var current = reader.sample(coordinates.sample());
            restore(current.brain(), current.standard());
            if (!current.unlocked()) throw new IOException("请先解锁旗手科技");
            zero(current, current.brain(), "STD_AbilityCD", current.cooldownAddress(), current.cooldown(), true);
            if (current.standard() != 0) {
                zero(current, current.standard(), "AbilityT_Max", current.standardCooldownAddress(), current.standardCooldown(), true);
                zero(current, current.standard(), "AbilityT", current.remainingAddress(), current.remaining(), false);
            }
            return reader.sample(coordinates.sample());
        }

        private void zero(HornCooldownReader.Horn target, long object, String property, long address,
                          float value, boolean remember) throws IOException {
            if (value == 0 || (!remember && value < 0)) return;
            var fresh = reader.sample(coordinates.sample());
            if (!target.sameTarget(fresh) || target.upgraded() != fresh.upgraded() || !fresh.unlocked()) {
                throw new IOException("角色、旗手或号角科技已切换，等待下次刷新");
            }
            if (remember) {
                saved.put(address, new Saved(object, identity(object), target.brain(), identity(target.brain()),
                        property, value, target.upgraded()));
            }
            writer.write(address, 0);
        }

        /** Restore old targets when switching teams/standards; restore all when disabling. */
        void restore(long keepBrain, long keepStandard) throws IOException {
            IOException failure = null;
            var iterator = saved.entrySet().iterator();
            while (iterator.hasNext()) {
                Saved previous = iterator.next().getValue();
                if (previous.object() == keepBrain || previous.object() == keepStandard) continue;
                long address;
                float restore;
                try {
                    // UObject index, class, FName and outer must all match. A freed
                    // actor or a reused address must never receive a stale write.
                    if (!Arrays.equals(previous.identity(), identity(previous.object()))
                            || !Arrays.equals(previous.brainIdentity(), identity(previous.brain()))) {
                        iterator.remove();
                        continue;
                    }
                    var property = reader.reflection.require(previous.object(), previous.property(), "FloatProperty", 4);
                    if (reader.reflection.number(previous.object(), property).floatValue() != 0) {
                        iterator.remove(); // The game has already supplied a new normal value.
                        continue;
                    }
                    boolean upgraded = reader.upgraded(previous.brain());
                    // Verified GetTU_Stats(7): 60 s normally, 30 s after research.
                    // Follow research performed while the override was active.
                    restore = upgraded == previous.upgraded() ? previous.value() : upgraded ? 30f : 60f;
                    address = previous.object() + property.offset();
                } catch (IOException unavailable) {
                    iterator.remove(); // Despawned objects no longer need restoration.
                    continue;
                }
                try {
                    writer.write(address, restore);
                    iterator.remove();
                } catch (IOException denied) {
                    if (failure == null) failure = denied;
                    else failure.addSuppressed(denied);
                }
            }
            if (failure != null) throw failure;
        }

        private byte[] identity(long object) throws IOException {
            return memory.read(object + 0x0C, 0x1C);
        }
    }
}
