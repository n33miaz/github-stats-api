# Capacity

How many profiles one instance can serve when `stats.allowed-users` lists more than the
owner. Every user spends the same GitHub, WakaTime and Last.fm quotas and the same small
instance (free tier: 512 MB RAM, shared CPU).

## Method

- `src/test/java/com/n33miaz/stats/capacity/CapacityHarness.java` starts a stub of the three
  APIs on localhost, starts the application in the same JVM pointed at it
  (`github.graphql-url`, `github.rest-url`, `wakatime.base-url`, `lastfm.base-url`), and
  loads a typical README for N made-up users. No real API is called and no real data is
  used; the application's own property files are not loaded (`spring.config.name=capacity`)
  and the keys are fake.
- Stub latency (plus up to 20% jitter) and payload size per call:

  | Call | Latency | Payload |
  |---|---|---|
  | GraphQL stats / contributions / languages / repository | 500 / 450 / 900 / 300 ms | 3 / 22 / 38 / 0.3 KB |
  | REST commit search | 400 ms | small |
  | WakaTime summaries / stats / all time | 450 / 500 / 300 ms | 5 KB per day / 9 KB / small |
  | Last.fm methods | 250 ms | 1 to 3 KB |
  | Cover image (300x300 JPEG, distinct per user and artist) | 120 ms | one fixed image |

- Card set per user: `/api/stats`, `/api/streak`, `/api/langs`, `/api/graph`, `/api/music`,
  `/api/layout/pins` with three repositories (6 requests). Badges and the typing card call
  none of the three APIs and are left out.
- Order: start, wait 25 s for the startup warm-up (it refreshes the owner, a separate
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

(On Windows use `;` as the class path separator.)

## Results

| Users | Requests per pass | Heap after GC, idle -> loaded | Non-heap | Cache entries | p95 cold | p95 warm | Upstream calls, cold pass | Upstream calls, 3 warm passes | Owner entries evicted |
|---|---|---|---|---|---|---|---|---|---|
| 1 | 6 | 27.8 -> 30.8 MB | 86 MB | 60 | 1813 ms | 14 ms | 26 | 0 | none |
| 5 | 30 | 28.5 -> 37.1 MB | 93 MB | 192 | 2441 ms | 73 ms | 130 | 0 | none |
| 20 | 120 | 27.6 -> 39.5 MB | 103 MB | 687 | 1634 ms | 81 ms | 520 | 0 | none |
| 50 | 300 | 27.6 -> 41.9 MB | 110 MB | 1671 | 1569 ms | 69 ms | 1300 | 0 | `wakatime_summary`, `lastfm_recent` and both fallbacks |

- Memory is not the limit: about 0.3 MB of heap per user, 42 MB at 50 users. Note that the
  container runs `java -jar` without `-Xmx`, so the JVM takes 25% of 512 MB (128 MB) as
  maximum heap; that still leaves three times the measured need.
- CPU per request: 37 to 180 ms on a cold cache (the higher values include JIT warm-up),
  4 to 14 ms on a warm one. A cold README (6 cards) costs well under 1 s of CPU.
- Cold p95 is dominated by the upstream latency (two or three sequential calls per card);
  warm p95 stays under 100 ms up to 50 users.
- Cache size caps are the first hard limit. `lastfm_recent` holds 50 entries and
  `wakatime_summary` 100 (two keys per user, four if the 30 and 90 day graph windows are
  used). At 50 users the owner's entries, including the fallback copies served when an API
  fails, were evicted by other users' entries.

## Upstream calls per user

Measured calls per cache miss (identical for every user and every user count): GitHub 7
GraphQL queries + 1 search, WakaTime 4, Last.fm 7 API calls + 7 image downloads (images are
cached for 7 days and do not count against the Last.fm API).

Calls per hour follow from the cache lifetimes. Upper bound: every card requested again as
soon as its cache entry expires. README traffic: cards fetched through GitHub's image proxy,
which keeps them for their `Cache-Control` max-age (1 h for stats cards, 5 min for music).

| Provider | Cache lifetime per call | Upper bound per user | README traffic per user |
|---|---|---|---|
| GitHub GraphQL | stats 1 h, streak and graph 30 min, languages and pins 6 h | 5.7 points/h | 3.7 points/h |
| GitHub search | stats 1 h | 1/h | 1/h |
| WakaTime | summaries and stats 30 min, all time 2 h | 6.5/h | 3.5/h |
| Last.fm | recent track 45 s (2 calls), top lists 30 min (5 calls) | 170/h | 34/h |

The owner's warm-up adds 23 calls every 4 hours.

## Upstream limits

| Provider | Documented limit | Cost of our calls |
|---|---|---|
| GitHub GraphQL | 5,000 points per hour per token | 1 point each: the heaviest query asks for 100 repositories with 10 languages each, 1 + 100 = 101 requests, /100 = 1.01, rounded to 1; the others have one or no connection (minimum 1) |
| GitHub search | 30 requests per minute | 1 per call |
| WakaTime | fewer than 10 requests per second on average over any 5 minutes (36,000/h) | 1 per call |
| Last.fm | no published number; the API introduction warns against "several calls per second" sustained | assumed ceiling of 1 call/s (3,600/h) |

Safety margin: this instance plans for half of each limit (GitHub 2,500/h, WakaTime
18,000/h, Last.fm 1,800/h), because the same tokens may be used elsewhere, and keeps half of
that for the owner.

## Supported users

| Constraint | Other users, upper bound | Other users, README traffic |
|---|---|---|
| GitHub GraphQL, 1,250 points/h | 220 | 330 |
| WakaTime, 9,000 calls/h | 1,380 | 2,500 |
| Last.fm, 900 calls/h | 5 | 26 |
| Cache caps without evicting the owner | 24 (all graph windows) to 49 | 24 to 49 |
| Memory, CPU | well above 50 | well above 50 |

Conclusion: the current setup supports about **25 users** (owner included) with a 2x margin
on every documented limit at README traffic, bounded by the Last.fm budget and the
`wakatime_summary` cache cap. If every card of every user were requested non-stop, Last.fm
would allow only 5 users besides the owner; above that the owner's reserve has to keep
the owner whole while other users get cached cards.

## Limits

Defaults come from the numbers above; each is a property. 0 disables a per-minute limit or a budget.

| Property | Default | Why |
|---|---|---|
| `stats.owner` | first of `stats.allowed-users` | always served fresh; the only user warmed every 4 hours |
| `stats.limits.max-users` | 10 | 2.5x below the 25 supported users and below the cache caps for the card set above; extra users are refused |
| `stats.limits.user-requests-per-minute` | 30 | cache-missing requests per user; a cold README is 6 (12 with light and dark variants) |
| `stats.limits.ip-requests-per-minute` | 60 | the same per client address (last `X-Forwarded-For` entry); never the owner, as GitHub's image proxy uses few addresses |
| `stats.limits.owner-reserve` | 0.5 | share of each hourly budget only the owner may spend |
| `stats.limits.upstream-per-hour.{github,wakatime,lastfm}` | 2500 / 18000 / 1800 | half of each limit above |

Above a per-minute limit the answer is `429` with `Retry-After`; cached responses are never
counted. When only the owner's reserve is left, other users get their cached card (or the
loading placeholder) and only the owner reaches the APIs. The warm-up is never limited.

Open risk: `waka_user`, the `/music` `period` and pin repository names are free values, and each new value is a new cache key; within the per-user limit they can still fill a cache and evict the owner's entries.
