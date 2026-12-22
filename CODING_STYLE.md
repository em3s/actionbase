# Coding Style

This document captures the parts of Actionbase's coding style that are
settled. Other conventions exist in the codebase but have not yet been
formalized here; until they are, mirror the surrounding code.

## Dataflow as the program

Business logic in Actionbase is data being transformed: requests become
events, events get encoded, encoded data is written, and a response is
shaped from the result. Write this as a single pipeline so the flow reads
top-to-bottom in one place.

```kotlin
// GOOD: one chain, readable in one pass.
Mono
    .fromCallable {
        val collection = catalog.collection(database, name)
        val ctx = Context(collection, storage.table(collection.storage), name, origin, mode ?: collection.mode, lock)
        ctx to operations.map { ctx.toChange(it) }
    }.flatMap { (ctx, changes) ->
        wal
            .append(changes.map { it.record })
            .thenMany(Flux.fromIterable(changes.groupBy { it.record.key }.values))
            .flatMap { group -> readModifyWrite(ctx, group) }
            .collectList()
            .map { groups -> groups.flatten().map { it.toResult(ctx.schema) } }
    }
```

When two paths share most of their flow, push the differences into
parameters and keep the shared chain intact. A small amount of duplication
is acceptable if it preserves a clear, single-pass read.

```kotlin
// BAD: a generic runner with the real flow trapped in a lambda that the
// caller passes in. The reader must jump from the caller to the runner to
// the lambda and back to follow one flow.
runMutation(
    changes = changes,
    applyGroup = { key, group -> lock(key) { read(key).next(group).write() } },
).map { toResults(it) }
```

This rule decides most code-review questions about structure: prefer the
shape that lets the next reader follow the flow without jumping.

Three habits keep a chain easy to read:

- Name a value in the middle with `val`. Do not nest `.let` to avoid one;
  keep `.let` for short cases such as null handling.
- Do not scatter the flow over private functions of two or three lines.
  Extract a function only if its name is a step, like `readModifyWrite`.
- Use short verbs and plain nouns: `ctx`, `group`, `key`, `before`, `after`.

## Spring WebFlux

The framework choice follows from the principle above. `Mono` and `Flux`
express a transformation pipeline in code that visibly matches the
dataflow; reactive operators compose into a chain that reads in one pass.
New code in Actionbase follows this style.

## Less code

All code is Kotlin. Leave out comments, options nobody uses and
abstractions with one user. A good name explains more than a comment.

## Formatting

Enforced by Spotless + ktlint. Before submitting, run:

```bash
./gradlew spotlessApply
```

CI runs `spotlessCheck` and fails if formatting is not applied.
