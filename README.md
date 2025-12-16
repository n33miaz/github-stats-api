# Github Stats API

API em Java/Spring Boot para gerar métricas, dashboards e cards SVG dinâmicos para perfis do GitHub.

## 😡 Motivação

Cansei de depender de ferramentas de terceiros (como `github-readme-stats`, `metrics`, etc.) que frequentemente ficam offline, atingem o rate-limit e quebram o layout, deixando o perfil com imagens de "erro".

O objetivo foi criar uma solução própria, onde eu tenho controle total sobre o design, as cores e a disponibilidade, integrando dados do **GitHub**, **WakaTime** e **Last.fm**.

## 🛠️ Tech Stack

*   **Java 17**
*   **Spring Boot 3.4** (WebFlux/Reactor)
*   **Project Reactor** (Programação Reativa para chamadas assíncronas)
*   **Caffeine Cache** (Gerenciamento de cache em memória)
*   **GraphQL** (Consumo da API do GitHub)
*   **Docker** (Containerização)
*   **Render** (Hospedagem Free Tier)

## ⚙️ Como Funciona

A API não usa bibliotecas de processamento de imagem (como AWT ou Java2D) para não pesar o container. **Ela gera XML (SVG) puro via manipulação de Strings.**

1.  **Request:** O cliente (GitHub Profile) pede uma imagem (ex: `/api/stats`).
2.  **Cache Check:** Verifica se já existe esse SVG gerado no Caffeine Cache.
3.  **Data Fetching:** Se não houver cache, faz chamadas paralelas (usando `Mono.zip`) para:
    *   GitHub GraphQL API (para dados precisos de repositórios e contribuições).
    *   WakaTime API (para tempo de codificação).
    *   Last.fm API (para música atual).
4.  **SVG Assembly:** Os dados são injetados em templates de Strings que formam o SVG.
    *   *Nota:* Imagens externas (capas de álbum, ícones) são baixadas e convertidas para **Base64** para garantir que renderizem corretamente dentro do proxy de imagens do GitHub (Camo).
5.  **Response:** Retorna o SVG com headers de cache apropriados.

## 🚧 Desafios e Problemáticas

Durante o desenvolvimento, enfrentei alguns problemas técnicos chatos:

1.  **Cálculo de Largura de Texto:**
    *   Como o SVG é gerado no backend sem uma engine de renderização de fonte, centralizar textos ou calcular o tamanho do background de um badge é difícil.
    *   *Solução:* Criei um algoritmo heurístico (`estimateTextWidth`) que "chuta" a largura baseada nos caracteres (maiúsculas ocupam mais, 'i' ocupa menos, etc.). Não é perfeito, mas funciona para 99% dos casos.

2.  **Rate Limiting do GitHub:**
    *   A API do GitHub é restrita. Fazer requisições a cada *page load* do perfil derrubaria a API rápido.
    *   *Solução:* Implementação agressiva de Cache (Caffeine). Dados pesados expiram em horas/dias, dados voláteis (música tocando) expiram em segundos.

3.  **Imagens Externas no GitHub:**
    *   O GitHub usa um proxy (Camo) para imagens. Se o SVG linkar uma imagem externa (ex: capa do álbum do Last.fm), muitas vezes o Camo bloqueia ou falha em carregar.
    *   *Solução:* A API baixa a imagem no backend, converte para Base64 e embuti direto no SVG. Isso aumentou o tamanho do payload, mas garantiu a renderização.

4.  **Hospedagem Gratuita (Render):**
    *   O plano free do Render "hiberna" após inatividade. O primeiro request demora ~50 segundos.
    *   *Solução:* Otimizei o startup do Spring Boot removendo dependências desnecessárias, mas o "cold start" é inevitável no free tier. O cache ajuda nas requisições subsequentes.

## 🚀 Endpoints Principais

A documentação completa (Swagger) está disponível `http://localhost:8080/swagger-ui.html`.

*   `/api/stats`: Card geral com commits, PRs, Issues e Rank.
*   `/api/streak`: Contador de dias consecutivos codando.
*   `/api/langs`: Gráfico de rosca com linguagens mais usadas.
*   `/api/graph`: Gráfico de área (estilo stock market) de contribuições.
*   `/api/music`: Dashboard do Last.fm (Música atual + Top Artistas).
*   `/api/pin`: Card customizado para repositórios.
*   `/api/layout/*`: Endpoints que combinam múltiplos cards em uma única imagem.