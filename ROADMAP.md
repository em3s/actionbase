# Roadmap

No timeline commitments. Items may shift based on community feedback.

- 📦 `pub` Already built internally, needs open-source release or documentation
- 💪 `new` New development

## Done in v4

- [x] One storage for data and metadata. No MySQL
- [x] Storage without HBase: SlateDB and Redis
- [x] WAL and CDC to Kafka, HBase or S2
- [x] One API version, with documentation that runs as tests

## Features

- [ ] 💪 `new` Real-time top-N queries (leaderboards)
- [ ] 💪 `new` Cleanup of rows left by deleted collections

## Ecosystem

- [ ] 📦 `pub` Bulk loading pipeline (Spark)
- [ ] 📦 `pub` Consumer for `async` writes (Spark Streaming)
- [ ] 📦 `pub` Shadow testing (mirroring traffic to a test cluster)

## Production

- [ ] 📦 `pub` Provisioning guide for Kubernetes
- [ ] 📦 `pub` Operations and monitoring guide
- [ ] 📦 `pub` Zero-downtime migration (legacy to Actionbase)
- [ ] 💪 `new` Benchmarks of v4

## Not planned

- General-purpose graph queries, or queries of several steps
- Aggregations and analytics
- Building another storage engine

## Feedback

Have feedback on the roadmap? [Open an issue](https://github.com/kakao/actionbase/issues).
