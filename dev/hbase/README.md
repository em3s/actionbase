# HBase for development

One HBase in a container, reached at `127.0.0.1:2181`. Actionbase creates its own tables.

```bash
docker compose up -d       # start
docker compose down        # stop, keep the data
docker compose down -v     # stop, delete the data
```

Then start a server on it, from the root of the repository:

```bash
./gradlew :server:bootRun -Pstorage=hbase --args='--actionbase.storage.type=hbase --actionbase.storage.options.hbase.zookeeper.quorum=127.0.0.1 --actionbase.storage.options.compression=GZ'
```

The HBase UI is at http://localhost:16010.
