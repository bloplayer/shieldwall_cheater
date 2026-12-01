package org.example;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Overrides only instance-local throw nodes; shared animation assets and other actions stay game-owned. */
final class SpearSpeedLock implements AutoCloseable {
    private final WindowsProcess writable;
    private final State state;

    SpearSpeedLock(GameSession session) throws IOException {
        writable = WindowsProcess.forWrite(session.process.pid());
        try {
            var module = writable.module(GameOffsets.PROCESS_NAME);
            if (!writable.alive() || module.base() != session.module.base() || module.size() != session.module.size()) throw new IOException("游戏进程已变化");
            state = new State(writable, new CoordinatesReader(writable, module.base()),
                    new SpearSpeedReader(writable, module.base()), writable::writeFloat);
        } catch (IOException | RuntimeException | Error failure) { writable.close(); throw failure; }
    }

    SpearSpeedReader.Speed enforce() throws IOException { return state.enforce(); }
    @Override public void close() throws IOException { try { state.restore(null); } finally { writable.close(); } }

    static final class State {
        private record Saved(SpearSpeedReader.Speed target, SpearSpeedReader.Node node, byte[] pawnIdentity,
                             byte[] meshIdentity, byte[] animationIdentity, float original, float forced) { }
        private final MemoryReader memory;
        private final CoordinatesReader coordinates;
        private final SpearSpeedReader reader;
        private final HealthLock.FloatWriter writer;
        private final Map<Long, Saved> saved = new LinkedHashMap<>();

        State(MemoryReader memory, CoordinatesReader coordinates, SpearSpeedReader reader, HealthLock.FloatWriter writer) {
            this.memory = memory; this.coordinates = coordinates; this.reader = reader; this.writer = writer;
        }

        SpearSpeedReader.Speed enforce() throws IOException {
            SpearSpeedReader.Speed current;
            try { current = reader.sample(coordinates.sample()); }
            catch (IOException unavailable) {
                try { restore(null); } catch (IOException cleanup) { unavailable.addSuppressed(cleanup); }
                throw unavailable;
            }
            restore(current.health() > 0 && current.unlocked() ? current : null);
            if (!current.unlocked()) throw new IOException("请先在队伍管理中解锁短矛科技");
            if (current.health() <= 0) return current;
            for (var node : current.nodes()) {
                var fresh = reader.sample(coordinates.sample());
                if (!current.sameTarget(fresh) || fresh.health() <= 0 || !fresh.unlocked()
                        || fresh.nodes().stream().noneMatch(node::sameTarget)) throw new IOException("投矛角色或动画正在切换，等待下次更新");
                Saved previous = saved.get(node.rateAddress());
                if (previous == null) {
                    previous = new Saved(current, node, identity(current.pawn()), identity(current.mesh()), identity(current.animation()),
                            node.rate(), node.rate() * SpearSpeedReader.MULTIPLIER);
                    saved.put(node.rateAddress(), previous);
                }
                if (!valid(previous)) throw new IOException("投矛动画对象已变化");
                if (value(node.rateAddress()) != previous.forced()) writer.write(node.rateAddress(), previous.forced());
            }
            return reader.sample(coordinates.sample());
        }

        void restore(SpearSpeedReader.Speed keep) throws IOException {
            IOException failure = null;
            var entries = saved.entrySet().iterator();
            while (entries.hasNext()) {
                Saved previous = entries.next().getValue();
                try {
                    if (!valid(previous)) { entries.remove(); continue; }
                    if (keep != null && previous.target().sameTarget(keep)
                            && keep.nodes().stream().anyMatch(previous.node()::sameTarget)) continue;
                    if (value(previous.node().rateAddress()) != previous.forced()) { entries.remove(); continue; }
                } catch (IOException removed) { entries.remove(); continue; }
                try { writer.write(previous.node().rateAddress(), previous.original()); entries.remove(); }
                catch (IOException denied) { if (failure == null) failure = denied; else failure.addSuppressed(denied); }
            }
            if (failure != null) throw failure;
        }

        private boolean valid(Saved previous) throws IOException {
            return Arrays.equals(previous.pawnIdentity(), identity(previous.target().pawn()))
                    && Arrays.equals(previous.meshIdentity(), identity(previous.target().mesh()))
                    && Arrays.equals(previous.animationIdentity(), identity(previous.target().animation()))
                    && MemoryReader.littleEndian(memory.read(previous.node().assetAddress(), 8)).getLong() == previous.node().assetObject();
        }
        private byte[] identity(long object) throws IOException { return memory.read(object + 0x0C, 0x1C); }
        private float value(long address) throws IOException { return MemoryReader.littleEndian(memory.read(address, 4)).getFloat(); }
    }
}
