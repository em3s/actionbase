# Working on Actionbase

To **use Actionbase**, read [the API guide for agents](website/public/AGENTS.md). To **apply its rules in another project**, start with [Learn from Actionbase](website/public/AGENTS.md#learn-from-actionbase). No installation is needed to study the examples.

## Changing this repository

- Follow [CODING_STYLE.md](CODING_STYLE.md) and [TESTING.md](TESTING.md). Setup and pull requests are in [CONTRIBUTING.md](CONTRIBUTING.md).
- Java 25 is needed. The [README](README.md#code) lists the modules.
- To try a build by hand: `./gradlew :server:bootJar`, then `JAR=$(ls server/build/libs/server-*.jar | grep -v plain) bash dev/try-v4.sh`. It uses memory storage.
- Format with `./gradlew spotlessApply`, and test with `./gradlew test`.
- Stored bytes never change. `StoredRowsTest` keeps that rule, so do not edit its expected rows to make it pass.
- If you change the API, change the [API reference](website/src/content/docs/api-references) and the guide above too. Their examples run as tests:

```bash
./gradlew :server:test --tests '*DocumentTest'
```
