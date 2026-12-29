# Data sources

## WakaTime OAuth (optional)

WakaTime API keys are write-only: reads made with them answer `HTTP 403, API Keys are only for plugins, use your personal oauth token`. Cards with WakaTime data therefore need an OAuth token with the scopes `read_stats` and `read_summaries`, given in one of two ways:

- `WAKATIME_OAUTH_ACCESS_TOKEN`: an access token, used as is. Nothing is exchanged or rotated, so it survives restarts. When WakaTime rejects it, the API key path is used until `wakatime.oauth.retry-after-failure` (default 5 minutes) has passed.
- `WAKATIME_OAUTH_CLIENT_ID`, `WAKATIME_OAUTH_CLIENT_SECRET`, `WAKATIME_OAUTH_REFRESH_TOKEN` and `WAKATIME_OAUTH_REDIRECT_URI`: the refresh token is exchanged for an access token, kept in memory and renewed before it expires.

The access token wins when both are set. Without either, or when OAuth fails, the API key request is used.

| Variable | Purpose |
| --- | --- |
| `WAKATIME_OAUTH_ACCESS_TOKEN` | OAuth access token with `read_stats` and `read_summaries` |
| `WAKATIME_OAUTH_CLIENT_ID` | OAuth app client id |
| `WAKATIME_OAUTH_CLIENT_SECRET` | OAuth app client secret |
| `WAKATIME_OAUTH_REFRESH_TOKEN` | Refresh token from the authorization step |
| `WAKATIME_OAUTH_REDIRECT_URI` | Redirect URI of the authorization step; WakaTime requires it to match |
| `WAKATIME_STALE_AFTER` | Age after which WakaTime cards show a "data from &lt;date&gt;" note (default `24h`) |

WakaTime may rotate the refresh token. The newest one is kept only in memory, so update `WAKATIME_OAUTH_REFRESH_TOKEN` if OAuth stops working after a restart.

Requests for the WakaTime account that owns the API key and the OAuth token (`WAKATIME_KEY_OWNER`, default `n33miaz`) go to `/users/current`, so they do not depend on what the public profile shows. Both credentials must belong to that account: `/users/current` returns whichever account the credential belongs to. Other names keep `/users/<name>` and only get public data.

## Music source

`/api/music` reads from ListenBrainz by default. Its read API needs no key, and a ListenBrainz account can record Spotify plays. Last.fm stays available; since 1 December 2026 its read methods need a Last.fm Pro subscription on the account that owns the key.

| Variable | Default | Purpose |
| --- | --- | --- |
| `MUSIC_SOURCE` | `listenbrainz` | `listenbrainz` or `lastfm`; any other value stops the startup |
| `LISTENBRAINZ_USER` | not set | ListenBrainz account shown on the card. The card stays empty until it is set: the `user` parameter is a GitHub name and is not used to pick the ListenBrainz account |
| `LASTFM_API_KEY` | not set | Only for `MUSIC_SOURCE=lastfm` |

The card looks the same with both sources. For `7day` the top lists count the listens of the last seven days; longer periods use the ListenBrainz statistics (`1month` = `month`, `3month` = `quarter`, `6month` = `half_yearly`, `12month` = `year`, `overall` = `all_time`), which are updated once a day. With `7day` the play badge of the last track counts its plays in those seven days (Last.fm shows the lifetime count); with longer periods the badge is hidden. Covers come from the Cover Art Archive. `/api/status` keeps reporting the music source under `lastfm`.
