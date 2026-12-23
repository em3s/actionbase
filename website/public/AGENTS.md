# Actionbase for agents

Actionbase is a database for relations: **who did what to which target**, such as likes, follows and orders. It updates counts and sorted indexes on each write, so an app can look them up. You call it over HTTP with JSON.

## Learn from Actionbase

You can use the rules and tests in your own database without installing Actionbase. Pick a behavior your app needs and turn it into a test before writing code.

For example, can a delayed like undo an unlike? Start each test with no likes. Apply these events for Alice and one product in arrival order. The numbers are versions. The results below are what v4 returns.

| Events                                          | Does Alice like it? | Count |
| ----------------------------------------------- | ------------------- | ----- |
| Like 100, retry like 100                        | Yes                 | 1     |
| Like 100, unlike 200, retry like 100            | No                  | 0     |
| Like 100, unlike 200, unlike 400, late like 300 | No                  | 0     |
| Like 100, unlike 100                            | No                  | 0     |
| Unlike 100, like 100                            | Yes                 | 1     |

In the third test, the second unlike leaves the count at zero, but forgetting version 400 would let the old like return. In PostgreSQL, one option is to keep an inactive row with its version and count only active rows. If you store a separate count, update it in the same transaction only when the active flag changes.

Trace [duplicate likes](https://em3s.github.io/actionbase/api-references/scenarios/#the-same-like-sent-twice-counts-once), [retries after deletion](https://em3s.github.io/actionbase/api-references/scenarios/#an-old-like-sent-again-does-not-undo-an-unlike) and [late likes](https://em3s.github.io/actionbase/api-references/scenarios/#a-second-unlike-is-idle-but-still-holds-back-older-likes) to [State.next](https://github.com/em3s/actionbase/blob/v4/codec/src/main/kotlin/com/kakao/actionbase/codec/State.kt#L17-L38). If a like and an unlike share a version, [the last to arrive wins](https://em3s.github.io/actionbase/api-references/scenarios/#of-a-like-and-an-unlike-with-the-same-version-the-last-to-arrive-wins) in v4. You can choose a different tie policy. State it and test both arrival orders.

See [how real rows and tests guided the v4 rewrite](https://em3s.github.io/actionbase/stories/engineering/lighter-with-agents/) and [how production data was checked](https://em3s.github.io/actionbase/stories/how-we-survived/). For the HTTP API, continue below. Our tests run the `curl` examples.

## 1. Start with PostgreSQL

Your first choice is one PostgreSQL. It does this job well with the right key and indexes:

```sql
CREATE TABLE follows (
  source text NOT NULL,
  target text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (source, target)
);
CREATE INDEX ON follows (source, created_at DESC);
CREATE INDEX ON follows (target, created_at DESC);
```

If that handles the load, stay with it. Do not add Actionbase for growth that is only a guess.

Consider Actionbase when all of these are true:

- You **measured** that reading or counting relations is the bottleneck, and better indexes or a counter table did not fix it.
- Every read is one of the three below, and is known now.
- The app does not need these writes in one transaction with its other data.

Keep users, products and payments in PostgreSQL, and move only the relations that hurt. Actionbase has no joins, no transactions across edges, no unique constraints, no sums and no search.

## 2. Model from the reads

Write down each question the app asks. It must be one of these:

| Question                             | Read  | Needs                               |
| ------------------------------------ | ----- | ----------------------------------- |
| Does alice follow bob?               | Get   | `source` and `target`               |
| How many people follow bob?          | Count | One end                             |
| Whom did alice follow, newest first? | Scan  | One end, and an index in that order |

Then pick a type:

| Data                                            | Type            | Reads            |
| ----------------------------------------------- | --------------- | ---------------- |
| On or off for a pair: likes, follows            | `edge`          | Get, count, scan |
| Many for a pair, each with its own `id`: orders | `multiEdge`     | Get, count, scan |
| Only added and listed: messages, view history   | `immutableEdge` | Scan             |
| One thing by its `id`: profiles                 | `vertex`        | Get              |

And the schema:

- **`source`** acts, **`target`** is acted on. They and `id` are `string` or `long`. Use stable IDs without commas, because a comma separates IDs in a URL.
- **`properties`** are `boolean`, `byte`, `short`, `int`, `long`, `float`, `double`, `string` or `object` (any JSON). They are nullable unless you set `"nullable": false`.
- **`indexes`**: one for each scan. First the fields you compare with `eq`, then the one you sort by. An `immutableEdge` needs exactly one.
- **`direction`**: the end you count and scan from, `out` (source), `in` (target) or `both`. The default is `both`, and `out` for an `immutableEdge`, which cannot have `both`.

Names of databases, collections and aliases use `a-z`, `0-9` and `_`, and start with a letter.

## 3. Use the API

These examples need a v4 server at `http://localhost:8080`, and `curl` 7.82 or later for `--json`. Run them in order.

No server yet? This starts the `v4-preview.1` release on `localhost`, with `curl` and either Java 25 or Docker:

```sh
curl -fsSLO https://github.com/em3s/actionbase/releases/download/v4-preview.1/try-v4.sh && bash try-v4.sh
```

It keeps the server running with data in memory, and uses only a database named `try`. Its last line is the command that stops the server: run it when you are done. If port 8080 is taken, set another with `PORT=18080 bash try-v4.sh`. The [Quick Start](https://em3s.github.io/actionbase/quick-start/) also shows a build from source.

```bash
curl http://localhost:8080/v4
```

```http
HTTP/1.1 200 OK

{"tenant": "actionbase"}
```

### Create

Make a database and a collection once. Each answers `201` with the full definition. The count at the end shows that the collection is ready.

```bash
curl --json '{"database": "social"}' http://localhost:8080/v4/databases
curl --json '{
  "collection": "follows",
  "schema": {
    "type": "edge",
    "source": {"type": "string"},
    "target": {"type": "string"},
    "properties": [{"name": "created_at", "type": "long", "nullable": false}],
    "indexes": [{"name": "recent", "fields": [{"name": "created_at", "order": "desc"}]}]
  }
}' http://localhost:8080/v4/databases/social/collections
curl 'http://localhost:8080/v4/databases/social/collections/follows/edges/count?source=alice'
```

```http
HTTP/1.1 200 OK

{"counts": [{"node": "alice", "count": 0}]}
```

### Insert

```bash
curl --json '{
  "operations": [
    {"op": "insert", "edge": {"version": 1766400000000, "source": "alice", "target": "bob", "properties": {"created_at": 1766400000000}}},
    {"op": "insert", "edge": {"version": 1766400001000, "source": "alice", "target": "carol", "properties": {"created_at": 1766400001000}}}
  ]
}' http://localhost:8080/v4/databases/social/collections/follows/edges
```

```http
HTTP/1.1 200 OK

{
  "results": [
    {"status": "created", "source": "alice", "target": "bob"},
    {"status": "created", "source": "alice", "target": "carol"}
  ]
}
```

`insert` creates the edge, or changes it if it is there. `update` only changes one that is there. Both keep the properties you leave out, and a `null` clears one. An `insert` always needs every property that is not nullable.

### Get

Commas ask for many at once, up to 1000 pairs. What does not exist is left out, so an empty list means no.

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/edges?source=alice&target=bob,dave'
```

```http
HTTP/1.1 200 OK

{
  "edges": [
    {"version": 1766400000000, "source": "alice", "target": "bob", "properties": {"created_at": 1766400000000}}
  ],
  "nextCursor": null
}
```

### Count

Give `source` or `target`, not both. A count takes no filter.

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/edges/count?target=bob,dave'
```

```http
HTTP/1.1 200 OK

{"counts": [{"node": "bob", "count": 1}, {"node": "dave", "count": 0}]}
```

### Scan

Give one `source` or one `target`, and the name of an index. `limit` is 1 to 1000, 25 by default.

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/indexes/recent/edges?source=alice&limit=1'
```

```http
HTTP/1.1 200 OK

{
  "edges": [
    {"version": 1766400001000, "source": "alice", "target": "carol", "properties": {"created_at": 1766400001000}}
  ],
  "nextCursor": "03___mS6WvwXNGNhcm9sAA"
}
```

For the next page, repeat the request with `nextCursor` as `cursor`. Stop only when it is `null`.

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/indexes/recent/edges?source=alice&limit=1&cursor=03___mS6WvwXNGNhcm9sAA'
```

```http
HTTP/1.1 200 OK

{
  "edges": [
    {"version": 1766400000000, "source": "alice", "target": "bob", "properties": {"created_at": 1766400000000}}
  ],
  "nextCursor": null
}
```

`range=created_at:gte:1766400000000` reads only a part of the index. The operators are `eq`, `gt`, `gte`, `lt`, `lte` and `bt`. Join conditions with `;`, in the order of the index fields. Only the last can use something other than `eq`. `filter` takes any property, but it drops edges after they are read, so a page can be empty and still have a `nextCursor`.

### Delete, late writes and repeats

`version` decides which write to an edge wins, not the order of arrival. Here a delete is followed by an older insert that comes late, and by a repeat of the delete.

```bash
curl --json '{
  "operations": [
    {"op": "delete", "edge": {"version": 1766400003000, "source": "alice", "target": "bob"}},
    {"op": "insert", "edge": {"version": 1766400002000, "source": "alice", "target": "bob", "properties": {"created_at": 1766400002000}}},
    {"op": "delete", "edge": {"version": 1766400003000, "source": "alice", "target": "bob"}}
  ]
}' http://localhost:8080/v4/databases/social/collections/follows/edges
```

```http
HTTP/1.1 200 OK

{
  "results": [
    {"status": "deleted", "source": "alice", "target": "bob"},
    {"status": "idle", "source": "alice", "target": "bob"},
    {"status": "idle", "source": "alice", "target": "bob"}
  ]
}
```

The count followed the delete:

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/edges/count?target=bob'
```

```http
HTTP/1.1 200 OK

{"counts": [{"node": "bob", "count": 0}]}
```

- Use the time of the event in milliseconds as `version`. Set it once, and keep it when you retry.
- Never send a constant. Give two different writes to one edge different versions, because with equal ones the last to arrive wins.
- Versions are kept per property. A late write can still fill in a property that no newer write has set.

### Other types

The paths follow `/v4/databases/{database}/collections/{collection}`.

| Type            | Write                                                                                          | Read by key         |
| --------------- | ---------------------------------------------------------------------------------------------- | ------------------- |
| `multiEdge`     | Add `id` to each edge. To delete, `id` and `version` are enough                                | `/edges?ids=1,2`    |
| `vertex`        | `POST /vertices`, with `"vertex": {"version", "id", "properties"}` in place of `edge`          | `/vertices?ids=a,b` |
| `immutableEdge` | No `update`. An `insert` always answers `created`. To delete, also send the index's properties | None                |

## 4. Handle errors

A request that does not fit the schema is refused as a whole:

```bash
curl --json '{
  "operations": [
    {"op": "insert", "edge": {"version": 1766400004000, "source": "alice", "target": "dave"}}
  ]
}' http://localhost:8080/v4/databases/social/collections/follows/edges
```

```http
HTTP/1.1 400 Bad Request

{"error": {"code": "bad_request", "message": "Property 'created_at' is required"}}
```

Creating something twice is a conflict:

```bash
curl --json '{"database": "social"}' http://localhost:8080/v4/databases
```

```http
HTTP/1.1 409 Conflict

{"error": {"code": "conflict", "message": "'social' already exists"}}
```

| You get                     | Do this                                                                  |
| --------------------------- | ------------------------------------------------------------------------ |
| `200`, an item with `error` | Send that item again with the same `version`. The others may have worked |
| `200`, an item with `idle`  | Nothing. It was a repeat, or a newer write won                           |
| `400`                       | Fix the request. Nothing was written, and a retry will not help          |
| `404`                       | Check the names. An edge that does not exist is not a `404`              |
| `409` on create             | Get the definition and compare it. Go on only if it is the one you want  |
| `409` on a read or write    | The database or collection is inactive. Ask a person                     |
| `500`, `503`, or no answer  | Wait, then send the same request again with the same `version`           |

**Always read `status` for each item in `results`.** The HTTP status is `200` even when an item failed.

## 5. Avoid these mistakes

| Mistake                                              | Instead                                                                    |
| ---------------------------------------------------- | -------------------------------------------------------------------------- |
| One `reactions` collection, and a count of one kind  | One collection for each number you show: `likes`, `saves`                  |
| A property `active: false` to turn an edge off       | `delete` it. The count and indexes follow                                  |
| Scan everything, then sort, filter or count in code  | An index for that order, or a count                                        |
| One request for each item on a page                  | One get and one count, with commas                                         |
| Views in an `edge`, to count every view              | An `edge` counts pairs. For events, use a `multiEdge` with an event `id`   |
| Trust that PostgreSQL and Actionbase change together | They do not. Record the write in PostgreSQL, and retry until it is applied |

Ask a person before these, because they are hard to undo:

- **Choosing** the type, `id`, `source`, `target`, `direction` and `storage` of a collection, or the type of a property. They cannot change later.
- **Adding an index.** It holds only edges written after it was added.
- **Adding a property.** It must be nullable, and `PUT` needs the full `schema`.
- **Deleting a collection.** Its rows stay, and show up again under the same name.

## 6. Storage and security

The storage is a setting of the server. Leave the `storage` field of a collection out, since it only names a table.

| Storage | Use it for                                                  | Know that                                                                                                      |
| ------- | ----------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| SlateDB | The first choice. Local disk or S3                          | Only one server can run, with no read-only servers next to it. Send many operations in one request             |
| HBase   | Many servers                                                | You run an HBase cluster. A write can fail halfway, and a retry may not repair its counts or indexes           |
| Redis   | Many servers, when all data fits in the memory of one Redis | No Redis Cluster. Without `appendonly yes`, `appendfsync always` and `noeviction`, it can lose answered writes |
| Memory  | Tests                                                       | Data is lost when the server stops                                                                             |

**Actionbase has no authentication.** Anyone who can reach the port can read, change and delete everything.

- Keep it on `127.0.0.1` or a private network. Never open it to the internet, and never call it from a browser.
- Let your backend call it, after it checks that the user may act as that `source`.
- `X-Actor-ID` is only a label for the audit fields and logs. The server does not check it.

## More

- [API reference](https://em3s.github.io/actionbase/_llms-txt/api.txt): every endpoint, also for aliases and queues
- [Storage settings](https://em3s.github.io/actionbase/design/storage-backends/)
- [All documentation](https://em3s.github.io/actionbase/llms-small.txt), shortened
