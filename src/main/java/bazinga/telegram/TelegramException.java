package bazinga.telegram;

/**
 * Falha ao falar com a API do Telegram.
 *
 * <p>A mensagem nunca contém o token: ele vai na URL das chamadas, então exceções de rede
 * são resumidas (sem a causa original) e higienizadas antes de virar esta exceção.
 */
public class TelegramException extends RuntimeException {

    private final int errorCode;

    public TelegramException(String message, int errorCode) {
        super(message);
        this.errorCode = errorCode;
    }

    /** Código de erro do Telegram (ou HTTP); 0 quando a falha foi de rede. */
    public int errorCode() {
        return errorCode;
    }
}
