package bazinga.notify;

import bazinga.Json;
import bazinga.seerr.Availability;
import bazinga.seerr.MediaType;
import bazinga.seerr.SearchResult;
import bazinga.seerr.SeasonInfo;
import bazinga.seerr.Seerr;
import bazinga.seerr.SeerrException;
import bazinga.telegram.TelegramException;
import bazinga.telegram.TelegramGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArrivalCheckerTest {

    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");
    private static final Duration INTERVAL = Duration.ofMinutes(5);

    @TempDir
    Path dir;

    private final FakeSeerr seerr = new FakeSeerr();
    private final FakeTelegram telegram = new FakeTelegram();
    private PendingStore store;
    private ArrivalChecker checker;

    @BeforeEach
    void setUp() {
        store = PendingStore.open(dir.resolve("pending.json"), Json.mapper());
        checker = new ArrivalChecker(store, seerr, telegram, Clock.fixed(NOW, ZoneOffset.UTC), INTERVAL);
    }

    @Test
    void filmeQueChegouAvisaQuemPediuESaiDaLista() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofHours(3))));
        seerr.movies.put(603, Availability.AVAILABLE);

        checker.checkOnce();

        assertEquals(List.of("111:🍿 Matrix (1999) chegou no Jellyfin! Versão dublada. Bom filme!"), telegram.sent);
        assertTrue(store.snapshot().isEmpty());
    }

    @Test
    void quemBateuNumPedidoExistenteEhAvisadoSemVersao() {
        store.add(new PendingRequest(111, MediaType.MOVIE, 603, null, "Matrix (1999)", null, NOW.minus(Duration.ofHours(3))));
        seerr.movies.put(603, Availability.AVAILABLE);

        checker.checkOnce();

        assertEquals(List.of("111:🍿 Matrix (1999) chegou no Jellyfin! Bom filme!"), telegram.sent);
    }

    @Test
    void filmeAindaBaixandoContinuaNaLista() {
        store.add(movie(111, 603, false, NOW.minus(Duration.ofHours(3))));
        seerr.movies.put(603, Availability.REQUESTED);

        checker.checkOnce();

        assertTrue(telegram.sent.isEmpty());
        assertEquals(1, store.snapshot().size());
    }

    @Test
    void temporadaAvisaQuandoChegamOsPrimeirosEpisodios() {
        store.add(season(222, 2, false, NOW.minus(Duration.ofDays(2))));
        store.add(season(333, 3, true, NOW.minus(Duration.ofDays(2))));
        seerr.seasons.put(70523, List.of(
                new SeasonInfo(1, 10, Availability.AVAILABLE),
                new SeasonInfo(2, 8, Availability.PARTIAL),
                new SeasonInfo(3, 8, Availability.REQUESTED)));

        checker.checkOnce();

        assertEquals(List.of("222:📺 Dark (2017), temporada 2: os primeiros episódios já estão no Jellyfin! Versão legendada."),
                telegram.sent);
        assertEquals(1, store.snapshot().size(), "temporada 3 continua esperando");
        assertEquals(1, seerr.seasonCalls, "uma consulta por série, mesmo com dois pendentes");
    }

    @Test
    void temporadaCompletaTambemAvisa() {
        store.add(season(222, 2, true, NOW.minus(Duration.ofDays(2))));
        seerr.seasons.put(70523, List.of(new SeasonInfo(2, 8, Availability.AVAILABLE)));

        checker.checkOnce();

        assertEquals(List.of("222:📺 Dark (2017), temporada 2, chegou no Jellyfin! Versão dublada. Bazinga!"), telegram.sent);
    }

    @Test
    void variasPessoasEsperandoOMesmoFilmeSaoAvisadasComUmaConsulta() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofHours(1))));
        store.add(movie(222, 603, false, NOW.minus(Duration.ofHours(1))));
        seerr.movies.put(603, Availability.AVAILABLE);

        checker.checkOnce();

        assertEquals(2, telegram.sent.size());
        assertEquals(1, seerr.movieCalls);
    }

    @Test
    void pedidoQueVoltouAPodePedirEhDadoComoCancelado() {
        store.add(movie(111, 603, false, NOW.minus(Duration.ofHours(1))));
        seerr.movies.put(603, Availability.REQUESTABLE);

        checker.checkOnce();

        assertTrue(telegram.sent.getFirst().contains("recusado ou apagado"));
        assertTrue(store.snapshot().isEmpty());
    }

    @Test
    void pedidoRecemFeitoNaoEhDadoComoCancelado() {
        store.add(movie(111, 603, false, NOW.minus(Duration.ofMinutes(2))));
        seerr.movies.put(603, Availability.REQUESTABLE);

        checker.checkOnce();

        assertTrue(telegram.sent.isEmpty());
        assertEquals(1, store.snapshot().size());
    }

    @Test
    void desisteDepoisDe30Dias() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofDays(31))));
        store.add(movie(222, 604, true, NOW.minus(Duration.ofDays(29))));
        seerr.movies.put(603, Availability.REQUESTED);
        seerr.movies.put(604, Availability.REQUESTED);

        checker.checkOnce();

        assertEquals(1, telegram.sent.size());
        assertTrue(telegram.sent.getFirst().startsWith("111:⌛ Matrix (1999) ainda não chegou depois de 30 dias"));
        assertEquals(604, store.snapshot().getFirst().tmdbId());
    }

    @Test
    void seerrForaDoArNaoPerdeNada() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofDays(31))));
        seerr.failWith = new SeerrException("falha de rede", 0);

        checker.run();

        assertTrue(telegram.sent.isEmpty());
        assertEquals(1, store.snapshot().size());
    }

    @Test
    void tituloComErroHttpContinuaAteADesistencia() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofDays(1))));
        seerr.failingTitles.put(603, new SeerrException("Seerr respondeu HTTP 500", 500));

        checker.checkOnce();

        assertTrue(telegram.sent.isEmpty());
        assertEquals(1, store.snapshot().size());
    }

    @Test
    void tituloComErroHttpNaoTravaOsOutros() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofDays(1))));
        store.add(movie(222, 604, true, NOW.minus(Duration.ofDays(1))));
        seerr.failingTitles.put(603, new SeerrException("Seerr respondeu HTTP 500", 500));
        seerr.movies.put(604, Availability.AVAILABLE);

        checker.checkOnce();

        assertEquals(1, telegram.sent.size());
        assertTrue(telegram.sent.getFirst().startsWith("222:"));
    }

    @Test
    void tituloComErroHttpTambemDesisteDepoisDe30Dias() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofDays(31))));
        seerr.failingTitles.put(603, new SeerrException("Seerr respondeu HTTP 500", 500));

        checker.checkOnce();

        assertTrue(telegram.sent.getFirst().contains("ainda não chegou depois de 30 dias"));
        assertTrue(store.snapshot().isEmpty());
    }

    @Test
    void chatQueNaoRecebeMaisEhDescartadoDepoisDe30Dias() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofDays(31))));
        telegram.failWith = new TelegramException("Forbidden: bot was blocked by the user", 403);

        checker.checkOnce();

        assertTrue(store.snapshot().isEmpty());
    }

    @Test
    void falhaNoTelegramMantemParaAProximaRodada() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofHours(1))));
        seerr.movies.put(603, Availability.AVAILABLE);
        telegram.failWith = new TelegramException("Too Many Requests", 429);

        checker.checkOnce();
        assertEquals(1, store.snapshot().size());

        telegram.failWith = null;
        checker.checkOnce();
        assertEquals(1, telegram.sent.size());
        assertTrue(store.snapshot().isEmpty());
    }

    @Test
    void erroInesperadoNaoDerrubaOAgendador() {
        store.add(movie(111, 603, true, NOW.minus(Duration.ofHours(1))));
        seerr.unexpected = new IllegalStateException("bug");

        checker.run(); // não pode lançar
        assertEquals(1, store.snapshot().size());
    }

    // ---- helpers ----

    private static PendingRequest movie(long chatId, int tmdbId, boolean dubbed, Instant requestedAt) {
        return new PendingRequest(chatId, MediaType.MOVIE, tmdbId, null, "Matrix (1999)", dubbed, requestedAt);
    }

    private static PendingRequest season(long chatId, int season, boolean dubbed, Instant requestedAt) {
        return new PendingRequest(chatId, MediaType.TV, 70523, season, "Dark (2017)", dubbed, requestedAt);
    }

    private static final class FakeSeerr implements Seerr {
        final Map<Integer, Availability> movies = new HashMap<>();
        final Map<Integer, List<SeasonInfo>> seasons = new HashMap<>();
        int movieCalls;
        int seasonCalls;
        SeerrException failWith;
        final Map<Integer, SeerrException> failingTitles = new HashMap<>();
        RuntimeException unexpected;

        @Override public String currentUserName() { return "admin"; }
        @Override public List<SearchResult> search(String query) { return List.of(); }
        @Override public long request(MediaType type, int tmdbId, Integer season, Integer profileId) { return 1; }

        @Override
        public List<SeasonInfo> seasons(int tmdbId) {
            seasonCalls++;
            fail(tmdbId);
            return seasons.getOrDefault(tmdbId, List.of());
        }

        @Override
        public Availability movieAvailability(int tmdbId) {
            movieCalls++;
            fail(tmdbId);
            return movies.getOrDefault(tmdbId, Availability.REQUESTED);
        }

        private void fail(int tmdbId) {
            if (unexpected != null) {
                throw unexpected;
            }
            if (failWith != null) {
                throw failWith;
            }
            if (failingTitles.containsKey(tmdbId)) {
                throw failingTitles.get(tmdbId);
            }
        }
    }

    private static final class FakeTelegram implements TelegramGateway {
        final List<String> sent = new ArrayList<>();
        TelegramException failWith;

        @Override public User getMe() { return new User(1, "Bazinga", "bazinga_bot"); }
        @Override public List<Update> getUpdates(long offset, int timeoutSeconds) { return List.of(); }
        @Override public void sendPhoto(long chatId, String photoUrl, String caption, Keyboard keyboard) { }
        @Override public void answerCallbackQuery(String id, String text) { }
        @Override public void editReplyMarkup(long chatId, long messageId, Keyboard keyboard) { }

        @Override
        public void sendMessage(long chatId, String text, Keyboard keyboard) {
            if (failWith != null) {
                throw failWith;
            }
            sent.add(chatId + ":" + text);
        }
    }
}
