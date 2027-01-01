# BotLearn

Open-source Minecraft Fabric training mod. Contributions are welcome through issues and pull requests. See [CONTRIBUTING.md](CONTRIBUTING.md) and the [MIT license](LICENSE).

The included [1.29.5 mod JAR](dist/minecraft-game-bot-1.29.5.jar) can be installed directly.

A sword-duel training mod for **Minecraft Java Edition 1.21.11** using Fabric and Java 21. The default opponent is a server-side NPC player. The bot learns from movement, look and attack actions, and the arena controller handles round resets.

## Install

Install Fabric Loader 0.18.6 or newer, Fabric API for 1.21.11, and `minecraft-game-bot-1.29.5.jar` in your `mods` folder. Remove older Game Bot JARs first. For the NPC arena on a dedicated server, install the mod and Fabric API on the server as well. The client controls below also work with the local policy when BotLearn is unavailable.

When matching versions are installed on both sides, `/gamebot duel <player>`, `/gamebot control` and the nearest-duel key load the active BotLearn policy automatically before starting. The client uses a snapshot of the server's latest learned values and shared settings. Client use does not modify the server's learning or the saved local profiles. Restart GameBot to fetch a newer snapshot. `/gamebot status` shows which policy is in use. If the server lacks sync support, GameBot announces that it is using the local policy. Connected modded clients can request the active policy from the server.

During a distant approach, the bot now turns toward the target before moving forward. Sideways-only movement is excluded during this phase, and remaining at a distant range incurs a small training cost.

Repeated clicks now incur escalating carrot penalties. Uncharged attempts cost 1.5–3.5 carrots, with up to 3 additional carrots for rapid repeats. Confirmed hits no longer refund the click penalty.

Aim assist now uses the current closest hitbox point, while the learner retains motion prediction. Small corrections accumulate on the tenth-degree mouse grid. The assist percentage remains configurable.

Aim training scores progress toward a point near the top of the opponent's hitbox while grounded and near the legs while airborne. The target height transitions gradually. Confirmed hits earn up to one extra carrot for angular precision, tapering to zero at 8 degrees. Remaining still at the point earns no repeated precision reward. Optimal Aim is optional and is not required for scoring. Near alignment, the look action mask limits overshoot and allows the bot to hold its view.

## Recent training improvements

Duels use three-tick discounted returns to credit actions for delayed outcomes. Neural mode uses online action selection with a lagged network for target evaluation. Model files are read and written as streams to reduce checkpoint memory use.

With automatic curriculum enabled, every tenth arena round at the saved-opponent or self-play stage evaluates the current learner against a pinned checkpoint. Neither side learns during that round. The **Skills** tab reports the benchmark win rate and test count. The first saved checkpoint becomes the fixed benchmark, and existing profiles retain their learning files.

## Training upgrades

Open `/botlearn profiles` and use **Settings** to toggle the neural policy and automatic curriculum. The neural policy is optional and defaults off. It trains a small action-value network with a delayed target network and a temporary warm start from existing Q values. Neural mode keeps the old table available without adding new table entries. `/gamebot profiles` also offers the neural toggle for local control. Prioritized replay is used for both policies when replay updates are enabled.

The automatic curriculum starts with a stationary opponent, moves to a predictable moving opponent, then uses saved opponents and full self-play. Promotion requires at least 12 rounds and a 65% win rate in the current window. Earlier stages can be revisited after sustained losses. Saved opponents are frozen during matches. The four most recent checkpoints are available for selection, and older checkpoint files remain on disk in the profile's `checkpoints` folder.

The **Skills** tab reports aim accuracy, time at useful range and charged hits per swing. Choose an aim, movement or timing practice mode and apply it for focused drills. Choose **Full duel** to resume normal curriculum progression. The displayed scores cover the profile's training rounds. Refresh the tab to fetch the latest totals.

Both client and NPC learners use short-term opponent motion estimates to adjust their aim target. NPC self-play includes hit and damage rewards, match outcomes and a small penalty for missed swings. Existing profiles remain available. Neural weights are stored beside each profile's Q table in a `.nn` file, and curriculum state is stored in `curriculum.properties`.

## Learning profiles

Run `/botlearn profiles` as an operator to open the NPC and self-play profile manager. For client-controlled gameplay, use `/gamebot profiles` for a separate local profile manager. Both require the mod on the relevant side.

To copy a trained server profile into GameBot, install the same mod version on both sides, join as an operator, and open `/botlearn profiles`. Click **Import** beside the desired profile. The client receives a snapshot of the Q table, neural weights when present, and shared settings. It selects the new `server-…` profile automatically. Existing client profiles remain intact, and later server training requires another import. Server history, curriculum and arena statistics stay on the server. Transfers support profiles up to 64 MiB uncompressed.

Create a named profile to start with an empty learner and a separate history. Select `default` to return to the existing learning, or select any other saved profile. Switching saves the current model first and affects all NPC arenas on the server. Profile settings include learning, replay, exploration, aim assist and smoothing. The server GUI also includes round delay and timeout. Click a slider to set it, then **Apply**. Arena win totals remain attached to their world.

Server profiles live under `config/botlearn/profiles/`, with the original model and history retained for `default`. Client profiles live under `config/botlearn/client/`, and the default client model remains at `config/gamebot-q.tsv`. Each installation remembers its active profile across worlds and restarts.

## Combined controls

Control smoothing defaults to 35%. Use `/botlearn learn smooth <0-100>` for NPCs and self-play, or `/gamebot learn smooth <0-100>` for local control. Zero disables smoothing. Higher values limit changes in look speed, debounce movement reversals and sprint/jump transitions, and space out attack requests. Inputs remain discrete and Minecraft handles movement physics. Attack requests are never queued after the learner releases them. Decisions still run every tick.

The duel learner makes two choices per game tick, one for look and one for movement and attacks. Both apply together, giving up to 40 choices per second at normal tick speed. Minecraft physics still runs at 20 ticks per second. Angles use a 0.1-degree grid. Existing Q tables load and seed the new policies at reduced weight. The new policies need further training. The decision display updates less often than the learner to reduce network and rendering load.

Holding a good distance or keeping the crosshair on target earns no recurring reward. Confirmed hits, damage, charged hits, critical hits and combos earn carrots. Closing distance outside the attack band provides limited progress shaping, while staying too close or lingering in range is penalized. Leaving after a hit can earn a small one-time reward.

Enable cheats in your world or use an operator account on a dedicated server. NPC mode requires only your own Minecraft account.

## Automatic bot versus bot training

Stand in an open area with PvP enabled and run `/botlearn create 1v1`. This builds a 13 × 13 stone platform with glass walls about seven blocks above you, spawns two diamond-equipped bots, and starts repeating fights. Run the command again for another arena. The mod searches nearby clear space and refuses to build where blocks already occupy the platform volume. Move to a more open area if it cannot find space.

Use `/botlearn create 1v1 10` to queue ten arenas around your current position. Creation is spread across ticks. The command accepts 1–32 arenas, subject to available running slots and clear space. `/botlearn selfplay cancel` cancels pending creations. Stopping all self-play also cancels the queue. Pending creations are not saved across restarts.

| Command | Behavior |
| --- | --- |
| `/botlearn selfplay list` | Show arena IDs, locations, running state and totals. |
| `/botlearn selfplay stats <id>` | Show wins, draws and accumulated carrots for one arena. |
| `/botlearn selfplay tp <id>` | Teleport to the top of the arena wall to watch. |
| `/botlearn selfplay stop <id>` or `stop all` | Stop selected arenas and remove their bots. |
| `/botlearn selfplay start <id>` or `start all` | Resume stopped arenas. |
| `/botlearn selfplay remove <id>` | Delete the arena registration and bots. The platform remains in the world. |
| `/botlearn stop` | Stop the human duel and all self-play arenas. |

Each round broadcasts both bots' net **carrots** in chat and logs the result to the server console. Carrots are the sum of the learning rewards and penalties during that round, including a +5 win or −5 loss bonus. Timeouts give no win bonus. Carrots can be negative and are separate from Q values. Both bots and all arenas update the same saved NPC policy when learning is on.

Press **O** in the world or run `/gamebot stats` to open the statistics screen. It requests the latest server statistics and explains when no self-play arenas are running or the server lacks the matching channel. Scroll to see every arena, including stopped ones. It shows wins, draws, total and last-round carrots, current and best combos, and coordinates. The key can be rebound in Controls. Install the same mod version on the client and server for the screen.

The **Progress** tab graphs combined self-play carrots, choices, or aim accuracy over 1 hour, 8 hours, 24 hours, or 7 days. Carrots and choices are cumulative within the selected range. Aim accuracy is the fraction of visible-target samples with the crosshair on the target. The Aim summary also shows mean angular error. Hover over the chart to inspect a point. The **Arenas** tab shows individual results. History is shared across worlds and saved in `config/botlearn/training-history.tsv`. Minute buckets are retained for seven days. Existing older results cannot be reconstructed into a time series.

During exploration, 35% of eligible exploratory choices sample legal look actions that turn toward the observed target. The learner still chooses the action, and ordinary exploration remains available. Aim improvement and keeping the crosshair on the target now earn stronger rewards. Existing policy values remain in use.

The **Leaders** tab ranks bots from registered arenas by win rate after five completed rounds. Draws count as rounds. Ties use wins, then total carrots, then name. Bots with fewer rounds appear as provisional. The podium and scrollable list include stopped arenas. All bots share the same learned policy, so rankings describe match results for each arena position.

Self-play bots default to `larrythegreate1`, `larrythegreate2`, and so on. Removing an arena frees its numbers for reuse. Minecraft limits profile names to 16 characters, so the prefix is shortened when the numeric suffix exceeds two digits. New human-duel NPCs default to `larrythegreate0`; existing configured names stay unchanged.

A combo is consecutive confirmed hits on the same opponent without a reply, with no more than 20 ticks between hits. The second hit adds 1 carrot, the third adds 2, and the bonus caps at 4 per hit. Receiving successive hits costs 0.5, 1.5, 2.5 carrots and so on, capped at 5 per hit, in addition to the health-loss penalty. A return hit or a gap longer than 20 ticks breaks the streak. Combo state is included in the NPC learner's observations. The new state keys start fresh while older Q values remain saved.

The existing `/botlearn delay <seconds>`, `timeout <seconds>`, `learn on/off`, `learn replay`, `learn explore` and `learn aimassist` settings also apply to self-play. Self-play repeats independently of the human duel's `auto` setting. Arena definitions and totals are saved in `gamebot-selfplay.properties` in the world folder. Running arenas resume on a normal server restart. The shared policy is saved in `config/botlearn/npc-q.tsv`.

For overnight training, keep the world/server ticking. Single-player can pause when a menu is open or the window loses focus. On a dedicated server, ensure it remains ticking when empty. Active arenas force-load their chunks and release their own chunk tickets when stopped. Up to 32 arenas can run at once. Start with a few and watch server TPS before adding more. Every fight produces a chat message.

## Control your current player locally

These commands run in your Minecraft client and work without BotLearn on the server. They use your current player's normal movement, look and attack inputs. The client stores its learning in `config/gamebot-q.tsv`. Multiplayer servers still receive normal gameplay traffic and determine the actual game state. Local control sends no BotLearn decision or control messages.

| Command | Behavior |
| --- | --- |
| `/gamebot control <player>` or `/gamebot duel <player>` | Train sword duels against a visible player or NPC. |
| `/gamebot control` | Control the current player against nearby hostile mobs. |
| `/gamebot follow <player>` | Follow a visible player. |
| `/gamebot go <x> <z>` | Move toward coordinates. Noncombat practice rewards actual sprint progress toward the goal. |
| `/gamebot learn on` / `off` | Enable learning or use the saved policy. Stops the current mode. |
| `/gamebot learn replay <0-16>` | Set extra replay updates per decision. |
| `/gamebot learn aimassist <0-100>` | Set the strength of the optional aim correction. |
| `/gamebot learn explore <0-100>` or `auto` | Set a fixed exploration percentage or restore decay. |
| `/gamebot hud on` / `off` or `/gamebot decisions` | Set or toggle the local decision HUD. It defaults to on for local control. |
| `/gamebot status` | Show local learning statistics. |
| `/gamebot stop` or **F8** | Release the controls. |

Press **K** in the world to start local duel control against the nearest player, bot or NPC within 64 blocks. Visible targets are preferred at equal distance. Rebind it under Game Bot controls. Custom mouse sensitivity settings use the closest whole-count rotation step and are not snapped to the tenth-degree grid; the default sensitivity keeps the exact tenth-degree grid.

Start with smooth camera disabled. Starting yaw and pitch are rounded to tenths of a degree. Default mouse sensitivity works with the tenth-degree input steps. The server-side `/botlearn start` NPC arena is a separate feature and requires the mod in the world or on the server.

## Set up a duel

For a quick duel, stand in an open area and run `/botlearn start`. The mod uses your current position for your spawn and searches nearby for a safe bot spawn if none are saved. It creates the NPC automatically. Run `/botlearn dissions` to toggle the decision HUD.

To choose the positions yourself, run these commands as the human player.

1. `/botlearn bot name BotLearn`
2. `/botlearn player name YourName`
3. Stand at the bot's starting position, facing the desired direction. Run `/botlearn bot botspawnposition`.
4. Stand at your own starting position, facing the bot. Run `/botlearn player playerspawnposition`.
5. Run `/botlearn dissions` to toggle the top-right decision HUD.
6. Run `/botlearn start`.

The start command replaces both participants' inventories with a diamond sword and full diamond armor, heals them, and teleports them to their saved spawns. A lethal hit ends the round without a death screen. After the delay, both participants receive fresh kits and return to their spawns. Learning continues across rounds. `/botlearn spawn` creates the NPC without starting a duel, and `/botlearn despawn` removes it.

NPC movement uses Minecraft's player movement and collision code. A mixin preserves the velocity calculated by vanilla knockback for the server-owned NPC, which has no client to receive the usual velocity packet. Local player control continues to use normal input and vanilla physics.

If an older world has a saved player name, update it with `/botlearn player name YourName`. `/botlearn mode npc` confirms NPC mode. Player control is available through the local `/gamebot` commands.

**Inventory warning**  Starting, resetting, or applying a kit clears both participants' existing inventories. Use dedicated accounts or empty their inventories first.

## Commands

| Command | Behavior |
| --- | --- |
| `/botlearn help` | List commands in chat. |
| `/botlearn status` | Show names, spawn setup, learning, and round settings. |
| `/botlearn bot name <name>` | Set the bot's name. |
| `/botlearn mode npc` | Confirm the NPC arena mode. |
| `/botlearn spawn` / `despawn` | Create or remove the NPC. |
| `/botlearn player name <name>` | Set the human account. |
| `/botlearn bot botspawnposition` | Save your current position and facing as the bot spawn. |
| `/botlearn player playerspawnposition` | Save your current position and facing as the player spawn. |
| `/botlearn swapspawns` | Swap the two saved spawn points. |
| `/botlearn start` | Reset both participants and start training. |
| `/botlearn stop` | Stop the duel and cancel a pending reset. |
| `/botlearn reset` | Reset both participants and leave the duel stopped. |
| `/botlearn next` | Reset immediately and continue if the duel was active. |
| `/botlearn kit apply` | Stop the duel and replace both inventories with diamond kits. |
| `/botlearn delay <0-30>` | Set the seconds between a round ending and reset. |
| `/botlearn timeout <0-1800>` | Set the round duration in seconds. Zero disables timeouts. |
| `/botlearn auto on` / `off` | Continue automatically after each reset, or stop after it. |
| `/botlearn learn on` / `off` | Enable or freeze Q-learning. |
| `/botlearn learn replay <0-16>` | Set extra replay updates per decision. |
| `/botlearn learn aimassist <0-100>` | Set the strength of the optional aim correction. |
| `/botlearn learn explore <0-100>` or `auto` | Set a fixed exploration percentage or restore decay. |
| `/botlearn dissions` | Toggle your decision HUD. `decisions` is an alias. |
| `/botlearn hud on` / `off` | Set your HUD visibility. |
| `/botlearn rounds` | Show completed rounds and bot wins. |

The Decisions HUD shows the selected action, reward history, exploration rate, and a compact network diagram when neural mode is enabled. Press **F9** or run `/gamebot decisions view` for the expanded inspector. Switch between Body and Look to inspect each decision. Hover over a node to see its value. Green and pink links indicate positive and negative contributions, with stronger links drawn brighter. The diagram shows a selected slice of the 64-input, 24-hidden-unit network and four candidate outputs. Output values in the network are raw network predictions, before any temporary tabular prior.

Enable **Neural** in the profile Settings tab to see network activations. Tabular decisions show action values instead. For a server NPC, enable the HUD with `/botlearn hud on` and install the matching mod on both sides. Local player control pauses while a menu is open, so the inspector shows its last snapshot until you close it. Server NPC snapshots can continue updating while the inspector is open. Use `/botlearn stop` to stop the NPC arena.

## Optional terrain reset

For a fixed arena, select two opposite block corners in the same dimension with `/botlearn arena pos1` and `/botlearn arena pos2` while standing at each corner. Run `/botlearn arena save` to capture the region. The maximum size is 32,768 blocks.

The saved region is restored on each reset, including block-entity data. Dropped items and projectiles inside the region are removed. This can overwrite blocks and container contents. Use `/botlearn arena off` to disable terrain restoration and `/botlearn arena on` to re-enable it. Other entities, weather, and world time are not reset.

Arena settings and the optional snapshot stay in the world folder. NPC learning is shared across worlds in `config/botlearn/npc-q.tsv` in the Minecraft instance or server folder. Training history is stored in `config/botlearn/training-history.tsv`. Local player control uses the separate, instance-wide `config/gamebot-q.tsv`.

On first use, BotLearn imports older `gamebot-npc-q.tsv` and `gamebot-training-history.tsv` files from the instance's `saves` folders, or from the current dedicated world. Original files remain in place. Overlapping Q-values are combined using the old models' decision counts as weights, and pre-merge global models are backed up in `config/botlearn`. Imported world paths are recorded to avoid importing them twice. To reset global learning, stop Minecraft or the server and back up the `config/botlearn` folder before removing it. Old world files will be imported again if left in place.

## Learning

For more NPC training time, use `/botlearn learn on`, `/botlearn auto on`, and `/botlearn delay 0`. Keep engaging the bot and vary your movement. `/botlearn timeout 60` resets stalled rounds after 60 seconds. Starting and resetting rounds clears inventories as described above.

The learner makes a decision every four game ticks, about five per second at 20 TPS. After 32 transitions it also samples recent experience for four extra Q updates per decision by default. Try `/botlearn learn replay 8` for more updates, or `4` for the default. Replay uses up to 12,000 recent transitions per mode in memory and starts fresh after restart. Extra updates cost CPU and do not create new game experience.

Exploration defaults to an automatic decay. `/botlearn learn explore 30` keeps exploration at 30%, and `/botlearn learn explore auto` restores decay. Local player controls have matching `/gamebot learn replay` and `/gamebot learn explore` commands. Settings are saved separately for the world and client. High replay or exploration can make a learned policy less stable, so compare results with `/botlearn status` or `/gamebot status`.

In duel mode the bot chooses movement, jump, sprint, look, and attack actions. Bot yaw and pitch stay on tenths of a degree. The controller finds groups of mouse counts that produce tenth-degree turns at the current sensitivity, correcting tiny floating-point errors. Arena resets round the bot's starting rotation to tenths. Use the default mouse sensitivity (100%) and disable smooth camera if the bot reports an incompatible setting. Manual modes round the starting rotation automatically.

The bot receives rewards for approaching and damaging its target and winning rounds, and penalties for damage and losing. The policy begins with random exploration and saves its progress.

Confirmed sword hits also earn up to 6 extra reward points. A hit from 2.90–3.05 blocks away earns 2, a hit at 99% or higher attack charge earns 2, and satisfying both earns another 2. Distance is measured from the attacker's eyes to the raycast hit point. Misses earn no bonus. Confirmation uses the observed target health change, so network delay or damage from another source can affect attribution.

Critical-hit-like sword attacks earn 4 more points when the bot is falling, airborne, not sprinting, and charged above 90%, with the usual climbing, water, blindness and riding restrictions. This is an estimate of a critical hit.

Confirmed hits made while sprinting at 99% or higher attack charge earn 3 more points for the maximum-knockback sprint attack. This applies to both local player control and server-side NPCs.

The spacing reward penalizes distances below 2.5 blocks and time spent in the 2.5–3.05 block band beyond eight ticks. After a confirmed hit, leaving the band earns 0.4. Returning to the band after charging earns 0.75. Returning early during recharge costs 0.4. The learner observes charge, airborne state, spacing and the current phase of this cycle.

Duel pursuit now limits exploration to forward movement when the opponent is far away, turning toward a visible opponent, and stationary turning when the opponent is out of sight. The bot can retreat briefly after a hit or when too close. It receives a penalty for losing sight or staying far away. Duel learning uses new state keys, so previous duel values are retained in the file but are not used for these decisions.

The learner now chooses its own yaw and pitch actions, including small turns without attacking. Reducing angular error earns a reward after subtracting the estimated contribution of assistance. The bot also observes whether its crosshair ray intersects the visible player. Aiming earns 0.08 per decision, and attacks are allowed when the ray is on the target. The HUD shows `Aim: yes/no`.

Optional assistance adds a small correction to the learner's chosen turn. It defaults to 10% of angular error, capped at roughly 3 degrees per axis per decision at the default 10% setting. Use `/botlearn learn aimassist 0` or `/gamebot learn aimassist 0` to disable it completely. The new duel state keys start a fresh set of duel values. Older Q values remain in the saved file.

The learner uses coarse observations of visible targets. Training can take many rounds, and the bot can get stuck. The default round timeout is 120 seconds and the reset delay is 3 seconds.

## Build

Run `./gradlew.bat build` on Windows with Java 21. The installable JAR is in `build/libs/`. The `-sources.jar` is for development. The build runs tests for Q-learning, persistence, and mouse-count quantization.
