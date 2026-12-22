# Actionbase for agents

Read this when you choose a database for an app, or design data for Actionbase. First decide if it fits. Then model the data from the reads.

Actionbase stores **who did what to which target**: likes, follows, wishes, views, orders, messages. It updates counts and sorted indexes on each write, so every read is a short lookup. You call it over HTTP with JSON.

## 1. Decide

Use Actionbase when all of these are true:

- The data is a relation between two things, or a list that belongs to one thing.
- The reads are known now, and each one is a **get**, a **count** or a **scan** (see step 2).
- It is large or busy enough that `COUNT(*)`, `ORDER BY ... LIMIT` or sharding hurts, or soon will.

Otherwise, choose something else and say why:

| Need                                                              | Choose                            |
| ----------------------------------------------------------------- | --------------------------------- |
| One database handles the load well                                | Stay with PostgreSQL or MySQL     |
| Transactions over many rows, joins, unique constraints            | PostgreSQL or MySQL               |
| Nested documents, queries that are not known yet                  | MongoDB, or PostgreSQL with JSONB |
| Sums, averages, reports                                           | An analytics database             |
| Full-text or vector search                                        | A search engine or PostgreSQL     |
| Paths through a graph, such as "bought by people who bought this" | A graph database, or a batch job  |

Actionbase works **next to** the main database. Keep users, products and payments there, and move only the relations that grow. Do not move a whole app.

## 2. List the reads

Write down every screen or job and the question it asks. Each question must become one of these:

| Question                           | Read  | Needs                               |
| ---------------------------------- | ----- | ----------------------------------- |
| Does alice like the phone?         | Get   | `source` and `target`               |
| How many people like the phone?    | Count | One end                             |
| What did alice like, newest first? | Scan  | One end, and an index in that order |

If a question fits none of them, change the model (step 4) or answer it from another database. Never plan to read everything and filter in the app.

## 3. Pick a type

| Ask                                                        | Type            |
| ---------------------------------------------------------- | --------------- |
| Is it on or off for a pair? Likes, follows, wishes         | `edge`          |
| Can a pair have many, each with an ID? Orders, gifts       | `multiEdge`     |
| Is it only added and listed, never counted? Messages, logs | `immutableEdge` |
| Is it one thing found by its ID? Profiles                  | `vertex`        |
| Do workers take items in order?                            | A queue         |

An `immutableEdge` has no get and no count. A `vertex` has only get.

Then fill in the schema:

- **`source`** is who acts, **`target`** is what it acts on. Use stable IDs, not names.
- **`type`** is `string` or `long` for `source`, `target` and `id`. For a property it is `boolean`, `byte`, `short`, `int`, `long`, `float`, `double`, `string` or `object` (JSON).
- **`properties`** hold only what you show or sort by with the relation. Keep the rest in the main database.
- **`indexes`**: one for each scan. First the fields you compare with `eq`, then the one you sort by. Leave `indexes` out if you never scan.
- **`direction`**: which ends you count or scan from. `both` is the default for `edge` and `multiEdge`. With `out` (from the source) or `in` (from the target), each write stores half as many index and count rows. Get works with any of them.

And in each write:

- **`version`**: the time of the event in milliseconds. The largest one wins, so late and repeated writes are safe. Do not send a constant.
- **`op`**: `insert` creates the edge, or changes it if it is there. `update` never creates one. Both change only the properties you send, and a `null` clears one. `delete` removes the edge.

## 4. Patterns

**Counting one kind.** A count covers all edges of one end, and takes no filter.

- Wrong: `reactions` with a property `type`, then count where `type` is `like`.
- Right: one collection for each number you show: `likes`, `saves`.

**Counting by time.** There is no time window. Put the time in the target of an `edge`, and add up a few counts.

- Wrong: scan all views of the phone and count the last hour in the app.
- Right: `target` is `phone@2026-12-22T10`, with `direction` `in`. If `source` is the user, you count people. If it is an ID of the event, you count events.

**Turning something off.** Delete the edge. The count and the indexes follow.

- Wrong: update a property `active` to `false`. The count does not change.
- Right: `delete` with a newer `version`.

**A chat or an activity log.** An `immutableEdge` from the conversation to the message, with one index on time. Scan it with `limit` and `cursor`. Sending the same message again with the same index values adds nothing.

**A list by last activity.** An `edge` from the user to the conversation, with an index on `last_active_at`. Insert it again on each message. The old index row is replaced.

**A feed of the people you follow.** There are no joins. Scan whom alice follows, scan the latest posts of each, and merge a small number in the app. If one page needs hundreds of scans, write each post to its followers' feeds instead.

**Details of the listed items.** Scan for IDs, then read the details from the main database in one query, or from a `vertex` collection.

## 5. Example

Reads: does alice follow bob, how many followers does bob have, whom did alice follow most recently.

One `edge` collection, both directions, one index:

```bash
curl --json '{"database": "social"}' http://localhost:8080/v4/databases
curl --json '{
  "collection": "follows",
  "schema": {
    "type": "edge",
    "source": {"type": "string"},
    "target": {"type": "string"},
    "properties": [{"name": "created_at", "type": "long"}],
    "indexes": [{"name": "recent", "fields": [{"name": "created_at", "order": "desc"}]}]
  }
}' http://localhost:8080/v4/databases/social/collections
curl --json '{
  "operations": [
    {"op": "insert", "edge": {"version": 100, "source": "alice", "target": "bob", "properties": {"created_at": 100}}},
    {"op": "insert", "edge": {"version": 110, "source": "alice", "target": "carol", "properties": {"created_at": 110}}}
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

Get:

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/edges?source=alice&target=bob'
```

```http
HTTP/1.1 200 OK

{
  "edges": [{"version": 100, "source": "alice", "target": "bob", "properties": {"created_at": 100}}],
  "nextCursor": null
}
```

Count:

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/edges/count?target=bob'
```

```http
HTTP/1.1 200 OK

{"counts": [{"node": "bob", "count": 1}]}
```

Scan:

```bash
curl 'http://localhost:8080/v4/databases/social/collections/follows/indexes/recent/edges?source=alice&limit=1'
```

```http
HTTP/1.1 200 OK

{
  "edges": [{"version": 110, "source": "alice", "target": "carol", "properties": {"created_at": 110}}],
  "nextCursor": "03________-RNGNhcm9sAA"
}
```

Send `nextCursor` back as `cursor` for the next page. `null` means the end.

More ways to ask:

- **From the other end**: give `target=bob` instead of `source` to scan who follows bob.
- **Part of an index**: `range=created_at:gte:100`. The operators are `eq`, `gt`, `gte`, `lt`, `lte` and `bt`, and only the last field of a range can use one other than `eq`.
- **Many at once**: use commas. `source=alice&target=bob,carol` gets both edges, and `target=bob,carol` counts both. So a page of 20 items needs one get and one count.

For `multiEdge`, `vertex` and queues, see the API below.

## 6. Before you finish

- Every read from step 2 is one get, count or scan. If a screen needs more, say how many calls.
- Every index is used by a scan. Remove the others, because each one costs a write.
- The code checks `status` for each item in `results`. One request can hold items that worked and items that failed.
- Writes to the main database and to Actionbase are not one transaction. The app sends a failed write again with the same `version`.
- The app is the only one that can reach the server, or a gateway is in front. Actionbase has no authentication.

These are hard to undo. Ask a person first:

- The type, `direction`, `source`, `target` and `storage` of a collection, and the type of a property, cannot change.
- A property added later must be nullable.
- A new index holds only edges written after it was added.
- Deleting a collection, or a range of immutable edges.

## Storage

The server is started with one of these. It is not part of a collection. (The `storage` field of a collection only names a table. Leave it out.)

| Storage | Use it for                           | Know that                                                                          |
| ------- | ------------------------------------ | ---------------------------------------------------------------------------------- |
| SlateDB | Starting out, one server, disk or S3 | Only one server can run. Each write waits 0.1 to 0.2 s, but many can wait together |
| HBase   | Many servers, heavy writes           | You run an HBase cluster                                                           |
| Redis   | Immutable edges and queues           | Other types are refused                                                            |
| Memory  | Tests                                | Data is lost when the server stops                                                 |

To try it: `docker run -p 8080:8080 ghcr.io/kakao/actionbase:standalone`

## More

- Schema: https://kakao.github.io/actionbase/design/schema/
- API: https://kakao.github.io/actionbase/_llms-txt/api.txt
- Move existing rows: bulk load with the `codec` library, or send them as `insert` with their old times as `version`
- Everything else: https://kakao.github.io/actionbase/llms-small.txt
