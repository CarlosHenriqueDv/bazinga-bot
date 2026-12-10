package bazinga;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {

    private static Map<String, String> valid() {
        Map<String, String> values = new HashMap<>();
        values.put("TELEGRAM_BOT_TOKEN", "123:abc");
        values.put("SEERR_URL", "http://seerr:5055/");
        values.put("SEERR_API_KEY", "key");
        values.put("ALLOWED_CHAT_IDS", "111, 222");
        values.put("RADARR_PROFILE_DUBLADO", "8");
        values.put("SONARR_PROFILE_DUBLADO", "8");
        return values;
    }

    @Test
    void carregaValoresValidos() {
        Config config = Config.fromMap(valid());
        assertEquals("http://seerr:5055", config.seerrUrl().toString());
        assertEquals(Set.of(111L, 222L), config.allowedChatIds());
        assertTrue(config.isAllowed(111L));
        assertFalse(config.isAllowed(333L));
        assertNull(config.adminChatId());
        assertEquals(8, config.radarrDubProfileId());
        assertEquals(Path.of("data"), config.dataDir());
        assertEquals(Duration.ofMinutes(5), config.checkInterval());
    }

    @Test
    void aceitaPastaEIntervaloDaConferencia() {
        Map<String, String> values = valid();
        values.put("DATA_DIR", "/app/data");
        values.put("CHECK_INTERVAL_MINUTES", "10");

        Config config = Config.fromMap(values);
        assertEquals(Path.of("/app/data"), config.dataDir());
        assertEquals(Duration.ofMinutes(10), config.checkInterval());
    }

    @Test
    void recusaIntervaloInvalido() {
        Map<String, String> values = valid();
        values.put("CHECK_INTERVAL_MINUTES", "0");
        assertTrue(assertThrows(IllegalStateException.class, () -> Config.fromMap(values)).getMessage().contains("CHECK_INTERVAL_MINUTES"));

        values.put("CHECK_INTERVAL_MINUTES", "cinco");
        assertTrue(assertThrows(IllegalStateException.class, () -> Config.fromMap(values)).getMessage().contains("CHECK_INTERVAL_MINUTES"));
    }

    @Test
    void listaTodosOsProblemasSemMostrarValores() {
        Map<String, String> values = valid();
        values.remove("TELEGRAM_BOT_TOKEN");
        values.put("ALLOWED_CHAT_IDS", "111,abc");
        values.put("SEERR_API_KEY", "segredo-nao-pode-aparecer");
        values.put("SEERR_URL", "seerr");

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> Config.fromMap(values));
        assertTrue(e.getMessage().contains("TELEGRAM_BOT_TOKEN"));
        assertTrue(e.getMessage().contains("ALLOWED_CHAT_IDS"));
        assertTrue(e.getMessage().contains("SEERR_URL"));
        assertFalse(e.getMessage().contains("segredo-nao-pode-aparecer"));
    }

    @Test
    void ambienteTemPrioridadeSobreDotEnv(@TempDir Path dir) throws IOException {
        Path dotEnv = dir.resolve(".env");
        Map<String, String> fileValues = valid();
        StringBuilder content = new StringBuilder("# comentário\n\n");
        fileValues.forEach((k, v) -> content.append(k).append("=").append(v).append('\n'));
        content.append("ADMIN_CHAT_ID=\"111\" # comentário no fim\n");
        Files.writeString(dotEnv, content.toString());

        Config config = Config.load(Map.of("SEERR_URL", "http://outro:5055"), dotEnv);
        assertEquals("http://outro:5055", config.seerrUrl().toString());
        assertEquals(111L, config.adminChatId());
    }
}
