package bazinga.telegram;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * As chamadas da Bot API do Telegram que o bot usa.
 *
 * <p>Documentação oficial: https://core.telegram.org/bots/api
 *
 * <p>Interface para o resto do código não depender de como as chamadas são feitas
 * (hoje: HTTP direto, ver {@link HttpTelegramGateway}).
 */
public interface TelegramGateway {

    /** https://core.telegram.org/bots/api#getme */
    User getMe();

    /** https://core.telegram.org/bots/api#getupdates */
    List<Update> getUpdates(long offset, int timeoutSeconds);

    /** https://core.telegram.org/bots/api#sendmessage */
    void sendMessage(long chatId, String text, Keyboard keyboard);

    /** https://core.telegram.org/bots/api#sendphoto (foto por URL: o Telegram baixa a imagem sozinho) */
    void sendPhoto(long chatId, String photoUrl, String caption, Keyboard keyboard);

    /** https://core.telegram.org/bots/api#answercallbackquery */
    void answerCallbackQuery(String callbackQueryId, String text);

    /**
     * https://core.telegram.org/bots/api#editmessagereplymarkup
     *
     * <p>Troca os botões de uma mensagem já enviada. {@code null} remove os botões.
     */
    void editReplyMarkup(long chatId, long messageId, Keyboard keyboard);

    // ---- Tipos da API (só os campos que usamos; o resto é ignorado) ----

    /** https://core.telegram.org/bots/api#update */
    record Update(
            @JsonProperty("update_id") long updateId,
            Message message,
            @JsonProperty("callback_query") CallbackQuery callbackQuery) {
    }

    /** https://core.telegram.org/bots/api#message */
    record Message(
            @JsonProperty("message_id") long messageId,
            User from,
            Chat chat,
            String text,
            String caption) {
    }

    /** https://core.telegram.org/bots/api#user */
    record User(
            long id,
            @JsonProperty("first_name") String firstName,
            String username) {
    }

    /** https://core.telegram.org/bots/api#chat */
    record Chat(long id, String type) {
    }

    /** https://core.telegram.org/bots/api#callbackquery */
    record CallbackQuery(String id, User from, Message message, String data) {
    }

    /** Botão inline. {@code callbackData} tem limite de 64 bytes na API. */
    record Button(String text, String callbackData) {
    }

    /** Teclado inline: lista de linhas, cada linha uma lista de botões. */
    record Keyboard(List<List<Button>> rows) {
        public static Keyboard row(Button... buttons) {
            return new Keyboard(List.of(List.of(buttons)));
        }
    }
}
