package org.example;

/**
 * Only for the Shieldwall build examined with GhidraMCP.
 * These are object-field offsets and an RVA, not runtime heap addresses.
 */
final class GameOffsets {
    static final String PROCESS_NAME = "Shieldwall-Win64-Shipping.exe";
    static final String SHA256 =
            "3e06200236e1bedab5ab8d1ab4171faa1645e0deb45e2728d1d439210375dd23";

    // FUN_142571e30 loads GEngine at static VA 0x1447deaa0.
    static final long GENGINE_RVA = 0x47DEAA0L;
    // FUN_140f1cdc0 uses this FNamePool; entries have a two-byte header.
    static final long NAME_POOL_RVA = 0x4690840L;

    // Reflected FProperty metadata in this executable; see src/README.md.
    static final long ENGINE_GAME_VIEWPORT = 0x780;
    static final long VIEWPORT_GAME_INSTANCE = 0x80;
    static final long VIEWPORT_WORLD = 0x78;
    static final long GAME_ENGINE_GAME_INSTANCE = 0xDE8;
    static final long GAME_INSTANCE_LOCAL_PLAYERS = 0x38;
    static final long PLAYER_CONTROLLER = 0x30;

    // FUN_142571dd0 / FUN_142572140: PlayerController -> controlled Pawn.
    static final long CONTROLLER_PAWN = 0x250;
    // FUN_1429b4ea0 and RootComponent property metadata.
    static final long ACTOR_ROOT_COMPONENT = 0x130;
    // FUN_1429b4ea0 reads three float32 world-position components here.
    static final long COMPONENT_WORLD_POSITION = 0x1D0;

    private GameOffsets() {
    }
}
