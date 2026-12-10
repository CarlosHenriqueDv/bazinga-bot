package bazinga.bot;

import bazinga.Config;
import bazinga.bot.CallbackData.Audio;
import bazinga.notify.PendingRequest;
import bazinga.notify.PendingStore;
import bazinga.seerr.Availability;
import bazinga.seerr.MediaType;
import bazinga.seerr.SearchResult;
import bazinga.seerr.SeasonInfo;
import bazinga.seerr.Seerr;
import bazinga.seerr.SeerrException;
import bazinga.telegram.TelegramException;
import bazinga.telegram.TelegramGateway;
import bazinga.telegram.TelegramGateway.Button;
import bazinga.telegram.TelegramGateway.CallbackQuery;
import bazinga.telegram.TelegramGateway.Keyboard;
import bazinga.telegram.TelegramGateway.Message;
import bazinga.telegram.TelegramGateway.Update;
import bazinga.telegram.TelegramGateway.User;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * A conversa: texto vira busca, "Pedir" mostra Dublado/Legendado, a escolha vira pedido no Seerr.
 *
 * <p>Só responde a quem está em {@code ALLOWED_CHAT_IDS}, tanto em mensagens quanto em cliques
 * de botão: conferir só as mensagens deixaria os botões abertos para qualquer um.
 */
public final class BazingaBot implements Consumer<Update> {

    private static final Logger LOG = Logger.getLogger(BazingaBot.class.getName());

    static final String HELP = """
            Oi! Eu sou o Bazinga 🤓

            Me manda o nome de um filme, série ou anime que eu procuro pra você.
            Exemplo: matrix

            Depois é só tocar em "Pedir" e escolher Dublado ou Legendado.""";

    static final String WILL_NOTIFY = "Te aviso aqui quando chegar no Jellyfin. 📬";

    static final String DUBBED_WARNING =
            "⚠️ A versão dublada pode demorar ou nem existir. Se não chegar, avise quem cuida do servidor.";

    private final TelegramGateway telegram;
    private final Seerr seerr;
    private final Config config;
    private final PendingStore pending;
    private final Clock clock;
    /** Para avisar o admin só uma vez por intruso, não a cada mensagem. */
    private final Set<Long> reportedStrangers = ConcurrentHashMap.newKeySet();

    public BazingaBot(TelegramGateway telegram, Seerr seerr, Config config, PendingStore pending, Clock clock) {
        this.telegram = telegram;
        this.seerr = seerr;
        this.config = config;
        this.pending = pending;
        this.clock = clock;
    }

    @Override
    public void accept(Update update) {
        if (update.callbackQuery() != null) {
            onCallback(update.callbackQuery());
        } else if (update.message() != null && update.message().text() != null && update.message().from() != null) {
            onMessage(update.message());
        }
    }

    // ---- Mensagens de texto ----

    private void onMessage(Message message) {
        long chatId = message.chat().id();
        User from = message.from();
        if (!config.isAllowed(from.id())) {
            rejectStranger(chatId, from);
            return;
        }

        String text = message.text().strip();
        if (text.isEmpty()) {
            return;
        }
        if (text.startsWith("/")) {
            telegram.sendMessage(chatId, HELP, null);
            return;
        }
        search(chatId, from, text);
    }

    private void search(long chatId, User from, String query) {
        LOG.info(() -> describe(from) + " buscou: " + query);
        List<SearchResult> results;
        try {
            results = seerr.search(query);
        } catch (SeerrException e) {
            LOG.warning("Busca falhou: " + e.getMessage());
            telegram.sendMessage(chatId, "😵 Não consegui falar com o servidor agora. Tenta de novo daqui a pouco.", null);
            return;
        }

        if (results.isEmpty()) {
            telegram.sendMessage(chatId,
                    "Não achei nada para \"" + query + "\". 🤔\nTenta o nome original ou em inglês.", null);
            return;
        }
        for (SearchResult result : results) {
            sendResult(chatId, result);
        }
    }

    private void sendResult(long chatId, SearchResult result) {
        String caption = caption(result);
        Keyboard keyboard = resultKeyboard(result);
        if (result.posterUrl() != null) {
            try {
                telegram.sendPhoto(chatId, result.posterUrl(), caption, keyboard);
                return;
            } catch (TelegramException e) {
                // O Telegram às vezes não consegue baixar o pôster; manda só o texto.
                LOG.fine(() -> "Pôster falhou, enviando texto: " + e.getMessage());
            }
        }
        telegram.sendMessage(chatId, caption, keyboard);
    }

    static String caption(SearchResult result) {
        String icon = result.type() == MediaType.MOVIE ? "🎬" : "📺";
        String kind = result.type() == MediaType.MOVIE ? "Filme" : "Série";
        String status = switch (result.availability()) {
            case AVAILABLE -> "\n✅ Já está no Jellyfin";
            case REQUESTED -> "\n⏳ Já foi pedido";
            case PARTIAL -> "\n🟡 Algumas temporadas já estão no Jellyfin";
            case REQUESTABLE -> "";
        };
        return icon + " " + result.titleWithYear() + "\n" + kind + status;
    }

    static Keyboard resultKeyboard(SearchResult result) {
        // Série sempre tem botão: o status geral não diz nada sobre cada temporada.
        // A grade de temporadas mostra o que já existe.
        if (result.type() == MediaType.TV || result.availability() == Availability.REQUESTABLE) {
            return Keyboard.row(button("Pedir", CallbackData.pick(result.type(), result.tmdbId())));
        }
        return null;
    }

    // ---- Cliques nos botões ----

    private void onCallback(CallbackQuery callback) {
        if (callback.from() == null || !config.isAllowed(callback.from().id())) {
            telegram.answerCallbackQuery(callback.id(), "🔒 Acesso negado");
            return;
        }
        CallbackData data = CallbackData.decode(callback.data());
        Message message = callback.message();
        if (data == null || message == null || message.chat() == null) {
            telegram.answerCallbackQuery(callback.id(), "Esse botão não vale mais. Faça uma busca nova.");
            return;
        }

        long chatId = message.chat().id();
        switch (data.action()) {
            case PICK -> {
                if (data.type() == MediaType.TV) {
                    showSeasons(callback, data, chatId, message);
                } else {
                    telegram.answerCallbackQuery(callback.id(), null);
                    telegram.editReplyMarkup(chatId, message.messageId(), audioKeyboard(data.type(), data.tmdbId(), null));
                }
            }
            case SEASON -> {
                telegram.answerCallbackQuery(callback.id(), "Temporada " + data.season() + ": dublada ou legendada?");
                telegram.editReplyMarkup(chatId, message.messageId(), audioKeyboard(data.type(), data.tmdbId(), data.season()));
            }
            case INFO -> telegram.answerCallbackQuery(callback.id(),
                    "A temporada " + data.season() + " já está no Jellyfin ou já foi pedida.");
            case REQUEST -> makeRequest(callback, data, chatId, message);
        }
    }

    private void showSeasons(CallbackQuery callback, CallbackData data, long chatId, Message message) {
        List<SeasonInfo> seasons;
        try {
            seasons = seerr.seasons(data.tmdbId());
        } catch (SeerrException e) {
            LOG.warning("Consulta de temporadas falhou: " + e.getMessage());
            telegram.answerCallbackQuery(callback.id(), "😵 Não consegui consultar as temporadas. Tenta de novo.");
            return;
        }
        if (seasons.isEmpty()) {
            telegram.answerCallbackQuery(callback.id(), "Não achei temporadas dessa série.");
            return;
        }
        telegram.answerCallbackQuery(callback.id(), "Qual temporada?");
        telegram.editReplyMarkup(chatId, message.messageId(), seasonsKeyboard(data.tmdbId(), seasons));
    }

    /** Duas temporadas por linha, para caber o texto ("T1 ✅ baixada") na tela do celular. */
    static Keyboard seasonsKeyboard(int tmdbId, List<SeasonInfo> seasons) {
        List<List<Button>> rows = new ArrayList<>();
        List<Button> row = new ArrayList<>();
        for (SeasonInfo season : seasons) {
            int n = season.number();
            Button button = switch (season.availability()) {
                case REQUESTABLE -> button("Temporada " + n, CallbackData.season(tmdbId, n));
                case AVAILABLE -> button("T" + n + " ✅ baixada", CallbackData.info(tmdbId, n));
                case REQUESTED -> button("T" + n + " ⏳ pedida", CallbackData.info(tmdbId, n));
                case PARTIAL -> button("T" + n + " 🟡 em parte", CallbackData.info(tmdbId, n));
            };
            row.add(button);
            if (row.size() == 2) {
                rows.add(row);
                row = new ArrayList<>();
            }
        }
        if (!row.isEmpty()) {
            rows.add(row);
        }
        return new Keyboard(rows);
    }

    static Keyboard audioKeyboard(MediaType type, int tmdbId, Integer season) {
        return Keyboard.row(
                button("🇧🇷 Dublado", CallbackData.request(type, tmdbId, Audio.DUBBED, season)),
                button("🔤 Legendado", CallbackData.request(type, tmdbId, Audio.SUBTITLED, season)));
    }

    private void makeRequest(CallbackQuery callback, CallbackData data, long chatId, Message message) {
        telegram.answerCallbackQuery(callback.id(), "Pedindo...");
        // Remove os botões antes de pedir, para um segundo toque não gerar pedido duplicado.
        telegram.editReplyMarkup(chatId, message.messageId(), null);

        String baseTitle = titleFrom(message);
        String title = baseTitle + (data.season() == null ? "" : ", temporada " + data.season());
        boolean dubbed = data.audio() == Audio.DUBBED;
        // Legendado não envia perfil: o Seerr usa o padrão dele (e o roteamento de anime continua valendo).
        Integer profileId = !dubbed ? null
                : data.type() == MediaType.MOVIE ? config.radarrDubProfileId() : config.sonarrDubProfileId();

        try {
            long requestId = seerr.request(data.type(), data.tmdbId(), data.season(), profileId);
            LOG.info(() -> describe(callback.from()) + " pediu " + data.type().apiValue() + " " + data.tmdbId()
                    + (data.season() == null ? "" : " T" + data.season())
                    + (dubbed ? " (dublado)" : " (legendado)") + ", pedido " + requestId);
            if (requestId <= 0) {
                telegram.sendMessage(chatId, "🤷 " + title + ": não havia nada novo para pedir, já está tudo pedido ou disponível.", null);
                return;
            }
            String confirmation = "🎉 Pedido feito! " + title + ", " + (dubbed ? "dublado" : "legendado") + ". Bazinga!";
            if (track(chatId, data, baseTitle, dubbed)) {
                confirmation += "\n" + WILL_NOTIFY;
            }
            if (dubbed) {
                confirmation += "\n\n" + DUBBED_WARNING;
            }
            telegram.sendMessage(chatId, confirmation, null);
        } catch (SeerrException e) {
            if (e.httpStatus() == 409) {
                String waiting = "⏳ " + title + " já tinha sido pedido. É só aguardar!";
                // A versão que vai chegar é a do pedido original, não a escolhida agora.
                if (track(chatId, data, baseTitle, null)) {
                    waiting += "\n" + WILL_NOTIFY;
                }
                telegram.sendMessage(chatId, waiting, null);
                return;
            }
            LOG.warning("Pedido falhou: " + e.getMessage());
            // Devolve os botões para dar para tentar de novo.
            telegram.editReplyMarkup(chatId, message.messageId(), audioKeyboard(data.type(), data.tmdbId(), data.season()));
            telegram.sendMessage(chatId, "😵 Não consegui fazer o pedido agora. Tenta de novo daqui a pouco.", null);
        }
    }

    /**
     * Anota o pedido para o aviso de chegada. O pedido no Seerr já foi feito: se anotar falhar,
     * só registra no log e a confirmação segue, sem a promessa de aviso.
     */
    private boolean track(long chatId, CallbackData data, String title, Boolean dubbed) {
        try {
            pending.add(new PendingRequest(chatId, data.type(), data.tmdbId(), data.season(), title, dubbed, clock.instant()));
            return true;
        } catch (RuntimeException e) {
            LOG.warning("Não consegui anotar o pedido para avisar quando chegar: " + e.getMessage());
            return false;
        }
    }

    /** Primeira linha da legenda ("🎬 Matrix (1999)"), sem o ícone. */
    static String titleFrom(Message message) {
        String text = message.caption() != null ? message.caption() : message.text();
        if (text == null || text.isBlank()) {
            return "O título";
        }
        String firstLine = text.lines().findFirst().orElse("").strip();
        int space = firstLine.indexOf(' ');
        return space > 0 ? firstLine.substring(space + 1) : firstLine;
    }

    // ---- Quem não está liberado ----

    private void rejectStranger(long chatId, User from) {
        LOG.info(() -> "Acesso negado para " + describe(from) + ". Para liberar, adicione " + from.id() + " em ALLOWED_CHAT_IDS.");
        telegram.sendMessage(chatId, "🔒 Este bot é privado.", null);

        Long admin = config.adminChatId();
        if (admin != null && reportedStrangers.add(from.id())) {
            telegram.sendMessage(admin, "👀 " + describe(from) + " tentou usar o bot.\n"
                    + "Para liberar, adicione " + from.id() + " em ALLOWED_CHAT_IDS e reinicie o bot.", null);
        }
    }

    private static String describe(User user) {
        String name = user.firstName() == null ? "Alguém" : user.firstName();
        String handle = user.username() == null ? "" : " (@" + user.username() + ")";
        return name + handle + " [id " + user.id() + "]";
    }

    private static Button button(String text, CallbackData data) {
        return new Button(text, data.encode());
    }
}
