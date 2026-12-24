# Actionbase Standalone

One container with the Actionbase server and the three guide apps. Run this from the repository root. Only Docker is needed.

```bash
docker build -f docker/standalone/Dockerfile -t actionbase:standalone .
docker run -p 127.0.0.1:8080:8080 actionbase:standalone
```

Open `http://localhost:8080` for the apps. The API is on the same port, under `/v4`. It has no authentication, so do not open the port to a network you do not trust.

The published `ghcr.io/kakao/actionbase:standalone` may still be a version before v4. Check with `curl http://localhost:8080/v4`, which v4 answers with its tenant.

## Another storage

The build above is for SlateDB. Add `--build-arg STORAGE=hbase` or `--build-arg STORAGE=redis` for another one, and give its options as arguments:

```bash
docker build -f docker/standalone/Dockerfile --build-arg STORAGE=redis -t actionbase:redis .
docker run -p 127.0.0.1:8080:8080 actionbase:redis --actionbase.storage.options.url=redis://redis.example.com:6379
```

Redis must be one server of version 6.2 or later, not a cluster. Before you keep real data in it, read [how Redis can lose data](https://em3s.github.io/actionbase/design/storage-backends/#redis).

The image sets `ACTIONBASE_STORAGE_TYPE` and `ACTIONBASE_STORAGE_OPTIONS_URL`. They win over an `application.yaml`, but not over arguments.

## Data

The server stores its data in `/data` with SlateDB. Mount a volume to keep it when the container is replaced.

```bash
docker run -p 127.0.0.1:8080:8080 -v actionbase:/data actionbase:standalone
```

To keep data in memory instead, set the storage type.

```bash
docker run -p 127.0.0.1:8080:8080 -e ACTIONBASE_STORAGE_TYPE=memory actionbase:standalone
```

## Redis

Build the Redis image from the repository root.

```bash
docker build -f docker/standalone/Dockerfile --build-arg STORAGE=redis -t actionbase:redis .
```

Run it with the URL of your Redis server.

```bash
docker run -p 8080:8080 -e ACTIONBASE_STORAGE_OPTIONS_URL=redis://redis.example.com:6379 actionbase:redis
```

The URL is required. Without it, the server uses the SlateDB default, `file:///data`, and fails to start. The host must be reachable from the container, where `localhost` is the container itself.

Redis stores only immutable edges and queues.
