# Changelog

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
