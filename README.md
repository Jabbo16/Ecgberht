<p align="center">
<img src="egbert.png" width="177" height="218" />
</p>

# Ecgberht

[![CI](https://github.com/Jabbo16/Ecgberht/actions/workflows/ci.yml/badge.svg)](https://github.com/Jabbo16/Ecgberht/actions/workflows/ci.yml) [![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)

## Description

Ecgberht is a `Starcraft: Brood War` AI written in Java.
<p><img src="https://i.imgur.com/xUfYQ9H.png" width="48" height="48"/></p>

Currently participating in [SSCAIT](http://www.sscaitournament.com/) and [BASIL](http://basil.bytekeeper.org/ranking.html) ladders:

[Ecgberht Profile on SSCAIT](http://www.sscaitournament.com/index.php?action=botDetails&bot=Ecgberht)

Frameworks and libs used:

* [JBWAPI](https://github.com/JavaBWAPI/JBWAPI)
* [BWAPI 4.4.0](https://github.com/bwapi/bwapi)
* [ASS](https://github.com/JavaBWAPI/ass)
* [Gson](https://github.com/google/gson)
* [JLayer](http://www.javazoom.net/javalayer/javalayer.html)

Main features:

* Only knows how to play Terran properly.
* Capable of executing different strategies. Prefers to play Bio oriented strategies (centered around Marines and Medics) but can also add a few mechanical units to the mix.
* Implements UCB-1 algorithm for learning best strategy to pick depending of opponent game history.
* Gaussian Mean Shift Clustering (GMS) for simulations.
* Can play different sounds.
* Configurable using `config.json` file. You can change some debug options, enable or disable sounds, etc.

## How to build

Requisites:

* [JDK 8 (Java Development Kit)](http://www.oracle.com/technetwork/java/javase/downloads/jdk8-downloads-2133151.html)

### Gradle

With Gradle there is no need of extra dependencies as a Gradle wrapper its included in the repository, just run execute the following command at Ecgberht root folder:

`./gradlew clean fatjar`

Ecgberht jar file will be generated at `build/libs` folder.

`./gradlew releaseZip` builds `build/release/Ecgberht.zip` for the ladders: the jar plus the content of `release` (BWAPI 4.4.0, `config.json` and the known walls of each map).
After a change in `WallSolver`, raise `WallCache.VERSION` and fill `release/walls` again from `tools/bw-test-mcp` with `uv run python -m bw_test_mcp.walls <map>...`.

## How to run

`java.exe -jar Ecgberht.jar`

StarCraft has to load BWAPI 4.4.0. The jar runs with 32-bit and 64-bit Java 8, but the CherryVis trace needs the 32-bit one on Windows.
