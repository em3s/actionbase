# Actionbase Standalone

One container with the Actionbase server and the three guide apps.

```bash
docker run -p 9300:9300 ghcr.io/kakao/actionbase:standalone
```

Open `http://localhost:9300` for the apps. The API is on the same port, under `/v4`.

## Build

Run this from the repository root. Only Docker is needed.

```bash
docker build -f docker/standalone/Dockerfile -t actionbase:standalone .
```

This build keeps data in memory, so it is gone when the container stops.

To use a storage module, pass its name. The server is built with that module and uses it by default.

```bash
docker build -f docker/standalone/Dockerfile --build-arg STORAGE=slatedb -t actionbase:standalone .
docker run -p 9300:9300 -v actionbase:/data actionbase:standalone
```

`ACTIONBASE_STORAGE_OPTIONS_URL` is `file:///data` by default. Other settings are environment variables too, such as `SERVER_PORT` and `ACTIONBASE_STORAGE_TYPE`.
