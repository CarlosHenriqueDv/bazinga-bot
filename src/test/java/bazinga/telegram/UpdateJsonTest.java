package bazinga.telegram;

import bazinga.Json;
import bazinga.telegram.TelegramGateway.Update;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Respostas reais do getUpdates (com dados trocados) viram os records certos. */
class UpdateJsonTest {

    @Test
    void mensagemDeTexto() throws Exception {
        // Formato copiado de uma resposta real, com campos extras que não usamos (language_code, date...)
        String result = """
                [{"update_id":243831774,
                  "message":{"message_id":3,"from":{"id":1234567,"is_bot":false,"first_name":"Fulano","username":"fulano","language_code":"pt-br"},
                  "chat":{"id":1234567,"first_name":"Fulano","username":"fulano","type":"private"},"date":1796768850,"text":"Ola"}}]""";

        List<Update> updates = Json.mapper().readValue(result, new TypeReference<>() { });

        Update update = updates.getFirst();
        assertEquals(243831774L, update.updateId());
        assertEquals(1234567L, update.message().from().id());
        assertEquals("Fulano", update.message().from().firstName());
        assertEquals(1234567L, update.message().chat().id());
        assertEquals("Ola", update.message().text());
        assertNull(update.callbackQuery());
    }

    @Test
    void cliqueEmBotaoDeFoto() throws Exception {
        String result = """
                [{"update_id":243831780,
                  "callback_query":{"id":"4382bfdwdsb323b2d9","from":{"id":1234567,"is_bot":false,"first_name":"Fulano"},
                    "message":{"message_id":42,"from":{"id":999,"is_bot":true,"first_name":"Bazinga","username":"bazinga_bot"},
                      "chat":{"id":1234567,"type":"private"},"date":1796768900,
                      "photo":[{"file_id":"abc","file_unique_id":"x","width":90,"height":135}],
                      "caption":"🎬 Matrix (1999)\\nFilme",
                      "reply_markup":{"inline_keyboard":[[{"text":"Pedir","callback_data":"p:m:603"}]]}},
                    "chat_instance":"-123","data":"p:m:603"}}]""";

        Update update = Json.mapper().<List<Update>>readValue(result, new TypeReference<>() { }).getFirst();

        assertNull(update.message());
        var callback = update.callbackQuery();
        assertEquals("4382bfdwdsb323b2d9", callback.id());
        assertEquals(1234567L, callback.from().id());
        assertEquals("p:m:603", callback.data());
        assertEquals(42L, callback.message().messageId());
        assertEquals("🎬 Matrix (1999)\nFilme", callback.message().caption());
        assertNull(callback.message().text());
    }
}
