package bazinga;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Configuração do bot, lida de variáveis de ambiente.
 *
 * <p>Para facilitar rodar pela IDE, um arquivo {@code .env} no diretório atual também é lido;
 * variáveis de ambiente de verdade têm prioridade sobre ele. Valores nunca aparecem em
 * mensagens de erro, só os nomes das variáveis.
 */
public record Config(
        String telegramToken,
        URI seerrUrl,
        String seerrApiKey,
        Set<Long> allowedChatIds,
        Long adminChatId,
        int radarrDubProfileId,
        int sonarrDubProfileId,
        Path dataDir,
        Duration checkInterval) {

    /** Pasta do {@code pending.json}. Relativa: no Docker vira /app/data; pela IDE, data/ do projeto. */
    static final String DEFAULT_DATA_DIR = "data";
    static final int DEFAULT_CHECK_INTERVAL_MINUTES = 5;

    public static Config load(Map<String, String> environment, Path dotEnvFile) {
        Map<String, String> values = new HashMap<>(readDotEnv(dotEnvFile));
        values.putAll(environment);
        return fromMap(values);
    }

    static Config fromMap(Map<String, String> values) {
        List<String> problems = new ArrayList<>();

        String token = required(values, "TELEGRAM_BOT_TOKEN", problems);
        String seerrUrl = required(values, "SEERR_URL", problems);
        String seerrApiKey = required(values, "SEERR_API_KEY", problems);
        String allowed = required(values, "ALLOWED_CHAT_IDS", problems);
        String admin = optional(values, "ADMIN_CHAT_ID");
        String radarrDub = required(values, "RADARR_PROFILE_DUBLADO", problems);
        String sonarrDub = required(values, "SONARR_PROFILE_DUBLADO", problems);
        String dataDir = optional(values, "DATA_DIR");
        String checkInterval = optional(values, "CHECK_INTERVAL_MINUTES");

        URI seerrUri = null;
        if (seerrUrl != null) {
            try {
                seerrUri = URI.create(seerrUrl.endsWith("/") ? seerrUrl.substring(0, seerrUrl.length() - 1) : seerrUrl);
                if (seerrUri.getScheme() == null || seerrUri.getHost() == null) {
                    problems.add("SEERR_URL precisa ser uma URL completa, ex.: http://seerr:5055");
                }
            } catch (IllegalArgumentException e) {
                problems.add("SEERR_URL não é uma URL válida");
            }
        }

        Set<Long> allowedIds = allowed == null ? Set.of() : parseIdList(allowed, "ALLOWED_CHAT_IDS", problems);
        if (allowed != null && allowedIds.isEmpty() && problems.stream().noneMatch(p -> p.startsWith("ALLOWED_CHAT_IDS"))) {
            problems.add("ALLOWED_CHAT_IDS precisa ter pelo menos um id");
        }
        Long adminId = admin == null ? null : parseLong(admin, "ADMIN_CHAT_ID", problems);
        Integer radarrProfile = radarrDub == null ? null : parseInt(radarrDub, "RADARR_PROFILE_DUBLADO", problems);
        Integer sonarrProfile = sonarrDub == null ? null : parseInt(sonarrDub, "SONARR_PROFILE_DUBLADO", problems);
        Integer intervalMinutes = checkInterval == null ? Integer.valueOf(DEFAULT_CHECK_INTERVAL_MINUTES)
                : parseInt(checkInterval, "CHECK_INTERVAL_MINUTES", problems);
        if (intervalMinutes != null && intervalMinutes < 1) {
            problems.add("CHECK_INTERVAL_MINUTES precisa ser pelo menos 1");
        }

        if (!problems.isEmpty()) {
            throw new IllegalStateException("Configuração inválida:\n  - " + String.join("\n  - ", problems));
        }
        return new Config(token, seerrUri, seerrApiKey, allowedIds, adminId, radarrProfile, sonarrProfile,
                Path.of(dataDir == null ? DEFAULT_DATA_DIR : dataDir), Duration.ofMinutes(intervalMinutes));
    }

    public boolean isAllowed(long userId) {
        return allowedChatIds.contains(userId);
    }

    private static String required(Map<String, String> values, String name, List<String> problems) {
        String value = optional(values, name);
        if (value == null) {
            problems.add(name + " não foi definida");
        }
        return value;
    }

    private static String optional(Map<String, String> values, String name) {
        String value = values.get(name);
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static Set<Long> parseIdList(String raw, String name, List<String> problems) {
        Set<Long> ids = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            if (part.isBlank()) {
                continue;
            }
            Long id = parseLong(part.strip(), name, problems);
            if (id != null) {
                ids.add(id);
            }
        }
        return Collections.unmodifiableSet(ids);
    }

    private static Long parseLong(String raw, String name, List<String> problems) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            problems.add(name + " precisa conter só números");
            return null;
        }
    }

    private static Integer parseInt(String raw, String name, List<String> problems) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            problems.add(name + " precisa ser um número");
            return null;
        }
    }

    /** Lê um .env simples: linhas CHAVE=valor, ignora vazias e comentários (#). */
    static Map<String, String> readDotEnv(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return Map.of();
        }
        try {
            Map<String, String> values = new HashMap<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int eq = trimmed.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = trimmed.substring(0, eq).strip();
                values.put(key, parseValue(trimmed.substring(eq + 1).strip()));
            }
            return values;
        } catch (IOException e) {
            throw new UncheckedIOException("Não consegui ler o arquivo " + file, e);
        }
    }

    /** {@code "valor" # comentário} vira {@code valor}; sem aspas, o comentário começa em " #". */
    private static String parseValue(String raw) {
        if (raw.startsWith("\"") || raw.startsWith("'")) {
            int closing = raw.indexOf(raw.charAt(0), 1);
            if (closing > 0) {
                return raw.substring(1, closing);
            }
        }
        int hash = raw.indexOf(" #");
        return hash >= 0 ? raw.substring(0, hash).strip() : raw;
    }
}
