# Actionbase

**One database for user interactions: follows, likes, recent views, related items.**<br />
**Counts and indexes are ready when you write. Reads are simple lookups.**

[![CI](https://img.shields.io/github/actions/workflow/status/em3s/actionbase/continuous-integration.yml?branch=v4&label=ci&style=flat-square)](https://github.com/em3s/actionbase/actions/workflows/continuous-integration.yml?query=branch%3Av4) [![Release](https://img.shields.io/badge/preview-v4--preview.1-orange?style=flat-square)](https://github.com/em3s/actionbase/releases/tag/v4-preview.1) [![License](https://img.shields.io/badge/license-Apache%202.0-blue?style=flat-square)](https://opensource.org/licenses/Apache-2.0) [![Docs](https://img.shields.io/badge/docs-em3s.github.io%2Factionbase-green?style=flat-square)](https://em3s.github.io/actionbase/)

[Documentation](https://em3s.github.io/actionbase/) | [API](https://em3s.github.io/actionbase/api-references/) | [Migrate to v4](https://em3s.github.io/actionbase/operations/migrate-to-v4/) | [Why we built this](https://github.com/kakao/actionbase/issues/358) | [Production stories](https://em3s.github.io/actionbase/stories/)

This is a preview of v4, developed in [em3s/actionbase](https://github.com/em3s/actionbase/tree/v4), a fork of the original [kakao/actionbase](https://github.com/kakao/actionbase).

## Do you need it?

> If one PostgreSQL instance is enough, use PostgreSQL.<br />
> Actionbase is built for what comes next.

PostgreSQL is the default. Look at Actionbase when a service you already run has a relation read, such as a like count, that is still the bottleneck after you tuned it. Then:

1. Keep PostgreSQL as the source of truth.
2. Copy that one relation to Actionbase.
3. Compare the answers, the latency and the cost under your own load.
4. Switch that one read, or drop the copy.

[For RDB Users](https://em3s.github.io/actionbase/for-rdb-users/) has the SQL next to the API calls, and the trade-offs. Must you reload whole relations in a fixed time? See [when PostgreSQL is still enough](https://em3s.github.io/actionbase/guides/decide-on-bulk-loads/). v4 has no bulk loader.

## Why

Likes and follows look simple. At scale, teams keep rebuilding the same counters, caches and indexes for them. Actionbase does it once, for one shape: **who** did **what** to which **target**.

Versions before v4 have run in production at Kakao for years, on HBase. See the [earlier benchmarks](https://em3s.github.io/actionbase/operations/benchmarks/) and the [local v4 experiments](https://github.com/em3s/actionbase/issues/1#issuecomment-7996199446) for the workloads each version ran.

[We rewrote Actionbase for v4](https://em3s.github.io/actionbase/stories/engineering/lighter-with-agents/) to keep the stored rows and run on one storage backend. We also wanted the rules to be easy to study. Even if you stay on PostgreSQL, [give your agent a scenario](https://em3s.github.io/actionbase/llms-txt/#learn-from-actionbase) to test against your own code.

## Quick start

With `curl`, and Java 25 or Docker:

```sh
curl -fsSLO https://github.com/em3s/actionbase/releases/download/v4-preview.1/try-v4.sh && bash try-v4.sh
```

It starts the `v4-preview.1` server on `localhost:8080`, then writes and reads a first edge. Data is in memory, and the last line printed is the command that stops the server. The [Quick Start](https://em3s.github.io/actionbase/quick-start/) has more, such as another port or a build from source.

Then try it by hand, with `curl` 7.82 or later:

```bash
API=http://localhost:8080/v4/databases

curl --json '{"database": "shop"}' $API
curl --json '{
  "collection": "likes",
  "schema": {"type": "edge", "source": {"type": "string"}, "target": {"type": "string"}}
}' $API/shop/collections

curl --json '{
  "operations": [{"op": "insert", "edge": {"version": 1, "source": "alice", "target": "phone"}}]
}' $API/shop/collections/likes/edges

curl "$API/shop/collections/likes/edges?source=alice&target=phone"   # does alice like the phone?
curl "$API/shop/collections/likes/edges/count?target=phone"          # how many people do?
```

Working with a coding agent? Point it at [`AGENTS.md`](https://em3s.github.io/actionbase/AGENTS.md). It helps the agent decide if Actionbase fits, and model the data.

## What it does

- **Write**: insert, update and delete edges and vertices. The largest `version` wins, so late and repeated writes are safe.
- **Read**: get, count, and scan in index order, from either end of an edge.
- **Queue**: send, poll and commit messages in partitions.
- **Log**: send every write (WAL) and change (CDC) to Kafka, HBase or S2, if you want.

It does not do general graph queries, analytics or transactions across edges. It has no authentication, so keep it on a private network or behind a gateway.

## Pick a storage

| Storage | For                                           |
| ------- | --------------------------------------------- |
| HBase   | Large services with many servers              |
| SlateDB | One server, on local disk or object storage   |
| Redis   | Many servers on one Redis, data in its memory |
| Memory  | Tests and trials                              |

See [Storage Backends](https://em3s.github.io/actionbase/design/storage-backends/).

## Code

| Module                                              | What it is                                              |
| --------------------------------------------------- | ------------------------------------------------------- |
| `codec`                                             | Model, state and row encoding. Runs on Java 8 for Spark |
| `engine`                                            | Definitions, mutations, queries and queues              |
| `server`                                            | REST API on Spring WebFlux                              |
| `storage-hbase`, `storage-slatedb`, `storage-redis` | Storage backends                                        |
| `log-kafka`, `log-s2`                               | WAL and CDC. The HBase one is in `storage-hbase`        |
| `cli`                                               | Command-line client, in Go                              |

## Contribute

See the [Contributing Guide](CONTRIBUTING.md) and the [Roadmap](ROADMAP.md). For questions and ideas, open an [issue](https://github.com/em3s/actionbase/issues).

There is also a talk: [Actionbase at if(kakaoAI) 2024](https://www.youtube.com/watch?v=8-hVAFVHISE) (YouTube, Korean).

## License

This software is licensed under the [Apache 2 license](LICENSE).

Copyright 2026 Kakao Corp. <http://www.kakaocorp.com>

Licensed under the Apache License, Version 2.0 (the "License"); you may not
use this project except in compliance with the License. You may obtain a copy
of the License at http://www.apache.org/licenses/LICENSE-2.0.

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
License for the specific language governing permissions and limitations under
the License.
