# Testing

We write few tests. Each one keeps one rule that must not break. If an end-to-end test already shows a rule, do not add a unit test for it.

## Given, when, then

Cases are data. Write them in YAML with `@ObjectSource`, so that a reader understands the rule from the YAML alone.

```kotlin
@ObjectSourceParameterizedTest
@ObjectSource(file = "storage-contract.yaml")
fun `every storage gives the same answer to the same operation`(
    given: List<Step>,
    `when`: Step,
    then: Any,
) { ... }
```

```yaml
- name: putIfAbsent keeps a value that is already there
  given: [{ putIfAbsent: { lock: alice } }]
  when: { putIfAbsent: { lock: bob } }
  then: false
```

- `name` says the rule in one plain sentence. The name of the function says what its rules have in common.
- `given`, `when` and `then` become the parameters with the same names.
- One case shows one rule. Leave out fields that do not matter.
- Write the expected value as it is. Do not compute it.
- Tell the same story as the documentation: alice likes a phone. No `foo`, no `test1`.
- No mocks. Use the memory storage, or a real one.
- Put short cases in the annotation, and long ones in a file under `src/test/resources`.

`ObjectSource` is in the test fixtures of `codec`.

## What we test

| Test                          | Rule                                                      |
| ----------------------------- | --------------------------------------------------------- |
| `StoredRowsTest` in `codec`   | Stored bytes never change                                 |
| `StorageContract` in `engine` | Every storage gives the same answer to the same operation |
| `ScenarioTest` in `server`    | The API behaves as promised, also when a request is wrong |
| `DocumentTest` in `server`    | The documentation is true                                 |

A new storage extends `StorageContract` and runs it against the real thing.

## Documentation is a test

`DocumentTest` runs the examples of the Quick Start and the [API References](website/src/content/docs/api-references) from top to bottom. An example is a `bash` block that starts with `curl`, followed by an `http` block with the status and the whole body. Only times and ULIDs may differ.

It also compares the endpoints of the server with the tables in the documentation. So a new endpoint needs a row in a table.

## Tests write documentation

When every case of `ScenarioTest` passes, `./gradlew :server:test` writes them to `server/build/scenarios.md` with the real requests and replies. If a case fails or is left out, there is no file. A new case needs only YAML, and a new file in `scenarios` also needs a function in `ScenarioTest`. Look up how the API behaves by its rule or its path:

```bash
grep -n '^##' server/build/scenarios.md
grep -A 14 '^### an unlike that arrives late' server/build/scenarios.md
```

To run the server tests and update the [API Scenarios](website/README.md#update-the-api-scenarios-page) page of the website, run `./gradlew :server:syncScenarios`. Every deployment of the website does the same.

## Running

```bash
./gradlew test
./gradlew :server:test --tests '*DocumentTest'
```

The server tests use the memory storage. To use another one, start from an empty storage and pass its settings:

```bash
./gradlew :server:test --tests '*DocumentTest' -Pstorage=slatedb \
  -Dactionbase.storage.type=slatedb \
  -Dactionbase.storage.options.url=file:///tmp/actionbase-test
```

For Redis, set `redis` in both places, and the `url` of an empty Redis that is only for tests. `:storage-redis:test` needs Docker and starts a Redis of its own.

CI runs the server tests on every storage.
