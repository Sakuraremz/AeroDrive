# Credits

Third-party assets used by Sakura AeroDrive. All of them are free to use and redistribute under the licences below.

| Asset | Author | Source | Licence | Used for |
|---|---|---|---|---|
| Particle Pack 1.1 | Kenney (www.kenney.nl) | https://kenney.nl/assets/particle-pack | CC0 1.0 | all effect textures in `assets/aerodrive/textures/fx` (glow, flare, shock ring, spark, smoke, plasma arcs, flame, trail, vapour; `star` = star_06, the OD++ meteor head) |
| Sci-fi Sounds 1.0 | Kenney (www.kenney.nl) | https://kenney.nl/assets/sci-fi-sounds | CC0 1.0 | cockpit airflow / roar, overdrive loop, HUD cues, impact |
| Stereo Jet Landing Sample 2.wav | bigpickle51 | https://freesound.org/s/262755/ | CC0 1.0 | `flyby` (another flyer passing slowly) |
| Jet Plane Flyby.flac | qubodup | https://freesound.org/s/189446/ | CC0 1.0 | `flyby_fast` (another flyer passing fast, subsonic) |
| Jet.ogg | egomassive | https://freesound.org/s/536809/ | CC0 1.0 | `flyby_supersonic` (the roar right behind a close supersonic pass) |
| G08-18-Aircraft-Sonic Boom.wav | craigsmith | https://freesound.org/s/437881/ | CC0 1.0 | `sonic_boom` (near, spoken slate removed) |
| Sonic Boom | qubodup | https://freesound.org/s/182050/ | CC0 1.0 | `sonic_boom_far` (distant, low-passed) |
| G08-25_4-E Jet Constant Noise.wav | craigsmith | https://freesound.org/s/437888/ | CC0 1.0 | `remote_jet` / `remote_jet_far` (another flyer's jets, near and distant) |
| Missile Blast 3 | magnuswaker | https://freesound.org/s/540068/ | CC0 1.0 | `overdrive_engage` (OD / OD++ ignition burst, first 1.35 s) |
| Charged laser | LegoLunatic | https://freesound.org/s/151243/ | CC0 1.0 | `meteor_charge` (OD++ charge-up) and the discharge in `meteor_release` |
| Ship into hyperspace.mp3 | TheDonkey | https://freesound.org/s/322882/ | CC0 1.0 | `meteor_release` (the jump layered under the discharge) |
| 0ktober_hyperspace.wav | 0ktober | https://freesound.org/s/188831/ | CC0 1.0 | `meteor_loop` (the rush while the meteor lasts) |
| Electric Scooter (free-wheel spin) | IENBA | https://freesound.org/s/697379/ | CC0 1.0 | electric motor layers (`engine_hum`, `engine_whine`) |
| Orbitron | The Orbitron Project Authors (The League of Moveable Type) | https://github.com/google/fonts/tree/main/ofl/orbitron | SIL Open Font License 1.1 (`assets/aerodrive/hud/OFL-Orbitron.txt`) | HUD text |

The propulsion pack model (`tools/blender/aero_pack.blend`, `propulsion_pack.obj` / `.png`) is original work made for
this mod.

The textures and sounds were re-cut / re-mixed from the originals by `tools/import_kenney.py`
(sprite atlases, tileable strips, mono conversion, seamless loop crossfades, layered booms) and
`tools/import_freesound.py` (Freesound recordings: trimmed, mono, filtered, looped).
CC0 needs no attribution; it is given here anyway. Thank you, Kenney, IENBA, bigpickle51, qubodup, egomassive, craigsmith, magnuswaker, LegoLunatic, TheDonkey and 0ktober.

The Mach 20+ view warp (`assets/aerodrive/shaders/program/speed_warp.fsh`) is original shader code.
