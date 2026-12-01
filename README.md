# Shieldwall Helper

A Windows desktop trainer for **Shieldwall**, built with Java 21 and Swing. It brings live game statistics, gameplay controls, and battlefield overlays into an F2 control panel.

The current user interface is in Chinese.

## Features

| Category | Features |
| --- | --- |
| Live monitoring | Player coordinates, money, health, unit limit, and skill status |
| Character controls | Health lock, movement speed presets of 1× / 1.5× / 2.5×, and free flight |
| Spear controls | Remove spear replenishment cooldowns and play the hero's spear animations at 3× speed |
| Team management | Edit money and unit limits, unlock all 16 team technologies, and select a red, green, or blue standard-bearer emblem |
| Standard-bearer controls | Remove horn cooldowns, set horn duration, and fill the current level's experience |
| Enemy leader overlay | Show living enemy leaders with bounding boxes, health, distance, team information, and off-screen direction indicators |
| Flag overlay | Show flag letters, distance, and ownership: green for friendly, red for enemy, and gold for neutral |

The launcher detects the game automatically. After starting the helper, you can show or hide the panel with **F2**. Enabled features continue running while the panel is hidden. The panel and battlefield overlays hide when you switch to another application.


![Uploading image.png…]()
![Uploading image.png…]()


## Requirements

- **64-bit Windows**.
- A supported build of Shieldwall, running as `Shieldwall-Win64-Shipping.exe`.
- **64-bit JDK 21**, with both `java` and `javac` available on `PATH`, when building or running from source.
- **Maven**, when building the JAR or preparing a portable Windows application.
- Windowed or borderless game mode for the panel and battlefield overlays.

The application uses Java 21 preview features and native access. A portable Windows bundle includes its own Java runtime, so users of that bundle do not need to install Java separately.

### Game compatibility

Memory offsets and Unreal Engine metadata depend on the game build. The executable SHA-256 recorded in `GameOffsets.java` is:

```text
3e06200236e1bedab5ab8d1ab4171faa1645e0deb45e2728d1d439210375dd23
```

Compatibility with other builds is not established. Game updates may require changes to the offsets and reflected properties.

## Quick Start

Run the following commands from the project root in PowerShell:

```powershell
java --version
javac -version
.\src\run.cmd
```

The run script compiles the application before launching it.

1. Launch Shieldwall and enter a playable scene.
2. In the helper launcher, click **开始运行** (Start).
3. Focus the game and press **F2** to open the control panel.
4. Select a category and enable or configure the features you want.
5. Press **F2** again to hide the panel.

You can also launch through PowerShell directly:

```powershell
.\src\run.ps1
```

### Controls

| Input | Action |
| --- | --- |
| F2 | Show or hide the control panel while the game or panel is in the foreground |
| WASD | Move while free flight is enabled |
| Space | Ascend while free flight is enabled |
| Left Ctrl | Descend while free flight is enabled |

Flight speed follows the selected movement speed preset. Releasing the vertical controls slows vertical movement and lets the character hover.

### Feature behavior

- Spear controls require the spear technology. Horn cooldown removal requires the standard-bearer technology.
- Unlocking all technologies preserves existing unlocks and the selected emblem. Standard-bearer upgrade points remain available for allocation in the game.
- Filling experience advances the current level through the game's progression logic. Repeat for subsequent levels, up to level 10.
- A custom horn duration takes effect the next time the horn is used.
- Disabling cooldown, animation speed, or movement overrides restores their corresponding settings. Pausing monitoring or exiting also releases active overrides. Money, technology unlocks, and other one-time edits are not undone.
- Some actions wait for the game to resume updating. If the panel shows **等待游戏更新** (Waiting for game update), return to active gameplay.

## Console Mode

Print three samples of player coordinates, money, health, and unit limits:

```powershell
.\src\run.cmd --console --samples 3
```

Select a specific game process when multiple instances are running, replacing `12345` with its process ID:

```powershell
.\src\run.cmd --console --samples 3 --pid 12345
```

Inspect the current team's technologies and emblem:

```powershell
.\src\run.cmd --console --samples 1 --inspect-skills
```

Additional read-only inspection options are `--inspect-money`, `--inspect-health`, and `--inspect-units`. Run `.\src\run.cmd --help` for the built-in usage text.

## Build

Compile the application without Maven:

```powershell
.\src\build.cmd
```

Compiled classes are written to `target/classes`.

To build a JAR with Maven:

```powershell
mvn package
```

Run the resulting JAR with the required JVM options:

```powershell
java --enable-preview --enable-native-access=ALL-UNNAMED -jar .\target\shieldwall_cheater-1.0-SNAPSHOT.jar
```

### Portable Windows Application

The packaging script currently expects the older filename `untitled-1.0-SNAPSHOT.jar`. After building with Maven, copy the generated JAR to that filename before packaging:

```powershell
Copy-Item .\target\shieldwall_cheater-1.0-SNAPSHOT.jar .\target\untitled-1.0-SNAPSHOT.jar
.\src\package.cmd
```

The output is created at:

```text
target/windows/ShieldwallHelper/
    ShieldwallHelper.exe
    app/
    runtime/
```

Distribute the entire `ShieldwallHelper` folder, including `app` and `runtime`. Launch it by opening `ShieldwallHelper.exe`.

The script accepts an output directory and a JDK 21 directory as optional arguments. Choose a new output directory if a previous bundle already exists. See [Windows packaging notes](src/PACKAGING.md) for details.

## Tests

Run the memory, gameplay logic, and projection checks on Windows:

```powershell
.\src\test.cmd
```

The script compiles the main and test sources, then runs the standalone test entry points. The Windows process-memory integration test accesses buffers owned by its own JVM; the standard test script does not require a running game. These checks must be invoked through the supplied script rather than relying on `mvn test` to execute them.

Additional UI checks and live-game diagnostic probes are available in `src/test/java/org/example`. Live probes are separate from the standard test script. See [feature and diagnostic notes](src/SKILLS.md) for their behavior and invocation options.

## Project Structure

```text
src/
    main/java/org/example/   Application, game-memory access, controls, and overlays
    main/resources/         Application manifest
    test/java/org/example/   Standalone tests, UI previews, and game probes
    build.cmd / build.ps1   Compile sources with JDK 21 preview features
    run.cmd / run.ps1       Compile and launch the application
    test.cmd / test.ps1     Compile and run the standard checks
    package.cmd             Create a Windows application with a bundled runtime
    PACKAGING.md            Windows packaging notes
    SKILLS.md               Detailed feature behavior and diagnostic notes
pom.xml                     Maven build configuration
```

The implementation separates process access (`WindowsProcess`), Unreal reflection (`UnrealReflection`), feature readers and editors, the Swing interface (`DashboardPanel`), and native overlay rendering (`WindowsEspOverlay`). Native Windows integration uses Java's Foreign Function & Memory API.
