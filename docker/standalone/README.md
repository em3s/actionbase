# Actionbase Standalone

One container with the Actionbase server and the three guide apps.

```bash
docker run -p 8080:8080 ghcr.io/kakao/actionbase:standalone
```

Open `http://localhost:8080` for the apps. The API is on the same port, under `/v4`.

## Build

Run this from the repository root. Only Docker is needed.

```bash
docker build -f docker/standalone/Dockerfile -t actionbase:standalone .
```

This makes the SlateDB image. Add `--build-arg STORAGE=hbase` or `STORAGE=redis` for another storage. Published ones are named `<version>-slatedb`, `<version>-hbase` and `<version>-redis`, and `standalone` is the latest SlateDB image.

## Data

The server stores its data in `/data` with SlateDB. Mount a volume to keep it when the container is replaced.

```bash
docker run -p 8080:8080 -v actionbase:/data ghcr.io/kakao/actionbase:standalone
```

To keep data in memory instead, set the storage type.

```bash
docker run -p 8080:8080 -e ACTIONBASE_STORAGE_TYPE=memory ghcr.io/kakao/actionbase:standalone
```
