# Actionbase

**One database for user interactions: follows, likes, recent views, related items.**<br />
**Counts and indexes are ready when you write. Reads are simple lookups.**

[![CI](https://img.shields.io/github/actions/workflow/status/kakao/actionbase/continuous-integration.yml?label=ci&style=flat-square)](https://github.com/kakao/actionbase/actions/workflows/continuous-integration.yml) [![Release](https://img.shields.io/github/v/release/kakao/actionbase?label=release&style=flat-square)](https://github.com/kakao/actionbase/releases) [![License](https://img.shields.io/badge/license-Apache%202.0-blue?style=flat-square)](https://opensource.org/licenses/Apache-2.0) [![Docs](https://img.shields.io/badge/docs-kakao.github.io%2Factionbase-green?style=flat-square)](https://kakao.github.io/actionbase/)

[Documentation](https://kakao.github.io/actionbase/) | [API](https://kakao.github.io/actionbase/api-references/) | [Migrate to v4](https://kakao.github.io/actionbase/operations/migrate-to-v4/) | [Why we built this](https://github.com/kakao/actionbase/issues/358) | [Production stories](https://kakao.github.io/actionbase/stories/)

## Why

Likes and follows look simple. At scale, teams keep rebuilding the same counters, caches and indexes for them. Actionbase does it once, for one shape: **who** did **what** to which **target**. It has served over a million requests per minute at Kakao, in the versions before v4 and on HBase.

v4 is a smaller rewrite. It keeps the stored rows, and needs one storage and nothing else.

## Quick start

```bash
docker run -p 8080:8080 ghcr.io/kakao/actionbase:standalone
```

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

More in the [Quick Start](https://kakao.github.io/actionbase/quick-start/).

Working with a coding agent? Point it at [`AGENTS.md`](https://kakao.github.io/actionbase/AGENTS.md). It helps the agent decide if Actionbase fits, and model the data.

## What it does

- **Write**: insert, update and delete edges and vertices. The largest `version` wins, so late and repeated writes are safe.
- **Read**: get, count, and scan in index order, from either end of an edge.
- **Queue**: send, poll and commit messages in partitions.
- **Log**: send every write (WAL) and change (CDC) to Kafka, HBase or S2, if you want.

It does not do general graph queries, analytics or transactions across edges. If a single database handles your load, that is the better choice.

## Pick a storage

| Storage | For                                         |
| ------- | ------------------------------------------- |
| HBase   | Large services with many servers            |
| SlateDB | One server, on local disk or object storage |
| Redis   | Append-only edges and queues                |
| Memory  | Tests and trials                            |

See [Storage Backends](https://kakao.github.io/actionbase/design/storage-backends/).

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

See the [Contributing Guide](CONTRIBUTING.md) and the [Roadmap](ROADMAP.md). For questions and ideas, open an [issue](https://github.com/kakao/actionbase/issues).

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
