# Changelog

## 0.2.0
- **Party friendly fire protection.** Party members cannot hurt each other by default. The leader can use `/party friendlyfire on` to allow damage between members and `/party friendlyfire off` to protect them again. Covers melee, arrows, tridents, TNT, end crystals, pets and harmful potions. Needs 0.2.0 on both Paper and Velocity. A server can opt out with `party.friendly-fire-protection: false` in its Paper `config.yml`.
- **Faster profile saving.** Activity, kills, deaths, names and last-seen times are saved together every five seconds and when the proxy stops, instead of rewriting the whole file for each event. Friend and privacy changes are still saved at once. A crash can lose about the last five seconds of activity.
- If a save fails, the console reports it, the data stays in memory and saving is retried.
- The profile file format is unchanged. Rolling back to 0.1.8 is supported.

## 0.1.8
- Party chat respects EssentialsX mutes. The sender's Paper server must confirm the sender is not muted, otherwise the message is refused. **Update Paper before Velocity**; EssentialsX is required for party chat.
- A malformed Paper `config.yml` is left unchanged and starts safe mode with joins closed, instead of being replaced with defaults.
- The maintenance lock starts before optional features, so a failing feature cannot open a locked server.
- `restart.time` works with or without quotes, and the chosen time is logged.
- A refused duplicate login no longer removes the online player from their party.
- Profile, maintenance and restart data formats are unchanged. Rolling back to 0.1.7 is supported.

## 0.1.7
- Staff-only /smprestart countdown with panel-assisted restart handoff by default; separate from ordinary shutdown. Restore previous admission state only after a fresh single-use intentional shutdown handoff and Paper startup.
- Optional Linux/Nexus wrapper with per-launch token, zero-exit check, console argument forwarding, signal handling and no crash retry. Daily local-time scheduling is opt-in and wrapper-only.
- Reuse maintenance waiting, Discord status, existing whitelist and sleep lifecycle. No protocol or bot changes; Velocity 0.1.5+ remains compatible.

## 0.1.6
- Opt-in Paper-only Eloadoa Sleep: configured survival Overworlds, strict-majority real bed votes, EssentialsX AFK exclusion, countdown and action-bar status.
- Recheck the deep-sleep quorum before native night skip; respect the daylight cycle and restore the configured vanilla fallback rule when idle or disabled.
- Add /sleepstatus and /esleep. Velocity 0.1.5 remains compatible; no bridge, protocol, persistence or economy changes.

## 0.1.5
- Fresh proxy arrivals in verify may wait during a confirmed outage or maintenance when their authenticated UUID is present in the last-known SMP whitelist cache.
- Correlated, fixed-length private verification bridge lookup, bounded candidates, and /smpwait join for recovery. No new route, whitelist grant, or bypass.
- Requires bot 2.11.0 and Bridge 0.6.0 on SMP and verify for fresh arrivals. Paper Core 0.1.4 remains compatible; displaced-player waiting is unchanged.

## 0.1.4
- Session-scoped maintenance waiting lobby for established SMP players redirected by existing Velocity fallback. Explicit kick reason and prior SMP admission required.
- Private backend readiness status marker, ten-second checks and confirmation, waiting boss bar and ready title, bounded one-shot return, opt-out, and normal server admission enforcement.
- No changes to Discord bridge, whitelist, verification backend, profile data or Core plugin messaging.
- Requires both updated Core JARs for automatic waiting return.

## 0.1.3
- Paper-only scheduled shutdown and persistent maintenance admission lock, with countdown boss bar, chat, titles and sounds.
- Cancel restores the previous lock; ordinary admission checks and whitelist remain unchanged.
- Saves players/worlds and requests normal server shutdown. Optional read-only signed Discord bridge status. No proxy protocol changes.

## 0.1.2
- Add read-only Market/Sell Prices menu, live EssentialsX base prices, paginated catalog, QuickShop guidance, and gated Auction House link.
- Use bounded main-thread price scans, shared cooldown, and fail-closed unavailable state.
- Include Profile shortcut and optional guide integration. No currency or inventory mutations, permission grants, or proxy protocol/storage changes. Existing 0.1.1 Velocity is compatible.

## 0.1.1
- Accept default Floodgate dot-prefixed usernames in profiles, contacts, parties, storage and wire snapshots; Java names retain their existing validation.
- UUID identity, progression, friendships, schema and protocol remain unchanged.
- Upgrade both Paper and Velocity together.

## 0.1.0
- First release of EloadoaCore, with separate Velocity and Paper JARs.
- Proxy-authoritative persistent UUID profiles, network XP and active survival playtime, kills and deaths.
- Mutual friends, pending requests, friend request privacy and online status.
- Ephemeral parties, leader management, private party chat, opt-in rally/follow.
- Paper profile, friend and party inventory dashboards; optional read-only existing guild and Foreman context.
- PlaceholderAPI expansion and thread-safe read-only Bukkit service API.
- Default backend allowlist is Eloadoa only. Seven Crowns and existing guild/Foreman data are untouched.
- Versioned bounded plugin channel, nonce-matched snapshots, duplicate suppression, atomic persistence.
- 190 standalone checks passed; live Paper/Velocity testing remains pending.
