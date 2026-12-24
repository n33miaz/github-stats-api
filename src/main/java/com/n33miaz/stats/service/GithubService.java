package com.n33miaz.stats.service;

import com.n33miaz.stats.config.CacheConfig;
import com.n33miaz.stats.dto.*;
import com.n33miaz.stats.limit.UpstreamBudget;
import com.n33miaz.stats.limit.UsageGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

@Service
public class GithubService {

  private static final Logger log = LoggerFactory.getLogger(GithubService.class);

  @Autowired
  private WebClient webClient;

  @Autowired
  private CacheManager cacheManager;

  @Autowired
  private SourceHealthTracker sourceHealth = SourceHealthTracker.detached();

  /** Below the limit of the whole fetch, so a slow search does not discard the other numbers. */
  @Value("${github.commit-search-timeout:6s}")
  private Duration commitSearchTimeout = Duration.ofSeconds(6);

  /** How long statistics without a commit count are reused before the next try. */
  @Value("${github.commit-search-retry:1m}")
  private Duration commitSearchRetry = Duration.ofMinutes(1);

  private final WebClient restWebClient;
  private final Clock clock;

  static final String DEFAULT_REST_URL = "https://api.github.com";

  private final UsageGuard guard;

  public GithubService(WebClient.Builder webClientBuilder, String token, Clock clock) {
    this(webClientBuilder, token, DEFAULT_REST_URL, clock, null, null);
  }

  @Autowired
  public GithubService(WebClient.Builder webClientBuilder,
      @org.springframework.beans.factory.annotation.Value("${github.token}") String token,
      @org.springframework.beans.factory.annotation.Value("${github.rest-url:" + DEFAULT_REST_URL + "}") String restUrl,
      Clock clock, UpstreamBudget budget, UsageGuard guard) {
    this.clock = clock;
    this.guard = guard;
    WebClient.Builder builder = webClientBuilder.clone()
        .baseUrl(restUrl)
        .defaultHeader("Authorization", "Bearer " + token)
        .defaultHeader("Accept", "application/vnd.github.cloak-preview");
    if (budget != null) {
      builder.filter(budget.meter(UpstreamBudget.Provider.GITHUB, restUrl));
    }
    this.restWebClient = builder.build();
  }


  // =========================================================
  // Read-through helper: fresh hit → fetch → shadow fallback
  // =========================================================
  private <T> Mono<T> readThrough(String freshName, String shadowName, String key,
                                  Class<T> type, Mono<T> fetcher) {
    return readThrough(freshName, shadowName, key, type, fetcher, value -> true);
  }

  private <T> Mono<T> readThrough(String freshName, String shadowName, String key,
                                  Class<T> type, Mono<T> fetcher, Predicate<T> usable) {
    return readThrough(freshName, shadowName, key, key, type, fetcher, usable);
  }

  private <T> Mono<T> readThrough(String freshName, String shadowName, String key, String shadowKey,
                                  Class<T> type, Mono<T> fetcher, Predicate<T> usable) {
    return readThrough(freshName, shadowName, key, shadowKey, type, fetcher, usable, err -> true);
  }

  /** @param staleAllowed whether the fallback cache may answer after the given error */
  private <T> Mono<T> readThrough(String freshName, String shadowName, String key, String shadowKey,
                                  Class<T> type, Mono<T> fetcher, Predicate<T> usable,
                                  Predicate<Throwable> staleAllowed) {
    T cached = cachedValue(freshName, key, type, usable);
    if (cached != null) return Mono.just(cached);
    // Admit each request on the servlet thread, then share only subscribed, equally budgeted calls.
    return UsageGuard.gate(guard, UpstreamBudget.Provider.GITHUB, Mono.deferContextual(context ->
        sharedFetch(new SharedFetch(freshName, key, UpstreamBudget.isGuestCall(context)), type, fetcher, usable)))
        .onErrorResume(err -> {
          log.warn("GitHub fetch failed ({}/{}): {} — tentando shadow cache",
              freshName, key, err.getMessage());
          // Repository keys never match: any visitor can choose which repository is requested.
          if (isOwnerKey(key) && !UsageGuard.skipped(err)) sourceHealth.failure(freshName);
          T stale = staleAllowed.test(err) ? cachedValue(shadowName, shadowKey, type, usable) : null;
          if (stale != null) {
            log.info("    ↳ servindo dado stale de {}", shadowName);
            return Mono.just(stale);
          }
          return Mono.empty();
        });
  }

  private record SharedFetch(String cacheName, String key, boolean guest) {}

  private final ConcurrentHashMap<SharedFetch, Mono<?>> fetchesInFlight = new ConcurrentHashMap<>();

  @SuppressWarnings("unchecked") // the cache name and key determine the type of the value
  private <T> Mono<T> sharedFetch(SharedFetch request, Class<T> type, Mono<T> fetcher, Predicate<T> usable) {
    return (Mono<T>) fetchesInFlight.computeIfAbsent(request, k -> Mono.defer(() -> {
      // A fetch may have completed between the cache lookup and the subscription.
      T latest = cachedValue(k.cacheName(), k.key(), type, usable);
      return latest != null ? Mono.just(latest) : fetcher.timeout(Duration.ofSeconds(8));
    }).doOnTerminate(() -> fetchesInFlight.remove(k))
        // The shared fetch keeps running after its last subscriber cancels, without their context.
        .transform(fetch -> UpstreamBudget.attribute(fetch, k.guest()))
        .cache());
  }

  private <T> T cachedValue(String cacheName, String key, Class<T> type, Predicate<T> usable) {
    Cache cache = cacheManager.getCache(cacheName);
    T cached = cache == null ? null : cache.get(key, type);
    return cached != null && usable.test(cached) ? cached : null;
  }

  private void storeBoth(String freshName, String shadowName, String key, Object value) {
    storeBoth(freshName, shadowName, key, key, value);
  }

  private void storeBoth(String freshName, String shadowName, String key, String shadowKey, Object value) {
    Cache shadow = cacheManager.getCache(shadowName);
    if (shadow != null) shadow.put(shadowKey, value);
    storeFresh(freshName, key, value);
  }

  private void storeFresh(String freshName, String key, Object value) {
    Cache fresh = cacheManager.getCache(freshName);
    if (fresh != null) fresh.put(key, value);
    if (CacheConfig.GITHUB_REPO.equals(freshName) || isOwnerKey(key)) {
      sourceHealth.success(freshName);
    }
  }

  private void recordRefreshFailure(String cacheName, String username) {
    if (sourceHealth.isOwner(username)) sourceHealth.failure(cacheName);
  }

  // Cache keys are "user" or "user:suffix"; repository keys ("owner/name") never match.
  private boolean isOwnerKey(String key) {
    int separator = key.indexOf(':');
    return sourceHealth.isOwner(separator < 0 ? key : key.substring(0, separator));
  }

  // --- Fetch Repository (Pins) ---
  public Mono<GithubResponse.Repository> fetchRepository(String owner, String name) {
    String cacheKey = owner + "/" + name;
    return readThrough(
        CacheConfig.GITHUB_REPO,
        CacheConfig.GITHUB_REPO_FALLBACK,
        cacheKey,
        GithubResponse.Repository.class,
        fetchRepositoryFromApi(owner, name, cacheKey));
  }

  /**
   * Like {@link #fetchRepository}, but empty when GitHub answers that the repository cannot be read,
   * even if an older answer is kept. The older answer still covers outages.
   */
  public Mono<GithubResponse.Repository> fetchReadableRepository(String owner, String name) {
    String cacheKey = owner + "/" + name;
    return readThrough(
        CacheConfig.GITHUB_REPO,
        CacheConfig.GITHUB_REPO_FALLBACK,
        cacheKey,
        cacheKey,
        GithubResponse.Repository.class,
        fetchRepositoryFromApi(owner, name, cacheKey),
        repository -> true,
        err -> !(err instanceof RepositoryNotFoundException));
  }

  private Mono<GithubResponse.Repository> fetchRepositoryFromApi(String owner, String name, String cacheKey) {
    String query = """
        query($owner: String!, $name: String!) {
          repository(owner: $owner, name: $name) {
            name
            description
            stargazerCount
            forkCount
            primaryLanguage { name color }
            object(expression: "HEAD") {
              ... on Commit { history { totalCount } }
            }
          }
        }
        """;

    return webClient.post()
        .bodyValue(Map.of("query", query, "variables", Map.of("owner", owner, "name", name)))
        .retrieve()
        .bodyToMono(GithubResponse.class)
        .map(response -> {
          if (response.data() == null) {
            throw new RuntimeException("Repositório não encontrado");
          }
          if (response.data().repository() == null) {
            throw new RepositoryNotFoundException();
          }
          return response.data().repository();
        })
        .doOnNext(repo -> storeBoth(
            CacheConfig.GITHUB_REPO,
            CacheConfig.GITHUB_REPO_FALLBACK,
            cacheKey, repo));
  }

  /** GitHub answered, but has no such repository. */
  private static final class RepositoryNotFoundException extends RuntimeException {
    RepositoryNotFoundException() {
      super("Repositório não encontrado");
    }
  }

  // --- Fetch Contributions ---
  public Mono<GithubContributionResponse> fetchContributions(String username) {
    return readThrough(
        CacheConfig.GITHUB_CONTRIB,
        CacheConfig.GITHUB_CONTRIB_FALLBACK,
        username,
        GithubContributionResponse.class,
        fetchContributionsFromApi(username),
        GithubService::hasContributionCalendar);
  }

  private static boolean hasContributionCalendar(GithubContributionResponse response) {
    return response.calendarWeeks() != null;
  }

  private Mono<GithubContributionResponse> fetchContributionsFromApi(String username) {
    String query = """
        query($username: String!) {
          user(login: $username) {
            contributionsCollection {
              contributionCalendar {
                weeks {
                  contributionDays { date contributionCount color }
                }
              }
            }
          }
        }
        """;

    return webClient.post()
        .bodyValue(Map.of("query", query, "variables", Map.of("username", username)))
        .retrieve()
        .bodyToMono(GithubContributionResponse.class)
        .filter(GithubService::hasContributionCalendar)
        .switchIfEmpty(Mono.error(() -> new IllegalStateException("GitHub contribution calendar unavailable")))
        .doOnNext(response -> storeBoth(
            CacheConfig.GITHUB_CONTRIB,
            CacheConfig.GITHUB_CONTRIB_FALLBACK,
            username, response));
  }

  // --- User Stats ---
  public Mono<StatsData> fetchUserStats(String username) {
    return readThrough(
        CacheConfig.GITHUB_STATS,
        CacheConfig.GITHUB_STATS_FALLBACK,
        username,
        StatsData.class,
        fetchUserStatsFromApi(username),
        stats -> stats.retryCommitsAt() == null || clock.instant().isBefore(stats.retryCommitsAt()));
  }

  private Mono<StatsData> fetchUserStatsFromApi(String username) {
    Mono<GithubStatsDto> graphQlData = fetchGraphQlStats(username);
    Mono<Optional<Integer>> totalCommitsData = fetchTotalCommits(username);

    return Mono.zip(graphQlData, totalCommitsData)
        .map(tuple -> {
          var user = tuple.getT1().data().user();
          Optional<Integer> knownCommits = tuple.getT2().or(() -> lastCommitCount(username));
          int totalCommits = knownCommits.orElse(0);
          int totalContributions = user.contributionsCollection().contributionCalendar().totalContributions();
          int totalStars = user.repositories().nodes().stream().mapToInt(n -> n.stargazers().totalCount()).sum();

          Rank rank = calculateRank(true, totalCommits, user.pullRequests().totalCount(),
              user.issues().totalCount(), 0, user.repositories().nodes().size(),
              totalStars, user.followers().totalCount());

          return new StatsData(totalCommits, totalContributions, user.repositoriesContributedTo().totalCount(),
              user.pullRequests().totalCount(), user.issues().totalCount(), rank,
              knownCommits.isPresent() ? null : clock.instant().plus(commitSearchRetry));
        })
        .doOnNext(stats -> {
          if (stats.retryCommitsAt() == null) {
            storeBoth(CacheConfig.GITHUB_STATS, CacheConfig.GITHUB_STATS_FALLBACK, username, stats);
          } else {
            storeFresh(CacheConfig.GITHUB_STATS, username, stats);
          }
        });
  }

  /** The fallback copy only ever holds counts that GitHub returned. */
  private Optional<Integer> lastCommitCount(String username) {
    return Optional.ofNullable(cachedValue(CacheConfig.GITHUB_STATS_FALLBACK, username, StatsData.class,
        stats -> true)).map(StatsData::commits);
  }

  private Mono<GithubStatsDto> fetchGraphQlStats(String username) {
    String query = """
        query($login: String!) {
          user(login: $login) {
            pullRequests { totalCount }
            issues { totalCount }
            repositoriesContributedTo { totalCount }
            followers { totalCount }
            contributionsCollection { contributionCalendar { totalContributions } }
            repositories(first: 100, ownerAffiliations: OWNER, orderBy: {direction: DESC, field: STARGAZERS}) {
              nodes { stargazers { totalCount } }
            }
          }
        }
        """;
    return webClient.post()
        .bodyValue(Map.of("query", query, "variables", Map.of("login", username)))
        .retrieve()
        .bodyToMono(GithubStatsDto.class);
  }

  /** The number of commits, or an empty value when the search failed. */
  private Mono<Optional<Integer>> fetchTotalCommits(String username) {
    return restWebClient.get()
        .uri("/search/commits?q=author:" + username)
        .retrieve()
        .bodyToMono(TotalCommitsDto.class)
        .timeout(commitSearchTimeout)
        .map(found -> Optional.of(found.totalCount()))
        .doOnNext(count -> {
          if (sourceHealth.isOwner(username)) sourceHealth.success(CacheConfig.GITHUB_STATS, "commits");
        })
        .onErrorResume(UsageGuard::notSkipped, err -> {
          // The other numbers stay usable, and the failure stays visible in the status.
          if (sourceHealth.isOwner(username)) sourceHealth.failure(CacheConfig.GITHUB_STATS, "commits");
          return Mono.just(Optional.empty());
        });
  }

  // --- LÓGICA DE RANK E RECORDS ---
  /**
   * @param retryCommitsAt when to ask again for a commit count that is still unknown (then
   *        {@code commits} is 0), or null when the count is known
   */
  public record StatsData(int commits, int totalContributions, int contributedTo, int prs, int issues, Rank rank,
      Instant retryCommitsAt) {
    public StatsData(int commits, int totalContributions, int contributedTo, int prs, int issues, Rank rank) {
      this(commits, totalContributions, contributedTo, prs, issues, rank, null);
    }
  }

  public record Rank(String level, double percentile) {
  }

  private Rank calculateRank(boolean allCommits, int commits, int prs, int issues, int reviews, int repos, int stars,
      int followers) {

    double COMMITS_MEDIAN = allCommits ? 100 : 50;
    double COMMITS_WEIGHT = 2;
    double PRS_MEDIAN = 5;
    double PRS_WEIGHT = 3;
    double ISSUES_MEDIAN = 5;
    double ISSUES_WEIGHT = 1;
    double REVIEWS_MEDIAN = 1;
    double REVIEWS_WEIGHT = 1;
    double STARS_MEDIAN = 5;
    double STARS_WEIGHT = 4;
    double FOLLOWERS_MEDIAN = 2;
    double FOLLOWERS_WEIGHT = 1;

    double TOTAL_WEIGHT = COMMITS_WEIGHT + PRS_WEIGHT + ISSUES_WEIGHT + REVIEWS_WEIGHT + STARS_WEIGHT
        + FOLLOWERS_WEIGHT;

    double rankScore = 1 - (COMMITS_WEIGHT * exponentialCdf(commits / COMMITS_MEDIAN) +
        PRS_WEIGHT * exponentialCdf(prs / PRS_MEDIAN) +
        ISSUES_WEIGHT * exponentialCdf(issues / ISSUES_MEDIAN) +
        REVIEWS_WEIGHT * exponentialCdf(reviews / REVIEWS_MEDIAN) +
        STARS_WEIGHT * logNormalCdf(stars / STARS_MEDIAN) +
        FOLLOWERS_WEIGHT * logNormalCdf(followers / FOLLOWERS_MEDIAN)) / TOTAL_WEIGHT;

    double percentile = rankScore * 100;

    String level;
    if (percentile <= 1)
      level = "S";
    else if (percentile <= 12.5)
      level = "A+";
    else if (percentile <= 25)
      level = "A";
    else if (percentile <= 37.5)
      level = "A-";
    else if (percentile <= 50)
      level = "B+";
    else if (percentile <= 62.5)
      level = "B";
    else if (percentile <= 75)
      level = "B-";
    else if (percentile <= 87.5)
      level = "C+";
    else
      level = "C";

    return new Rank(level, percentile);
  }

  private double exponentialCdf(double x) {
    return 1 - Math.pow(2, -x);
  }

  private double logNormalCdf(double x) {
    return x / (1 + x);
  }

  // --- Fetch Streak Stats ---
  public Mono<StreakStatsDto> fetchStreakStats(String username) {
    return fetchStreakStats(username, ZonedDateTime.now(clock));
  }

  public Mono<StreakStatsDto> fetchStreakStats(String username, ZonedDateTime requestTime) {
    return readThrough(
        CacheConfig.GITHUB_STREAK,
        CacheConfig.GITHUB_STREAK_FALLBACK,
        streakKey(username, requestTime),
        streakFallbackKey(username, requestTime),
        StreakStatsDto.class,
        fetchStreakStatsFromApi(username, requestTime),
        value -> true);
  }

  // Without a date, so stale data stays available after the day changes.
  private String streakFallbackKey(String username, ZonedDateTime requestTime) {
    return username + ":" + requestTime.getZone();
  }

  private String streakKey(String username, ZonedDateTime requestTime) {
    // The streak calculation also considers GitHub's latest UTC day.
    return username + ":" + requestTime.getZone() + ":" + requestTime.toLocalDate()
        + ":" + requestTime.withZoneSameInstant(ZoneOffset.UTC).toLocalDate();
  }

  private Mono<StreakStatsDto> fetchStreakStatsFromApi(String username, ZonedDateTime requestTime) {
    return fetchContributionsFromApi(username)
        .map(response -> calculateStreak(response, requestTime))
        .doOnNext(stats -> storeBoth(
            CacheConfig.GITHUB_STREAK,
            CacheConfig.GITHUB_STREAK_FALLBACK,
            streakKey(username, requestTime),
            streakFallbackKey(username, requestTime), stats));
  }

  private StreakStatsDto calculateStreak(GithubContributionResponse response, ZonedDateTime requestTime) {
    List<GithubContributionResponse.ContributionDay> allDays = new ArrayList<>();
    if (response.data() != null && response.data().user() != null) {
      response.data().user().contributionsCollection().contributionCalendar().weeks()
          .forEach(week -> allDays.addAll(week.contributionDays()));
    }
    allDays.sort(Comparator.comparing(GithubContributionResponse.ContributionDay::date));

    LocalDate today = requestTime.toLocalDate();
    LocalDate effectiveEnd = requestTime.withZoneSameInstant(ZoneOffset.UTC).toLocalDate();
    if (today.isAfter(effectiveEnd)) {
      effectiveEnd = today;
    }
    LocalDate calendarEnd = effectiveEnd;
    allDays.removeIf(d -> LocalDate.parse(d.date()).isAfter(calendarEnd));
    int currentYear = today.getYear();
    DateTimeFormatter rangeFmt = DateTimeFormatter.ofPattern("MMM dd", Locale.US);

    int totalCommitsYear = allDays.stream()
        .filter(d -> LocalDate.parse(d.date()).getYear() == currentYear)
        .mapToInt(GithubContributionResponse.ContributionDay::contributionCount).sum();

    int currentStreak = 0;
    int longestStreak = 0;
    int tempStreak = 0;
    LocalDate currentStreakStart = null;
    LocalDate currentStreakEnd = null;
    LocalDate longestStreakStart = null;
    LocalDate longestStreakEnd = null;
    LocalDate tempStart = null;

    for (GithubContributionResponse.ContributionDay day : allDays) {
      if (day.contributionCount() > 0) {
        if (tempStreak == 0)
          tempStart = LocalDate.parse(day.date());
        tempStreak++;
        if (tempStreak > longestStreak) {
          longestStreak = tempStreak;
          longestStreakStart = tempStart;
          longestStreakEnd = LocalDate.parse(day.date());
        }
      } else {
        tempStreak = 0;
        tempStart = null;
      }
    }

    boolean streakActive = false;
    LocalDate streakDate = today;
    int size = allDays.size();
    if (size > 0) {
      var lastDay = allDays.get(size - 1);
      LocalDate lastDate = LocalDate.parse(lastDay.date());
      LocalDate utcToday = requestTime.withZoneSameInstant(ZoneOffset.UTC).toLocalDate();
      if (utcToday.isAfter(today) && lastDate.isEqual(utcToday)) {
        streakDate = utcToday;
      }
      LocalDate previousDate = streakDate.minusDays(1);
      if ((lastDate.isEqual(streakDate) || lastDate.isEqual(previousDate)) && lastDay.contributionCount() > 0) {
        streakActive = true;
      } else if (size > 1) {
        var yesterday = allDays.get(size - 2);
        if (LocalDate.parse(yesterday.date()).isEqual(previousDate) && yesterday.contributionCount() > 0) {
          streakActive = true;
        }
      }
    }

    if (streakActive) {
      for (int i = size - 1; i >= 0; i--) {
        var day = allDays.get(i);
        if (day.contributionCount() > 0) {
          currentStreak++;
          currentStreakStart = LocalDate.parse(day.date());
          if (currentStreakEnd == null)
            currentStreakEnd = LocalDate.parse(day.date());
        } else {
          if (!LocalDate.parse(day.date()).isEqual(streakDate))
            break;
        }
      }
    }

    String currentRange = formatRange(currentStreakStart, currentStreakEnd, rangeFmt);
    String longestRange = formatRange(longestStreakStart, longestStreakEnd, rangeFmt);

    return new StreakStatsDto(totalCommitsYear, currentStreak, currentRange, longestStreak, longestRange);
  }

  private String formatRange(LocalDate start, LocalDate end, DateTimeFormatter fmt) {
    if (start == null || end == null)
      return "No Activity";
    if (start.isEqual(end))
      return start.format(fmt);
    return start.format(fmt) + " - " + end.format(fmt);
  }

  // --- Fetch Top Languages ---
  @SuppressWarnings("unchecked")
  public Mono<List<LanguageStat>> fetchTopLanguages(String username) {
    Cache fresh = cacheManager.getCache(CacheConfig.GITHUB_LANGS);
    if (fresh != null) {
      var wrapper = fresh.get(username);
      if (wrapper != null && wrapper.get() instanceof List) {
        return Mono.just((List<LanguageStat>) wrapper.get());
      }
    }
    return UsageGuard.gate(guard, UpstreamBudget.Provider.GITHUB, fetchTopLanguagesFromApi(username))
        .timeout(Duration.ofSeconds(8))
        .onErrorResume(err -> {
          log.warn("GitHub langs fetch failed: {} — tentando shadow cache", err.getMessage());
          if (sourceHealth.isOwner(username) && !UsageGuard.skipped(err)) {
            sourceHealth.failure(CacheConfig.GITHUB_LANGS);
          }
          Cache shadow = cacheManager.getCache(CacheConfig.GITHUB_LANGS_FALLBACK);
          if (shadow != null) {
            var wrapper = shadow.get(username);
            if (wrapper != null && wrapper.get() instanceof List) {
              return Mono.just((List<LanguageStat>) wrapper.get());
            }
          }
          return Mono.empty();
        });
  }

  private Mono<List<LanguageStat>> fetchTopLanguagesFromApi(String username) {
    String query = """
        query($login: String!) {
          user(login: $login) {
            repositories(ownerAffiliations: [OWNER, ORGANIZATION_MEMBER, COLLABORATOR], isFork: false, first: 100, orderBy: {field: UPDATED_AT, direction: DESC}) {
              nodes {
                name
                languages(first: 10, orderBy: {field: SIZE, direction: DESC}) {
                  edges { size node { name color } }
                }
              }
            }
          }
        }
        """;

    return webClient.post()
        .bodyValue(Map.of("query", query, "variables", Map.of("login", username)))
        .retrieve()
        .bodyToMono(com.n33miaz.stats.dto.TopLanguageResponse.class)
        .map(response -> {
          if (response.data() == null) {
            throw new IllegalStateException("GitHub returned no data for the languages query");
          }
          return aggregateLanguages(response);
        })
        .doOnNext(stats -> storeBoth(
            CacheConfig.GITHUB_LANGS,
            CacheConfig.GITHUB_LANGS_FALLBACK,
            username, stats));
  }

  public record LanguageStat(String name, String color, long size, double percent) {
  }

  private List<LanguageStat> aggregateLanguages(com.n33miaz.stats.dto.TopLanguageResponse response) {
    Map<String, Long> sizes = new HashMap<>();
    Map<String, String> colors = new HashMap<>();
    long totalSize = 0;

    if (response.data() != null && response.data().user() != null) {
      for (var repo : response.data().user().repositories().nodes()) {
        if (repo.languages() != null) {
          for (var edge : repo.languages().edges()) {
            String name = edge.node().name();
            long size = edge.size();
            sizes.merge(name, size, Long::sum);
            colors.putIfAbsent(name, edge.node().color());
            totalSize += size;
          }
        }
      }
    }

    long finalTotal = totalSize > 0 ? totalSize : 1;
    return sizes.entrySet().stream()
        .map(entry -> new LanguageStat(
            entry.getKey(),
            colors.getOrDefault(entry.getKey(), "#ccc"),
            entry.getValue(),
            (entry.getValue() * 100.0) / finalTotal))
        .sorted((a, b) -> Long.compare(b.size(), a.size()))
        .limit(20)
        .toList();
  }

  // --- Weekly code changes per language ---
  static final int WEEKLY_CODE_MAX_REPOS = 5;
  /** Repositories listed before forks are dropped, so forks cannot crowd out owned repositories. */
  static final int WEEKLY_CODE_REPO_PAGE = 30;
  /** Ten pages of 300 files reach GitHub's limit of 3000 files per commit. */
  private static final int WEEKLY_CODE_MAX_PAGES = 10;
  private record Page(com.fasterxml.jackson.databind.JsonNode body, int next) {}
  private record WeeklyCodeRequest(String username, boolean guest) {}

  private final java.util.concurrent.ConcurrentHashMap<WeeklyCodeRequest, Mono<Map<String, Long>>> weeklyCodeInFlight =
      new java.util.concurrent.ConcurrentHashMap<>();
  static final int WEEKLY_CODE_MAX_COMMITS = 8;
  private static final Duration WEEKLY_CODE_WINDOW = Duration.ofDays(7);

  /**
   * Bytes of code changed in the last seven days per language. GitHub exposes no per-language
   * figure for a period (the language sizes are repository-wide and all-time), so this adds up the
   * added and removed lines of the patches of the user's own recent commits, mapped to a language by
   * file extension. It is bounded to {@value #WEEKLY_CODE_MAX_REPOS} recently pushed repositories and
   * {@value #WEEKLY_CODE_MAX_COMMITS} commits each, goes through the usage guard and the upstream
   * budget, and is cached. A per-fetch call allowance also bounds the sample. Failures and timeouts
   * temporarily cache the empty result so the card keeps the time split.
   */
  public Mono<Map<String, Long>> fetchWeeklyCodeBytes(String username) {
    String key = username == null ? "" : com.n33miaz.stats.limit.AllowedUsers.fold(username);
    Cache fresh = cacheManager == null ? null : cacheManager.getCache(CacheConfig.GITHUB_WEEKLY_CODE);
    Cache failure = cacheManager == null ? null : cacheManager.getCache(CacheConfig.GITHUB_WEEKLY_CODE_FAILURE);
    Map<String, Long> cached = cachedWeeklyCode(fresh, key);
    if (cached != null) return Mono.just(cached);
    if (failure != null && failure.get(key) != null) return Mono.just(Map.of());

    // Admit each request on the servlet thread, then share only subscribed, equally budgeted calls.
    return UsageGuard.gate(guard, UpstreamBudget.Provider.GITHUB, Mono.deferContextual(context -> {
      WeeklyCodeRequest request = new WeeklyCodeRequest(key, UpstreamBudget.isGuestCall(context));
      return weeklyCodeInFlight.computeIfAbsent(request, k -> Mono.defer(() -> {
        // A fetch may have completed between assembly and subscription.
        Map<String, Long> latest = cachedWeeklyCode(fresh, key);
        if (latest != null) return Mono.just(latest);
        if (failure != null && failure.get(key) != null) return Mono.just(Map.<String, Long>of());
        return fetchWeeklyCodeBytesFromApi(username, UsageGuard.newFetch(guard))
            .timeout(Duration.ofSeconds(25))
            .doOnNext(bytes -> {
              if (fresh != null) fresh.put(key, bytes);
              if (failure != null) failure.evict(key);
            })
            .doOnError(UsageGuard::notSkipped, err -> {
              if (failure != null) failure.put(key, Boolean.TRUE);
            });
      }).doOnTerminate(() -> weeklyCodeInFlight.remove(k))
          // The shared fetch keeps running after its last subscriber cancels, without their context.
          .transform(fetch -> UpstreamBudget.attribute(fetch, k.guest()))
          .cache());
    })).onErrorResume(err -> {
      log.warn("GitHub weekly code fetch failed: {} — using the time split", err.getMessage());
      return Mono.just(Map.<String, Long>of());
    });
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Long> cachedWeeklyCode(Cache fresh, String key) {
    if (fresh == null) return null;
    var wrapper = fresh.get(key);
    return wrapper != null && wrapper.get() instanceof Map ? (Map<String, Long>) wrapper.get() : null;
  }

  /** Per-repository and per-commit statuses that only mean "nothing to read here". */
  private static boolean isSkippableRepoError(Throwable err) {
    // WebClient wraps decoding failures in a response exception, even for a successful status.
    Throwable cause = err;
    while (cause != null) {
      if (cause instanceof org.springframework.core.io.buffer.DataBufferLimitException) {
        return true;
      }
      cause = cause.getCause();
    }
    if (err instanceof org.springframework.web.reactive.function.client.WebClientResponseException ex) {
      int status = ex.getStatusCode().value();
      return status == 404 || status == 409 || status == 422;
    }
    return false;
  }

  private Mono<Map<String, Long>> fetchWeeklyCodeBytesFromApi(String username, UsageGuard.FetchBudget calls) {
    String since = clock.instant().minus(WEEKLY_CODE_WINDOW).toString();
    return ownedRepoBytes(username, since, calls, 1, WEEKLY_CODE_MAX_REPOS)
        .collect(HashMap<String, Long>::new, (acc, e) -> acc.merge(e.getKey(), e.getValue(), Long::sum))
        .map(Map::copyOf);
  }

  /**
   * Reads the commits of the owned repositories of one listing page before requesting the next one,
   * so further pages never spend the call allowance ahead of repositories already found.
   */
  private reactor.core.publisher.Flux<Map.Entry<String, Long>> ownedRepoBytes(String username, String since,
      UsageGuard.FetchBudget calls, int number, int remaining) {
    return page(calls, number, "/users/{user}/repos?type=owner&sort=pushed&per_page={n}",
        new Object[] {username, WEEKLY_CODE_REPO_PAGE})
        .flatMapMany(page -> {
          List<String> owned = new ArrayList<>();
          for (var repo : page.body()) {
            if (owned.size() < remaining && !repo.path("fork").asBoolean(false) && repo.hasNonNull("name")) {
              owned.add(repo.get("name").asText());
            }
          }
          var bytes = reactor.core.publisher.Flux.fromIterable(owned)
              .concatMap(repo -> commitShas(username, repo, since, calls)
                  .onErrorResume(GithubService::isSkippableRepoError, err -> reactor.core.publisher.Flux.empty())
                  .concatMap(sha -> commitFileBytes(username, repo, sha, calls)
                      .onErrorResume(GithubService::isSkippableRepoError, err -> reactor.core.publisher.Flux.empty())));
          int left = remaining - owned.size();
          return left > 0 && page.next() != 0
              ? bytes.concatWith(reactor.core.publisher.Flux.defer(
                  () -> ownedRepoBytes(username, since, calls, page.next(), left)))
              : bytes;
        });
  }

  private reactor.core.publisher.Flux<String> commitShas(String username, String repo, String since,
      UsageGuard.FetchBudget calls) {
    return calls.call(restWebClient.get()
        .uri("/repos/{owner}/{repo}/commits?author={user}&since={since}&per_page={n}",
            username, repo, username, since, WEEKLY_CODE_MAX_COMMITS)
        .accept(org.springframework.http.MediaType.APPLICATION_JSON)
        .retrieve()
        .bodyToMono(com.fasterxml.jackson.databind.JsonNode.class))
        .flatMapMany(commits -> reactor.core.publisher.Flux.fromIterable(commits))
        .filter(commit -> commit.hasNonNull("sha"))
        // Exclude merge commits (parents.size() > 1) to avoid double-counting diffs.
        // Missing parents field means it's not a merge commit (GitHub always includes it for merges).
        .filter(commit -> {
          var parents = commit.path("parents");
          return !parents.isArray() || parents.size() <= 1;
        })
        .take(WEEKLY_CODE_MAX_COMMITS)
        .map(commit -> commit.get("sha").asText());
  }

  private reactor.core.publisher.Flux<Map.Entry<String, Long>> commitFileBytes(String username, String repo,
      String sha, UsageGuard.FetchBudget calls) {
    return pages(calls, "/repos/{owner}/{repo}/commits/{sha}", username, repo, sha)
        .flatMapIterable(commit -> commit.path("files"))
        .flatMapIterable(file -> {
          String language = CodeLanguages.of(file.path("filename").asText(null));
          long bytes = changedBytes(file.path("patch").asText(""));
          return language == null || bytes <= 0 ? List.<Map.Entry<String, Long>>of()
              : List.of(Map.entry(language, bytes));
        });
  }

  /** Follows the next-page links while the call allowance of the fetch lasts. */
  private reactor.core.publisher.Flux<com.fasterxml.jackson.databind.JsonNode> pages(
      UsageGuard.FetchBudget calls, String uri, Object... variables) {
    return page(calls, 1, uri, variables)
        .expand(page -> page.next() == 0 ? Mono.empty() : page(calls, page.next(), uri, variables))
        .map(Page::body);
  }

  private Mono<Page> page(UsageGuard.FetchBudget calls, int number, String uri, Object[] variables) {
    String paged = number == 1 ? uri : uri + (uri.contains("?") ? "&" : "?") + "page=" + number;
    return calls.call(restWebClient.get()
        .uri(paged, variables)
        .accept(org.springframework.http.MediaType.APPLICATION_JSON)
        .retrieve()
        .toEntity(com.fasterxml.jackson.databind.JsonNode.class))
        .map(response -> {
          boolean more = response.getHeaders().getOrEmpty(org.springframework.http.HttpHeaders.LINK).stream()
              .anyMatch(link -> link.contains("rel=\"next\""));
          var body = response.getBody();
          return new Page(body != null ? body : com.fasterxml.jackson.databind.node.MissingNode.getInstance(),
              more && number < WEEKLY_CODE_MAX_PAGES ? number + 1 : 0);
        });
  }

  /** Bytes of the added and removed lines of a unified diff, without the markers. */
  static long changedBytes(String patch) {
    long bytes = 0;
    for (String line : patch.split("\n")) {
      if (line.length() > 1 && (line.charAt(0) == '+' || line.charAt(0) == '-')) {
        bytes += line.substring(1).getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
      }
    }
    return bytes;
  }

  // --- MÉTODOS REFRESH ---

  public Mono<Void> refreshUserStats(String username) {
    return fetchUserStatsFromApi(username)
        .doOnError(e -> recordRefreshFailure(CacheConfig.GITHUB_STATS, username))
        .then()
        .onErrorResume(e -> {
          log.warn("Erro ao atualizar Stats (mantendo cache antigo): {}", e.getMessage());
          return Mono.empty();
        });
  }

  public Mono<Void> refreshStreakStats(String username) {
    return Mono.defer(() -> fetchStreakStatsFromApi(username, ZonedDateTime.now(clock)))
        .doOnError(e -> recordRefreshFailure(CacheConfig.GITHUB_STREAK, username))
        .then()
        .onErrorResume(e -> {
          log.warn("Erro ao atualizar Streak: {}", e.getMessage());
          return Mono.empty();
        });
  }

  public Mono<Void> refreshContributions(String username) {
    return fetchContributionsFromApi(username)
        .doOnError(e -> recordRefreshFailure(CacheConfig.GITHUB_CONTRIB, username))
        .then()
        .onErrorResume(e -> {
          log.warn("Erro ao atualizar Contribuições: {}", e.getMessage());
          return Mono.empty();
        });
  }

  public Mono<Void> refreshTopLanguages(String username) {
    return fetchTopLanguagesFromApi(username)
        .doOnError(e -> recordRefreshFailure(CacheConfig.GITHUB_LANGS, username))
        .then()
        .onErrorResume(e -> {
          log.warn("Erro ao atualizar Linguagens: {}", e.getMessage());
          return Mono.empty();
        });
  }

  public Mono<Void> refreshRepository(String owner, String name) {
    String cacheKey = owner + "/" + name;
    return fetchRepositoryFromApi(owner, name, cacheKey)
        .doOnError(e -> {
          if (!(e instanceof RepositoryNotFoundException)) sourceHealth.failure(CacheConfig.GITHUB_REPO);
        })
        .then()
        .onErrorResume(e -> {
          log.warn("Erro ao atualizar Repo {}: {}", name, e.getMessage());
          return Mono.empty();
        });
  }
}
