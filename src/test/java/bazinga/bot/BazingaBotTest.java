package bazinga.bot;

import bazinga.Config;
import bazinga.Json;
import bazinga.notify.PendingRequest;
import bazinga.notify.PendingStore;
import bazinga.seerr.Availability;
import bazinga.seerr.MediaType;
import bazinga.seerr.SearchResult;
import bazinga.seerr.SeasonInfo;
import bazinga.seerr.Seerr;
import bazinga.seerr.SeerrException;
import bazinga.telegram.TelegramGateway;
import bazinga.telegram.TelegramGateway.CallbackQuery;
import bazinga.telegram.TelegramGateway.Chat;
import bazinga.telegram.TelegramGateway.Keyboard;
import bazinga.telegram.TelegramGateway.Message;
import bazinga.telegram.TelegramGateway.Update;
import bazinga.telegram.TelegramGateway.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BazingaBotTest {

    private static final long ADMIN = 111L;
    private static final long STRANGER = 999L;
    private static final Config CONFIG = new Config("t", URI.create("http://seerr:5055"), "k",
            Set.of(ADMIN), ADMIN, 8, 18, Path.of("data"), Duration.ofMinutes(5));
    private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");

    @TempDir
    Path dir;

    private final FakeTelegram telegram = new FakeTelegram();
    private final FakeSeerr seerr = new FakeSeerr();
    private PendingStore pending;
    private BazingaBot bot;

    @BeforeEach
    void setUp() {
        pending = PendingStore.open(dir.resolve("pending.json"), Json.mapper());
        bot = new BazingaBot(telegram, seerr, CONFIG, pending, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void estranhoEhBarradoEAdminAvisadoUmaVez() {
        bot.accept(text(STRANGER, "matrix"));
        bot.accept(text(STRANGER, "matrix de novo"));

        assertEquals(0, seerr.searches.size(), "não pode buscar no Seerr");
        long toStranger = telegram.sent.stream().filter(s -> s.startsWith(STRANGER + ":") && s.contains("privado")).count();
        long toAdmin = telegram.sent.stream().filter(s -> s.startsWith(ADMIN + ":") && s.contains(String.valueOf(STRANGER))).count();
        assertEquals(2, toStranger);
        assertEquals(1, toAdmin);
    }

    @Test
    void cliqueDeEstranhoEhNegado() {
        bot.accept(callback(STRANGER, "r:m:603:d"));
        assertEquals(0, seerr.requests.size());
        assertTrue(telegram.answers.getFirst().contains("negado"));
    }

    @Test
    void buscaMostraResultadosComBotaoSoNoQueDaPraPedir() {
        seerr.results = List.of(
                new SearchResult(MediaType.MOVIE, 603, "Matrix", "1999", "/m.jpg", Availability.REQUESTABLE),
                new SearchResult(MediaType.MOVIE, 604, "Matrix Reloaded", "2003", null, Availability.AVAILABLE));

        bot.accept(text(ADMIN, "matrix"));

        assertEquals(List.of("matrix"), seerr.searches);
        assertEquals(1, telegram.photos.size());
        assertTrue(telegram.photos.getFirst().contains("p:m:603"));
        assertTrue(telegram.sent.stream().anyMatch(s -> s.contains("Matrix Reloaded") && s.contains("Já está no Jellyfin") && s.endsWith("|null")));
    }

    @Test
    void pedirMostraDubladoELegendado() {
        bot.accept(callback(ADMIN, "p:m:603"));
        Keyboard keyboard = telegram.edits.getFirst();
        assertEquals("r:m:603:d", keyboard.rows().getFirst().get(0).callbackData());
        assertEquals("r:m:603:l", keyboard.rows().getFirst().get(1).callbackData());
    }

    @Test
    void serieSempreTemBotaoMesmoComStatusGeral() {
        seerr.results = List.of(new SearchResult(MediaType.TV, 1396, "Breaking Bad", "2008", null, Availability.AVAILABLE));
        bot.accept(text(ADMIN, "breaking bad"));
        assertTrue(telegram.sent.getFirst().contains("p:t:1396"));
    }

    @Test
    void pedirSerieMostraTemporadasComSituacao() {
        seerr.seasons = List.of(
                new SeasonInfo(1, 7, Availability.AVAILABLE),
                new SeasonInfo(2, 13, Availability.REQUESTED),
                new SeasonInfo(3, 13, Availability.REQUESTABLE),
                new SeasonInfo(4, 13, Availability.PARTIAL),
                new SeasonInfo(5, 16, Availability.REQUESTABLE));

        bot.accept(callback(ADMIN, "p:t:1396"));

        Keyboard keyboard = telegram.edits.getFirst();
        assertEquals(3, keyboard.rows().size(), "duas por linha");
        List<String> labels = keyboard.rows().stream().flatMap(List::stream).map(TelegramGateway.Button::text).toList();
        List<String> data = keyboard.rows().stream().flatMap(List::stream).map(TelegramGateway.Button::callbackData).toList();
        assertEquals(List.of("T1 ✅ baixada", "T2 ⏳ pedida", "Temporada 3", "T4 🟡 em parte", "Temporada 5"), labels);
        assertEquals(List.of("i:t:1396:1", "i:t:1396:2", "s:t:1396:3", "i:t:1396:4", "s:t:1396:5"), data);
    }

    @Test
    void temporadaJaExistenteSoAvisa() {
        bot.accept(callback(ADMIN, "i:t:1396:1"));
        assertTrue(telegram.answers.getFirst().contains("temporada 1"));
        assertEquals(0, seerr.requests.size());
        assertEquals(0, telegram.edits.size());
    }

    @Test
    void escolherTemporadaMostraDubladoELegendadoComTemporada() {
        bot.accept(callback(ADMIN, "s:t:1396:3"));
        Keyboard keyboard = telegram.edits.getFirst();
        assertEquals("r:t:1396:d:3", keyboard.rows().getFirst().get(0).callbackData());
        assertEquals("r:t:1396:l:3", keyboard.rows().getFirst().get(1).callbackData());
    }

    @Test
    void botaoAntigoDeSerieSemTemporadaNaoPede() {
        bot.accept(callback(ADMIN, "r:t:1396:d"));
        assertEquals(0, seerr.requests.size());
        assertTrue(telegram.answers.getFirst().contains("não vale mais"));
    }

    @Test
    void dubladoUsaPerfilCertoPorTipoELegendadoUsaPadraoDoSeerr() {
        bot.accept(callback(ADMIN, "r:m:603:d"));
        bot.accept(callback(ADMIN, "r:t:1396:d:3"));
        bot.accept(callback(ADMIN, "r:m:604:l"));

        assertEquals(List.of("movie 603 null 8", "tv 1396 3 18", "movie 604 null null"), seerr.requests);
        assertNull(telegram.edits.getFirst(), "botões removidos antes de pedir");
        assertTrue(telegram.sent.getFirst().contains("Pedido feito! Matrix (1999), dublado"));
        assertTrue(telegram.sent.getFirst().contains("dublada pode demorar"));
        assertTrue(telegram.sent.get(1).contains("Matrix (1999), temporada 3, dublado"));
        assertTrue(!telegram.sent.get(2).contains("dublada pode demorar"), "aviso só para dublado");
    }

    @Test
    void pedidoDuplicadoAvisaSemErro() {
        seerr.failWith = new SeerrException("Seerr respondeu HTTP 409", 409);
        bot.accept(callback(ADMIN, "r:m:603:l"));
        assertTrue(telegram.sent.getFirst().contains("já tinha sido pedido"));
    }

    @Test
    void pedidoFeitoFicaAnotadoParaOAviso() {
        bot.accept(callback(ADMIN, "r:t:1396:d:3"));

        assertEquals(List.of(new PendingRequest(ADMIN, MediaType.TV, 1396, 3, "Matrix (1999)", true, NOW)), pending.snapshot());
        assertTrue(telegram.sent.getFirst().contains(BazingaBot.WILL_NOTIFY));
    }

    @Test
    void pedidoDuplicadoTambemFicaAnotado() {
        seerr.failWith = new SeerrException("Seerr respondeu HTTP 409", 409);
        bot.accept(callback(ADMIN, "r:m:603:l"));

        assertEquals(1, pending.snapshot().size());
        assertNull(pending.snapshot().getFirst().dubbed(), "versão é a do pedido original");
        assertTrue(telegram.sent.getFirst().contains(BazingaBot.WILL_NOTIFY));
    }

    @Test
    void nadaNovoParaPedirNaoFicaAnotado() {
        seerr.nextRequestId = 0L;
        bot.accept(callback(ADMIN, "r:m:603:l"));

        assertTrue(pending.snapshot().isEmpty());
        assertTrue(telegram.sent.getFirst().contains("não havia nada novo"));
    }

    @Test
    void falhaAoAnotarNaoImpedeAConfirmacao() throws Exception {
        // Um arquivo no lugar da pasta faz a gravação falhar
        java.nio.file.Files.writeString(dir.resolve("bloqueio"), "x");
        PendingStore broken = PendingStore.open(dir.resolve("bloqueio").resolve("pending.json"), Json.mapper());
        BazingaBot botWithBrokenStore = new BazingaBot(telegram, seerr, CONFIG, broken, Clock.fixed(NOW, ZoneOffset.UTC));

        botWithBrokenStore.accept(callback(ADMIN, "r:m:603:l"));

        assertTrue(telegram.sent.getFirst().contains("Pedido feito!"));
        assertFalse(telegram.sent.getFirst().contains(BazingaBot.WILL_NOTIFY), "sem anotar, não promete aviso");
    }

    @Test
    void falhaNoPedidoNaoAnota() {
        seerr.failWith = new SeerrException("falha de rede", 0);
        bot.accept(callback(ADMIN, "r:m:603:d"));
        assertTrue(pending.snapshot().isEmpty());
    }

    @Test
    void falhaNoPedidoDevolveOsBotoes() {
        seerr.failWith = new SeerrException("falha de rede", 0);
        bot.accept(callback(ADMIN, "r:m:603:d"));
        assertNull(telegram.edits.get(0));
        assertEquals("r:m:603:d", telegram.edits.get(1).rows().getFirst().get(0).callbackData());
    }

    // ---- helpers ----

    private static Update text(long from, String text) {
        return new Update(1, new Message(10, user(from), new Chat(from, "private"), text, null), null);
    }

    private static Update callback(long from, String data) {
        Message original = new Message(10, null, new Chat(from, "private"), null, "🎬 Matrix (1999)\nFilme");
        return new Update(2, null, new CallbackQuery("cb", user(from), original, data));
    }

    private static User user(long id) {
        return new User(id, "Fulano", null);
    }

    private static final class FakeTelegram implements TelegramGateway {
        final List<String> sent = new ArrayList<>();
        final List<String> photos = new ArrayList<>();
        final List<String> answers = new ArrayList<>();
        final List<Keyboard> edits = new ArrayList<>();

        @Override public User getMe() { return new User(1, "Bazinga", "bazinga_bot"); }
        @Override public List<Update> getUpdates(long offset, int timeoutSeconds) { return List.of(); }
        @Override public void sendMessage(long chatId, String text, Keyboard keyboard) { sent.add(chatId + ":" + text + "|" + callbacks(keyboard)); }
        @Override public void sendPhoto(long chatId, String photoUrl, String caption, Keyboard keyboard) { photos.add(chatId + ":" + caption + "|" + callbacks(keyboard)); }
        @Override public void answerCallbackQuery(String id, String text) { answers.add(String.valueOf(text)); }
        @Override public void editReplyMarkup(long chatId, long messageId, Keyboard keyboard) { edits.add(keyboard); }

        private static String callbacks(Keyboard keyboard) {
            if (keyboard == null) {
                return "null";
            }
            return keyboard.rows().stream().flatMap(List::stream).map(TelegramGateway.Button::callbackData).toList().toString();
        }
    }

    private static final class FakeSeerr implements Seerr {
        final List<String> searches = new ArrayList<>();
        final List<String> requests = new ArrayList<>();
        List<SearchResult> results = List.of();
        List<SeasonInfo> seasons = List.of();
        SeerrException failWith;
        Long nextRequestId;

        @Override public String currentUserName() { return "admin"; }
        @Override public List<SearchResult> search(String query) { searches.add(query); return results; }
        @Override public List<SeasonInfo> seasons(int tmdbId) { return seasons; }
        @Override public Availability movieAvailability(int tmdbId) { return Availability.REQUESTED; }

        @Override
        public long request(MediaType type, int tmdbId, Integer season, Integer profileId) {
            if (failWith != null) {
                throw failWith;
            }
            requests.add(type.apiValue() + " " + tmdbId + " " + season + " " + profileId);
            return nextRequestId != null ? nextRequestId : requests.size();
        }
    }
}
