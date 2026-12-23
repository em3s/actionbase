# Working on Actionbase

For agents that change this repository. To **use** Actionbase in an app, read [`website/public/AGENTS.md`](website/public/AGENTS.md) instead. It is the only copy of that guide, and it is published at https://em3s.github.io/actionbase/AGENTS.md.

- Follow [CODING_STYLE.md](CODING_STYLE.md) and [TESTING.md](TESTING.md). Setup and pull requests are in [CONTRIBUTING.md](CONTRIBUTING.md).
- Java 25 is needed. The [README](README.md#code) lists the modules.
- To try a build by hand: `./gradlew :server:bootJar`, then `JAR=$(ls server/build/libs/server-*.jar | grep -v plain) bash dev/try-v4.sh`. It uses memory storage.
- Format with `./gradlew spotlessApply`, and test with `./gradlew test`.
- Stored bytes never change. `StoredRowsTest` keeps that rule, so do not edit its expected rows to make it pass.
- If you change the API, change the [API reference](website/src/content/docs/api-references) and the guide above too. Their examples run as tests:

```bash
./gradlew :server:test --tests '*DocumentTest'
```
