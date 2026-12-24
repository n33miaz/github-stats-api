<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset=".github/assets/banner-dark.svg" />
    <img alt="Github Stats API: SVG cards for GitHub profiles" width="800" src=".github/assets/banner-light.svg" />
  </picture>
</div>

<div align="center">

[![CI](https://github.com/n33miaz/github-stats-api/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/n33miaz/github-stats-api/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/Java-21-2f81f7)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4-2f81f7)

</div>

A Java service that turns GitHub, WakaTime and music data into SVG cards, for developers who want live images in a profile README under their own control.

**Status:** running at [github-stats-api-rfi2.onrender.com](https://github-stats-api-rfi2.onrender.com/swagger-ui/index.html). That instance is on a free plan and serves only the profile [`@n33miaz`](https://github.com/n33miaz); other user names get a card that explains the limit. To use it for another profile, [run your own](#quick-start).

<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset=".github/assets/demo-dark.svg">
  <img width="800" alt="An image link in a README turns into a card with GitHub stats and a rank ring" src=".github/assets/demo-light.svg">
</picture>

<sub>Drawing with sample numbers.</sub>

</div>

## Gallery

Every image below is the answer of an endpoint. The data cards use sample data, and the test suite compares them with the output of the service.

| `/api/layout/stats` |
| :---: |
| <img alt="Stats and contribution streak" width="760" src="src/test/resources/visual/profile/09-layout-stats.svg" /> |

| `/api/graph` |
| :---: |
| <img alt="Commits and coding time per day" width="760" src="src/test/resources/visual/profile/07-graph-contributions.svg" /> |

| `/api/langs` |
| :---: |
| <img alt="Most used languages and weekly focus" width="760" src="src/test/resources/visual/profile/08-langs.svg" /> |

| `/api/music` |
| :---: |
| <img alt="Last track, top artists and top albums" width="760" src="src/test/resources/visual/profile/12-music.svg" /> |

| `/api/banner` |
| :---: |
| <picture><source media="(prefers-color-scheme: dark)" srcset=".github/assets/gallery/banner-dark.svg" /><img alt="Neutral project banner with a monogram" width="760" src=".github/assets/gallery/banner-light.svg" /></picture> |

## Features

- **Profile cards:** stats, streak, languages, activity graph, music and an animated contribution grid.
- **Repository cards:** pins, a project banner and a showcase that joins both in one image.
- **Text and badges:** animated typing text, single badges and badge rows.
- **Looks:** colour presets, a colour parameter for each element, four card styles and optional borders.
- **Steady answers:** the last good data is kept, so a card still renders when a source is down.

## Architecture

```mermaid
flowchart LR
    readme[Profile README] -->|image request| filter[User filter and limits]
    filter --> controller[Card endpoints]
    controller --> services[Data services]
    services <--> cache[(In-memory cache)]
    services --> github[GitHub GraphQL]
    services --> waka[WakaTime]
    services --> music[ListenBrainz or Last.fm]
    controller --> svg[SVG builder]
    svg -->|SVG| readme
```

The cards are plain SVG text, with no image library. Covers and icons are embedded, because GitHub does not load external images inside an SVG. The cache is refreshed about 5 seconds after startup and every 4 hours while the service is running.

## Quick start

You need JDK 21 and a GitHub token.

```bash
git clone https://github.com/n33miaz/github-stats-api.git
cd github-stats-api
export GITHUB_TOKEN=your-token
export STATS_ALLOWED_USERS=your-github-name
./mvnw spring-boot:run
```

On Windows use `mvnw.cmd`, and set the variables with `$env:NAME = "value"` in PowerShell. Then open `http://localhost:8080/swagger-ui/index.html`, or a card:

```markdown
![Stats](http://localhost:8080/api/stats?username=your-github-name&theme=tokyonight)
![Banner](http://localhost:8080/api/banner?title=My%20Project&icon=java&title_color=2ea043)
```

The banner, badge and typing endpoints need no token. There is also a [`Dockerfile`](Dockerfile) that listens on port 8080.

## Configuration

Set these as environment variables.

| Variable | Default | Purpose |
| --- | --- | --- |
| `GITHUB_TOKEN` | not set | Token for the GitHub GraphQL API |
| `STATS_ALLOWED_USERS` | `n33miaz` | GitHub names the service answers for, separated by commas |
| `STATS_OWNER` | first allowed user | User with priority over the upstream limits |
| `WAKATIME_API_KEY` | not set | Coding time; reading it usually needs [WakaTime OAuth](docs/data-sources.md) |
| `MUSIC_SOURCE` | `listenbrainz` | `listenbrainz` or `lastfm` |
| `LISTENBRAINZ_USER` | not set | ListenBrainz account shown on the music card |
| `LASTFM_API_KEY` | not set | Only for `MUSIC_SOURCE=lastfm` |
| `APP_TIMEZONE` | `America/Sao_Paulo` | Time zone of dates and streaks |

More detail: [card parameters](docs/parameters.md), [data sources](docs/data-sources.md), [source status and scheduled check](docs/status.md), [limits and capacity](docs/capacity.md).

## Tests

```bash
./mvnw verify
```

CI runs the same command on every pull request, compares the profile cards with the approved snapshots and scans the history for secrets with [gitleaks](https://github.com/gitleaks/gitleaks). To scan staged changes before each commit, install [pre-commit](https://pre-commit.com) and run `pre-commit install` once.

## Credits

The card ideas come from [github-readme-stats](https://github.com/anuraghazra/github-readme-stats), [github-readme-streak-stats](https://github.com/DenverCoder1/github-readme-streak-stats) and [github-readme-activity-graph](https://github.com/Ashutosh00710/github-readme-activity-graph).
