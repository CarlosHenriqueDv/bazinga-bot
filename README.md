# Bazinga Bot 🤓

Bot do Telegram para pedir filmes, séries e animes ao [Seerr](https://github.com/seerr-team/seerr)
(Overseerr/Jellyseerr), com escolha entre **dublado** e **legendado** a cada pedido.

```
Você:    matrix
Bazinga: [pôster] 🎬 Matrix (1999) · Filme             [Pedir]
         [pôster] 🎬 Matrix Reloaded (2003) · ✅ Já está no Jellyfin
Você:    (toca em Pedir)
Bazinga: [🇧🇷 Dublado] [🔤 Legendado]
Você:    (toca em Dublado)
Bazinga: 🎉 Pedido feito! Matrix (1999), dublado. Bazinga!
         Te aviso aqui quando chegar no Jellyfin. 📬
   (horas depois)
Bazinga: 🍿 Matrix (1999) chegou no Jellyfin! Versão dublada. Bom filme!
```

Séries são pedidas **uma temporada por vez**, para não sobrecarregar os downloads:

```
Você:    breaking bad
Bazinga: [pôster] 📺 Breaking Bad (2008) · Série        [Pedir]
Você:    (toca em Pedir)
Bazinga: [T1 ✅ baixada] [T2 ⏳ pedida]
         [Temporada 3]   [Temporada 4]
Você:    (toca em Temporada 3)
Bazinga: [🇧🇷 Dublado] [🔤 Legendado]
Você:    (toca em Legendado)
Bazinga: 🎉 Pedido feito! Breaking Bad (2008), temporada 3, legendado. Bazinga!
```

## Como funciona

- **Nada exposto na internet.** O bot busca as mensagens no Telegram por *long polling*
  ([`getUpdates`](https://core.telegram.org/bots/api#getupdates)): só faz conexões de saída.
  Não precisa de porta aberta, domínio nem certificado.
- **Fala com a Bot API direto**, por HTTP, sem biblioteca de bot. Cada chamada tem o link da
  documentação oficial no código.
- **Só responde a quem está liberado** (`ALLOWED_CHAT_IDS`), em mensagens e em botões.
  Quando alguém de fora tenta usar, o admin recebe um aviso com o id para liberar.
- **Dublado** envia o perfil de qualidade configurado; **Legendado** não envia perfil e
  deixa o Seerr usar o padrão dele.
- **Séries mostram a situação de cada temporada**: `✅ baixada`, `⏳ pedida` (pedido aberto
  ou em download) e `🟡 em parte`. Essas só mostram um aviso ao tocar; as demais podem ser
  pedidas. Especiais (temporada 0) não aparecem. Exige pedidos parciais de série ligados
  no Seerr (Settings → General; `partialRequestsEnabled` no `settings.json`).
- **Avisa quando chega, só para quem pediu.** Cada pedido fica anotado em `data/pending.json`
  e, a cada `CHECK_INTERVAL_MINUTES`, o bot confere no Seerr se o título já está no Jellyfin.
  Filme avisa quando fica disponível; temporada de série avisa uma vez, quando chegam os
  primeiros episódios.
  Se o título voltar a "pode pedir" no Seerr (pedido recusado ou apagado), o bot avisa e para
  de acompanhar; depois de 30 dias sem chegar (caso clássico: dublado que não existe), também.
- Pedidos entram no Seerr em nome do dono da API key (normalmente o admin), então são
  aprovados automaticamente.

## Configuração

Copie `.env.example` para `.env` e preencha. O `.env` está no `.gitignore` e **nunca** deve ser commitado.

| Variável | O que é |
|---|---|
| `TELEGRAM_BOT_TOKEN` | Token do bot, gerado pelo [@BotFather](https://t.me/BotFather) |
| `SEERR_URL` | Endereço do Seerr, ex.: `http://seerr:5055` |
| `SEERR_API_KEY` | Seerr → Settings → General → API Key |
| `ALLOWED_CHAT_IDS` | Ids do Telegram liberados, separados por vírgula |
| `ADMIN_CHAT_ID` | Opcional: recebe aviso de acesso negado |
| `RADARR_PROFILE_DUBLADO` | Id do perfil de qualidade dublado no Radarr |
| `SONARR_PROFILE_DUBLADO` | Id do perfil de qualidade dublado no Sonarr |
| `CHECK_INTERVAL_MINUTES` | Opcional: intervalo da conferência de chegada, em minutos (padrão 5) |
| `DATA_DIR` | Opcional: pasta do `pending.json` (padrão `data`; no Docker, `/app/data` no volume `bazinga-data`) |

**Descobrir o id de alguém:** a pessoa manda qualquer mensagem para o bot; o log mostra
`Acesso negado para Fulano [id 123456789]` (e o admin recebe o mesmo aviso).

## Rodando

Com Docker, na mesma rede do Seerr:

```bash
docker compose up -d --build
docker compose logs -f
```

Pela IDE ou terminal (Java 25 + Maven): o bot lê o `.env` do diretório atual.

```bash
mvn package
java -jar target/bazinga-bot.jar
```

Só uma instância pode rodar por token: se a do servidor estiver no ar, pare-a antes de rodar
pela IDE (o log avisa com "Outra instância do bot está buscando mensagens").

## Liberando uma pessoa nova

1. A pessoa abre `t.me/<username_do_bot>`, toca em **Iniciar** e manda qualquer mensagem.
   Ela recebe "🔒 Este bot é privado." (esperado).
2. O admin (`ADMIN_CHAT_ID`) recebe um aviso com o id dela:
   ```
   👀 Fulano (@usuario) [id 1234567890] tentou usar o bot.
   ```
   Se o aviso não chegar, o id também está no log:
   ```bash
   docker logs bazinga-bot 2>&1 | grep "Acesso negado"
   ```
3. Acrescente o id no `.env`, separado por vírgula e sem espaço:
   ```
   ALLOWED_CHAT_IDS=111111111,1234567890
   ```
4. Recrie o container para ele reler o `.env`:
   ```bash
   docker compose up -d --force-recreate
   ```
   ⚠️ `docker compose restart` **não** relê o `.env`: o bot voltaria com a lista antiga.
5. Confira no log: `Bazinga no ar! N pessoa(s) liberada(s).`
6. A pessoa manda uma mensagem de novo e agora recebe as boas-vindas.

## Roadmap

- [x] Busca, escolha dublado/legendado e pedido
- [x] Séries: escolha de uma temporada por pedido, com a situação de cada uma
- [x] Aviso de "ficou disponível" só para quem pediu (séries: quando chegam os primeiros episódios)
