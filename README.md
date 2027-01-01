# EloadoaCore

Eloadoa's shared network profiles, friends, parties, and read-only integration API. Version **0.2.0** is designed for the existing Velocity 4.4.1 proxy and Paper 1.21.11 Eloadoa backend.

## Download

[Velocity JAR](dist/EloadoaCore-Velocity-0.2.0.jar) • [Paper JAR](dist/EloadoaCore-Paper-0.2.0.jar)

Two different JARs implement one system; install each on the correct server. No external database is needed. Maintenance waiting requires Velocity 0.1.5 and Paper 0.1.4 or newer; matching builds are provided. Profile, social, market and Discord bridge protocols and persistence are unchanged.

| Server | File | Runtime |
| --- | --- | --- |
| Velocity proxy | EloadoaCore-Velocity-0.2.0.jar | Velocity 4.4.1, Java 25 |
| Eloadoa SMP (same backend as hub) | EloadoaCore-Paper-0.2.0.jar | Paper 1.21.11, Java 21 |
| Seven Crowns | Nothing for now | Not enabled |

## Party protection and faster saving (0.2.0)

**Update order: Paper first, then Velocity.** Party protection needs 0.2.0 on both. With 0.1.8 on either side, party members can hurt each other as before and everything else works.

- **`/party friendlyfire off`** (the default): party members are protected from each other.
- **`/party friendlyfire on`**: friendly fire is allowed, so party members can hurt each other.

Only the leader can change it. Details are under [Party friendly fire](#party-friendly-fire). Profile activity is now saved every five seconds and on a normal stop; see [Data, maintenance and rollback](#data-maintenance-and-rollback).

## Moderation and startup safety (0.1.8)

**Update order: Paper first, then Velocity.** Every backend in `enabled-servers` needs Paper 0.1.8 and EssentialsX for party chat.

| Paper | Velocity | Party chat | Everything else |
| --- | --- | --- | --- |
| 0.1.7 | 0.1.7 | Works, ignores mutes | Works |
| 0.1.8 | 0.1.7 | Works, ignores mutes | Works |
| 0.1.7 | 0.1.8 | Refused for everyone | Works |
| 0.1.8 | 0.1.8 | Works, respects mutes | Works |

- **Mutes in party chat.** `/pchat`, `/partychat` and `/party chat` wait for the sender's own Paper server to confirm that EssentialsX has not muted them. The text stays on the proxy. If there is no valid answer within two seconds, or EssentialsX is missing, the message is refused and the player is told.
- **Malformed `config.yml`.** Paper Core leaves the file unchanged, logs the problem and starts in safe mode: joins are closed except for maintenance bypass, and profiles, market, sleep and restarts are off. `/maintenance off` is refused. Fix the file, restart, then run `/maintenance off`; Core never reopens by itself after safe mode. A pending restart handoff is discarded.
- **Startup.** The maintenance lock starts before optional features, so a failing feature cannot open a locked server.
- **Restart time.** `restart.time: 18:00` works with or without quotes. The chosen time is logged.
- **Duplicate login.** A refused second login no longer removes the online player from their party.
- Profiles, maintenance state and restart files keep their format, so rolling back to 0.1.7 is possible.

## Graceful restart (Paper 0.1.7)

For configuration or plugin updates, install the new Paper JAR on Eloadoa SMP only. Keep the current Velocity, bot and bridge. The default is **panel-assisted**, so it works even if your Nexus server does not expose a startup command.

```yaml
restart:
  enabled: true
  mode: panel
  automatic: false
  timezone: America/New_York
  time: '06:00'
  countdown-seconds: 300
```

| Command | Function |
| --- | --- |
| `/smprestart 30s` | Request a restart with a 30-second countdown (30s to 24h) |
| `/smprestart 5m` | Request a restart with five minutes of warning |
| `/smprestart cancel` | Cancel this restart, preserving the previous lock |
| `/smprestart status` | Show current countdown, admissions and restart mode |
| `/smprestart next` | Show next daily restart if configured |

Only trusted staff with `eloadoa.core.maintenance.admin` can schedule a restart. A restart preserves the original maintenance lock: if normal admissions were open, a verified handoff restores them after Paper's startup event; if they were previously locked, staff must manually reopen. It does not alter whitelist or other plugins' authentication.

### Nexus panel-assisted mode (default)

1. Back up and finish/pause Chunky or other active jobs. Use `/smprestart 30s` (or a longer duration with players online). The same announcements, boss bar, final countdown, explicit saves and maintenance kick are used.
2. Wait for Paper to shut down completely. If Nexus did not already start the server, make any safe offline configuration/JAR edits and click **Start**, not Restart while a countdown is pending. Do not press Stop during the countdown.
3. On startup a single-use restart handoff from Core's normal shutdown hook is consumed. If it is fresh (within 15 minutes), valid, and prior admissions were open, Core restores open admission at Paper's startup event. Waiting approved players return through the existing Velocity checks; the existing Discord maintenance notice closes on the next fresh open snapshot. Its wording still says shutdown/maintenance; no bot or bridge changes are needed.

> **Limitation: panel mode cannot verify the process exit code.** Core writes the handoff while it is shutting down and cannot see what happens afterwards. If Java crashes or is killed after that point, the next Start within 15 minutes can still reopen admissions. Wait for a normal stop in the Nexus console, and if it was not clean, let 15 minutes pass before clicking Start; Core then stays locked until `/maintenance off`. Wrapper mode checks for exit code zero.

Panel mode cannot start the process itself. If the server is crashed, forcibly killed, stopped before the countdown finishes, or the handoff is missing, stale or invalid, do not assume admission is ready. Check logs and `/maintenance status`, then run `/maintenance off` when ready. Do not edit handoff or lock files manually. A normal `/shutdown` never creates a restart handoff and keeps the maintenance lock.

### Optional automatic wrapper (only with access to the Nexus startup/egg command)

Upload [eloadoa-restart.sh](integrations/eloadoa-restart.sh) into the SMP server's working directory. Use Bash on Linux with `flock`, preserving the actual existing Java executable and arguments. For example, if the current command is `java -Xms1G -Xmx6G -jar paper.jar nogui`, the new startup command is:

```bash
bash eloadoa-restart.sh java -Xms1G -Xmx6G -jar paper.jar nogui
```

The example is not your server's exact startup command; do not change existing memory flags, paths or panel placeholders. Configure `restart.mode: wrapper`, then start using that wrapper. If the wrapper token is unavailable, the restart command refuses to schedule. The script invokes the same fixed server command each time, forwards console input, holds a single-process lock, and relaunches only after a matching per-launch request and zero exit code. It consumes/moves the request before relaunching. It does not auto-retry a crash, normal stop, stale request or panel termination signal. Nexus may still have independent supervisor behavior; verify its panel/console handling with an empty server before enabling automatic restarts.

Optionally enable `restart.automatic: true` in wrapper mode. Daily restarts use the configured IANA timezone and local target time, with a 30 to 3600 second warning (default 300). A missed warning window, boot inside the window, or active maintenance/countdown skips that day's occurrence; it does not catch up. Daily scheduling is off by default and refuses to run in panel mode.

Verification: test cancel, a prior maintenance lock, panel Start after successful scheduled stop, stale/missing marker and a normal `/shutdown`. For wrapper mode, test clean restart, plain stop, failed process exit, and panel Stop separately. Test approved players and unlisted players, Discord and waiting on the actual Nexus server. Run `bash integrations/test-restart-wrapper.sh` locally to exercise the wrapper with fake child processes.

## Eloadoa Sleep (Paper 0.1.6)
Update **only the SMP Paper JAR** for this feature. Velocity 0.1.5 and the existing EloadoaBridge/Discord bot remain compatible. In `plugins/EloadoaCore/config.yml` add or edit:

```yaml
sleep:
  enabled: true
  worlds: [world]
  percentage: 51
  exclude-afk: true
  countdown-seconds: 5
  action-bar: true
```

- Configured normal-world names only; hub, Nether, End, verification and Seven Crowns are excluded by the default configuration.
- The quorum rounds up (51% of 10 active players requires six). Spectators, dead players and EssentialsX-confirmed AFK players do not count, including AFK players in beds. If AFK data cannot be read, include the player rather than silently reducing the quorum.
- Progress and countdown appear in the action bar only while a bed is occupied. `/sleepstatus` (alias `/esleep`) reports counts; no permission to change time is granted.
- The quorum must persist through the countdown and enough voters must be deeply asleep. A loss of quorum resets the countdown. Only a valid native NIGHT_SKIP may advance time; ordinary staff time commands are unaffected, and the daylight-cycle gamerule is respected.
- The plugin owns the selected world's sleeping-percentage rule while enabled: configured percentage when idle, 101 while a vote is pending, and a briefly adjusted native quorum only when ready. It restores the configured percentage during normal disable, world unload and on startup. If the plugin is removed after a hard crash, manually restore the sleeping percentage with `/minecraft:gamerule minecraft:players_sleeping_percentage 51`. Do not run another sleep/night skip plugin in the same world.
- Test solo, multiple players, AFK via EssentialsX, wake-up during countdown, hub isolation and a restart before relying on it in beta.

## Maintenance waiting lobby (0.1.5)

Install Core 0.1.5 on **Velocity**. The SMP can retain Paper Core 0.1.4 or upgrade to 0.1.5. Do not install Core on the verification server or Seven Crowns. Existing EloadoaBridge 0.5.0 and Discord bot 2.10.0 still support displaced-player waiting; fresh-arrival waiting additionally requires EloadoaBridge 0.6.0 on both SMP and verify and Discord bot 2.11.0. Keep the SMP whitelist enabled, the backend ports private and modern authenticated Velocity forwarding configured. Back up and finish/pause Chunky before restarting.

The proxy uses the existing Velocity fallback behavior: it does not change any kick result or route. After an established SMP player is kicked by Core's exact maintenance reason, the proxy enrolls that live player session only if it reaches the configured verification lobby. An ordinary disconnect, ban, whitelist/login denial, direct verification join or manual lobby visit is not by itself an automatic-return ticket. The normal Velocity target connection and all Paper admission checks still apply. No permissions or whitelist entries are granted.

Fresh arrivals: when an authenticated player first lands on verify, the verification bridge checks the player's UUID against the bot's last-known SMP whitelist snapshot. This includes UUIDs added manually by staff, not only Discord-linked applications. A private fresh SMP ping must additionally show LOCKED or UNREACHABLE. OPEN or an unknown readiness marker never enrolls a fresh arrival. Cache membership is not proof of current approval and is not a grant. It expires after 24 hours, and is unavailable before the first signed snapshot, with a disabled whitelist, or after an invalid snapshot. The live SMP still performs normal whitelist, bans and admission checks on return. Existing displaced-player waiting does not depend on the bot. Fresh arrival lookup is also available through /smpwait join while in verify. No new port or secret is required; both existing bridge credentials and exact source IPs must remain configured. See the bot's README for cache configuration and privacy.

Existing Core proxy config files get defaults without needing edits. To customize, see plugins/eloadoacore/config.properties:

```properties
maintenance-wait.enabled=true
maintenance-wait.smp=eloadoa
maintenance-wait.lobby=verify
```

Use exact registered server names. Waiting activates only when both distinct registered servers exist and the SMP is in Core's enabled-server list. It does not move anyone into Seven Crowns. Keep the existing fallback from Eloadoa to verify in Velocity's try configuration; no new route is added by Core.

On SMP Paper, keep enable-status=true in server.properties and maintenance.advertise-wait-state: true in the existing Core config (default). The private backend ping's version name has a narrow read-only readiness suffix, while the protocol number and MOTD are unchanged. Keep Velocity version ping passthrough disabled so that internal marker is not shown in the public server list. The marker is advertised as OPEN only after Paper's server-load event, while the maintenance lock is off and shutdown is not in progress. It carries no personal information and is not an authentication credential. Old/missing markers, failed pings and locked state do not trigger a transfer. No new network port, secret or HTTP service is used.

While displaced players stay connected to verify, a boss bar and chat show the SMP's state. The existing verification welcome/menu may still appear; players can close it. The proxy pings the private SMP once every 10 seconds while there are waiting sessions, with a five-second timeout. After the first OPEN response it announces readiness; a second successful OPEN response at least 10 seconds later is needed. Transfers are bounded to four per check and four in flight, so busy lobbies may take longer. Each displacement receives at most one automatic connection attempt. If it is denied or fails, use /server eloadoa manually or contact staff; no automatic retry loop.

- /smpwait join: Check last-confirmed membership and SMP outage/readiness while in verify.
- /smpwait status: Check your waiting state.
- /smpwait cancel: Opt out of automatic transfer before it starts.
- /server eloadoa: Existing manual transfer, subject to all normal checks.
- eloadoa.core.maintenance.return: Optional proxy permission; an explicit false denies auto-return. An explicit denial of velocity.command.server also denies auto-return.
- If another plugin owns /smpwait, the fallback name is /ecsmpwait.

Tickets are tied to the current proxy session, not stored in a player profile. They expire if the player leaves verify, disconnects, is denied transfer permission, the proxy restarts, the fallback does not complete within 30 seconds, or the player waits 24 hours. No persistent access credential is created. Start Paper and run maintenance off only when ready. Players who left the proxy can use the existing Discord reopening announcement and join normally.

### Live acceptance checks

1. Confirm both Core builds loaded and Velocity logs Eloadoa maintenance waiting enabled: eloadoa -> verify.
2. Test with an approved non-OP Java player and an approved Bedrock player. Schedule a short maintenance shutdown only on a backed-up server, then observe their actual fallback. Check the waiting boss bar and /smpwait status. After a current whitelist snapshot is received, disconnect and join with an approved account while the SMP is stopped. Confirm fresh-arrival waiting. Check that an unlisted account is not enrolled, and an intentionally visiting account on a healthy SMP is not auto-transferred.
3. Start Paper but **do not reopen**. Wait at least two probes; no player should return while the lock is active. Check the Discord board separately.
4. Run maintenance off. Test the ready title, fresh confirmation, normal automatic transfer, and boss-bar removal. Verify an initially opted-out player stays in verify and can transfer manually if permitted.
5. Re-lock between probes; the countdown must reset. Revoke a test account's whitelist access during maintenance and confirm the normal return is rejected, without retries; restore that account only if authorized. Verify ordinary moderation kicks do not enroll users.
6. With Paper disabled or old Core, confirm no automatic transfer. Verify normal /profile, /market, Discord status and whitelist still work after the upgrade.

## Scheduled maintenance (0.1.3)

For the original maintenance controls only, Paper Core 0.1.3 works with older Velocity Core 0.1.1/0.1.2. For maintenance waiting, install Velocity 0.1.5 and Paper 0.1.4 or newer. Do not install this on the verification backend or Seven Crowns. Finish or explicitly pause Chunky, and back up before the first real shutdown.

| Command | Function |
| --- | --- |
| `/shutdown 5m` | Schedule a shutdown (30s to 24h), pause new regular-player joins |
| `/shutdown cancel` | Cancel the countdown and restore the previous admission lock |
| `/shutdown status` | Show remaining time and admission mode |
| `/maintenance on` | Pause new regular-player joins, keeping current players connected |
| `/maintenance off` | Resume normal admission checks |
| `/maintenance status` | Check current maintenance state |

Use `eloadoacore:shutdown` or `eloadoacore:maintenance` if another plugin owns the unqualified command. Both commands are OP-only by default; grant `eloadoa.core.maintenance.admin` only to trusted administrators. Grant `eloadoa.core.maintenance.bypass` to staff allowed to enter during maintenance. Neither permission bypasses the Bukkit whitelist, bans, proxy authentication, or other plugins' denials. A countdown locks admissions immediately, without kicking existing players; cancellation restores the previous lock. The lock is persisted in `plugins/EloadoaCore/maintenance-state.txt`, and stays locked after a real shutdown or an interrupted countdown. Restarting never resumes a countdown. Run `maintenance off` after restarting and checking readiness. Back up this file with the server.

Countdowns use monotonic time, show a boss bar and threshold announcements, and show final-second title/sound warnings. The server saves players/worlds before requesting normal shutdown and sending a maintenance disconnect message. If saving throws, it stays up and locked; investigate logs. The panel may independently restart a stopped server depending on its service policy. Check the Nexus state. Direct panel Stop and vanilla /stop do **not** initiate our countdown. Existing Velocity fallback handling is unchanged: no route or access to Seven Crowns or verification is granted. The disconnect text may be wrapped/replaced by Velocity or Geyser.

Optional Discord integration uses bot 2.10.0 and SMP EloadoaBridge 0.5.0 on the existing signed private snapshot connection. No new secret or port is required. Publish a maintenance announcement in the configured announcement channel and update the same existing server-status card. Status distinguishes planned maintenance from reachability and stale backend data. Normal server operation does not depend on Discord delivery.

Test with an approved non-OP account, an authorized staff account, and Java/Bedrock: maintain on/off, denied new joins, continued existing sessions, a scheduled shutdown then cancel, visible countdown and no duplicate notices. Verify whitelist denials still work. Then test a real shutdown on a backed-up server; restart, confirm the lock persists, reopen and verify the Discord status. Do not run a real countdown during Chunky or a live event without coordinating.

## Market directory (0.1.2)

Paper-only feature. Replace the old Paper JAR after maintenance/pregeneration completes; preserve the configuration and existing data. No proxy change is required if Velocity already runs 0.1.1. For fresh installs the matching 0.1.2 proxy build is also provided.

- `/market` and `/sellprices` open the same read-only directory; the profile includes a Market shortcut. Price entries use the real Minecraft materials and include base unit and full-stack prices, including zero-value entries (EssentialsX allows selling these for no money). Unpriced materials are absent.
- The directory uses EssentialsX 2.22.1's loaded `Worth.getPrice(IEssentials, ItemStack)` and settings methods, not estimates or another price list. Prices are shared across viewers with a 15-second minimum interval between scans; scans use bounded main-thread batches. Refresh/page navigation requests the latest eligible snapshot. The menu reports unavailable on failure, rather than showing stale or invented prices. An open page is a snapshot, not a live transaction quote.
- Normal item prices are displayed before any player-specific EssentialsX sell multipliers. EssentialsX controls actual sales, named items, stack rules, currency, permissions, and payouts. Use `/worth hand` for the held item and `/sell hand` when permitted. Core never executes a sell, pays money or transfers items.
- The hub is view-only. Selling guidance checks the configured survival worlds, survival mode and existing Essentials selling permissions. QuickShop instructions only describe player-operated shops. The Auction House button checks phase 5 is built, survival eligibility, installed plugin and `auctionhouse.ah` before running the existing command **as the player**. If Foreman data is unknown, the button remains unavailable. It never changes phases or permissions.
- Enable the optional read-only Essentials worth command through LuckPerms if desired: `lp group default permission set essentials.worth true`.
- Optional existing Skript guide: [updated guide script](integrations/eloadoa-guide.sk). This is the version we previously prepared for the shared hub. If your live guide has changed, merge only the following into the existing inventory click handler **after closing the player's inventory**, before the other slot actions:
  ```skript
    if {_slot} is 16:
        make player execute command "market"
        stop
  ```
  Change slot 16's name/lore to Market if desired. After installing the new Paper JAR, reload only your guide script with `/sk reload eloadoa-guide`. Do not install a second guide with a duplicate command; keep the original script backed up.
- Ensure normal and hub players can open the directory, the four launch prices match `/worth`, protected inventory clicks/drag/hotbar movement cannot take display items, /sell restrictions remain intact, and locked Auction House stays locked. Change a test worth price on a staging server, wait 15 seconds and refresh. Restore that test price afterward. Verify shop instructions, paging, and unavailable Essentials behavior on staging. A build and standalone tests do not substitute for in-game Paper/EssentialsX/Floodgate validation.

## Architecture

Velocity is the single authority for persistent UUID-keyed profiles, network XP, friendships, and in-memory parties. Paper reports eligible gameplay events and fetches a private profile snapshot through the current player's server connection. The Paper GUI, optional placeholders and service API read that snapshot.

This avoids multiple servers writing the same file or needing shared MySQL credentials. The Paper backend never writes the proxy data. **Core does not replace EloadoaGuilds, the Foreman Skript, LuckPerms, or moderation plugins.** Guild XP and network XP are independent; no balances or project phases are modified.

## Install

1. Back up the proxy and Eloadoa Paper servers. Stop them for installation.
2. Put the Velocity JAR into the proxy's plugins directory. Put the Paper JAR into Eloadoa Paper's plugins directory. **Do not put both JARs on one server.** Leave existing guild and Skript files intact.
3. Start Velocity. Look for `EloadoaCore 0.2.0 enabled`. It creates `plugins/eloadoacore/config.properties` and stores its data in `plugins/eloadoacore/profiles.properties` once the first player registers.
4. Verify `enabled-servers=eloadoa` matches the exact backend key under `[servers]` in velocity.toml. The default deliberately excludes Seven Crowns.
5. Start Paper. Look for `EloadoaCore Paper enabled. Waiting for the Velocity Core bridge.` It creates `plugins/EloadoaCore/config.yml`.
6. Join through Velocity. Wait a few seconds, then run `/profile`, `/networkprofile`, `/friend` and `/party`. Use a second non-OP test account to verify invitations, chat and GUI interactions.

**Require trusted backend connections.** Keep Velocity online authentication and modern forwarding securely configured; backend servers must not be reachable directly by ordinary players. The proxy consumes its dedicated `eloadoa:core` plugin messaging channel in both directions and accepts reports only from the enabled server on the player's current connection. Never expose offline-mode backends, install untrusted plugins on enabled servers, or treat the Paper snapshot as an authorization source. Plugin messages are best-effort; there is no durable cross-server event queue, and a disconnected backend cannot report stats. See [PaperMC's plugin messaging security guidance](https://docs.papermc.io/velocity/dev/plugin-messaging/).

If the GUI shows "Profile unavailable", verify both JARs, compatible versions, the proxy backend allowlist, forwarding and the join route. Core intentionally does not fabricate a fallback profile or create competing local files. For Paper command conflicts, try `/eloadoacore:profile` or `/eprofile`. Velocity Core falls back to `/ecfriend`, `/ecparty`, `/ecpchat`, or `/ecnetworkprofile` if the primary command is already registered; aliases are registered only if available.

## Features

- Original inventory-based player dashboard: level/progress bar, active playtime, kills, deaths, friends, party and date first recorded by Core.
- When the relevant plugins are installed, displays the existing guild name through PlaceholderAPI and the personal Foreman contribution from the existing Skript variable. Both are read-only.
- 50 network levels. Eligible survival activity gives 10 network XP per sampled active minute by default, globally capped at 1,200 XP per player per Eastern calendar day. Active minutes still accumulate after the XP cap. Maximum XP 240,100. XP never grants gameplay, economy or combat advantages.
- UUID-based mutual friendships, incoming-request privacy toggle, requests with a five-minute expiry, online presence for enabled backends.
- Leader-managed parties of up to eight, invitations, private party chat, leadership transfer, voluntary rally/follow to another enabled backend, and no damage between members unless the leader allows it. Movement between worlds on the same Paper server is not a proxy transfer.
- Persisted profile data, atomic file writes, bounded/versioned protocol, nonce matching and short replay window. Paper soft-depends on PlaceholderAPI, EloadoaGuilds, Skript and EssentialsX but operates without any of them. The market cannot display prices without EssentialsX.
- Read-only Bukkit service interface for future EloadoaHub, EloadoaQuests and other modules.

### Player commands

| Command | Description |
| --- | --- |
| /profile | Open personal dashboard (Paper) |
| /market, /sellprices | Browse base server buyback prices and trading guidance (Paper) |
| /networkprofile [player] | Public summary; self includes daily XP (Velocity) |
| /friend add <online player> | Send a friend request |
| /friend requests | View incoming requests |
| /friend accept <player> / deny <player> | Accept or deny |
| /friend list | Show friends and presence |
| /friend remove <player> | Remove friendship on both sides |
| /friend privacy | Toggle incoming friend requests |
| /party invite <online player> | Create a party or invite as leader |
| /party requests | List pending invites |
| /party accept <leader> / deny <leader> | Join or decline |
| /party list | View party roster and friendly fire setting |
| /party friendlyfire | View the friendly fire setting (also `/party ff`) |
| /party friendlyfire on | Leader-only: allow party members to hurt each other |
| /party friendlyfire off | Leader-only: protect party members from each other (default) |
| /party kick <member> / promote <member> | Leader-only removal or transfer |
| /party leave | Leave; leader automatically passes to next member |
| /party disband confirm | Leader-only, disband |
| /party rally | Leader announces their current backend |
| /party follow | Opt in to connecting to leader's enabled backend |
| /pchat <message> / /party chat <message> | Private party chat |
| /friend help / /party help | Command overview |

Friends can be removed while offline; adding requires an online player on an enabled backend. Requests, party membership, and party invitations are temporary, lost on proxy restart; disconnecting or switching outside an enabled backend removes party membership. Friendship and stats persist. Network profile names update from authenticated connections. Profile age and game totals start at installation; there is no historical import. Presence does not integrate with vanish plugins; private parties do not automatically obey backend mutes or chat filters.

### Party friendly fire

Party members cannot hurt each other by default. This covers melee, arrows, tridents and their lightning, TNT, crystals, pets and harmful potions. The leader can allow friendly fire with `/party friendlyfire on`; everyone in the party is told. The setting lasts as long as the party. Leaving, being kicked or disbanding ends protection at once.

It does not cover lava, fire, falling, traps, or beds and respawn anchors, because the server does not know who caused them. Pets and builds of party members are not protected. Mixed potions such as Turtle Master still work.

The proxy decides and each Paper server applies it, so **both JARs are needed**. With an older JAR on either side, players can hurt each other as before. To switch it off on one server, set `party.friendly-fire-protection: false` in its Core `config.yml`.

## Configuration and permissions

Proxy `config.properties` defaults:
```properties
enabled-servers=eloadoa
friend-limit=50
party-limit=8
invite-seconds=300
xp-per-active-minute=10
daily-xp-cap=1200
```

Paper `config.yml` defaults:
```yaml
stats:
  enabled: true
  survival-worlds:
    - world
    - world_nether
    - world_the_end
integrations:
  foreman: true
market:
  enabled: true
  survival-worlds: [world, world_nether, world_the_end]
```

Only survival players in listed worlds accrue active minutes; creative, flying, dead, hub, offline and idle players do not. The one-minute sampler requires movement between blocks or a qualifying break/place/interact action in each interval. It is a heuristic, not a substitute for anti-cheat. World changes, teleports, disconnects and missed/long scheduler intervals reset the sample. First sample is only a baseline, so the first credited minute may take about two minutes after login. Survival combat statistics are informational, not rewards or proof of anti-cheat enforcement.

Proxy permissions default to allow unless explicitly denied by its permission provider. Paper nodes default to true. Configure LuckPerms on the relevant platform(s); changes on Paper alone do not govern proxy commands.
- `eloadoa.core.use`: use Core.
- `eloadoa.core.market`: view the informational Market directory (Paper, default true). Does not grant selling or Auction House access.
- `eloadoa.core.earn`: eligible gameplay reports; must not be denied on either platform.
- `eloadoa.core.party.chat`: send private party chat (proxy). Deny this for players who must not use party chat.
- `eloadoa.core.party.follow`: voluntary cross-server travel (proxy); also respects explicit denial of `velocity.command.server`. Proxy connection restrictions still apply.

## Placeholders and future integrations

If PlaceholderAPI is installed on an enabled Paper backend, Core registers its own expansion without eCloud. Values are empty until a fresh profile is received; cached snapshots refresh approximately every 45 seconds. No offline lookup. Use:
- `%eloadoacore_level%`, `%eloadoacore_xp%`, `%eloadoacore_active_minutes%`
- `%eloadoacore_kills%`, `%eloadoacore_deaths%`
- `%eloadoacore_friends%`, `%eloadoacore_party_size%`
- `%eloadoacore_daily_xp%`, `%eloadoacore_daily_cap%`

Example TAB scoreboard line: `"&7Network Level: &e%eloadoacore_level%"`. Merge into your own configuration rather than replacing TAB files.

Future Paper plugins can set `depend: [EloadoaCore]` and access the read-only service (compile against the Core common API as provided; do not bundle a second copy):
```java
var api = getServer().getServicesManager().load(dev.eloadoa.core.api.EloadoaCoreApi.class);
var profile = api == null ? java.util.Optional.<dev.eloadoa.core.api.NetworkProfile>empty()
                           : api.cachedProfile(player.getUniqueId());
```
A snapshot is immutable, thread-safe, and expires after 90 seconds. It is suitable for display and non-authoritative features, not permissions, economy transactions, or gameplay entitlement checks. API version 1.

To extend to Seven Crowns later: install the matching Paper JAR there, configure its actual survival world names, then add its exact Velocity key to `enabled-servers` and restart. Party following only moves a player when they explicitly request it.

## Data, maintenance and rollback

Back up the proxy's `plugins/eloadoacore/` directory while stopped. Profiles and reciprocal friendships are stored centrally in `profiles.properties` schema 1. Each save replaces the whole file atomically. Friend and privacy changes are saved at once. Activity, kills, deaths, names and last-seen times are saved together every five seconds and when the proxy stops, so a crash can lose the last few seconds of them. If a save fails, the console reports it, the data stays in memory and saving is retried. Always stop the proxy normally; invalid data prevents Core startup without deleting existing data. This file-based model targets a small-to-medium single-proxy network; very large networks or multiple Velocity instances require another storage architecture. Never share the file between running proxies. Stop and remove both JARs to roll back; Core data can remain intact. No guild, claim, economy, or Foreman data migration is performed.

## Verify before launch

- Test with two normal accounts: open profiles in hub and survival; verify friend invite/accept/remove and persistence, party invite/accept/chat, leadership transfer and kick.
- Wait through active survival sample intervals. Confirm playtime and XP increase but no credit in hub, while AFK or in creative; test deaths and player kills. Check the cap and restart persistence.
- Test normal click, shift-click, drag, number keys and double-click in every GUI; no items should move in or out.
- If PlaceholderAPI is installed, use `/papi parse me %eloadoacore_level%`. Verify guild/Foreman display without modifying their data.
- Check that Seven Crowns has no Core commands/features until enabled. Later, test /party rally and /party follow across enabled backends with normal restricted players.
- Test direct backend connections are blocked; never bypass Velocity to join a backend.

## Build

Use JDK 25 and Maven 3.9+ at the repository root: `mvn clean package`. Both modules target Java 21 bytecode; Velocity 4.4.1 itself requires Java 25. Maven shades only Core's common module; no Paper or Velocity API classes are bundled. The build's test phase runs the standalone proxy and Paper harnesses. Artifacts: `proxy/target/EloadoaCore-Velocity-0.1.6.jar` and `paper/target/EloadoaCore-Paper-0.1.6.jar`.

Delivered binaries were compiled with Eclipse ECJ 3.44.0 against the exact Velocity 4.4.1 API, Paper 1.21.11 API and PlaceholderAPI 2.11.6. **190 standalone checks passed** (167 proxy/data/social/protocol, 23 Paper/cache/sampler). The published JARs are checked for correct descriptors and Java 21 class versions. Live server startup, real GUI interaction, actual cross-server transfer and integrated plugin behavior still need deployment verification. Maven packaging itself was not run in the build environment.

## Bedrock / Floodgate compatibility

Keep the default Floodgate username-prefix of "." and replace-spaces: true. The plugins accept the original Java name format plus dot-prefixed labels (letters, numbers, combining marks, underscores and an optional numeric suffix; maximum 33 UTF-16 units). UUIDs remain the identity; the prefix is not used for authorization. Linked accounts keep the identity supplied by Floodgate. No data schema changes. Back up all plugin data before upgrading: older releases cannot load newly saved dot-prefixed names. Test on the actual Paper/Velocity network before opening Bedrock access publicly. Bedrock skin textures may be unavailable; default heads are the fallback.
