# Guia de revisão

O funcionamento do serviço está descrito no `README.md`. Este guia só define as prioridades da revisão.

## Prioridades

1. Segurança: chaves de API, tokens e o segredo de administração nunca chegam a log, mensagem de exceção ou resposta.
2. Parâmetro de requisição usado em SVG ou em chamada externa é validado ou escapado.
3. As respostas mantêm os cabeçalhos `Cache-Control` certos.
4. Correção de bug vem com teste de regressão que falha sem a correção.

## Áreas sensíveis

- `src/main/**`: serviço HTTP público que devolve cards em SVG. Aponte entrada do usuário sem escape no SVG, chamada externa sem limite e falta de tratamento para limite de taxa da origem.
- `src/test/resources/snapshots/**` e `src/test/resources/visual/**`: snapshots visuais aprovados, que só mudam com aprovação visual explícita.
- `**/*.md`: texto público descreve o assunto e o resultado, sem histórico de processo interno, códigos de planejamento, dados pessoais nem caminhos da máquina local.

## Comentários

Aponte defeitos com um cenário concreto de falha (entrada, estado, resultado errado). Não repita preferências de formatação que o CI já cobra.
