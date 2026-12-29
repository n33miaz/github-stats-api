# Data source status

`GET /api/status` reports `ok`, `stale` or `failing` for `github`, `wakatime` and `lastfm`, with the age in seconds of the newest data, the time of the last failure and `lastError`, the HTTP status and provider error code of that failure (for example `HTTP 403, error 10`; the exception type when there was no HTTP answer; never the URL or the key). The overall `status` is the worst of the three. It does not call the upstream APIs.

- The state is kept in memory. After a restart every source is `stale` until the startup warm-up reaches it.
- `failing`: the latest call of at least one kind of data failed. `stale`: no data yet, or the newest data is older than the limit.
- Only calls for the configured owner count (`stats.owner`, or the first user of `stats.allowed-users` when it is not set). Calls for other allowed users do not change the result. For repositories, any successful fetch counts, but only the warm-up of the configured ones can record a failure. Made-up user names or repository names do not change the result.

| Application property | Default | Meaning |
| --- | --- | --- |
| `status.stale-after.github` | `9h` | Age after which GitHub data is stale |
| `status.stale-after.wakatime` | `9h` | Age after which WakaTime data is stale |
| `status.stale-after.lastfm` | `9h` | Age after which Last.fm data is stale |

## Scheduled check

The [`Source check`](../.github/workflows/source-check.yml) workflow calls the endpoint every 12 hours. When the API does not answer, or a source is not `ok`, after all attempts, it opens an issue labelled `source-check` (or comments on the open one). It closes the issue when everything is `ok`. Set these repository variables under *Settings > Secrets and variables > Actions > Variables*:

| Repository variable | Default | Meaning |
| --- | --- | --- |
| `SOURCE_CHECK_ENABLED` | not set | The workflow runs only when this is `true` |
| `STATS_API_URL` | not set | Base URL of the deployed API; required when enabled |
| `SOURCE_CHECK_ATTEMPTS` | `3` | Attempts before reporting a problem |
| `SOURCE_CHECK_RETRY_SECONDS` | `60` | Wait between attempts, to ride out a cold start |

To change the interval, edit the `cron` line of the workflow. Short intervals keep a free instance awake.
