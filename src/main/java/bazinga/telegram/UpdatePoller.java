package bazinga.telegram;

import bazinga.telegram.TelegramGateway.Update;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * O loop de long polling: pergunta ao Telegram "chegou algo?", processa, pergunta de novo.
 *
 * <p>É o teste com curl dentro de um while: o {@code offset} avisa ao Telegram que tudo até
 * ali já foi lido, e o {@code timeout} segura a conexão aberta enquanto não chega nada.
 */
public final class UpdatePoller {

    private static final Logger LOG = Logger.getLogger(UpdatePoller.class.getName());

    private static final int LONG_POLL_SECONDS = 50;
    private static final Duration MIN_BACKOFF = Duration.ofSeconds(1);
    private static final Duration MAX_BACKOFF = Duration.ofSeconds(60);

    private final TelegramGateway telegram;
    private final Consumer<Update> handler;

    public UpdatePoller(TelegramGateway telegram, Consumer<Update> handler) {
        this.telegram = telegram;
        this.handler = handler;
    }

    public void run() {
        long offset = 0;
        Duration backoff = MIN_BACKOFF;

        while (!Thread.currentThread().isInterrupted()) {
            List<Update> updates;
            try {
                updates = telegram.getUpdates(offset, LONG_POLL_SECONDS);
                backoff = MIN_BACKOFF;
            } catch (TelegramException e) {
                if (e.errorCode() == 409) {
                    LOG.warning("Outra instância do bot está buscando mensagens com o mesmo token. "
                            + "Só uma pode rodar por vez (ex.: pare a da IDE se a do servidor estiver no ar).");
                } else {
                    LOG.warning("Falha ao buscar mensagens: " + e.getMessage() + ". Tentando de novo em " + backoff.toSeconds() + "s");
                }
                sleep(backoff);
                backoff = backoff.multipliedBy(2).compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : backoff.multipliedBy(2);
                continue;
            }

            for (Update update : updates) {
                // Avança o offset antes de processar: uma mensagem que derruba o handler
                // não pode travar o bot reprocessando-a para sempre.
                offset = update.updateId() + 1;
                try {
                    handler.accept(update);
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Erro ao processar a atualização " + update.updateId(), e);
                }
            }
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
