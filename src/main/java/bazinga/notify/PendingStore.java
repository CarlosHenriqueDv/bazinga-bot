package bazinga.notify;

import bazinga.seerr.MediaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * Os pedidos pendentes, guardados num arquivo JSON para sobreviver a reinícios.
 *
 * <p>São poucos registros (só o que ainda não chegou), então a lista inteira fica em memória e
 * o arquivo é reescrito a cada mudança. A escrita vai para um temporário na mesma pasta e depois
 * é renomeada, para o arquivo nunca ficar pela metade se o container cair no meio.
 *
 * <p>Usado por duas threads (o bot adiciona, o verificador remove), por isso os métodos são
 * sincronizados. Se gravar falhar, a mudança continua valendo em memória e o erro sobe para
 * quem chamou registrar no log; a próxima gravação que der certo leva tudo para o arquivo.
 */
public final class PendingStore {

    private static final Logger LOG = Logger.getLogger(PendingStore.class.getName());

    private final Path file;
    private final ObjectMapper json;
    private final List<PendingRequest> items = new ArrayList<>();

    private PendingStore(Path file, ObjectMapper json) {
        this.file = file;
        this.json = json;
    }

    /**
     * Lê o arquivo, se existir. Um arquivo ilegível é renomeado para {@code .bad} (para dar para
     * olhar depois) e o bot começa com a lista vazia, em vez de não subir.
     */
    public static PendingStore open(Path file, ObjectMapper json) {
        PendingStore store = new PendingStore(file, json);
        if (!Files.isRegularFile(file)) {
            return store;
        }
        try {
            for (JsonNode node : json.readTree(file.toFile())) {
                store.items.add(fromJson(node));
            }
        } catch (IOException | RuntimeException e) {
            store.items.clear();
            Path bad = file.resolveSibling(file.getFileName() + ".bad");
            LOG.warning("Não consegui ler " + file + " (" + e.getMessage() + "). Movido para " + bad
                    + "; os pedidos que estavam nele não serão avisados.");
            try {
                Files.move(file, bad, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveError) {
                LOG.warning("Também não consegui mover o arquivo: " + moveError.getMessage());
            }
        }
        return store;
    }

    /** Guarda o pedido. Devolve {@code false} se a mesma pessoa já esperava o mesmo título. */
    public synchronized boolean add(PendingRequest request) {
        if (items.stream().anyMatch(request::sameAs)) {
            return false;
        }
        items.add(request);
        save();
        return true;
    }

    public synchronized void remove(PendingRequest request) {
        if (items.remove(request)) {
            save();
        }
    }

    /** Cópia da lista, para percorrer sem segurar a trava. */
    public synchronized List<PendingRequest> snapshot() {
        return List.copyOf(items);
    }

    private void save() {
        ArrayNode array = json.createArrayNode();
        items.forEach(item -> array.add(toJson(item)));
        try {
            Path dir = file.toAbsolutePath().getParent();
            Files.createDirectories(dir);
            Path temp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
            try {
                json.writerWithDefaultPrettyPrinter().writeValue(temp.toFile(), array);
                try {
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Não consegui gravar " + file, e);
        }
    }

    // Conversão manual: o Jackson não lê Instant sem um módulo extra, e assim o arquivo fica legível.

    private ObjectNode toJson(PendingRequest item) {
        ObjectNode node = json.createObjectNode();
        node.put("chatId", item.chatId());
        node.put("type", item.type().apiValue());
        node.put("tmdbId", item.tmdbId());
        if (item.season() != null) {
            node.put("season", item.season());
        }
        node.put("title", item.title());
        if (item.dubbed() != null) {
            node.put("dubbed", item.dubbed());
        }
        node.put("requestedAt", item.requestedAt().toString());
        return node;
    }

    private static PendingRequest fromJson(JsonNode node) {
        MediaType type = MediaType.fromApi(node.path("type").asText());
        if (type == null || !node.hasNonNull("chatId") || !node.hasNonNull("tmdbId") || !node.hasNonNull("requestedAt")) {
            throw new IllegalArgumentException("registro incompleto: " + node);
        }
        return new PendingRequest(
                node.path("chatId").asLong(),
                type,
                node.path("tmdbId").asInt(),
                node.hasNonNull("season") ? node.path("season").asInt() : null,
                node.path("title").asText(""),
                node.hasNonNull("dubbed") ? node.path("dubbed").asBoolean() : null,
                Instant.parse(node.path("requestedAt").asText()));
    }
}
