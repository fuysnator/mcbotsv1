# Contributing

Issues and pull requests are welcome. Describe the Minecraft version, mod version, and steps to reproduce when reporting a bug.

## Development

Use Java 21 and run `./gradlew build` on macOS or Linux, or `gradlew.bat build` on Windows. The installable mod is written to `build/libs/`. Run `./gradlew runClient` to test in the development client.

Tests for the learner and training history run as part of the build. Include tests for changes to reward calculations, persistence, or history aggregation. Test client and server changes with matching mod versions.

Keep world saves, player data, training models, and generated build directories out of commits. Contributions to the project code are distributed under the MIT license.
