package bazinga.telegram;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Fala com a Bot API por HTTP direto: um POST com JSON para
 * {@code https://api.telegram.org/bot<token>/<método>}, o mesmo que o curl do teste.
 *
 * <p>Toda resposta vem no formato {@code {"ok": true, "result": ...}} ou
 * {@code {"ok": false, "error_code": 400, "description": "..."}}.
 */
public final class HttpTelegramGateway implements TelegramGateway {

    private static final String API_BASE = "https://api.telegram.org/bot";
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(20);

    private final HttpClient http;
    private final ObjectMapper json;
    private final String token;

    public HttpTelegramGateway(HttpClient http, ObjectMapper json, String token) {
        this.http = http;
        this.json = json;
        this.token = token;
    }

    @Override
    public User getMe() {
        return json.convertValue(call("getMe", Map.of(), DEFAULT_TIMEOUT), User.class);
    }

    @Override
    public List<Update> getUpdates(long offset, int timeoutSeconds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offset", offset);
        body.put("timeout", timeoutSeconds);
        body.put("allowed_updates", List.of("message", "callback_query"));
        // O timeout HTTP precisa ser maior que o do long polling, senão cortamos a espera no meio.
        Duration httpTimeout = Duration.ofSeconds(timeoutSeconds + 15L);
        JsonNode result = call("getUpdates", body, httpTimeout);
        return json.convertValue(result, new TypeReference<List<Update>>() { });
    }

    @Override
    public void sendMessage(long chatId, String text, Keyboard keyboard) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("text", text);
        putKeyboard(body, keyboard);
        call("sendMessage", body, DEFAULT_TIMEOUT);
    }

    @Override
    public void sendPhoto(long chatId, String photoUrl, String caption, Keyboard keyboard) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("photo", photoUrl);
        body.put("caption", caption);
        putKeyboard(body, keyboard);
        call("sendPhoto", body, DEFAULT_TIMEOUT);
    }

    @Override
    public void answerCallbackQuery(String callbackQueryId, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("callback_query_id", callbackQueryId);
        if (text != null) {
            body.put("text", text);
        }
        call("answerCallbackQuery", body, DEFAULT_TIMEOUT);
    }

    @Override
    public void editReplyMarkup(long chatId, long messageId, Keyboard keyboard) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("message_id", messageId);
        putKeyboard(body, keyboard); // sem reply_markup = botões removidos
        call("editMessageReplyMarkup", body, DEFAULT_TIMEOUT);
    }

    /** https://core.telegram.org/bots/api#inlinekeyboardmarkup */
    private static void putKeyboard(Map<String, Object> body, Keyboard keyboard) {
        if (keyboard == null) {
            return;
        }
        List<List<Map<String, String>>> rows = new ArrayList<>();
        for (List<Button> row : keyboard.rows()) {
            List<Map<String, String>> jsonRow = new ArrayList<>();
            for (Button button : row) {
                jsonRow.add(Map.of("text", button.text(), "callback_data", button.callbackData()));
            }
            rows.add(jsonRow);
        }
        body.put("reply_markup", Map.of("inline_keyboard", rows));
    }

    private JsonNode call(String method, Object body, Duration timeout) {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(API_BASE + token + "/" + method))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
        } catch (IOException | IllegalArgumentException e) {
            throw new TelegramException(method + ": não consegui montar a requisição (" + e.getClass().getSimpleName() + ")", 0);
        }

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            // Sem encadear a causa: mensagens de rede podem conter a URL, e a URL contém o token.
            throw new TelegramException(method + ": falha de rede (" + e.getClass().getSimpleName() + ": " + sanitize(e.getMessage()) + ")", 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TelegramException(method + ": interrompido", 0);
        }

        JsonNode root;
        try {
            root = json.readTree(response.body());
        } catch (IOException e) {
            throw new TelegramException(method + ": resposta não é JSON (HTTP " + response.statusCode() + ")", response.statusCode());
        }
        if (!root.path("ok").asBoolean(false)) {
            int code = root.path("error_code").asInt(response.statusCode());
            String description = root.path("description").asText("sem descrição");
            throw new TelegramException(method + ": " + code + " " + sanitize(description), code);
        }
        return root.get("result");
    }

    private String sanitize(String message) {
        if (message == null) {
            return "";
        }
        return message.replace(token, "***");
    }
}
