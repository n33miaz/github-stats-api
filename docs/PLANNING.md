> Original planning notes (in Portuguese). The credentials section was removed.

# Github Stats API — Planejamento de Evolução

> Versão: 2026-05-19  
> Estado atual após refactor: cache em duas camadas (`fresh` + `shadow fallback`), fallback de imagem do Spotify card em cadeia (track → álbum → vinil), Weekly Focus normalizado (aliases + redistribuição).

---

## 1. O que JÁ foi entregue nesta iteração

| Item | Antes | Depois |
|---|---|---|
| **Bug fire-and-forget no WakaTime** | `fetchXFromApi().subscribe()` retornando `Mono.empty()` na 1ª request — funcionava só após warm-up. | `readThrough()` real, com `timeout(8s)` e shadow cache em caso de falha. |
| **TTL de cache** | Único `Caffeine.maximumSize(2000)` global, sem expiração. README mentia sobre "7 dias". | TTL por domínio: imagens 7d / ícones 30d / GitHub langs 6h / streak 30min / track recente 45s / etc. |
| **Cache stale-fallback** | Não existia. Se a API caísse, o usuário via "Error: …". | Cada serviço tem um `_FALLBACK` persistente. Em falha de fetch, devolve o último valor conhecido marcado como `Recently played` / dado stale. |
| **Imagem do Spotify card** | Quando Last.fm devolvia placeholder hash, vinha disco preto sem identidade. | Cadeia: capa da faixa → `artist.getTopAlbums` com match exato → primeiro álbum válido → fallback vinil estilizado em SVG embutido. |
| **Última música conhecida** | Esquecida se Last.fm caísse. | Cache `LASTFM_RECENT_FALLBACK` persistente, exibido como "Recently played" se a API falhar. |
| **Weekly Focus — agrupamento** | Só `Java Properties → Java`. | Mapa `LANG_ALIASES`: CSHTML/Razor/Blazor/XAML → C#, TSX → TS, JSX → JS, SCSS/SASS/LESS → CSS, Blade/Twig → PHP, ERB → Ruby, Vue.js → Vue. |
| **Weekly Focus — ruído** | Binary, Image, Markdown ocupavam espaço no donut. | `REDISTRIBUTE_FULL` (Binary, Image, Lock, Unknown) zera e redistribui 100%; `REDISTRIBUTE_PARTIAL` (Markdown, reST, AsciiDoc) mantém 30% e redistribui 70% — proporcional ao percent das linguagens restantes. |
| **Duração proporcional** | `text` ficava desatualizado quando o `percent` mudava. | `parseDurationToSeconds` + `formatDurationFromSeconds` recalculam o tempo após cada redistribuição. |

---

## 2. Próximos passos prioritários (curto prazo)

### 2.1. Credentials

Credentials are configured only through environment variables on the host. (Section content removed when this document was added to the repository.)

### 2.2. Validação visual end-to-end
Subir local (`./mvnw spring-boot:run`) e bater nos endpoints:
- `/api/music?user=n33miaz` — verificar fallback do vinil quando deslogar do Spotify
- `/api/langs?username=n33miaz` — conferir se C# absorve CSHTML/Razor e se Binary sumiu do Weekly Focus
- `/api/stats?username=n33miaz` — confirmar que primeira request já volta dado (sem cache pré-aquecido)

### 2.3. Métricas com Actuator/Micrometer
`spring-boot-starter-actuator` já está incluso. Falta expor `cache` + `http.client.requests`:
```properties
management.endpoints.web.exposure.include=health,info,metrics,caches
management.metrics.distribution.percentiles-histogram.http.client.requests=true
```
Com isso medimos: hit-rate por cache, p95 de chamadas externas, falhas por host (GitHub/WakaTime/Last.fm).

---

## 3. Generalização — abrir para qualquer usuário com customização

Hoje o `UserRestrictionFilter` trava qualquer `username != n33miaz`. O objetivo é manter a economia do free tier **mas oferecer um modo "BYOK"** (Bring Your Own Key).

### 3.1. Modelo de tenants
```
┌─────────────┐    ┌──────────────────┐    ┌─────────────┐
│ HTTP Filter │ →  │  TenantResolver  │ →  │  Services   │
└─────────────┘    └──────────────────┘    └─────────────┘
                          │
                          ├─ tier=OWNER    → usa tokens do .env (n33miaz)
                          ├─ tier=BYOK     → usa tokens vindos em header (`X-GH-Token`, `X-WAKA-Token`, `X-LFM-Token`)
                          └─ tier=PUBLIC   → só endpoints sem token (langs públicos via GraphQL anônimo, top public users)
```

**Vantagem:** mantém grátis para curiosos (PUBLIC), mas usuários sérios trazem token próprio → não estoura *seu* rate-limit.

### 3.2. Customização de estilo (sem reinventar a query string)
Hoje cada endpoint replica `title_color`, `text_color`, `bg_color`, `border_color`, `icon_color`, `hide_border`. Propor um **`StyleSpec`** opcional:

```
/api/stats?username=foo&theme=tokyonight
/api/stats?username=foo&style=[removed]  (Base64 JSON)
```

- **Themes built-in:** `tokyonight`, `dracula`, `nord`, `gruvbox-dark`, `cyberpunk`, `default`.
- **Style spec:** Base64 de um JSON `{title, bg, text, border, icon, ring, fire, …}` — permite paletas inteiras sem 12 querystrings.
- **Fallback:** parâmetros individuais continuam funcionando e sobrescrevem o theme.

Implementação: criar `StyleResolver` que combina, em ordem de precedência:
1. Parâmetros individuais (`title_color`, `text_color`, …) — vencem tudo.
2. `style=<base64>` — JSON com paleta completa.
3. `theme=<name>` — preset.
4. Default atual (hardcoded por card).

### 3.3. SDK de cards reutilizáveis
Hoje cada SVG é uma string template gigante dentro do `SvgService`. Para escalar para mais cards (e para terceiros lerem):

- Quebrar `SvgService` em `CardRenderer` interface + implementações:
  - `StatsCardRenderer`, `StreakCardRenderer`, `MusicCardRenderer`, `LanguageCardRenderer`, `ContributionCardRenderer`, …
- Cada um recebe `(Data, StyleSpec) → String`.
- Helpers comuns (`describeArc`, `escapeHtml`, `truncate`, `wrapWithLink`, `getCommonStyles`) vão para `SvgRenderHelpers`.
- Vantagem: testes unitários focados por card; novos cards (ex: "Wakatime Languages Pie Last Year") são uma classe nova.

---

## 4. Persistência — banco de dados para histórico real

> **Motivação do usuário:** _"a ideia do banco de dados é suprir a dor de que só podemos pegar informações do wakatime, por exemplo, de uma semana, com esse banco poderíamos fazer métricas maiores e guardar histórico"._

### 4.1. Por que WakaTime precisa de persistência
A API gratuita do WakaTime **só devolve 14 dias** (`/users/.../summaries?range=last_7_days`, `last_14_days`). Não dá pra montar:
- Heatmap anual
- Comparativo mês-a-mês
- Top linguagens "all time" (existe `/all_time_since_today` mas é só total, sem breakdown por linguagem por período)
- Streak de codificação real (atualmente vem do GitHub, não da IDE)

**Solução:** ingerir o `/users/.../summaries` diariamente e gravar.

### 4.2. Stack proposta
| Componente | Recomendação | Por quê |
|---|---|---|
| **Banco** | PostgreSQL (Supabase free tier ou OCI Autonomous) | Já no perfil do user; suporta `tstzrange`, `JSONB`, particionamento por data. |
| **Driver** | Spring Data R2DBC (`r2dbc-postgresql`) | Mantém o stack reativo (`WebFlux/Mono`). Evita misturar JDBC bloqueante. |
| **Migrations** | Flyway | Padrão em projetos Spring; versionável no git. |

### 4.3. Schema mínimo

```sql
-- Captura diária do WakaTime (1 row por user × dia)
CREATE TABLE wakatime_daily_summary (
    id              BIGSERIAL PRIMARY KEY,
    username        TEXT NOT NULL,
    date            DATE NOT NULL,
    total_seconds   INT NOT NULL,
    captured_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (username, date)
);
CREATE INDEX ix_waka_daily_user_date ON wakatime_daily_summary (username, date DESC);

-- Breakdown por linguagem (1 row por user × dia × linguagem)
CREATE TABLE wakatime_daily_language (
    id              BIGSERIAL PRIMARY KEY,
    username        TEXT NOT NULL,
    date            DATE NOT NULL,
    language        TEXT NOT NULL,
    seconds         INT NOT NULL,
    percent         NUMERIC(5,2) NOT NULL,
    UNIQUE (username, date, language)
);
CREATE INDEX ix_waka_lang_user_date ON wakatime_daily_language (username, date DESC);

-- Capacidade futura: projetos, editors, OS
CREATE TABLE wakatime_daily_project (
    username TEXT NOT NULL,
    date     DATE NOT NULL,
    project  TEXT NOT NULL,
    seconds  INT NOT NULL,
    PRIMARY KEY (username, date, project)
);

-- Last.fm (opcional — top tracks/artists históricos)
CREATE TABLE lastfm_scrobble_daily (
    username    TEXT NOT NULL,
    date        DATE NOT NULL,
    artist      TEXT NOT NULL,
    track       TEXT NOT NULL,
    play_count  INT NOT NULL,
    PRIMARY KEY (username, date, artist, track)
);
```

> **GitHub NÃO precisa** — o GraphQL `contributionsCollection` já entrega ano inteiro, e `repositories.languages` é cumulativo. Confirmado conforme pedido do usuário.

### 4.4. Job de ingestão
- **Quando:** `@Scheduled(cron = "0 30 4 * * *", zone = "America/Sao_Paulo")` — 04:30, logo após o warm-up.
- **O que faz:**
  1. Para cada usuário ativo → `GET /users/{user}/summaries?start=ontem&end=ontem`.
  2. `INSERT … ON CONFLICT (username, date) DO UPDATE` (idempotente).
  3. Para cada `language` no `grand_total.languages`: insere em `wakatime_daily_language`.
- **Backfill:** ao subir o sistema, faz pull dos últimos 14 dias do WakaTime para encher buracos iniciais (free tier).

### 4.5. Novos endpoints que viram possíveis
| Endpoint | Saída |
|---|---|
| `/api/waka/year-heatmap?user=…&year=2026` | SVG estilo "contribution graph" mas com horas de código |
| `/api/waka/timeline?user=…&from=…&to=…` | Linha temporal de horas por dia |
| `/api/waka/top-languages?user=…&period=year` | Donut igual ao Weekly Focus, mas com janela arbitrária |
| `/api/waka/streak?user=…` | Streak real de IDE (não de commits) |
| `/api/music/recap?user=…&year=…` | "Spotify Wrapped" caseiro a partir dos scrobbles |

### 4.6. Considerações operacionais
- **LGPD:** se abrir para terceiros, salvar consent + ter rota `DELETE /api/me` que apaga linhas por `username`.
- **Particionamento:** após 2 anos, `wakatime_daily_language` cresce. Particionar por ano (`PARTITION BY RANGE (date)`).
- **Retention:** definir TTL configurável (ex: 5 anos) para evitar custo infinito.

---

## 5. Resiliência & Observability

### 5.1. Circuit Breaker
Adicionar `resilience4j-reactor` em GitHub/WakaTime/Last.fm. Em cima do shadow fallback atual:
```
fetch ─[CB open after 50% errors em 20 chamadas]→ direto pro shadow por 30s
```
Evita "thundering herd" quando uma API externa cai.

### 5.2. Health checks customizados
```java
@Component
public class GithubHealthIndicator implements ReactiveHealthIndicator { … }
```
Expostos em `/actuator/health/github`, `/actuator/health/wakatime`, `/actuator/health/lastfm` — permitem o uptime monitor (UptimeRobot, Better Stack) detectar degradação parcial.

### 5.3. Logging estruturado
Hoje é `System.out.println` solto. Migrar para SLF4J + `logback-spring.xml` com JSON output (compatível com Render/Datadog/Grafana Loki). Adicionar MDC com `username` + `endpoint`.

---

## 6. Bônus técnicos discutidos

### 6.1. CSHTML + C# (e similares) — ✅ já entregue
Aplicado via `LANG_ALIASES` no `SvgService`. Cobre:
- **C#:** CSHTML, Razor, Razor Component, ASP.NET, Blazor, XAML
- **TypeScript:** TSX
- **JavaScript:** JSX, Svelte
- **PHP:** Blade, Twig
- **Ruby:** ERB
- **HTML:** Handlebars, Pug, EJS, Jinja, Thymeleaf
- **CSS:** SCSS, SASS, LESS, Stylus, PostCSS
- **Java:** Properties, JSP

Para adicionar novas: editar `LANG_ALIASES` em `SvgService.java`. No futuro, mover para um YAML carregado no startup (`language-aliases.yml`) — permite hot-reload sem rebuild.

### 6.2. Tema dinâmico no SVG
SVGs hoje injetam cor estática no `<style>`. Suportar `@media (prefers-color-scheme: dark)` no SVG permite que cards adaptem automaticamente ao tema do README (GitHub light/dark):

```xml
<style>
  .header { fill: var(--title, #762075); }
  @media (prefers-color-scheme: dark) {
    :root { --title: #c084fc; --bg: #0d1117; }
  }
</style>
```

GitHub Camo proxy preserva CSS dentro do SVG → funciona.

---

## 7. Ordem sugerida de execução

1. **🔴 Segurança** (2.1) — tirar credenciais agora.
2. **Validação visual** (2.2) — confirmar que os fixes não regrediram nada.
3. **Persistência** (4.x) — montar schema + ingestão; primeiro endpoint útil em ~1 dia.
4. **Métricas** (2.3 + 5.2) — observabilidade antes de abrir para público.
5. **Multi-tenant + temas** (3.x) — abrir a API com BYOK e themes.
6. **Resilience4j + circuit breakers** (5.1) — após ter tráfego real para tunar thresholds.
7. **Dark mode adaptativo** (6.2) — feature de fechamento, alta visibilidade no marketing.

---

## 8. Riscos identificados

| Risco | Mitigação |
|---|---|
| `WakaTimeService` antigo dependia do warm-up das 04:00 — usuários acessando antes recebiam vazio. | Já resolvido: `readThrough` retorna o Mono real direto. Monitorar p95 das primeiras requests pós-deploy. |
| Tokens versionados no histórico do git. | Rotacionar imediatamente + reescrever histórico via `git filter-repo`. |
| Shadow cache cresce sem limite no caso da imagem (cache `IMAGES`). | `maximumSize(1000)` já configurado, suficiente para ~3 anos de capas únicas. |
| Render free tier dorme após 15min. | Manter pingback (UptimeRobot a cada 5min) ou migrar para Fly.io free tier (sem cold start). |
| Last.fm desabilitou imagens de artista em 2019. | Cadeia atual já contorna via `artist.getTopAlbums` (pega capa do álbum mais tocado do artista). |

---

**Última atualização das implementações nesse refactor:** ver `git diff main` em `src/main/java/com/n33miaz/stats/`.
