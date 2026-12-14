# Sakura AeroDrive

Supersonic propulsion flight for Minecraft 1.21.1 / NeoForge 21.1 — an independent implementation
(no code from any other mod).

## Controls

| Key | Action |
|---|---|
| `J` | Flight settings, also available from Mods → Sakura AeroDrive → Config |
| `G` (hold) | Fly toward the selected player. Release to return to manual control. |
| `V` | Engine on/off (needs a Propulsion Core anywhere in the inventory). Starting on the ground lifts you off; touching the ground switches the engine off |
| `W` (hold) | Accelerate — speed rises linearly while held |
| `S` (hold) | Brake |
| *(nothing)* | Coast: slowed only by aerodynamic drag (ρv²·Cd(M)/2β, `coastBallisticCoefficient`), settling into a hover — unless cruise is on |
| `B` | Cruise: hold the current speed with no key pressed (W/S still adjust it) |
| Mouse | Pitch / yaw in the aircraft's own frame (loops work) |
| `A` / `D` | In flight: roll (full 360°), wings auto-level under 70° bank. In hover: strafe left / right, wings stay level |
| `Space` / `Shift` | In hover: climb / sink (sink onto the ground to land) |
| `R` | OD - overdrive (MK-VI, at Mach ≥ 4.75); again at Mach 10 for OD++ |
| `H` | Toggle HUD |

Test command (client): `/aerodrive autopilot <mach> <pitch, + = nose up> <seconds>` flies a straight line and
writes a per-second log plus a summary (FPS, MSPT, chunk counts, skip/sync ticks) to `latest.log`.
`/aerodrive stop` aborts.
`/aerodrive wingman <mach> <offset> <passes>` spawns a client-side "wingman" that makes straight passes by you, fed
through the same code path as a real relayed player — handy for seeing and hearing what other players get.

## Tiers

| Core | Top speed | Upgrade recipe (around the previous core) |
|---|---|---|
| MK-I | Mach 0.5 | netherite ingots + diamond blocks + nether star |
| MK-II | Mach 1 | redstone blocks + gold ingots |
| MK-III | Mach 2 | gold blocks + blaze rods |
| MK-IV | Mach 3 | diamonds + eyes of ender |
| MK-V | Mach 4 | diamond blocks + end crystals |
| MK-VI | Mach 5, OD up to Mach 10 (config, max 20) | netherite ingots + dragon's breath |

1 block = 1 m, Mach 1 = 343 m/s = 17.15 blocks/tick. Every tier takes about 6 s from rest to its top speed
(OD: 2.6 blocks/tick², about 1.7 s from Mach 4.75 to 10); braking is sharper than accelerating.

## Look & sound

**Flight pose.** While the engine is on, the player model is laid along the flight quaternion (pitch, yaw *and*
roll) and blends from an upright hover pose at low speed into a streamlined flight pose.
Both arms sweep back and tuck close to the body as speed rises. Light buffeting near Mach 1.
In third person the camera lifts along the aircraft's up axis (chase cam) so you see your back, not your soles.

**Flight settings.** The two speed fields in `aerodrive-client.toml` are in Mach. Set either to 0 to
follow the server curve in multiplayer or the common configuration in a private world. For a personal limit enter 0.10–20.00. The curve interpolates from 16 blocks above
terrain to `lowAltitudeFullHeight` (default 128). It releases above build height, with advance braking
for descent. Tier ceilings and terrain pacing still apply. On a server, each guest uses the lower of
the personal and server curves. In a world, the host or a level 2 operator can open `J` → Server speed limits.
Click Done to persist the low and mid ceilings and the enable switch in `config/aerodrive-common.toml`.
The server sends the updated limits to everyone immediately. A flying pilot decelerates with the normal air brakes.
The server checks total movement against the curve, allowing short network bursts and dive recovery.

**Player markers.** With the engine on, the HUD marks visible players in range (default 512 blocks,
adjustable from 16 to 1,536), including active remote flight poses relayed beyond vanilla player tracking.
Choose a green box, skin icon, or off.
Holding the tracking key selects the player closest to the reticle and keeps that player centred
until released or lost. In first person or rear chase view the aircraft steers and accelerates toward
that player, slowing near a five-block separation. Hold S to brake. Starting pursuit cancels cruise
and route guidance. Releasing G hands control back at the current speed and heading.
The green circle on the compass shows actual ground track. The white triangle shows heading.
SLIP is the signed angle between them.

**Multiplayer.** Update the server and clients together for protocol 4. The server relays sanitized
poses and its own coordinates to compatible listeners in the same dimension within 1,536 blocks.
The distant VX-07 uses the same pose stream and folding hinges, with a solid silhouette built from
46–58 quads. Visible distant packs share a single draw. The detailed pack returns when the player layer renders within 128 blocks.
It switches back to the simplified pack past 160 blocks, or whenever the detailed layer is missing.
The thresholds use 3D distance. Contrails and spatial audio continue independently.
No extra terrain tickets are requested. The world renderer's clipping distance still applies.
The detailed model and skin require the normal entity. Short packet gaps along a consistent course can be
bridged. A scheduled sonic boom can arrive after the flyer leaves range.

**Spatial audio** (sounds re-mixed from Kenney's CC0 Sci-fi Sounds by `tools/import_kenney.py`):
- cockpit mix — reactor hum, turbine whine, supersonic roar, wind, overdrive plasma — crossfaded by throttle and Mach;
- other flyers are positioned in 3D and the mix depends on *their* speed: whine when subsonic, roar when supersonic;
- Doppler shift from source and listener velocity (approaching ×1/(1−M), receding ×1/(1+M), clamped to 0.5–2);
- **Mach cone**: a supersonic flyer is silent until its shock cone (half-angle asin 1/M) sweeps over you —
  that moment is the sonic boom (near / distant variants) with camera shake;
- fly-by whoosh at the closest point of approach;
- continuous engine layers are Doppler-shifted and softly muffled by terrain or solid structures between the flyer and listener.

**VX-07 propulsion pack.** The editable model is in `tools/blender/VX07.blend`. Use the custom properties
on `VX-07 | Flight controls` for wing fold, the rotor and the six control surfaces. The two-stage sliding
arms carry the wings around the intake ducts. The wings deploy at 7.5° dihedral and sweep back 67° for hover.
The game uses 6,927 triangles in 25 groups and a 2048 × 2048 atlas with baked ambient occlusion.
The back-mounted unit leaves the player's head, arms, chest and legs visible. A held propulsion core
is stowed visually during forward flight. The inventory and collision box stay unchanged.
The rotor speed follows throttle, while the segmented light ring follows the core tier and overdrive.
Ailerons follow roll, rudders mix pitch and yaw, and the flaps rise under braking. Both wakes follow
the animated ailerons. The particle field is anchored to the twin variable-profile exhausts.
The pack ships in the JAR. Older resource packs that override its model or atlas can hide these changes.
The jets fade from red-orange to pale blue with a bright inner flame, sparks and translucent smoke.
They render after world shading with depth testing so Photon does not treat them as opaque terrain.
At high Mach the pack glow warms toward an amber heat tint, moderate turns begin to shed wingtip vortices, and
high-speed passes below 14 blocks lift a pair of thin dust wakes from the ground.

**Supersonic, as in the real world.** No coloured rings or screen flashes: a vapour cone (Prandtl-Glauert
condensation) wraps the body only in the transonic band (Mach ~0.99-1.15) and sheds a puff of condensation when Mach 1
is crossed; wingtip vortices draw thin condensation trails in hard turns; the pilot does not hear their own boom (it
trails behind on the Mach cone) - observers hear a double-crack N-wave when the cone sweeps over them, muffled with
distance; you feel transonic buffeting instead.

**HUD.** One compact cluster under the crosshair, drawn from anti-aliased vector shapes. Text uses an external
TrueType/OpenType font baked into a mipmapped atlas (smooth at any size): `hudFont` in the client config, else
`config/aerodrive/hud_font.ttf`, else the bundled Orbitron; without one it falls back to a built-in vector stroke font. Text no font can draw (e.g. Chinese) uses the vanilla font:
speed (km/h + Mach), throttle ring (with output marker, overdrive charge, tier and G-load), level indicator
(artificial horizon with bank scale; the bezel turns green when you are level), heading ring (compass card,
ground-track marker, slip) and radar / barometric altitude as text. The cluster is drawn at 85% and split to both sides of the screen. Below it, status pills: chunk engine state,
vertical speed, low-altitude speed limit, overdrive. The centre only has the nose mark and the flight-path
vector; warnings (PULL UP, LOW ALTITUDE SPEED LIMIT with the current cap, TERRAIN SYNC, SUPERSONIC / MACH n) appear
above it, the speed-limit warning with a cue tone when it kicks in. Scales itself down in small windows.

**Effects.** All drawn from textures built from Kenney's CC0 Particle Pack (`tools/import_kenney.py`: glow, flare,
shock ring, spark, smoke puffs, plasma arcs, flame, trail, vapour) — no vanilla particles. Sounds come from Kenney's
CC0 Sci-fi Sounds, the HUD font is Orbitron (SIL OFL). See [CREDITS.md](CREDITS.md). Engine plume with amber and blue compression cells, vapour cone
and condensation burst at Mach 1, golden burst at overdrive,
tier-coloured contrails, and the mod's own particle system (exhaust embers that stretch into streaks at speed,
condensation burst at Mach 1, golden spark burst and plasma crackle in overdrive, impact sparks). From your own
first-person view the local engine plumes and wingtip wakes are hidden.

## High-speed chunk engine

* **Sub-stepped collision** (client): each tick's motion is split into ≤ 6-block steps, so collision is
  exact at any speed and cheap (no 80-block swept boxes).
* **Low-altitude speed limit** (client): below the build limit speed is capped by radar altitude:
  `lowAltitudeMinMach` (0.6) when skimming the ground, rising to `lowAltitudeMaxMach` (1.5) at
  `lowAltitudeFullHeight` (128 blocks) above it. Air brakes pull you down to the cap; when diving the limit looks one
  second ahead, so you are already slowed when you cross the build limit. Toggle with `lowAltitudeLimit`.
* **Terrain pacing** checks each chunk crossed by the player's footprint, including diagonal corners.
  Below the build ceiling, the controller budgets 16–21 ticks of known terrain when it sees a gap.
  Amber TERRAIN SYNC means automatic pacing. Red signals an actual wait. Pacing only caps how far the flyer moves
  each tick; the commanded speed is kept, and while terrain keeps arriving slowly the flyer holds a steady speed (the
  average of what the terrain ahead allowed over ~1.5 s, +10 %) instead of racing to the end of the loaded terrain
  and stopping there. When the terrain catches up it is back at the commanded speed in about half a second. Descents into missing terrain level off above the ceiling.
* **Chunk skipping** (server): above the build limit and faster than `skipMinMach` (default 1.5), the
  player holds no chunk tickets (handled like a spectator with `spectatorsGenerateChunks=false`), so a
  hypersonic flyer generates nothing. Slowing down or descending restores normal loading automatically.
* **Directional loading** starts at the player and visits missing chunks in order along the measured
  flight path. Radius-two tickets also cover neighbouring chunks. The planning horizon uses at least
  8 blocks/tick times `lookaheadSeconds` times 20 and is capped at `lookaheadMaxBlocks`. A brief halt
  retains the course for up to 40 ticks. Ignition and teleports seed a short route for up to 60 ticks.
  A projected descent restores normal loading up to 50 ticks early. If terrain is still missing,
  the pilot redirects into a glide above the ceiling until the path is clear.
* **Adaptive budget**: new tickets per tick shrink between `msptSoft` and `msptHard`, and stop above it.
* **Unloading**: look-ahead tickets expire after 5 s, so chunks behind the flyer are released.

* **No synchronous loads for flyers** (server): vanilla and NeoForge read or load the chunk under a
  moving player in many places (NeoForge's `setPosRaw` "ensure target chunk is loaded", the
  non-spectator player tick, liquid/ladder/statistics checks in the move handler, the location
  advancement scan). Each one generated terrain on the server thread and stalled it for up to 40 s per
  tick in testing. While the server handles a propulsion flyer's movement or tick, chunk lookups on the
  main thread never block: an unloaded chunk reads as empty air (`NonBlockingChunks`).

Server-side movement checks ("moved too quickly", "flying is not enabled", the 85-block swept
re-simulation) are relaxed only for players whose engine is on and who carry a core.

Distant Horizons can draw far terrain while skipping, but it never replaces real chunks for collision.

**Distant Horizons link** (client, optional): with DH installed and the engine on, AeroDrive sets DH's generator
thread count through the DH API - `dhThreadsNearTerrain` (2) below the build limit, so the server's chunk generation
gets the CPU, and `dhThreadsHigh` (6) above it, where the server skips chunks and DH's far terrain is all you see.
Engine off hands DH back the player's own setting (the override is never written to DH's config file). Client config
`dhThreadLink = false` turns it off. Measured on a 10-core / 16-thread CPU, fresh world, same routes:

| DH threads during the flight | Y 188, target Mach 1.4, 25 s | Y 149, Mach 0.8, 20 s | Y 700, Mach 5 server tick |
|---|---|---|---|
| no DH | 5829 blocks | 2828 blocks | - |
| 16 (with a working SeedGen) | 1620 blocks, stalls | 1439 blocks | avg 46.6 ms, max 160 ms |
| linked 2 / 6 | 5245 blocks | 3027 blocks | avg 2.4 ms |

Nothing generates terrain fast enough for Mach 5 over unexplored land (1.7 km/s). The terrain seen in high-speed
flight videos was generated beforehand: pre-generate the far terrain of the area you fly over. In single player use
`/aerodrive pregen <chunk radius>` around where you stand (`/aerodrive pregen status`, `/aerodrive pregen stop`):
DH 3.4.1 does not register its own `/dh pregen` on the integrated server, so AeroDrive starts DH's pregen manager
itself. On a dedicated server use `/dh pregen start minecraft:overworld <x> <z> <chunk radius>`. The result is stored
in the world and draws instantly on every later flight (radius 256 = about 4 km took 6 minutes with SeedGen).
The server relies on the client's flight path and collision checks. Use this version in single-player
or with trusted players. See [the 0.3.0 test report](AUDIT-0.3.0.md) for coverage and limitations.

## Earlier checks on 0.1.0 (Prism instance with Sodium, Iris, Lithium, ModernFix, …)

| Test | Result |
|---|---|
| Mach 1.2 at Y≈195 | 3.8 km in 25 s, governor + 40–99 look-ahead tickets, server avg 6.1 ms/tick |
| Mach 8 (OD) above the build limit | 103.6 km in 40 s, chunk skip 805/812 ticks, server avg 2.3 ms/tick, 117 FPS |
| Mach 2 dive into unloaded terrain | clamped at the build limit until skip ends and terrain streams in |
| Slow descent | landed on terrain at Y=55, collision held |

Known limit: at low altitude the speed is capped by how fast the server can generate terrain
(about Mach 0.3–1.2 on this machine). Hypersonic flight is meant to happen above the build limit.

### Self-test harness

Put a script in `config/aerodrive-autotest.txt` (one step per line: `world <name> [seed]`, `/command`,
`server <command>`, `wait <ticks>`, `wait_ap`, `camera first|third`, `shot <name>`, `roll <deg>`, `quit`).
It runs once when the title screen / world loads and is renamed to `.done`. Set `debugLog = true` in
`aerodrive-common.toml` for server-side scheduler logs.

Run `gradlew.bat flightPathTest` to compare the chunk walker against 25,000 seeded geometric
intersections and boundary cases. The autopilot logs `stalledTicks` and `longestStall` for terrain-limited
motion below 0.05 blocks/tick, excluding the final braking phase. `syncTicks` includes moving under pacing.
`glideTicks` and `minGlideSpeed` track terrain pacing above the ceiling before braking (blocks per tick).

## Build

```powershell
.\build.ps1 build
```

`build.ps1` routes Java through the local proxy (127.0.0.1:7897), which this machine needs for the
NeoForm runtime to reach Mojang. The jar lands in `build/libs/`.

## OD++ (OVERDRIVE++)

At the overdrive top speed (Mach 10) the HUD shows `OD++ READY [R]`; press the overdrive key again. The speed ceiling
then keeps rising by `overdrivePlusRampMachPerSecond` (1.2 Mach/s) for as long as you hold thrust (W, cruise or the
autopilot) - Mach 30 after about 17 s, Mach 50 after about 34 s, with no upper limit unless `overdrivePlusMaxMach`
is set. Press the key again, or coast below Mach 9, to leave it. The low-altitude speed limit still applies below the
build limit.

Engaging OD or OD++ plays one short ignition burst (a real CC0 thruster blast, see `CREDITS.md`).

While it is on, the HUD raises silent alarms: red flashing screen edges, an `OD++` master-warning box with the
current regime (thermal load -> hull temperature -> plasma sheath / comms blackout -> structural limit -> beyond design
envelope) and a compact caution list at the upper left (ceiling, stagnation skin temperature `T(1 + 0.2 M^2)`, hull
stress). The instrument cluster glides down to the bottom centre and shrinks to 60 % so the view stays open, and
glides back when OD++ ends.

**Meteor**: in OD++ hold the overdrive key (R) to charge the core - three seconds to full, shown above the left of
the instruments (CHARGING, then RELEASE). Let go and the ceiling jumps by up to `+20` Mach at once (charge x 20); the
flyer catches up in about half a second and turns into a meteor: a star flare at the nose, light cones and streaks
streaming back (in first person the star rides the flight path ahead and the light opens towards the eye), a rushing
loop and white-blue screen edges. It lasts while the speed holds; ease off the thrust (or get held back) and it ends.
A short tap of R still leaves OD++. The server allows each burst only as much as the time charged since the last one.
In third person the flyer disappears into the light and the chase camera eases back to 2.8x its distance; in first
person there is no meteor to see. Other players see the charge glow and the meteor and hear the burst. Sounds: CC0 recordings (see `CREDITS.md`).

**HDR effects and plume temperature**: the glowing effects (plume, meteor, sparks, shock rings) are drawn into a
half-float buffer, occluded against the scene depth, bloomed (13-tap downsample / tent upsample chain) and tone mapped
(`1 - e^-L`) before being screen-blended onto the world (`HdrFx`). Client config `hdrEffects`; off automatically with a
shader pack. The plume colour and brightness come from a gas temperature model (`PlumeThermo`): stagnation temperature
from throttle / OD / OD++, isentropic expansion to the exit Mach number `Te = T0 / (1 + (γ-1)/2 · Me²)`, shock diamonds
spaced by Prandtl–Pack `L = 1.306 · D · √(Me² − 1)` and reheated by the normal-shock ratio
`T2/T1 = [2γM² − (γ−1)][(γ−1)M² + 2] / ((γ+1)² M²)`, then exponential mixing with the air. Colour = black body at
that temperature (Planck x CIE 1931 → sRGB, `Blackbody`), brightness ∝ T⁴ (Stefan–Boltzmann). `/aerodrive fx` lists
and sets the effect brightness at run time (development).

Above Mach 20 the edges of the view bend and shimmer (post-processing shader `shaders/post/speed_warp.json`: radial
stretch, heat-haze rings, swirl, chromatic fringes, radial smear), from nothing at Mach 20 to full at Mach 50.
Client config `speedWarp = false` turns it off.

## Navigation (Xaero's World Map)

With Xaero's World Map installed, right-click any spot (or a waypoint, if Xaero's Minimap provides them) on the map:
`AeroDrive: Navigate here` sets the target, `AeroDrive: Auto-cruise here` also closes the map and flies there. The
target shows inside a dashed circle around the crosshair (a diamond with the distance when it is in front of you, an
arrow on the rim pointing the way to turn otherwise), as a bug on the heading ring and as a pill with distance and ETA.
Press `N` to start or stop the auto-cruise; any movement key takes over. The cruise climbs above the build limit on
long trips (no speed cap there, overdrive and OVERDRIVE++ as needed), brakes so that it can stop in the distance left,
then descends straight onto the target and hovers above it. Without Xaero: `/aerodrive nav <x> <z> [y]`,
`/aerodrive nav cruise`, `/aerodrive nav clear`.

## Multiplayer safety (server side)

* Movement from flying players other than the singleplayer owner is checked against the speed their state allows
  (tier, overdrive, or the OVERDRIVE++ ramp over server time, +25 %); impossible moves are refused (vanilla puts the
  player back). Long moves below the build limit are re-simulated in 6-block sub-steps with real collision, so a
  modified client cannot fly through walls.
* Pose relays are rate-limited to two per player per server tick.

## Listening test: another player flying past

Nearby listeners hear a continuous twin fan, including during hover. The client updates its 3D position,
pitch and thrust from each remote flight pose, with a 32-block half-gain distance. Rebuild the seamless loop with
`tools/render_remote_drive.py`. At speed it blends into the near and distant jets (see CREDITS.md), a fly-by
recording started early so its peak lands on the predicted closest approach (slow and fast versions), and real sonic
booms, followed by the scream of the jets on a close supersonic pass.

The sample mixes in `docs/audio_preview/` illustrate a close pass. For current in-game timing and distance
attenuation use `/aerodrive wingman <mach> <offset> 1`. The subsonic fly-by sample can trigger within
1,000 blocks and the supersonic pass within 1,200 blocks. The live fan and jet layers fade with distance.
