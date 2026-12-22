# Navidrome API v1 test server

Issue: https://github.com/goosepod/naviamp/issues/175

Naviamp tests the Navidrome API v1 (alpha, `/api/v1`) against a disposable server that follows
the upstream nightly image. The spec is served at `/api/v1/openapi.json`.

## Server

- Host: `entertain` (SSH alias; LAN address `192.168.10.8`), container `navidrome-test`, port `4534`.
- Base URL: `http://entertain:4534`. If the name does not resolve, use `http://192.168.10.8:4534`.
- Image: `deluan/navidrome:develop` (nightly), with `ND_DEVAPIV1=true`.
- Compose file: `/opt/docker/stacks/media-serving/compose.yml`, service `navidrome-test`.
- Data: `/opt/appdata/navidrome-test/data` (mounted at `/data`).
- Music: `/mnt/media/media/music/Various Artists`, read-only (mounted at `/music`).

The listening server `navidrome` (port 4533) is out of bounds. Never modify, pull, restart or
recreate it, and never point tests at it.

## Update to the latest nightly

`navidrome-test` updates itself every day at 05:00 Pacific. A user cron job on `entertain` runs
`/opt/docker/stacks/media-serving/update-navidrome-test.sh`, which:

- pulls the newest `deluan/navidrome:develop`
- recreates only `navidrome-test` when the image changed
- waits for `/api/v1/server` to answer
- removes the previous nightly image

It logs to `~/logs/navidrome-test-update.log`. Renovate is told to leave the `develop` tag
unpinned. To update right away, run the script by hand.

The manual equivalent runs on `entertain` from `/opt/docker`, through `stackctl` (the
supported interface, see `/opt/docker/STACKS.md`). Always scope it to `navidrome-test`:

```shell
cd /opt/docker
./stackctl --stack media-serving pull navidrome-test
./stackctl --stack media-serving up -d --no-deps navidrome-test
```

Do not run plain `docker compose` from the stack directory: it starts the container with empty
mounts and a blank database.

The image line lives in `/opt/docker`'s git repo (`stacks/media-serving/compose.yml`). Commit any
change there, otherwise `stackctl --git-update` will conflict.

Verify afterward:

```shell
curl -s localhost:4534/api/v1/server        # serverVersion, setupRequired must be false
curl -s -o /dev/null -w '%{http_code}\n' localhost:4534/api/v1/openapi.json   # 200
docker ps --format '{{.Names}} {{.Image}} {{.Status}}' | grep navidrome  # navidrome uptime unchanged
```

## Backup and restore

Before moving to a newer nightly, copy the data directory (a nightly may migrate the database):

```shell
cp -a /opt/appdata/navidrome-test/data /opt/appdata/navidrome-test/data.pre-<tag>-<date>
```

To restore, run these on entertain from `/opt/docker` (the backup taken before the first nightly is
`data.pre-develop-20261220`):

```shell
docker stop navidrome-test
mv /opt/appdata/navidrome-test/data /opt/appdata/navidrome-test/data.broken-<date>
cp -a /opt/appdata/navidrome-test/data.pre-develop-20261220 /opt/appdata/navidrome-test/data
./stackctl --stack media-serving up -d --no-deps navidrome-test
```

The verify commands above also run on entertain (they use `localhost`). If the image must roll back too, run
`git -C /opt/docker checkout -- stacks/media-serving/compose.yml` (before the change is committed
there) or revert the commit. The directory is owned by the normal user, so no `sudo` is needed.

## Test environment variables

Live tests read the server and test account from the environment and do nothing when the URL is
unset:

- `NAVIAMP_API_V1_TEST_URL` (for example `http://entertain:4534`)
- `NAVIAMP_API_V1_TEST_USER`
- `NAVIAMP_API_V1_TEST_PASSWORD`

The test account's credentials live only in the tester's environment. Never commit them, write them
to docs or logs, or pass them on a command line that is recorded.

## Running the live test

`NavidromeApiV1LiveTest` (in `providers/navidrome/src/jvmTest`) is opt-in. Set the three variables
above in your shell, then run:

```shell
./gradlew :providers:navidrome:cleanJvmTest :providers:navidrome:jvmTest --tests "*NavidromeApiV1LiveTest" -i
```

Without `NAVIAMP_API_V1_TEST_URL` both tests are skipped and no request is sent to any server.

### Reading the ID compatibility probe

`idCompatibilityProbe` takes the first 20 v1 tracks and first 20 v1 releases, then looks each one
up through the existing Subsonic client (`getSong.view` and `getAlbum.view`) using the v1 ID. A
lookup counts as a match when it returns an item with the same title or name. Failed lookups count
as mismatches. The test asserts nothing about the counts; it records them as one line:

```
ID_PROBE matched=<n>/<total> releasesMatched=<m>/<total>
```

Find the line in the `-i` console output, or in the `<system-out>` section of
`providers/navidrome/build/test-results/jvmTest/TEST-app.naviamp.provider.navidrome.v1.NavidromeApiV1LiveTest.xml`.
`matched` equal to `total` means v1 IDs are interchangeable with Subsonic IDs (the case where
playback, stream and cover-art URLs could keep using the Subsonic endpoints). Anything lower means
they differ and the v1 client needs its own stream and artwork handling. Post the line on #175.

If the library has no tracks or releases the probe prints `ID_PROBE EMPTY ...` instead, which is
inconclusive: add music to the test library and run it again.
