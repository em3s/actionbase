# Actionbase CLI

The Actionbase CLI calls the v4 API, loads example data and moves metadata from v3.

## Usage

```bash
actionbase get databases
actionbase post databases '{"database": "shop"}'
actionbase post databases/shop/collections @likes.json
actionbase get 'databases/shop/collections/likes/edges?source=alice&target=phone'
actionbase put databases/shop/collections/likes '{"active": false}'
actionbase delete databases/shop/collections/likes
```

A path without a leading slash is below `/v4/`. The server is `--host`, then `$ACT_HOST`,
then `http://localhost:8080`. `$ACT_API_KEY` is sent as the `Authorization` header.

### Loading a file

`actionbase load data.yaml` sends a list of requests in order and stops at the first failure.
Creating what already exists is skipped. `__CURRENT_TIMESTAMP__` becomes the time in milliseconds.

```yaml
- path: /v4/databases
  body: {database: shop}
- path: /v4/databases/shop/collections
  body:
    collection: likes
    schema: {type: edge, source: {type: string}, target: {type: string}}
- path: /v4/databases/shop/collections/likes/edges
  body:
    operations:
      - {op: insert, edge: {version: __CURRENT_TIMESTAMP__, source: alice, target: phone}}
```

### Moving metadata from v3

```bash
actionbase metadata export --from http://old-server:8080 > metadata.yaml
actionbase metadata import --to http://new-server:8080 --dry-run metadata.yaml
actionbase metadata import --to http://new-server:8080 metadata.yaml
```

Export only reads. What v4 cannot hold (groups, caches, prepared queries, names it rejects) is
listed on standard error. Pass `--namespace` when a v3 storage does not name its HBase namespace.
Import skips what is already the same, never overwrites what differs, and exits non-zero for it.

## Development

Go 1.21 or later.

```bash
make build   # build/actionbase
make test
```

## Release Guide

Releases are automated by the [Release CLI workflow](../.github/workflows/release-cli.yml).

### 1. Push a Version Tag

```bash
git tag cli/1.0.0
git push origin cli/1.0.0
```

Use the `cli/X.Y.Z` form with no `v` prefix. The CLI prepends `v` itself when reporting
`--version`, and this matches the existing `cli/0.0.1` tag.

### 2. Publish the Draft Release

The workflow cross-compiles every platform, packages the archives, and attaches them to a
**draft** release:

- `actionbase_{VERSION}_darwin_amd64.tar.gz`
- `actionbase_{VERSION}_darwin_arm64.tar.gz`
- `actionbase_{VERSION}_linux_amd64.tar.gz`
- `actionbase_{VERSION}_windows_amd64.zip`
- `checksums.txt`

Each archive holds a single directory named after the archive, with the binary inside.

Review the draft, write the release notes, and click **Publish**. Leave *Set as the latest
release* unchecked, so the badge stays on the server release.

Afterwards, update `Formula/actionbase.rb` to point at the new tag. Its `sha256` is the hash
of GitHub's generated **source** tarball, not of any archive listed in `checksums.txt`:

```bash
curl -sL https://github.com/kakao/actionbase/archive/refs/tags/cli/1.0.0.tar.gz | shasum -a 256
```

To reproduce the archives locally:

```bash
cd cli
make package VERSION=1.0.0
```
