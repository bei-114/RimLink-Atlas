# RimLink Atlas

[简体中文](README.md) · [Build and test notes (中文)](BUILDING.md) · [Protocol (中文)](PROTOCOL.md) · [Contributing](CONTRIBUTING.md) · [MIT license](LICENSE)

RimLink Atlas connects a running Minecraft Java world to one RimWorld colony on the same Windows PC. Each game keeps its own save. In Minecraft you can feed an injured colonist a golden apple, ask them to follow you, or take a sword from the colony and return it at a different location. RimWorld applies the treatment, runs the colonist's jobs, and keeps the original item.

**Experimental RC8. Use a disposable pair of saves.** Terrain writes, transfers and combat affect the actual saves. Back up both games while they are closed. Restore the pair together.

## What crosses the bridge

| Feature | Current scope |
| --- | --- |
| Terrain | One colony map and a fixed surface in the Minecraft Overworld. Loaded chunks exchange updates automatically. The optional survey can load and generate distant chunks. |
| Characters | RimWorld supplies live portraits and pawn state. The Minecraft player appears in the colony. Some appearance mods need extra mappings. |
| Interaction | Orders, care, selected combat actions, work requests, mapped cargo and loot. The matching inventory icon in Minecraft represents a claim on the original RimWorld item. |
| Limits | Single player on one machine. Each game has its own simulation clock. No continuous 3D terrain sync, other planets, or universal mod compatibility. |

## Build on Windows

The tested combination is Minecraft Java 1.21.1 with Forge 52.1.16 and RimWorld 1.7.5041. Supply your own game files, a JDK 21 installation, the Windows .NET Framework 4 compiler and 64-bit Python 3.11 or later. The Java build expects the official-named Forge client and its libraries under the Minecraft directory. Adjust these paths for your machine.

```powershell
$mc = Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'PCL2\.minecraft'
$jdk = $env:JAVA_HOME
$env:RIMWORLD_GAME_PATH = 'C:\Program Files (x86)\Steam\steamapps\common\RimWorld'
.\Minecraft\build.ps1 -MinecraftRoot $mc -Jdk $jdk
.\RimWorld\Build.ps1 -GamePath $env:RIMWORLD_GAME_PATH
python RimWorld/Tests/run_testload.py
python Tests/check_atlas.py
```

The two outputs are `Minecraft/build/libs/rimlink-1.0.0-rc8.jar` and `RimWorld/Assemblies/MinecraftRimLink.dll`. The release updater checks digests of specific builds. Use separate test profiles for locally compiled mods.

## First test pair

1. Prepare a dedicated Forge instance named `RimLinkAtlas` with its own game directory and the built JAR. Put the RimWorld mod's `About`, `Defs` and `Assemblies` directories together under one dedicated folder in RimWorld's Mods directory.
2. Launch RimWorld with a separate `-savedatafolder` pointing at the absolute path to `Integration/AtlasColony`. Enable the mod in that profile. Create a test colony, enable receiving, bind the channel `rimlink-atlas-10` to the loaded game, save and exit. Check the game paths in `Integration/Start-Gameplay.ps1`.
3. Start the isolated colony through [Launch-RimWorld.cmd](Launch-RimWorld.cmd). Load the paired save and unpause. Open PCL yourself, launch the dedicated Minecraft instance and create a disposable single-player creative world with commands enabled. Its folder must end in `RimLinkAtlas/saves/rimlink-atlas-10`.
4. Prepare a clear platform spanning X 1 through 33 and Z −24 through 8 at Y 149. Stand above it, place a single chest, look at it and run `/rimlink channel rimlink-atlas-10`, `/rimlink bindchest` and `/rimlink atlas start` in order.
5. Press **V** in Minecraft. On the linked map, right-click a loaded outer chunk to prioritize it. Red-orange dots mark chunks awaiting another pass. An exchange confirms that a chunk was seen. Protected structures can still differ.

Keep both games running and unpaused. Wait for pending operations to settle before saving each game. This repository contains no game installations, paired saves, Workshop packages or login credentials.

## License

The original RimLink Atlas code and documentation are available under the [MIT License](LICENSE). You may modify, redistribute and use them commercially. Include the copyright and permission notices in all copies or substantial portions of the software.

Minecraft, RimWorld, third-party mods and their assets remain subject to their own licenses. This includes textures read from a local game installation at runtime.
