package bazinga.notify;

import bazinga.Json;
import bazinga.seerr.MediaType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingStoreTest {

    private static final Instant WHEN = Instant.parse("2026-12-09T12:00:00Z");
    private static final PendingRequest MATRIX = new PendingRequest(111, MediaType.MOVIE, 603, null, "Matrix (1999)", true, WHEN);
    private static final PendingRequest DARK_T2 = new PendingRequest(222, MediaType.TV, 70523, 2, "Dark (2017)", false, WHEN);
    private static final PendingRequest DUNA_SEM_VERSAO = new PendingRequest(333, MediaType.MOVIE, 438631, null, "Duna (2021)", null, WHEN);

    @TempDir
    Path dir;

    @Test
    void gravaEReleNumaPastaQueAindaNaoExiste() {
        Path file = dir.resolve("data").resolve("pending.json");
        PendingStore store = PendingStore.open(file, Json.mapper());
        store.add(MATRIX);
        store.add(DARK_T2);
        store.add(DUNA_SEM_VERSAO);

        assertTrue(Files.isRegularFile(file));
        assertEquals(List.of(MATRIX, DARK_T2, DUNA_SEM_VERSAO), PendingStore.open(file, Json.mapper()).snapshot());
    }

    @Test
    void naoGuardaAMesmaPessoaEsperandoOMesmoTitulo() {
        PendingStore store = PendingStore.open(dir.resolve("pending.json"), Json.mapper());
        assertTrue(store.add(MATRIX));
        assertFalse(store.add(new PendingRequest(111, MediaType.MOVIE, 603, null, "Matrix (1999)", false, WHEN.plusSeconds(60))));
        assertTrue(store.add(new PendingRequest(222, MediaType.MOVIE, 603, null, "Matrix (1999)", false, WHEN)), "outra pessoa pode");
        assertTrue(store.add(new PendingRequest(222, MediaType.TV, 70523, 3, "Dark (2017)", false, WHEN)), "outra temporada pode");
        assertEquals(3, store.snapshot().size());
    }

    @Test
    void removerTiraDoArquivo() {
        Path file = dir.resolve("pending.json");
        PendingStore store = PendingStore.open(file, Json.mapper());
        store.add(MATRIX);
        store.add(DARK_T2);
        store.remove(MATRIX);

        assertEquals(List.of(DARK_T2), PendingStore.open(file, Json.mapper()).snapshot());
    }

    @Test
    void naoDeixaTemporarioParaTras() throws IOException {
        PendingStore store = PendingStore.open(dir.resolve("pending.json"), Json.mapper());
        store.add(MATRIX);
        store.remove(MATRIX);
        try (var files = Files.list(dir)) {
            assertEquals(List.of(dir.resolve("pending.json")), files.toList());
        }
    }

    @Test
    void arquivoIlegivelEhGuardadoComoBadEOBotComecaVazio() throws IOException {
        Path file = dir.resolve("pending.json");
        Files.writeString(file, "{isso não é json");

        PendingStore store = PendingStore.open(file, Json.mapper());

        assertTrue(store.snapshot().isEmpty());
        assertTrue(Files.isRegularFile(dir.resolve("pending.json.bad")));
        assertFalse(Files.exists(file));
    }
}
