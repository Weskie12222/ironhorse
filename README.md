# Iron Horse: Village Rail Express (Fabric, Minecraft 26.2)

Build: `./gradlew build` (needs JDK 25). The jar appears in `build/libs/`. Needs Fabric Loader 0.20.1+ and Fabric API 0.161.0+26.2.
Dev client: `./gradlew runClient`.

## What it does
- On a new world, a square steel-track loop (56x56) is built on flat land near spawn, with a station platform and a Station Master villager. A delivery train starts running on it immediately.
- Train = coal locomotive (smoke from the chimney) + cargo car + guard coach. It carries valuables (emeralds, iron, gold, bread, paper, sometimes diamonds) and runs a route lap after lap.
- Craft Train Tracks: iron ingots and sticks, `I_I / ISI / I_I` gives 16. Extend the network anywhere; at a junction the train goes straight first, and a driver can steer with A/D.

## Items
- **Train Track** (iron + sticks, 16 per craft): the rail network. Lay it anywhere, including caves and tunnels.
- **Train Kit** (6 iron ingots, furnace, minecart, chest): right-click a Train Track to place your own train (locomotive + cargo car + coach). It starts with one coal of fuel. Right-click the locomotive holding coal to refuel; sneak + right-click the locomotive toggles autopilot on/off; sneak + right-click the cargo car packs the train back into a kit. Player trains are saved with the world.
- **Station Marker** (3 iron, bell, 3 planks): place it beside a track; your trains stop there for ~10 seconds (bell rings) and then continue. Put them wherever you want a station.

## Finding the train
Type `/ironhorse locate` in chat: it prints the delivery train, its station and your own trains' coordinates (Overworld). Teleport with `/tp @s X Y Z`.

## Playing
- Coal: hold coal, charcoal or a coal block and right-click the locomotive. No fuel = no motion and no smoke. The depot tops the boiler up to about 22% on each station stop.
- Drive: right-click the locomotive with an empty hand. W throttle, S brake, A/D junction branch, Shift to leave. When the cab is empty, autopilot takes over.
- Ride along: right-click the guard coach. Finish the lap and the Station Master pays every rider emeralds + XP (delivery bonus).
- Defend: every few minutes (only when a player is within 160 blocks) pillagers and vindicators ambush the train on the track ahead. Kill them to get emeralds, XP and Hero of the Village. The Train Guard (an iron golem) rides on the coach and fights them.
- Robbed: if raiders stay near the cargo car, they steal it. The thief glows and runs away; kill him to keep the loot. If he escapes, the delivery fails.
- Rob it yourself: sneak + right-click the cargo car to take the cargo. The guard will hunt you for a minute.

## Known limits
- Trains cannot reverse (they stop at the end of the line). Trains only exist in the Overworld and move only while their chunks are loaded (stay within simulation distance). The delivery train resets to the station when the world is reloaded.
- Written against Mojang names for 26.2 without being compiled in the authoring sandbox; see notes in the chat reply.
