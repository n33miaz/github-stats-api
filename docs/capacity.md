# Capacity

How many profiles one instance can serve when `stats.allowed-users` lists more than the
owner. Every user spends the same GitHub, WakaTime and music source quotas and the same small
instance (free tier: 512 MB RAM, shared CPU).

## Method

- `src/test/java/com/n33miaz/stats/capacity/CapacityHarness.java` starts a stub of the
  upstream APIs on localhost, starts the application in the same JVM pointed at it
  (`github.graphql-url`, `github.rest-url`, `wakatime.base-url`, `listenbrainz.base-url`,
  `listenbrainz.cover-base-url`, `lastfm.base-url`), and
  loads a typical README for N made-up users. No real API is called and no real data is
  used; the application's own property files are not loaded (`spring.config.name=capacity`)
  and the keys are fake.
- Stub latency (plus up to 20% jitter) and payload size per call:

  | Call | Latency | Payload |
  |---|---|---|
  | GraphQL stats / contributions / languages / repository | 500 / 450 / 900 / 300 ms | 3 / 22 / 38 / 0.3 KB |
  | REST commit search | 400 ms | small |
  | WakaTime summaries / stats / all time | 450 / 500 / 300 ms | 5 KB per day / 9 KB / small |
  | ListenBrainz playing-now / listens (300 in the window) | 250 ms | under 1 KB / about 70 KB |
  | Last.fm methods | 250 ms | 1 to 3 KB |
  | Cover image (300x300 JPEG) | 120 ms | one fixed image |

- Card set per user: `/api/stats`, `/api/streak`, `/api/langs`, `/api/graph`, `/api/contrib`,
  `/api/music`, `/api/layout/pins` with three repositories (7 requests). Badges and the typing
  card call none of these APIs and are left out.
- Music source: ListenBrainz (the default) shows one configured listener on every card; Last.fm
  (`-Dmusic.source=lastfm`) shows each user's own account.
- Order: start, wait for the startup warm-up to finish (it refreshes the owner, a separate
  made-up user), one cold pass over all users (32 requests in flight), then three warm
  passes. Heap is read after `System.gc()`; cache entries come from Caffeine's
  `estimatedSize()`.
- JVM: `-Xmx400m -XX:ActiveProcessorCount=1`, Java 21, one fresh JVM per user count, on a
  12th Gen Intel i7 laptop. The CPU is not throttled to the free tier share, so latencies
  are a lower bound; CPU time per request is reported to scale them.

Run it with:

```sh
./mvnw -B test-compile dependency:build-classpath -Dmdep.outputFile=target/cp.txt
java -Xmx400m -XX:ActiveProcessorCount=1 \
  -cp "target/test-classes:target/classes:$(cat target/cp.txt)" \
  com.n33miaz.stats.capacity.CapacityHarness 20
```

(On Windows use `;` as the class path separator. Add `-Dmusic.source=lastfm` for Last.fm.)

## Results

| Users | Source | Requests per pass | Heap after GC, idle -> loaded | Non-heap | Cache entries | p95 cold | p95 warm | Upstream calls, cold pass | Upstream calls, 3 warm passes | Owner entries evicted |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | ListenBrainz | 7 | 28.7 -> 32.0 MB | 90 MB | 49 | 1261 ms | 39 ms | 13 | 0 | none |
| 5 | ListenBrainz | 35 | 29.6 -> 37.4 MB | 92 MB | 137 | 1599 ms | 123 ms | 65 | 0 | none |
| 20 | ListenBrainz | 140 | 28.9 -> 39.3 MB | 102 MB | 467 | 1057 ms | 84 ms | 260 | 0 | none |
| 50 | ListenBrainz | 350 | 29.6 -> 41.8 MB | 110 MB | 1123 | 1051 ms | 80 ms | 650 | 0 | `wakatime_summary` and its fallback |
| 1 | Last.fm | 7 | 28.8 -> 32.3 MB | 89 MB | 60 | 1872 ms | 32 ms | 27 | 0 | none |
| 20 | Last.fm | 140 | 29.7 -> 40.6 MB | 102 MB | 687 | 1714 ms | 101 ms | 540 | 0 | none |
| 50 | Last.fm | 350 | 30.0 -> 43.7 MB | 110 MB | 1671 | 1739 ms | 81 ms | 1364 | 0 | `wakatime_summary` and its fallback |

The results below were taken with a fixed 25 s wait instead: the 50 user Last.fm run includes 14
calls of the startup warm-up that had not finished when the cold pass began.

- Memory is not the limit: about 0.3 MB of heap per user, 44 MB at 50 users. The process working
  set was 315 to 380 MB of the 512 MB, measured on Windows with `-Xmx400m`. The container runs
  `java -jar` without `-Xmx`, so the JVM takes 25% of 512 MB (128 MB) as maximum heap; that still
  leaves about three times the measured need.
- CPU per request: 26 to 143 ms on a cold cache (the higher values include JIT warm-up), 6 to
  24 ms on a warm one.
- Cold p95 is dominated by the upstream latency; warm p95 stays under 125 ms up to 50 users.
- Cache size caps are the first hard limit. `wakatime_summary` holds 100 entries (two keys per
  user, four if the 30 and 90 day windows are used). At 50 users the owner's entries, including
  the fallback copies served when an API fails, were evicted by other users' entries. With
  Last.fm, `lastfm_recent` (50 entries) is also full at 50 users.

## Upstream calls per user

Cold calls per user: GitHub 8 GraphQL queries + 1 search (7 queries when the graph and
contribution cards do not miss at the same time), WakaTime 4, and with Last.fm 7 API calls + 7
image downloads. With ListenBrainz the music calls do not grow with the number of users.

The optional `/api/langs?focus=code` and `focus=hybrid` modes add at most 12 GitHub REST calls
per uncached weekly code fetch with the default call allowance. This includes the repository
list, commit lists and commit details, plus their further pages (repository listings full of
forks, commits above 300 files). The fetch still considers up to five owned repositories
and eight commits per repository, stopping upstream calls when the allowance is exhausted and
retaining the collected sample. Successful samples are cached for one hour per GitHub user,
shared by both modes and username case variants. Upstream failures and timeouts cache an empty
result for ten minutes, so both modes serve the time split without retrying GitHub during that
period. Usage-limit refusals do not populate the failure cache. At continuous demand, one fetch
per cache miss adds up to 12 REST calls per hour per user on success, or up to 72 per hour during
repeated failures. An overlapping owner and guest miss can start two fetches with separate
allowances before either fills the shared cache. The capacity measurements above use the default
language-card mode.

Calls per hour follow from the cache lifetimes. Upper bound: every card requested again as
soon as its cache entry expires. README traffic: cards fetched through GitHub's image proxy,
which keeps them for their `Cache-Control` max-age (1 h for stats cards, 5 min for music).

| Provider | Cache lifetime per call | Upper bound per user | README traffic per user |
|---|---|---|---|
| GitHub GraphQL | stats 1 h, streak and contributions 30 min, languages and pins 6 h | 5.7 points/h | 3.7 points/h |
| GitHub search | stats 1 h | 1/h | 1/h |
| WakaTime | summaries and stats 30 min, all time 2 h | 6.5/h | 3.5/h |
| Last.fm | recent track 45 s (2 calls), top lists 30 min (5 calls) | 170/h | 34/h |
| ListenBrainz (whole instance) | recent track 45 s (1 to 3 calls), 7 day lists 30 min (1 to 5 pages) | 250/h | 46/h |

The owner's warm-up runs every 4 hours: 18 calls with ListenBrainz (11 API calls and 7 image
downloads), 23 with Last.fm (16 and 7).

## Upstream limits

| Provider | Documented limit | Cost of our calls |
|---|---|---|
| GitHub GraphQL | 5,000 points per hour per token | 1 point each: the heaviest query asks for 100 repositories with 10 languages each, 1 + 100 = 101 requests, /100 = 1.01, rounded to 1; the others have one or no connection (minimum 1) |
| GitHub search | 30 requests per minute | 1 per call |
| WakaTime | fewer than 10 requests per second on average over any 5 minutes (36,000/h) | 1 per call |
| ListenBrainz | no fixed number; the current limit comes in `X-RateLimit-*` response headers; assumed ceiling of 1 call/s (3,600/h) | 1 per call |
| Last.fm | no published number; the API introduction warns against "several calls per second" sustained | assumed ceiling of 1 call/s (3,600/h) |

Safety margin: this instance plans for half of each limit (GitHub 2,500/h, WakaTime
18,000/h, ListenBrainz 1,800/h, Last.fm 1,800/h), because the same tokens may be used elsewhere, and keeps half of
that for the owner.

## Supported users

| Constraint | Other users, upper bound | Other users, README traffic |
|---|---|---|
| GitHub GraphQL, 1,250 points/h | 220 | 330 |
| WakaTime, 9,000 calls/h | 1,380 | 2,500 |
| Last.fm, 900 calls/h (only with `music.source=lastfm`) | 5 | 26 |
| ListenBrainz, 900 calls/h | not per user | not per user |
| Cache caps without evicting the owner | 24 (all graph windows) to 49 | 24 to 49 |
| Memory, CPU | at least 50 | at least 50 |

Conclusion: the current setup supports about **25 users** (owner included) with a 2x margin
on the planned budgets at README traffic, bounded by the `wakatime_summary` cache cap and, with
Last.fm, by its budget. With Last.fm and every card of every user requested non-stop, only 5
users besides the owner fit; above that the owner's reserve has to keep the owner whole while
other users get cached cards.

## Limits

Defaults come from the numbers above; each is a property. 0 disables a per-minute limit or a budget.

| Property | Default | Why |
|---|---|---|
| `stats.owner` | first of `stats.allowed-users` | always served fresh; the only user warmed every 4 hours. WakaTime is warmed and tracked by `/api/status` for `wakatime.key-owner` instead when that user is served |
| `stats.limits.max-users` | 10 | 2.5x below the 25 supported users and below the cache caps for the card set above; extra users are refused |
| `stats.limits.user-requests-per-minute` | 30 | cache-missing requests per user; a cold README is 6 (12 with light and dark variants). Above it the user gets cached cards, as anyone can name a user in a URL. A request naming several non-owner users counts once for each, and gets cached cards when any of them is above it |
| `stats.limits.ip-requests-per-minute` | 60 | cache-missing requests per client address (last `X-Forwarded-For` entry); never the owner, as GitHub's image proxy uses few addresses |
| `stats.limits.owner-reserve` | 0.5 | share of each hourly budget only the owner may spend |
| `stats.limits.upstream-per-hour.{github,wakatime,lastfm,listenbrainz}` | 2500 / 18000 / 1800 / 1800 | half of each limit above |
| `stats.limits.client-ip-header` | `X-Forwarded-For` | header the proxy in front sets; blank uses the peer address |
| `stats.limits.tracked-clients` | 10000 | users and addresses counted at once |
| `stats.limits.calls-per-fetch` | 12 | upstream calls allowed within one weekly code fetch (minimum 1) |
| `stats.limits.weekly-code-failure-minutes` | 10 | cache lifetime for failed or timed-out weekly code fetches |
| `stats.limits.reject-owner-over-limit` | `false` | anyone can name the owner in a URL, so over the limit the owner gets cached cards instead of `429` |
| `wakatime.missing-data-retry` | `1m` | `Cache-Control` lifetime of a card whose WakaTime data could not be read and has no cached copy, so proxies ask again soon |

Above the per-address limit the answer is `429` with `Retry-After`. Above the per-user limit, or
when only the owner's reserve is left for other users, the answer is the cached card (or the
loading placeholder) and the APIs are not called. Cached responses are never counted. The warm-up is never limited. A skipped
call is not reported as a failure by `/api/status`.

A request is the owner's when every user it names (`username`, `user`, `login`, `waka_user`) is
the owner; `waka_user` may also be `wakatime.key-owner`. A request that names no user counts as
the owner.

After deploying, check that `STATS_OWNER` is set, or that the owner is the first entry of
`STATS_ALLOWED_USERS`.

## Open risks

- The owner is identified by the URL only. Someone requesting uncached cards in the owner's name
  can use up the owner's per-minute allowance and reserve; the owner then gets cached cards.
  The same applies to another user's per-minute allowance: new or expired cards of that user
  are then served from the cache, or as the placeholder, until the minute ends.
- The `/music` `period` (Last.fm) and pin repository names are free values, and each new value is
  a new cache key; within the per-user limit they can still fill a cache and evict the owner's
  entries.
- The per-address limit trusts the last `X-Forwarded-For` entry, so the app must be reachable
  only through the proxy that sets it; a client with direct access can choose its own address.
  Where the app is exposed directly, set `stats.limits.client-ip-header` to blank. If the host
  puts more than one proxy in front, clients share an address and its limit.
