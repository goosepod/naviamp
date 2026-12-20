# Navidrome API v1 spec snapshot

`openapi.json` is the OpenAPI document exactly as served by `GET /api/v1/openapi.json`
(unmodified, so the drift tool compares like with like).

- Server version: `0.65.0-SNAPSHOT (129b6bba)` (from `GET /api/v1/server`)
- Spec version: `1.0.0`
- Captured: 2026-12-20, from the nightly `navidrome-test` server (`docs/testing/navidrome-api-v1.md`)

## Refreshing

1. Run the drift tool against the test server:
   `./gradlew :tools:navidrome-api-v1-diff:run --args="providers/navidrome/api-v1/openapi.json $NAVIAMP_API_V1_TEST_URL"`
   It prints added or removed operations, schema field changes and stability changes. It exits 2
   when an operation was promoted to `beta` or `stable`.
2. Review the diff and decide what the client needs.
3. Re-capture: `curl -sf "$NAVIAMP_API_V1_TEST_URL/api/v1/openapi.json" -o providers/navidrome/api-v1/openapi.json`
   and update the version and date above.
4. Commit the snapshot together with the client changes it requires.
