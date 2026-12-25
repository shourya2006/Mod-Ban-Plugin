# Mod-BAN

**Choose which client mods are not allowed on your server.** Players using freecam, minimaps or other banned mods are kicked when they join, and told which mod to remove. Players don't have to install anything.

![A player with Freecam is kicked when joining, and staff see a message](https://cdn.modrinth.com/data/buViGXtQ/images/9be1d7898083d267ec1b2c3d90606962b085cfa5.gif)

## How to use it

1. Put Mod-BAN and [PacketEvents](https://modrinth.com/plugin/packetevents) in your `plugins` folder
2. Restart the server

The most common freecam and minimap mods are now blocked. To ban another mod, use its Modrinth address or ID:

`/modban add litematica`

## Blocked by default

- **Freecam:** Freecam, Easy Freecam, Freecam+
- **Minimaps:** Xaero's Minimap, Xaero's World Map, JourneyMap
- **Other:** Tweakeroo, Meteor Client

Every one of these can be allowed again, for example with `/modban remove journeymap`.

## Features

- **Ban almost any mod on Modrinth:** the plugin finds out by itself how to recognise it
- **Kick or alert:** remove players right away, or only tell your staff
- **Check a player:** `/modban check <player>` shows what was found, without kicking
- **Clear message:** players see which mod to remove, and you can change the text
- **Fast:** the check takes a moment after joining and doesn't interrupt the player

## What it can't do

No server plugin can catch everything, so here is what to expect:

- It finds mods by their translations. Mods without any can't be recognised, and `/modban add` tells you so.
- Players can hide their mods with privacy mods made for that, or with a changed client.
- It doesn't look at how people play. For fly, speed or kill aura, use it together with an anticheat such as Grim.

## Commands

| Command | What it does |
|---|---|
| `/modban list` | Show the banned mods |
| `/modban add <mod>` | Ban a mod |
| `/modban remove <mod>` | Allow it again |
| `/modban check <player>` | See what a player is using |
| `/modban update` | Look all banned mods up again |
| `/modban reload` | Reload the config |

## Permissions

| Permission | What it allows | Default |
|---|---|---|
| `modban.admin` | Use `/modban` | Operators |
| `modban.alerts` | See when a banned mod is found | Operators |
| `modban.bypass` | Never checked | Nobody |

## Requirements

- Minecraft **1.21 - 1.21.11** or **26.1.x**
- **Paper or Purpur** recommended. Spigot should work too.
- [PacketEvents](https://modrinth.com/plugin/packetevents)
- Java 17 or newer

Tested with bots on real Paper 1.21.1, 1.21.11 and 26.1.2 servers, and with a real Minecraft 26.1.2 client.

## How it works

When a player joins, the server briefly shows their game an item named after a text from a banned mod. A game with the mod translates that text, a game without it can't. The plugin also looks at the client's name and the network channels it uses.

---

Open source under the MIT license. Found a bug or have an idea? Message me on Modrinth.

## Building

`./gradlew build` puts the plugin in `build/libs`. Needs Java 17 or newer.
