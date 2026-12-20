# Github Stats API

API em Java/Spring Boot para gerar métricas, dashboards e cards SVG dinâmicos para perfis do GitHub.
<br><br>
A documentação interativa (Swagger) está disponível em: [github-stats-api-rfi2.onrender.com/swagger-ui/index.html](https://github-stats-api-rfi2.onrender.com/swagger-ui/index.html).

## ⚠️ Restrição de Uso

Como esta API está hospedada com o **Free Tier do Render**, os recursos (CPU/RAM) são limitados. Para garantir a estabilidade do serviço e evitar que a aplicação fique indisponível por excesso de uso, implementei um **filtro de uso**.

**Atualmente, a API está restrita exclusivamente para o uso no perfil `@n33miaz`.**

Qualquer requisição feita com um `username` diferente retornará um card SVG informativo sobre essa limitação. Se você gostou do projeto e deseja usá-lo, entre em contato comigo para conversarmos.

## 😡 Motivação

Cansei de depender de ferramentas de terceiros que frequentemente ficam offline, atingem o _rate-limit_ do GitHub e quebram o layout, deixando o perfil com imagens de "erro" ou demorando para carregar.

O objetivo foi criar uma solução própria, onde eu tenho controle total sobre o design, as cores, o cache e a disponibilidade, integrando dados do **GitHub**, **WakaTime** e **Last.fm**.

## 💡 Inspirações

Este projeto foi construído com base em ideias e conceitos visuais de grandes projetos da comunidade Open Source. Meus agradecimentos aos criadores de:

- [**github-readme-stats**](https://github.com/anuraghazra/github-readme-stats) por _@anuraghazra_ (Referência para os cards de estatísticas e linguagens).
- [**github-readme-streak-stats**](https://github.com/DenverCoder1/github-readme-streak-stats) por _@DenverCoder1_ (Inspiração para a lógica de cálculo de _streaks_).
- [**github-readme-activity-graph**](https://github.com/Ashutosh00710/github-readme-activity-graph) por _@Ashutosh00710_ (Base para o gráfico de contribuição).

## 🛠️ Tech Stack

- **Java 21**
- **Spring Boot 3.4** (WebFlux/Reactor)
- **Spring Scheduling** (Automação de tarefas de manutenção)
- **Project Reactor** (Programação Reativa para chamadas assíncronas não-bloqueantes)
- **Caffeine Cache** (Gerenciamento de cache em memória de alta performance)
- **GraphQL** (Consumo otimizado da API do GitHub)
- **Docker** (Containerização para deploy simples)
- **Render** (Hospedagem Free Tier)

## ⚙️ Como Funciona

A API não usa bibliotecas pesadas de processamento de imagem (como AWT ou Java2D) para manter o container leve. **Ela gera XML (SVG) puro via manipulação de Strings.**

### Ciclo de Vida & Cache Inteligente

Para resolver o problema de dados desatualizados (como _streaks_ travados) sem sacrificar a performance, a API utiliza um sistema híbrido de cache:

1.  **Cache Seletivo:** Imagens pesadas (capas de álbuns, ícones em Base64) ficam em cache por **7 dias**. Dados voláteis (commits do dia, música atual) têm ciclos de vida curtos.
2.  **Maintenance Service (Background):**
    - **Startup:** Cerca de 5 segundos após a aplicação iniciar, o sistema executa um aquecimento inicial do cache.
    - **A cada 4 horas:** Um _Scheduler_ (`0 0 */4 * * *`, fuso `America/Sao_Paulo`, ou seja, 00:00, 04:00, 08:00, 12:00, 16:00 e 20:00) atualiza os dados de GitHub, WakaTime e Last.fm. O agendamento só roda com o serviço ativo: no plano gratuito do Render ele é suspenso após 15 minutos sem tráfego.
    - **Resultado:** Quando acesso meu perfil pela manhã, os gráficos já estão atualizados e o SVG é servido instantaneamente do cache (0ms de latência de processamento).

### Fluxo de Requisição

1.  **Request:** O cliente (GitHub Profile) pede uma imagem (ex: `/api/stats`).
2.  **Filter Check:** O `UserRestrictionFilter` verifica se o usuário é permitido.
3.  **Cache Check:** Verifica se já existe esse SVG gerado e válido no Caffeine Cache.
4.  **Data Fetching:** Se não houver cache, faz chamadas paralelas (usando `Mono.zip`) para:
    - GitHub GraphQL API (para dados precisos de repositórios e contribuições).
    - WakaTime API (para tempo de codificação).
    - ListenBrainz ou Last.fm (para música atual, conforme `MUSIC_SOURCE`).
5.  **SVG Assembly:** Os dados são injetados em templates de Strings que formam o SVG.
    - _Nota:_ Imagens externas são convertidas para **Base64** no backend para garantir que renderizem corretamente dentro do proxy de imagens do GitHub (Camo).
6.  **Response:** Retorna o SVG com headers de cache apropriados.

## Data source status

`GET /api/status` reports `ok`, `stale` or `failing` for `github`, `wakatime` and `lastfm`, with the age in seconds of the newest data, the time of the last failure and `lastError`, the HTTP status and provider error code of that failure (for example `HTTP 403, error 10`; the exception type when there was no HTTP answer; never the URL or the key). The overall `status` is the worst of the three. It does not call the upstream APIs.

- The state is kept in memory. After a restart every source is `stale` until the startup warm-up reaches it.
- `failing`: the latest call of at least one kind of data failed. `stale`: no data yet, or the newest data is older than the limit.
- Only calls for the configured owner count (`stats.owner`, or the first user of `stats.allowed-users` when it is not set). Calls for other allowed users do not change the result. For repositories, any successful fetch counts, but only the warm-up of the configured ones can record a failure. Made-up user names or repository names do not change the result.

| Application property | Default | Meaning |
| --- | --- | --- |
| `status.stale-after.github` | `9h` | Age after which GitHub data is stale |
| `status.stale-after.wakatime` | `9h` | Age after which WakaTime data is stale |
| `status.stale-after.lastfm` | `9h` | Age after which Last.fm data is stale |

### Scheduled check

The [`Source check`](.github/workflows/source-check.yml) workflow calls the endpoint every 12 hours. When the API does not answer, or a source is not `ok`, after all attempts, it opens an issue labelled `source-check` (or comments on the open one). It closes the issue when everything is `ok`. Set these repository variables under *Settings > Secrets and variables > Actions > Variables*:

| Repository variable | Default | Meaning |
| --- | --- | --- |
| `SOURCE_CHECK_ENABLED` | not set | The workflow runs only when this is `true` |
| `STATS_API_URL` | not set | Base URL of the deployed API; required when enabled |
| `SOURCE_CHECK_ATTEMPTS` | `3` | Attempts before reporting a problem |
| `SOURCE_CHECK_RETRY_SECONDS` | `60` | Wait between attempts, to ride out a cold start |

To change the interval, edit the `cron` line of the workflow. Short intervals keep a free instance awake.

### Card time zones

Use `tz` with an IANA time zone ID, for example `/api/graph?username=example-user&tz=Europe/Lisbon`.
`/api/streak`, `/api/layout/stats`, and `/api/graph` use it for local dates. Missing or invalid values fall back to `app.timezone`, which defaults to `America/Sao_Paulo`.
`/api/stats` and `/api/langs` also accept `tz`. It does not change their output: lifetime and weekly totals use the reporting ranges of the upstream APIs.

### WakaTime OAuth (optional)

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

### Music source

`/api/music` reads from ListenBrainz by default. Its read API needs no key, and a ListenBrainz account can record Spotify plays. Last.fm stays available; since 1 December 2026 its read methods need a Last.fm Pro subscription on the account that owns the key.

| Variable | Default | Purpose |
| --- | --- | --- |
| `MUSIC_SOURCE` | `listenbrainz` | `listenbrainz` or `lastfm`; any other value stops the startup |
| `LISTENBRAINZ_USER` | not set | ListenBrainz account shown on the card. The card stays empty until it is set: the `user` parameter is a GitHub name and is not used to pick the ListenBrainz account |
| `LASTFM_API_KEY` | not set | Only for `MUSIC_SOURCE=lastfm` |

The card looks the same with both sources. For `7day` the top lists count the listens of the last seven days; longer periods use the ListenBrainz statistics (`1month` = `month`, `3month` = `quarter`, `6month` = `half_yearly`, `12month` = `year`, `overall` = `all_time`), which are updated once a day. With `7day` the play badge of the last track counts its plays in those seven days (Last.fm shows the lifetime count); with longer periods the badge is hidden. Covers come from the Cover Art Archive. `/api/status` keeps reporting the music source under `lastfm`.

## Card options

`border`, `border_color`, `style` and `badge_font` are accepted by the card endpoints (`/api/stats`, `/api/streak`, `/api/langs`, `/api/graph`, `/api/music`, `/api/pin`, `/api/layout/*`, `/api/badge`, `/api/banner`, `/api/contrib`); `focus_top` only by `/api/langs`. Where a property is listed, a deploy can change the default without touching the README links.

| Parameter | Values | Default (property) | Effect |
| --- | --- | --- | --- |
| `border` | `true`, `false` | `false` (`stats.border.default`) | Draws the card outline; a `border_color` alone turns it on. Where the older `hide_border` is also accepted (not on `/api/badge`, `/api/layout/badges` or `/api/banner`), `border` takes precedence over it |
| `border_color` | hex without `#` | the theme or built-in border colour | Outline colour when the border is on |
| `style` | `soft`, `glass`, `crisp`, `classic` | `soft` (`stats.style.default`) | Corner radius, background texture and icon rendering. `classic` keeps the previous look |
| `badge_font` | `sans`, `rounded`, `mono` | the style's font (`stats.style.badge-font`) | Font of the green total and daily time badges |
| `focus_top` | `1` to `5` | `5` (`stats.weekly-focus.top`) | Languages listed in Weekly Focus in `real` mode; the rest is grouped as `Other` |

Weekly Focus shows the real WakaTime distribution by default (`stats.weekly-focus.default-mode=real`); data and config entries (`stats.weekly-focus.ignored`) and hidden languages are counted in the `Other` row. The previous modes stay available through the same property.

## Secret scanning

CI runs [gitleaks](https://github.com/gitleaks/gitleaks) over the full history on every pull request and push to `main`; the `secrets-scan` job is part of `ci-ok`. To scan staged changes before each commit, install [pre-commit](https://pre-commit.com) and run `pre-commit install` once. Known false positives go in `.gitleaks.toml`; historical findings that were already revoked go in `.gitleaksignore`.

## Colour parameters

Colours are hex values without `#` (3, 4, 6 or 8 digits; `typing` accepts only 3 or 6). An invalid value is ignored. Explicit parameters override the `theme` preset (`n33miaz`, `light`, `tokyonight`, `dracula`, `nord`), and a preset may set any name below. Routes are relative to `/api/`. Artwork (covers and their stand-ins, brand icons), the `style` highlights and shadows, and the diagnostic and access restricted images keep fixed colours.

| Parameter | Routes | Paints |
|---|---|---|
| `title_color` | card routes with titles | Titles |
| `text_color` | all card routes except `typing` | Text |
| `icon_color` | card routes with icons | Icons |
| `bg_color` | all card routes except `banner` and `typing` | Card background |
| `border_color` | all card routes except `typing` | Card border |
| `color` | `typing` | Typed text |
| `ring` | `stats`, `streak`, `layout/stats` | Rank ring and streak progress ring (default: title colour) |
| `rank_color` | `stats`, `layout/stats` | Rank letter (default: text colour) |
| `fire` | `streak`, `layout/stats` | Flame icon (default: title colour) |
| `fire_bg_color` | `streak`, `layout/stats` | Circle behind the flame (default: background colour) |
| `currStreakNum` | `streak`, `layout/stats` | Current streak number (default: title colour) |
| `sideNums` | `streak`, `layout/stats` | Side numbers of the streak card (default: title colour) |
| `sideLabels` | `streak`, `layout/stats` | Side labels of the streak card; the shown colour comes from label_color |
| `dates` | `streak`, `layout/stats` | Date ranges (default: text colour) |
| `label_color` | `stats`, `streak`, `layout/stats`, `langs` | Labels (default: text colour) |
| `value_color` | `stats`, `layout/stats`, `pin`, `layout/pins`, `layout/showcase`, `langs` | Values, pin footer text and language count (default: the element's usual colour) |
| `desc_color` | `pin`, `layout/pins`, `layout/showcase`, `langs` | Description, language shares and 'No Data' (default: text colour) |
| `badge_color` | `stats`, `streak`, `layout/stats`, `music` | Coding time badge; plays and period badges of the music card (default: 39d353) |
| `divider_color` | `streak`, `layout/stats`, `langs`, `music` | Column dividers (default: text colour) |
| `lang_color` | `pin`, `layout/pins`, `layout/showcase` | Language dot of a pin (default: language colour) |
| `lang_colors` | `langs` | Comma separated colours of the Most Used chart, by position |
| `focus_colors` | `langs` | Comma separated colours of the Weekly Focus chart, by position |
| `logo_color` | `banner`, `layout/showcase` | Banner logo or monogram (default: title colour) |
| `arrow_color` | `banner`, `layout/showcase` | Banner arrows (default: 39d353) |
| `tag_color` | `banner`, `layout/showcase` | Banner tag text (default: title colour) |
| `tag_bg_color` | `banner`, `layout/showcase` | Banner tag fill (default: title colour) |
| `tag_border_color` | `banner`, `layout/showcase` | Banner tag border (default: title colour) |
| `commits_color` | `graph` | Commits line, area and points (default: title colour) |
| `grid_color` | `graph` | Grid lines (default: title colour) |
| `hours_color` | `graph` | Coding time line (default: 39d353) |
| `overlap_point_color` | `graph` | Point where commits and coding time meet (default: ffffff) |
| `tooltip_bg_color` | `graph` | Tooltip fill (default: 0d1117) |
| `tooltip_border_color` | `graph` | Tooltip border (default: 30363d) |
| `tooltip_date_color` | `graph` | Tooltip date (default: c9d1d9) |
| `tooltip_text_color` | `graph` | Tooltip values (default: 8b949e) |
| `cursor_color` | `typing` | Cursor (default: text colour) |
| `levels` | `contrib` | Five comma separated colours, level 0 to 4 (default: the `scheme` colours) |
| `snake_color` | `contrib` | Snake (default: theme title colour, else f78166) |

## 🚧 Desafios e Soluções

Durante o desenvolvimento, enfrentei alguns problemas técnicos interessantes:

1.  **Dados Estagnados vs. Performance:**
    - _Problema:_ Cachear por muito tempo fazia o _Streak_ travar no dia anterior. Cachear por pouco tempo causava lentidão e atingia o rate-limit das APIs externas.
    - _Solução:_ Implementação de **Cache Eviction & Warm-up**. O sistema se "auto-atualiza" na madrugada, garantindo dados frescos no início do dia sem penalizar o tempo de resposta do usuário.

2.  **Cálculo de Largura de Texto sem Fontes:**
    - _Problema:_ Como o SVG é gerado no backend sem uma engine gráfica instalada no OS, centralizar textos ou calcular o tamanho do background de um badge é difícil.
    - _Solução:_ Criei um algoritmo heurístico (`estimateTextWidth`) que "chuta" a largura baseada na largura média dos caracteres da fonte Segoe UI (maiúsculas ocupam mais, 'i' ocupa menos, etc.).

3.  **Imagens Externas no GitHub (Camo Proxy):**
    - _Problema:_ O GitHub usa um proxy (Camo) para anonimizar imagens. Se o SVG linkar uma imagem externa (ex: capa do álbum do Last.fm via URL http), muitas vezes o Camo bloqueia ou falha.
    - _Solução:_ A API baixa a imagem no backend, converte para Base64 e embuti a string da imagem direto no SVG. Isso aumentou o tamanho do payload, mas garantiu a renderização 100% das vezes.

4.  **Hospedagem Gratuita (Cold Start):**
    - _Problema:_ O plano free do Render "hiberna" após inatividade. O primeiro request pode demorar ~50 segundos.
    - _Solução:_ Otimizei o startup do Spring Boot removendo dependências desnecessárias e configurei o _Warm-up_ para manter a aplicação "quente" nos horários críticos.
