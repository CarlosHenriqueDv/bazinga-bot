package bazinga.bot;

import bazinga.bot.CallbackData.Audio;
import bazinga.seerr.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CallbackDataTest {

    @Test
    void idaEVolta() {
        List<CallbackData> all = List.of(
                CallbackData.pick(MediaType.MOVIE, 603),
                CallbackData.pick(MediaType.TV, 1396),
                CallbackData.season(1396, 3),
                CallbackData.info(1396, 1),
                CallbackData.request(MediaType.MOVIE, 603, Audio.DUBBED, null),
                CallbackData.request(MediaType.MOVIE, 603, Audio.SUBTITLED, null),
                CallbackData.request(MediaType.TV, 1396, Audio.DUBBED, 3),
                CallbackData.request(MediaType.TV, 1396, Audio.SUBTITLED, 12));
        for (CallbackData data : all) {
            assertEquals(data, CallbackData.decode(data.encode()), data.encode());
        }
    }

    @Test
    void formatoCurto() {
        assertEquals("p:m:603", CallbackData.pick(MediaType.MOVIE, 603).encode());
        assertEquals("s:t:1396:3", CallbackData.season(1396, 3).encode());
        assertEquals("i:t:1396:1", CallbackData.info(1396, 1).encode());
        assertEquals("r:m:603:d", CallbackData.request(MediaType.MOVIE, 603, Audio.DUBBED, null).encode());
        assertEquals("r:t:1396:l:3", CallbackData.request(MediaType.TV, 1396, Audio.SUBTITLED, 3).encode());
        String longest = CallbackData.request(MediaType.TV, Integer.MAX_VALUE, Audio.SUBTITLED, Integer.MAX_VALUE).encode();
        assertTrue(longest.getBytes(StandardCharsets.UTF_8).length <= 64, "limite do Telegram é 64 bytes");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "", "x", "p:m", "p:x:1", "p:m:abc", "p:m:-5", "p:m:1:d", "z:m:1",
            "r:m:1", "r:m:1:z", "r:m:1:d:3",       // filme não tem temporada
            "r:t:1396:d",                          // botão antigo: série sem temporada
            "r:t:1396:d:0", "r:t:1396:d:x",
            "s:t:1396", "s:m:603:1", "s:t:1396:0", // temporada só para série, e > 0
            "i:t:1396"})
    void rejeitaLixo(String data) {
        assertNull(CallbackData.decode(data));
    }
}
