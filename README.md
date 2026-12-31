# EloadoaCore

Eloadoa's shared network profiles, friends, parties, and read-only integration API. Version **0.1.2** is designed for the existing Velocity 4.4.1 proxy and Paper 1.21.11 Eloadoa backend.

## Download

[Velocity JAR](dist/EloadoaCore-Velocity-0.1.2.jar) • [Paper JAR](dist/EloadoaCore-Paper-0.1.2.jar)

Two different JARs implement one system; install each on the correct server. No external database is needed. Existing deployments can install only the 0.1.2 Paper JAR while keeping the 0.1.1 Velocity JAR: the protocol and persistence are unchanged.

| Server | File | Runtime |
| --- | --- | --- |
| Velocity proxy | EloadoaCore-Velocity-0.1.2.jar | Velocity 4.4.1, Java 25 |
| Eloadoa SMP (same backend as hub) | EloadoaCore-Paper-0.1.2.jar | Paper 1.21.11, Java 21 |
| Seven Crowns | Nothing for now | Not enabled |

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
3. Start Velocity. Look for `EloadoaCore 0.1.2 enabled`. It creates `plugins/eloadoacore/config.properties` and stores its data in `plugins/eloadoacore/profiles.properties` once the first player registers.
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
- Leader-managed parties of up to eight, invitations, private party chat, leadership transfer, voluntary rally/follow to another enabled backend. Movement between worlds on the same Paper server is not a proxy transfer.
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
| /party list | View party roster |
| /party kick <member> / promote <member> | Leader-only removal or transfer |
| /party leave | Leave; leader automatically passes to next member |
| /party disband confirm | Leader-only, disband |
| /party rally | Leader announces their current backend |
| /party follow | Opt in to connecting to leader's enabled backend |
| /pchat <message> / /party chat <message> | Private party chat |
| /friend help / /party help | Command overview |

Friends can be removed while offline; adding requires an online player on an enabled backend. Requests, party membership, and party invitations are temporary, lost on proxy restart; disconnecting or switching outside an enabled backend removes party membership. Friendship and stats persist. Network profile names update from authenticated connections. Profile age and game totals start at installation; there is no historical import. Presence does not integrate with vanish plugins; private parties do not automatically obey backend mutes or chat filters.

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

Back up the proxy's `plugins/eloadoacore/` directory while stopped. Profiles and reciprocal friendships are stored centrally in `profiles.properties` schema 1. Mutations use atomic replacement; invalid data prevents Core startup without deleting existing data. This file-based model targets a small-to-medium single-proxy network; very large networks or multiple Velocity instances require another storage architecture. Never share the file between running proxies. Stop and remove both JARs to roll back; Core data can remain intact. No guild, claim, economy, or Foreman data migration is performed.

## Verify before launch

- Test with two normal accounts: open profiles in hub and survival; verify friend invite/accept/remove and persistence, party invite/accept/chat, leadership transfer and kick.
- Wait through active survival sample intervals. Confirm playtime and XP increase but no credit in hub, while AFK or in creative; test deaths and player kills. Check the cap and restart persistence.
- Test normal click, shift-click, drag, number keys and double-click in every GUI; no items should move in or out.
- If PlaceholderAPI is installed, use `/papi parse me %eloadoacore_level%`. Verify guild/Foreman display without modifying their data.
- Check that Seven Crowns has no Core commands/features until enabled. Later, test /party rally and /party follow across enabled backends with normal restricted players.
- Test direct backend connections are blocked; never bypass Velocity to join a backend.

## Build

Use JDK 25 and Maven 3.9+ at the repository root: `mvn clean package`. Both modules target Java 21 bytecode; Velocity 4.4.1 itself requires Java 25. Maven shades only Core's common module; no Paper or Velocity API classes are bundled. The build's test phase runs the standalone proxy and Paper harnesses. Artifacts: `proxy/target/EloadoaCore-Velocity-0.1.2.jar` and `paper/target/EloadoaCore-Paper-0.1.2.jar`.

Delivered binaries were compiled with Eclipse ECJ 3.44.0 against the exact Velocity 4.4.1 API, Paper 1.21.11 API and PlaceholderAPI 2.11.6. **190 standalone checks passed** (167 proxy/data/social/protocol, 23 Paper/cache/sampler). The published JARs are checked for correct descriptors and Java 21 class versions. Live server startup, real GUI interaction, actual cross-server transfer and integrated plugin behavior still need deployment verification. Maven packaging itself was not run in the build environment.

## Bedrock / Floodgate compatibility

Keep the default Floodgate username-prefix of "." and replace-spaces: true. The plugins accept the original Java name format plus dot-prefixed labels (letters, numbers, combining marks, underscores and an optional numeric suffix; maximum 33 UTF-16 units). UUIDs remain the identity; the prefix is not used for authorization. Linked accounts keep the identity supplied by Floodgate. No data schema changes. Back up all plugin data before upgrading: older releases cannot load newly saved dot-prefixed names. Test on the actual Paper/Velocity network before opening Bedrock access publicly. Bedrock skin textures may be unavailable; default heads are the fallback.
