package bazinga.notify;

import bazinga.seerr.Availability;
import bazinga.seerr.MediaType;
import bazinga.seerr.SeasonInfo;
import bazinga.seerr.Seerr;
import bazinga.seerr.SeerrException;
import bazinga.telegram.TelegramException;
import bazinga.telegram.TelegramGateway;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Confere de tempos em tempos se os pedidos pendentes chegaram e avisa quem pediu.
 *
 * <p>A conferência é pelo título (filme, ou temporada de série) e não pelo id do pedido, então
 * vale também para quem tentou pedir algo que outra pessoa já tinha pedido.
 *
 * <p>Cada pendente termina de um destes jeitos, sempre com uma mensagem para quem pediu:
 * <ul>
 *   <li>chegou: filme disponível, ou temporada com pelo menos parte dos episódios;</li>
 *   <li>cancelado: o título voltou a "pode pedir" no Seerr (pedido recusado ou apagado);</li>
 *   <li>desistência: passou de {@link #GIVE_UP_AFTER} sem chegar.</li>
 * </ul>
 * O registro só sai da lista depois que a mensagem foi entregue: se o Telegram falhar, tenta de
 * novo na próxima rodada.
 */
public final class ArrivalChecker implements Runnable {

    private static final Logger LOG = Logger.getLogger(ArrivalChecker.class.getName());

    public static final Duration GIVE_UP_AFTER = Duration.ofDays(30);

    private final PendingStore store;
    private final Seerr seerr;
    private final TelegramGateway telegram;
    private final Clock clock;
    /**
     * Logo depois do pedido o Seerr pode ainda não refletir a mudança; um registro mais novo que
     * isso não é dado como cancelado.
     */
    private final Duration cancelGrace;

    public ArrivalChecker(PendingStore store, Seerr seerr, TelegramGateway telegram, Clock clock, Duration interval) {
        this.store = store;
        this.seerr = seerr;
        this.telegram = telegram;
        this.clock = clock;
        this.cancelGrace = interval;
    }

    /**
     * Chamado pelo agendador. Uma exceção que escapasse daqui cancelaria todas as rodadas
     * seguintes sem aviso, por isso tudo é capturado.
     */
    @Override
    public void run() {
        try {
            checkOnce();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Erro na conferência dos pedidos pendentes", e);
        }
    }

    /** Uma rodada: confere cada pendente uma vez. */
    void checkOnce() {
        List<PendingRequest> pending = store.snapshot();
        if (pending.isEmpty()) {
            return;
        }
        // Várias pessoas esperando o mesmo título: uma consulta só por rodada.
        Map<Integer, Availability> movies = new HashMap<>();
        Map<Integer, List<SeasonInfo>> series = new HashMap<>();

        for (PendingRequest request : pending) {
            Availability availability;
            try {
                availability = availabilityOf(request, movies, series);
            } catch (SeerrException e) {
                if (e.httpStatus() == 0) {
                    // Sem resposta nenhuma: o Seerr está fora do ar, não adianta tentar os outros.
                    LOG.warning("Seerr indisponível na conferência dos pedidos: " + e.getMessage() + ". Tento na próxima rodada.");
                    return;
                }
                // Erro HTTP só deste título (sumiu do TMDB, erro interno...): situação desconhecida,
                // segue para os outros. A desistência dos 30 dias continua valendo para ele.
                LOG.warning("Seerr não informou a situação de " + request.describe() + ": " + e.getMessage());
                availability = null;
            }
            String message = messageFor(request, availability);
            if (message != null) {
                deliver(request, message);
            }
        }
    }

    private Availability availabilityOf(PendingRequest request,
                                        Map<Integer, Availability> movies,
                                        Map<Integer, List<SeasonInfo>> series) {
        if (request.type() == MediaType.MOVIE) {
            return movies.computeIfAbsent(request.tmdbId(), seerr::movieAvailability);
        }
        List<SeasonInfo> seasons = series.computeIfAbsent(request.tmdbId(), seerr::seasons);
        return seasons.stream()
                .filter(s -> request.season() != null && s.number() == request.season())
                .map(SeasonInfo::availability)
                .findFirst()
                .orElse(null);
    }

    /** A mensagem para mandar agora, ou {@code null} se o pedido continua esperando. */
    String messageFor(PendingRequest request, Availability availability) {
        Instant now = clock.instant();
        Duration age = Duration.between(request.requestedAt(), now);
        String version = request.dubbed() == null ? "" : request.dubbed() ? " Versão dublada." : " Versão legendada.";

        if (availability == Availability.AVAILABLE || availability == Availability.PARTIAL) {
            if (request.type() == MediaType.MOVIE) {
                return "🍿 " + request.title() + " chegou no Jellyfin!" + version + " Bom filme!";
            }
            if (availability == Availability.AVAILABLE) {
                return "📺 " + request.describe() + ", chegou no Jellyfin!" + version + " Bazinga!";
            }
            return "📺 " + request.describe() + ": os primeiros episódios já estão no Jellyfin!" + version;
        }
        if (availability == Availability.REQUESTABLE && age.compareTo(cancelGrace) > 0) {
            return "🚫 O pedido de " + request.describe() + " foi recusado ou apagado no servidor. "
                    + "Se ainda quiser, é só pedir de novo.";
        }
        if (age.compareTo(GIVE_UP_AFTER) > 0) {
            return "⌛ " + request.describe() + " ainda não chegou depois de " + GIVE_UP_AFTER.toDays() + " dias. "
                    + "Parei de acompanhar; se quiser, avise quem cuida do servidor.";
        }
        return null;
    }

    private void deliver(PendingRequest request, String message) {
        try {
            telegram.sendMessage(request.chatId(), message, null);
        } catch (TelegramException e) {
            if (Duration.between(request.requestedAt(), clock.instant()).compareTo(GIVE_UP_AFTER) > 0) {
                // Ex.: a pessoa bloqueou o bot. Sem este limite, tentaria a cada rodada para sempre.
                LOG.warning("Não consegui avisar o chat " + request.chatId() + " sobre " + request.describe()
                        + " (" + e.getMessage() + ") e o pedido passou de " + GIVE_UP_AFTER.toDays() + " dias: descartado.");
                removeQuietly(request);
                return;
            }
            LOG.warning("Não consegui avisar o chat " + request.chatId() + " sobre " + request.describe()
                    + ": " + e.getMessage() + ". Tento na próxima rodada.");
            return;
        }
        LOG.info(() -> "Avisado o chat " + request.chatId() + ": " + message.lines().findFirst().orElse(""));
        removeQuietly(request);
    }

    private void removeQuietly(PendingRequest request) {
        try {
            store.remove(request);
        } catch (RuntimeException e) {
            // Em memória já saiu; só o arquivo ficou para trás (e a próxima gravação corrige).
            LOG.warning("Não consegui tirar o pedido do arquivo: " + e.getMessage());
        }
    }
}
