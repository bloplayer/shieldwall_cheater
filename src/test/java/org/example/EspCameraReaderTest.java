package org.example;

import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class EspCameraReaderTest {
    public static void main(String[] args) throws Exception {
        var f = new LeaderEspMemoryTest.Fixture();
        var point = f.player.coordinates.sample();
        var reads = new ArrayList<Long>();
        MemoryReader counted = (address, size) -> { reads.add(address); return f.memory.read(address, size); };
        var camera = new EspCameraReader(counted, HealthMemoryTest.Fixture.MODULE);
        camera.sample(point); // Resolve reflected layouts once.
        reads.clear();
        f.memory.afterRead = address -> {
            if (address == f.camera + 0x1AA0) {
                f.memory.putFloat(f.camera + 0x1AB0 + 16, 45);
                f.memory.putFloat(f.camera + 0x1AB0 + 24, 110);
            }
        };
        var beforeUpdate = camera.sample(point);
        check(beforeUpdate.yaw() == 0 && beforeUpdate.fov() == 90,
                "Rotation and FOV stay in the same camera-cache snapshot during an update");
        check(reads.size() <= 12 && reads.stream().filter(address -> address == f.camera + 0x1AA0).count() == 1,
                "The warm camera path reads one complete cache and a bounded number of identity guards");
        f.memory.afterRead = address -> { };
        var afterUpdate = camera.sample(point);
        check(afterUpdate.yaw() == 45 && afterUpdate.fov() == 110, "Every draw receives the latest camera without smoothing delay");
        var scene = f.reader.sampleScene(point);
        check(scene.matches(f.memory, point), "The target snapshot still belongs to this player and world");
        f.memory.putInt(f.player.pawnA + 0x590, 1);
        check(!scene.matches(f.memory, point), "Do not reuse previous-team targets between target refreshes");
        f.memory.putInt(f.player.pawnA + 0x590, 0);

        long levelData = f.memory.pointer(f.world + 0x138, "levels");
        long level = f.memory.pointer(levelData, "level");
        var scanStarted = new CountDownLatch(1);
        var releaseScan = new CountDownLatch(1);
        MemoryReader slowScanner = (address, size) -> {
            if (address == level + 0x98) {
                scanStarted.countDown();
                try {
                    if (!releaseScan.await(3, TimeUnit.SECONDS)) throw new IOException("Test scanner timed out");
                } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException(interrupted); }
            }
            return f.memory.read(address, size);
        };
        try (var worker = Executors.newSingleThreadExecutor()) {
            var scanning = worker.submit(() -> new LeaderEspReader(slowScanner, HealthMemoryTest.Fixture.MODULE).sampleScene(point));
            try {
                check(scanStarted.await(2, TimeUnit.SECONDS), "Target scanner reached the blocked level read");
                f.memory.putFloat(f.camera + 0x1AB0 + 16, 75);
                check(camera.sample(point).yaw() == 75 && !scanning.isDone(),
                        "Camera keeps following view movement while a full target scan is blocked");
            } finally { releaseScan.countDown(); }
            check(scanning.get(2, TimeUnit.SECONDS).leaders().size() == 2, "Target scanner resumes independently");
        }
        f.player.select(f.player.pawnB);
        expectFailure(() -> camera.sample(point), "Reject camera data for a replaced protagonist");
        System.out.println("PASS: one coherent camera read, latest view movement during blocked scans, bounded fast path and team/respawn guards");
    }
    private interface Call { LeaderEspReader.Camera get() throws IOException; }
    private static void expectFailure(Call call, String message) throws Exception {
        try { call.get(); } catch (IOException expected) { return; } throw new AssertionError(message);
    }
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
