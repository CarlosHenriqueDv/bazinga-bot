package bazinga;

import bazinga.bot.BazingaBot;
import bazinga.notify.ArrivalChecker;
import bazinga.notify.PendingStore;
import bazinga.seerr.HttpSeerrClient;
import bazinga.seerr.Seerr;
import bazinga.seerr.SeerrException;
import bazinga.telegram.HttpTelegramGateway;
import bazinga.telegram.TelegramException;
import bazinga.telegram.TelegramGateway;
import bazinga.telegram.UpdatePoller;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

public final class Main {

    static {
        // Uma linha por evento: "2026-12-08 19:40:00 INFO bazinga.bot.BazingaBot - mensagem"
        System.setProperty("java.util.logging.SimpleFormatter.format", "%1$tF %1$tT %4$s %3$s - %5$s%6$s%n");
    }

    private static final Logger LOG = Logger.getLogger(Main.class.getName());

    private Main() {
    }

    public static void main(String[] args) {
        Config config;
        try {
            config = Config.load(System.getenv(), Path.of(".env"));
        } catch (IllegalStateException e) {
            System.err.println(e.getMessage());
            System.exit(1);
            return;
        }

        ObjectMapper json = Json.mapper();
        // HTTP/1.1 fixo: em http:// o HttpClient tentaria um upgrade para HTTP/2 que o Seerr não precisa.
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        TelegramGateway telegram = new HttpTelegramGateway(http, json, config.telegramToken());
        Seerr seerr = new HttpSeerrClient(http, json, config.seerrUrl(), config.seerrApiKey());

        try {
            TelegramGateway.User me = telegram.getMe();
            LOG.info("Telegram OK: @" + me.username());
        } catch (TelegramException e) {
            // Token errado não se resolve sozinho: melhor parar do que ficar tentando.
            System.err.println("Não consegui entrar no Telegram: " + e.getMessage() + ". Confira TELEGRAM_BOT_TOKEN.");
            System.exit(1);
            return;
        }

        try {
            LOG.info("Seerr OK em " + config.seerrUrl() + ", usando o usuário " + seerr.currentUserName());
        } catch (SeerrException e) {
            // O Seerr pode só estar subindo; o bot segue e as buscas mostram erro até ele voltar.
            LOG.warning("Seerr não respondeu na partida: " + e.getMessage()
                    + (e.httpStatus() == 401 || e.httpStatus() == 403 ? ". Confira SEERR_API_KEY." : ""));
        }

        Path pendingFile = config.dataDir().resolve("pending.json");
        PendingStore pending = PendingStore.open(pendingFile, json);
        Clock clock = Clock.systemUTC();

        // Thread própria para a conferência não atrasar as respostas do bot. Daemon: não segura
        // a JVM aberta se o loop do Telegram terminar.
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "conferencia-de-pedidos");
            thread.setDaemon(true);
            return thread;
        });
        long intervalSeconds = config.checkInterval().toSeconds();
        scheduler.scheduleWithFixedDelay(new ArrivalChecker(pending, seerr, telegram, clock, config.checkInterval()),
                60, intervalSeconds, TimeUnit.SECONDS);
        LOG.info("Acompanhando " + pending.snapshot().size() + " pedido(s) em " + pendingFile.toAbsolutePath()
                + ", conferindo a cada " + config.checkInterval().toMinutes() + " min.");

        LOG.info("Bazinga no ar! " + config.allowedChatIds().size() + " pessoa(s) liberada(s).");
        new UpdatePoller(telegram, new BazingaBot(telegram, seerr, config, pending, clock)).run();
    }
}
