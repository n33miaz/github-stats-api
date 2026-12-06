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
    - Last.fm API (para música atual).
5.  **SVG Assembly:** Os dados são injetados em templates de Strings que formam o SVG.
    - _Nota:_ Imagens externas são convertidas para **Base64** no backend para garantir que renderizem corretamente dentro do proxy de imagens do GitHub (Camo).
6.  **Response:** Retorna o SVG com headers de cache apropriados.

## Colour parameters

Colours are hex values without `#` (3, 4, 6 or 8 digits). An invalid value is ignored. Explicit parameters override the `theme` preset (`n33miaz`, `light`, `tokyonight`, `dracula`, `nord`), and a preset may set any name below. Routes are relative to `/api/`.

| Parameter | Routes | Paints |
|---|---|---|
| `title_color` | card routes with titles | Titles |
| `text_color` | all card routes | Text |
| `icon_color` | card routes with icons | Icons |
| `bg_color` | all card routes except `banner` | Card background |
| `border_color` | all card routes except `banner` | Card border |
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
| `badge_color` | `stats`, `streak`, `layout/stats` | Coding time badge (default: 39d353) |
| `divider_color` | `streak`, `layout/stats`, `langs` | Column dividers (default: text colour) |
| `lang_color` | `pin`, `layout/pins`, `layout/showcase` | Language dot of a pin (default: language colour) |
| `lang_colors` | `langs` | Comma separated colours of the Most Used chart, by position |
| `focus_colors` | `langs` | Comma separated colours of the Weekly Focus chart, by position |
| `logo_color` | `banner`, `layout/showcase` | Banner logo (default: title colour) |
| `arrow_color` | `banner`, `layout/showcase` | Banner arrows (default: 39d353) |
| `tag_color` | `banner`, `layout/showcase` | Banner tag text (default: title colour) |
| `tag_bg_color` | `banner`, `layout/showcase` | Banner tag fill (default: title colour) |
| `tag_border_color` | `banner`, `layout/showcase` | Banner tag border (default: title colour) |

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
