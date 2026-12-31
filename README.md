# mc-oasis

Hosted Paper Minecraft server for Java and Bedrock players: server image, plugins, and config, plus the
server's website at www.oasis-smp.com.

This repo builds the server's Docker image. The image is
[itzg/minecraft-server](https://github.com/itzg/docker-minecraft-server) running Paper, with
[Geyser](https://geysermc.org) and Floodgate so Bedrock players can join, and the world's datapacks baked in. The infrastructure that runs it
lives elsewhere.

## No player data in this repo

The repo is public. Usernames, gamertags, UUIDs and anything else that identifies a player never go here:
not in config, comments, tests or examples. The allowlist and ops list are managed privately and handed to
the container when it starts.

## The world seed

The seed stays out of the repo too: anyone with it can map every structure and biome. It is the `seed`
variable in the infrastructure's `apps/mc-oasis/terraform.tfvars`, handed to the server when it starts, and
applies only when a world is first generated. `plugins/OasisSpawn/spawn.seed-sha256` is that seed's hash, so a
new seed needs spawn captured again in a world on it, with its hash, or OasisSpawn leaves the new world's
spawn alone.

Players can still crack the seed from where structures are, so ore features don't follow it:
`scripts/seed-ores.sh` gives each one a random seed of its own when a world is first generated, kept in the
world's folder as `ore-seeds.yml` and never published. Terrain, structures and everything else still follow the
world seed, so a world on the same seed looks the same apart from its ores. That includes large copper and iron
ore veins, which are part of the terrain, should the worldgen datapacks ever generate them. A world generated before the script existed keeps
its vanilla ores.

## Layout

```
Dockerfile               the image: base image, server settings, baked jars
server-icon.png          the 64x64 server-list icon
artifacts.lock           every third-party jar and datapack baked in, the voice page's RNNoise, and the libraries the repo's own plugins compile against, with each one's version, URL and sha256
plugins/<Name>/          config files the repo owns for a plugin, copied over the plugin's own at every start
plugins/LuckPerms/yaml-storage/  the permission groups and tracks; which group each player is in is set in game
plugins/OasisSpawn/      spawn as built on the live server, spawn.schem, and the SHA-256 of the seed it was built in; OasisSpawn pastes it into a newly generated world on that seed, so spawn comes back on its own
data/                    server config files the repo owns, copied over the same paths under the server's /data at every start
datapacks/<name>/        the repo's own datapacks, each zipped as <name>.zip in the image
plugin-src/<Name>/       the repo's own plugins, each a plugin.yml and Java sources under src/, compiled into <Name>.jar in the image; tests under test/ run at build
hook-dupe-agent/         a Java agent the server starts with, which puts back tripwire hook duping; its class comment says how; tests under test/ run at build
grim-fluid-patch/        run by the Docker build: patches GrimAC so bubble columns count as water and work as elevators; its class comment says why; tests under test/ run at build
resourcepack/            the Java resource pack every player is required to take: Technoblade's crown, painted on the pig variant in datapacks/80-oasis-technoblade/, plus Dungeons and Taverns' charts and keys, added at build; CREDITS.txt says where they come from
resourcepack-bedrock/    the Bedrock pack Geyser sends every Bedrock player: Technoblade's crown, modelled on the head of the pig OasisTechnoblade marks; CREDITS.txt says where it comes from
scripts/
  fetch-artifacts.sh     downloads everything in artifacts.lock and verifies each sha256
  patch-worldguard.py    run by the Docker build: sets the repeat delay on WorldGuard's region messages to 1.5 s
  patch-simplevoice-geyser.py  run by the Docker build: has SimpleVoice-Geyser's /svg pswd warn and ask to confirm only for a typed password
  seed-ores.sh           run before every start: gives a new world's ores random seeds of their own (see "The world seed")
  restore-dnt-enchant-tags.py  run by the Docker build: puts back in datapacks/42-dnt-enchant-tags/ the vanilla enchantments DnT has added to tags the enchant disabler replaces
  run-local.sh           builds the image and runs it as a test server on the local network: no allowlist, the given ops and LuckPerms groups
  smoke-test.sh          starts a built image on a throwaway world; checks every plugin and datapack loads and every config setting applies
  hocon-settings-match.py  run by the smoke test: checks each setting in plugins/prism/prism.conf holds in the file Prism runs with
  check-libertybans-libraries.py  run by the Docker build: checks artifacts.lock has exactly the files LibertyBans' loader needs
  bump-bedrock.sh        moves the Geyser, Floodgate and MCXboxBroadcast lines in artifacts.lock to their newest builds at least 48 hours old, or sooner on a Bedrock lockout
  cached-fetch.sh        downloads a file pinned by sha256 into a cache shared by the scripts, and verifies it
  build-pack.sh          zips a resource pack so the same files always give the same bytes
  java-pack.sh           builds resourcepack/, with Dungeons and Taverns' assets added, as oasis-pack-<sha1>.zip and prints the SHA-1
web/                     the website: a Vite site; its rules page renders plugins/OasisRules/rules.txt
api/                     the website's API: a parent's request for their child to be let in, as a container-image Lambda
shared/                  what the site's forms and the API both import, so they agree on every field
.github/workflows/ci.yml builds and tests every PR; publishes main and dispatched branches (images to ECR, the website to S3)
.github/workflows/bump-bedrock.yml  hourly, runs bump-bedrock.sh and opens or updates an auto-merging PR on bump/bedrock
.github/workflows/mirror-lambda-adapter.yml  on dispatch, copies a Lambda Web Adapter release from ECR Public to GHCR for api/Dockerfile
```

## Building locally

```bash
scripts/fetch-artifacts.sh
docker build --platform linux/arm64 --build-arg RESOURCE_PACK_SHA1="$(scripts/java-pack.sh build/resourcepack)" \
  --tag mc-oasis:local .
scripts/smoke-test.sh mc-oasis:local
```

The image names the resource pack's URL on the website, which a local server can't serve until the pack is deployed
there. To play on a local server, `scripts/run-local.sh` builds the image, serves the pack from this machine and starts
the server for anyone on the local network, with no allowlist:

```bash
scripts/run-local.sh --seed <seed> --op <you> --group owner=<you>
```

Production's seed (see "The world seed") gives a world with its terrain, structures and spawn, but ores of its own;
without `--seed` a new world gets a random seed. The world is kept on the `mc-oasis-local` volume (`--volume` names
another), and the seed applies only when that volume's world is first generated. The script ends on the server
console, and stops the server and the pack when it exits; its options are listed at the top of the script.

Bedrock players reach a local server only once Geyser advertises an address they can get to: inside Docker it offers
the container's own. After the first start, set `advertise-addresses` under `bedrock.signaling` in
`plugins/Geyser-Spigot/config.yml` on the volume to `["<this machine's LAN address>"]`, and start it again. The
script gives the server a 4 GB heap, against production's 6 GB; `--memory` sets another size.

The smoke test needs Docker and `jq`.

## Working on the website

```bash
npm ci --prefix web && npm ci --prefix api
npm run dev:api --prefix web   # the API on :8787, keeping requests in memory
npm run dev --prefix web       # the site, proxying /api to it
```

`npm test --prefix api` tests the API; `npm run build --prefix web && npm test --prefix web` builds the site and
checks the build. Requests sent to a local API are kept in memory and never leave the machine.

## Changing a plugin, datapack or the Paper build

Edit its line in `artifacts.lock`: version, URL and sha256 together. Take the sha256 from the publisher
where they give one (the Paper and GeyserMC download APIs both do, and GitHub's release API gives each
asset's as its `digest`). Otherwise download the file and hash
it yourself. A mismatch fails the build.

OasisTechnoblade compiles against the Geyser jar in `artifacts.lock`, for the entity property that puts Technoblade's
crown on its head for Bedrock players, and the smoke test checks Geyser took the property. A Geyser bump that changes
that API fails the build or the smoke test. OasisTradeReroll and OasisGameModeSwitcher compile against it too.

OasisGameModeSwitcher compiles against the PacketEvents jar in `artifacts.lock` too, so a PacketEvents bump that
changes its API fails the build. PacketEvents reads and writes packets for one set of Minecraft versions, so changing the
Minecraft version means moving PacketEvents to a release that supports it.

Prism won't enable without NBTAPI, which reads and writes NBT for one set of Minecraft versions too, so changing the Minecraft version means moving NBTAPI to a release that supports it as well as Prism.

Geyser, Floodgate and the MCXboxBroadcast extension are bumped for you: every hour the Bump Bedrock workflow
opens or updates a PR on `bump/bedrock` when there is a build at least 48 hours old that is newer than the pinned
one, and the PR merges itself once CI passes. If an extension release fails CI, pin its line back by hand in that
PR, or the Geyser bump is held back with it. The edit lands once CI passes, a few minutes later; a run that
starts before then puts the line back. Later runs propose that release again, so this repeats until one passes.

When a Bedrock client update locks updated Bedrock players out (GeyserMC reports a Bedrock version the pinned
Geyser has no codec for) and a Geyser build supports it, the next run takes that build and the newest
MCXboxBroadcast release without the 48-hour wait. Its PR is titled for the Bedrock version and mentions you with
the deploy command, since merging doesn't deploy. Until it merges, a run that finds no lockout, such as one
where GeyserMC's API doesn't answer, leaves it alone. If the run fails with "lockout detection couldn't run", a jar
couldn't be fetched or Geyser no longer lists its codecs where `scripts/bump-bedrock.sh` reads them. To take the
newest builds of all three regardless of age, run the workflow from the Actions tab with `skip_wait` checked.

A WorldGuard build fails the Docker build at `scripts/patch-worldguard.py`, which is pinned to the one class it
rewrites. Check the new class still compiles the delay as the one long 500, then pin the class's new sha256 there.

A SimpleVoice-Geyser build fails the Docker build at `scripts/patch-simplevoice-geyser.py` when it changes a class
it rewrites. Check `SvgCommand.sendPasswordSecurityWarning` still opens the form, warns and asks to confirm with the
same instructions and constant pool indexes, and `PswdCommand`'s usage line is unchanged, then pin the classes' new
sha256s there. If the new build warns and asks to confirm only for a typed password, drop the patch.

A Dungeons and Taverns or enchant disabler bump can fail the Docker build at `scripts/restore-dnt-enchant-tags.py`.
If it says the disabler's tags lack no vanilla enchantment, the disabler has caught up: drop the pack, the script and
its `COPY` and `RUN` lines. If it names a tag reference the disabler's copy lacks, check whether that tag holds DnT's
own enchantments, and have the script restore the reference or leave it out.

A GrimAC build fails the Docker build at `grim-fluid-patch/`, which is pinned to the one packetevents class it
rewrites. To see whether the new build bundles packetevents with
https://github.com/retrooper/packetevents/pull/1616, compile `grim-fluid-patch/test/` against the new jar and run
its test with that jar on the classpath, as the `grim` stage in the `Dockerfile` does with the patched one. If it
passes, drop the patch: `grim-fluid-patch/`, the `grim` stage and its `COPY --from=grim`, the smoke test's GrimAC
check and its line above. If it fails, check `isFluid` is unchanged and pin the class's new sha256 in
`GrimFluidPatch.java`.

A LibertyBans bump also moves the three `libertybans-library` lines, the files its loader would otherwise download when
the server starts, and `libertybans-api` and `omnibus`. `dependencies/self-implementation`, `dependencies/caffeine` and
`dependencies/jakarta` inside the new `LibertyBans.jar` give each file's group, artifact, version and SHA-512, and the
Docker build fails if the lines don't match them. Only LibertyBans' own hosts serve `bans-download`, `bans-api` and
`omnibus`, so first upload them, unmodified, to a new release of this repo named `libertybans-<version>`, with each
one's license and source in its notes as in
[libertybans-1.1.4](https://github.com/dbaggott/mc-oasis/releases/tag/libertybans-1.1.4), and point their lines there.

OasisPackets reaches the packet counter in Paper's `Connection` by reflection. A Paper build that moves or renames it
fails the smoke test, since the plugin won't enable. It compiles against the ViaVersion jar in `artifacts.lock`, to lift
ViaVersion's own packet limit, so a ViaVersion bump that changes that API fails the build.

A Paper build can change the vanilla method `hook-dupe-agent/` rewrites. If the agent no longer recognises it,
the smoke test fails on the agent's check, and the matcher in `HookDupeAgent.java` follows the new code.

Changing the Minecraft version also means changing `VERSION` in the `Dockerfile` to match the new Paper
jar, the formats in each `datapacks/*/pack.mcmeta` to the new version's data pack format, and the format in
`resourcepack/pack.mcmeta` to its resource pack format.

The `library` lines are what `plugin-src/` compiles against, so they follow what the server runs: `paper-api`
the Paper build, the `adventure-*` libraries the Adventure version, `guava`, `brigadier` and `gson` the versions that
`paper-api`'s POM names, `jetbrains-annotations` the version `adventure-api`'s POM names, `luckperms-api` the LuckPerms
plugin's major and minor version, `voicechat-api` the Simple Voice Chat plugin, `libertybans-api` the LibertyBans
plugin, `omnibus` the version `libertybans-api`'s parent POM names, `worldguard-core` the WorldGuard plugin, and
`worldedit-core` and `worldedit-bukkit` the WorldEdit plugin. Changing the Java version
means changing the JDK image and `--release` in the `Dockerfile`'s `repo-plugins` and `grim` stages too.

Worldgen datapacks (terrain and structures) shape the world only as it is first generated, and removing one
from an existing world breaks what it generated. The comment at the top of `artifacts.lock` covers their
order.

## Changing the resource pack

Every Java player has to take the pack in `resourcepack/`: one who declines it is disconnected. The website serves it
as `assets/oasis-pack-<sha1>.zip`, named by its SHA-1, and the server image built in the same CI run names that URL and
SHA-1. A site deploy never deletes a file under `assets/`, so once deployed, a pack stays served.

**Deploy the site release that carries a new pack before the server image that names it.** Until then the server
points every Java player at a URL that isn't served, and they can't join. The zip is built the same way every time
(`scripts/build-pack.sh`), so this only matters when something under `resourcepack/` changed, or the Dungeons and
Taverns line in `artifacts.lock` did.

The pack also carries the `assets/` folder of the pinned Dungeons and Taverns zip, which is its resource pack as well
as its datapack: the textures and names of its charts, keys and potions. `scripts/java-pack.sh` adds it at build from
the zip `artifacts.lock` pins, and fails if a path in it is also in `resourcepack/`. Bedrock players
see those items with their vanilla look.

Bedrock players get `resourcepack-bedrock/` from Geyser instead. Raise the `version` in its `manifest.json` (header and
module alike) whenever anything in it changes: Bedrock clients keep a pack they already have at the same version.

Java players see the crown painted on the pig variant `oasis:technoblade`, which `datapacks/80-oasis-technoblade/`
defines and `resourcepack/` textures. `oasis:technoblade_glaring` beside it is the same pig with red eyes, which
Technoblade has while it stares at a player who killed it; Bedrock players see that stare with the usual eyes.
Bedrock players see a 3D crown on any pig whose Bedrock entity property
`oasis:crowned` is set, which OasisTechnoblade sets on Technoblade alone. The crown comes from an MIT-licensed pack,
whose notice `resourcepack-bedrock/CREDITS.txt` carries and has to keep; `resourcepack/CREDITS.txt` says where the
painted crown comes from.

`resourcepack-bedrock/entity/pig.entity.json` replaces Bedrock's own pig for Bedrock players, so it is Mojang's file
with the crown added. When a Bedrock release changes its pig, take the new file from
[bedrock-samples](https://github.com/Mojang/bedrock-samples) and add the crown's lines back, or every pig a Bedrock
player sees keeps the old definition.
