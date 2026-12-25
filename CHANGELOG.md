## 2.0.0

Rewritten from scratch. **You now need [PacketEvents](https://modrinth.com/plugin/packetevents) instead of ProtocolLib.**

**Updating from 1.0**
1. Delete `ServerSideAntiCheat-1.0.0.jar`
2. Install PacketEvents and this version

Your settings are copied over automatically. The plugin and its folder are now called Mod-BAN.

**New**
- `/modban add <mod>` and `/modban remove <mod>`: ban or allow any Modrinth mod in game
- `/modban check <player>`: see what a player is using, without kicking
- Alert mode: only tell staff, don't kick (`action: alert`)
- Staff see a message when a banned mod is found
- `modban.bypass` permission for players who should never be checked
- Detects Meteor Client

**Fixed**
- The plugin now runs on Java 17 and newer. 1.0 needed Java 24, so it didn't start on many servers.
- Works on Minecraft 1.21 to 1.21.11 and 26.1.x
- Nobody is kicked anymore because their game didn't answer the check
- JourneyMap is now detected by the main check
- Mods are recognised in older releases too, not only in the newest one
- Mod IDs that don't exist are explained in the console

**Changed**
- The default list no longer bans everyone using Forge or NeoForge
- Minecraft 1.20 and older are no longer supported
