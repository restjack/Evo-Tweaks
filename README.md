# Evo Tweaks

Quality-of-life tweaks for our FTB Evolution 2 server (Minecraft 26.1.2, NeoForge 26.1.2). One jar instead of loose
scripts, configs and resource packs.

## What it does

| Feature | What it does | Needs |
|---|---|---|
| **Travel menu** | Sidebar button (or `/evotweaks travel`): homes with pictures, shared homes, players and teleport requests, /back history, map waypoints, warps, waystones | FTB Essentials (server side); optional FTB Chunks, JourneyMap, Waystones |
| Portal pictures | Nether portals show a still picture of the other side | client only |
| Chisel old vent floor | Built-in resource pack: Chisel's Technical Vents floor gets the older "Old Vent" look | Chisel |
| JEI groups | Collapsible JEI groups for Draconic Evolution's modules | Collapsible Groups / JEI |
| GuideME tooltip fix | The "Hold [G] to open guide" tooltip line no longer flickers | GuideME |

Our Draconic Evolution additions used to be here too. Since 1.6.0 they are in
**[Draconic Ascension](https://github.com/restjack/Draconic-Ascension)**.

## Install

Server **and** every player: put the jar in `mods/`. Files it manages (the JEI group files) are rewritten from the jar
at every start; the previous copy goes to `config/evotweaks/backup/`.

There are no release downloads. Build it yourself:

```
gradlew build
```

The build compiles against other mods' jars that are not in this repo: put FTB Library, FTB Essentials, FTB Chunks,
FTB Ranks, Balm, Waystones, the JourneyMap API and GuideME in `libs/` first (Java 25).

## Credits

- Chisel textures in `src/main/resources/chisel_old_vents/`: from the original **Chisel** mod by tterrag, Drullkus and
  minecreatr (Chisel-Team), via Chisel Chipped Integration by zSemper. **GNU GPL v2**, see the `CREDITS.txt` and
  `LICENSE.txt` next to them. That licence covers those files only.
- Made by restjack for a friends' server.

## Licence

CoFH "Don't Be a Jerk" licence (the one Draconic Evolution uses): see [LICENSE.md](LICENSE.md). It covers everything
here **except** the Chisel textures in `src/main/resources/chisel_old_vents/`, which stay GNU GPL v2 (their own
`CREDITS.txt` and `LICENSE.txt`). Other third-party assets keep their own licences.
