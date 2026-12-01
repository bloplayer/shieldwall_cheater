package org.example;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Owns one read-only process handle and rejects unanalysed game builds. */
final class GameSession implements AutoCloseable {
    final WindowsProcess process;
    final WindowsProcess.Module module;
    final CoordinatesReader reader;
    final MoneyReader money;
    final HealthReader health;
    final UnitLimitReader units;
    final SkillReader skills;
    final HornCooldownReader horn;
    final HornDurationReader hornDuration;
    final StandardExperienceReader standardExperience;
    final MovementSpeedReader movementSpeed;
    final SpearCooldownReader spear;
    final SpearSpeedReader spearSpeed;
    int movementRequests;
    int skillRequests;
    long pendingSkillAllocation;

    private GameSession(WindowsProcess process, WindowsProcess.Module module) {
        this.process = process;
        this.module = module;
        reader = new CoordinatesReader(process, module.base());
        money = new MoneyReader(process, module.base());
        health = new HealthReader(process, module.base());
        units = new UnitLimitReader(process, module.base());
        skills = new SkillReader(process, module.base());
        horn = new HornCooldownReader(process, module.base());
        hornDuration = new HornDurationReader(process, module.base());
        standardExperience = new StandardExperienceReader(process, module.base());
        movementSpeed = new MovementSpeedReader(process, module.base());
        spear = new SpearCooldownReader(process, module.base());
        spearSpeed = new SpearSpeedReader(process, module.base());
    }

    static GameSession connect(long requestedPid) throws IOException {
        long pid = requestedPid == 0
                ? WindowsProcess.findPid(GameOffsets.PROCESS_NAME) : requestedPid;
        if (pid == 0) {
            throw new IOException("等待启动 Shieldwall 并进入游戏");
        }
        WindowsProcess process = new WindowsProcess(pid);
        try {
            WindowsProcess.Module module = process.module(GameOffsets.PROCESS_NAME);
            if (module.size() <= GameOffsets.GENGINE_RVA + Long.BYTES) {
                throw new IOException("游戏模块大小与已分析版本不符");
            }
            verifyBuild(Path.of(module.path()));
            return new GameSession(process, module);
        } catch (IOException | RuntimeException | Error failure) {
            process.close();
            throw failure;
        }
    }

    private static void verifyBuild(Path executable) throws IOException {
        try (InputStream input = Files.newInputStream(executable)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(GameOffsets.SHA256)) {
                throw new IOException("游戏版本与已分析版本不符，需要重新确认偏移");
            }
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    void checkPendingBlueprintRequest() throws IOException {
        if (pendingSkillAllocation == 0) return;
        byte[] pending = process.read(pendingSkillAllocation, 2);
        if (pending[0] != 0 && pending[1] == 0) {
            throw new IOException("上一项技能或经验请求尚未完成，请等待游戏恢复后再试");
        }
        pendingSkillAllocation = 0;
    }

    @Override
    public void close() {
        process.close();
    }
}
