package org.example;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Exact float overrides, independent of the speed/flight Tick wrapper. Worker-thread only. */
final class SpearCooldownLock implements AutoCloseable {
    private final WindowsProcess writable;
    private final State state;
    SpearCooldownLock(GameSession session) throws IOException {
        writable = WindowsProcess.forWrite(session.process.pid());
        try {
            var module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base() || module.size() != session.module.size()) throw new IOException("游戏进程已变化");
            state = new State(writable, new CoordinatesReader(writable, module.base()), new SpearCooldownReader(writable, module.base()), writable::writeFloat);
        } catch (IOException | RuntimeException | Error failure) { writable.close(); throw failure; }
    }
    SpearCooldownReader.Spear enforce() throws IOException { return state.enforce(); }
    @Override public void close() throws IOException { try { state.restore(0, 0); } finally { writable.close(); } }
    static final class State {
        private record Saved(long object, byte[] identity, long brain, byte[] brainIdentity, String property, float value, boolean upgraded) { }
        private final MemoryReader memory;
        private final CoordinatesReader coordinates;
        private final SpearCooldownReader reader;
        private final HealthLock.FloatWriter writer;
        private final Map<Long, Saved> saved = new LinkedHashMap<>();
        State(MemoryReader memory, CoordinatesReader coordinates, SpearCooldownReader reader, HealthLock.FloatWriter writer) {
            this.memory = memory; this.coordinates = coordinates; this.reader = reader; this.writer = writer;
        }
        SpearCooldownReader.Spear enforce() throws IOException {
            var current = reader.sample(coordinates.sample());
            restore(current.unlocked() ? current.brain() : 0, current.unlocked() && current.health() > 0 ? current.pawn() : 0);
            if (!current.unlocked()) throw new IOException("请先在队伍管理中解锁短矛科技");
            zero(current, current.brain(), "HeroMissilesCD", current.cooldownAddress(), current.cooldown(), true);
            if (current.health() > 0) {
                zero(current, current.pawn(), "MissilesReloadDelayMax", current.heroCooldownAddress(), current.heroCooldown(), true);
                zero(current, current.pawn(), "MissilesReloadDelay", current.timerAddress(), current.elapsed(), false);
            }
            return reader.sample(coordinates.sample());
        }
        private void zero(SpearCooldownReader.Spear target, long object, String property, long address, float value, boolean remember) throws IOException {
            if (value == 0) return;
            var fresh = reader.sample(coordinates.sample());
            if (!target.sameTarget(fresh) || target.upgraded() != fresh.upgraded() || !fresh.unlocked()
                    || (object == target.pawn() && fresh.health() <= 0)) throw new IOException("投矛角色或科技正在切换，等待下次更新");
            if (MemoryReader.littleEndian(memory.read(address, 4)).getFloat() != value) return;
            if (remember) saved.put(address, new Saved(object, identity(object), target.brain(), identity(target.brain()), property, value, target.upgraded()));
            writer.write(address, 0);
        }
        void restore(long keepBrain, long keepPawn) throws IOException {
            IOException failure = null;
            var entries = saved.entrySet().iterator();
            while (entries.hasNext()) {
                var previous = entries.next().getValue();
                if (previous.object() == keepBrain || previous.object() == keepPawn) continue;
                long address; float value;
                try {
                    if (!Arrays.equals(previous.identity(), identity(previous.object())) || !Arrays.equals(previous.brainIdentity(), identity(previous.brain()))) { entries.remove(); continue; }
                    var property = reader.reflection.require(previous.object(), previous.property(), "FloatProperty", 4);
                    if (reader.reflection.number(previous.object(), property).floatValue() != 0) { entries.remove(); continue; }
                    boolean upgraded = reader.upgraded(previous.brain());
                    // Verified StatsFunctions_C.GetTU_Stats(2): upgraded 30 s, original 60 s.
                    value = upgraded == previous.upgraded() ? previous.value() : upgraded ? 30f : 60f;
                    address = previous.object() + property.offset();
                } catch (IOException despawned) { entries.remove(); continue; }
                try { writer.write(address, value); entries.remove(); }
                catch (IOException denied) { if (failure == null) failure = denied; else failure.addSuppressed(denied); }
            }
            if (failure != null) throw failure;
        }
        private byte[] identity(long object) throws IOException { return memory.read(object + 0x0C, 0x1C); }
    }
}
