package bazinga.seerr;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpSeerrClientTest {

    @Test
    void codificaEspacoComoPorcento20() {
        assertEquals("o%20senhor%20dos%20an%C3%A9is", HttpSeerrClient.encodeQuery(" o senhor dos anéis "));
        assertEquals("it%27s%20a%20wonderful%20life%21", HttpSeerrClient.encodeQuery("it's a wonderful life!"));
        assertEquals("m%2A%2Ah", HttpSeerrClient.encodeQuery("m**h"));
        assertEquals("a%26b%3Dc", HttpSeerrClient.encodeQuery("a&b=c"));
    }

    @Test
    void interpretaBusca() throws Exception {
        String body = """
                {"page":1,"totalPages":1,"totalResults":5,"results":[
                  {"id":603,"mediaType":"movie","title":"Matrix","releaseDate":"1999-03-30","posterPath":"/abc.jpg"},
                  {"id":287,"mediaType":"person","name":"Keanu Reeves","profilePath":"/k.jpg"},
                  {"id":1396,"mediaType":"tv","name":"Breaking Bad","firstAirDate":"2008-01-20","posterPath":null,
                   "mediaInfo":{"id":9,"tmdbId":1396,"status":5}},
                  {"id":42,"mediaType":"tv","name":"Sem Data","firstAirDate":"","mediaInfo":{"status":4}},
                  {"id":7,"mediaType":"movie","title":"Pedido","releaseDate":"2020-01-01","mediaInfo":{"status":3}}
                ]}""";
        List<SearchResult> results = HttpSeerrClient.parseSearchResults(new ObjectMapper().readTree(body));

        assertEquals(4, results.size(), "pessoas são descartadas");

        SearchResult matrix = results.get(0);
        assertEquals(MediaType.MOVIE, matrix.type());
        assertEquals(603, matrix.tmdbId());
        assertEquals("Matrix (1999)", matrix.titleWithYear());
        assertEquals("https://image.tmdb.org/t/p/w500/abc.jpg", matrix.posterUrl());
        assertEquals(Availability.REQUESTABLE, matrix.availability());

        SearchResult breakingBad = results.get(1);
        assertEquals(MediaType.TV, breakingBad.type());
        assertNull(breakingBad.posterUrl());
        assertEquals(Availability.AVAILABLE, breakingBad.availability());

        SearchResult semData = results.get(2);
        assertEquals("Sem Data", semData.titleWithYear());
        assertEquals(Availability.PARTIAL, semData.availability());

        assertEquals(Availability.REQUESTED, results.get(3).availability());
    }

    @Test
    void limitaQuantidadeDeResultados() throws Exception {
        StringBuilder items = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            items.append(i > 1 ? "," : "").append("{\"id\":").append(i).append(",\"mediaType\":\"movie\",\"title\":\"F").append(i).append("\"}");
        }
        String body = "{\"results\":[" + items + "]}";
        assertEquals(HttpSeerrClient.MAX_RESULTS, HttpSeerrClient.parseSearchResults(new ObjectMapper().readTree(body)).size());
    }

    @Test
    void interpretaTemporadas() throws Exception {
        // Mesmo formato da resposta real de GET /tv/{id} (Lioness), com uma temporada 0 e um pedido aberto a mais
        String body = """
                {"id":113962,"name":"Lioness","numberOfSeasons":4,
                 "seasons":[
                   {"id":1,"seasonNumber":0,"name":"Especiais","episodeCount":2},
                   {"id":2,"seasonNumber":1,"name":"Temporada 1","episodeCount":8,"airDate":"2023-07-23"},
                   {"id":3,"seasonNumber":2,"name":"Temporada 2","episodeCount":8,"airDate":"2024-10-27"},
                   {"id":4,"seasonNumber":3,"name":"Temporada 3","episodeCount":8,"airDate":"2026-08-02"},
                   {"id":5,"seasonNumber":4,"name":"Temporada 4","episodeCount":8}],
                 "mediaInfo":{"id":9,"status":4,
                   "seasons":[{"seasonNumber":1,"status":5,"status4k":1},{"seasonNumber":2,"status":1,"status4k":1},
                              {"seasonNumber":3,"status":3,"status4k":1}],
                   "requests":[{"id":16,"status":5,"seasons":[{"seasonNumber":1,"status":5}]},
                               {"id":50,"status":2,"seasons":[{"seasonNumber":4,"status":2}]},
                               {"id":51,"status":3,"seasons":[{"seasonNumber":2,"status":3}]}]}}""";

        List<SeasonInfo> seasons = HttpSeerrClient.parseSeasons(new ObjectMapper().readTree(body));

        assertEquals(List.of(
                new SeasonInfo(1, 8, Availability.AVAILABLE),
                new SeasonInfo(2, 8, Availability.REQUESTABLE),  // pedido 51 foi recusado (3)
                new SeasonInfo(3, 8, Availability.REQUESTED),    // status 3 = processando
                new SeasonInfo(4, 8, Availability.REQUESTED)),   // pedido 50 aprovado, ainda sem status
                seasons);
    }

    @Test
    void serieNuncaPedidaTemTodasPediveis() throws Exception {
        String body = """
                {"seasons":[{"seasonNumber":1,"episodeCount":10},{"seasonNumber":2,"episodeCount":10}]}""";
        List<SeasonInfo> seasons = HttpSeerrClient.parseSeasons(new ObjectMapper().readTree(body));
        assertEquals(2, seasons.size());
        assertTrue(seasons.stream().allMatch(s -> s.availability() == Availability.REQUESTABLE));
    }

    @Test
    void interpretaSituacaoDoFilme() throws Exception {
        ObjectMapper json = new ObjectMapper();
        assertEquals(Availability.REQUESTABLE, HttpSeerrClient.parseMovieAvailability(json.readTree(
                "{\"id\":603,\"title\":\"Matrix\"}")), "sem mediaInfo: nunca pedido");
        assertEquals(Availability.AVAILABLE, HttpSeerrClient.parseMovieAvailability(json.readTree(
                "{\"id\":603,\"mediaInfo\":{\"status\":5,\"requests\":[{\"id\":1,\"status\":2}]}}")));
        assertEquals(Availability.REQUESTED, HttpSeerrClient.parseMovieAvailability(json.readTree(
                "{\"id\":603,\"mediaInfo\":{\"status\":3}}")));
        assertEquals(Availability.REQUESTED, HttpSeerrClient.parseMovieAvailability(json.readTree(
                "{\"id\":603,\"mediaInfo\":{\"status\":1,\"requests\":[{\"id\":1,\"status\":1}]}}")),
                "pedido aberto conta como pedido mesmo com status desconhecido");
        assertEquals(Availability.REQUESTABLE, HttpSeerrClient.parseMovieAvailability(json.readTree(
                "{\"id\":603,\"mediaInfo\":{\"status\":1,\"requests\":[{\"id\":1,\"status\":3}]}}")),
                "pedido recusado não conta");
    }

    @Test
    void statusDesconhecidoContaComoPedivel() {
        assertEquals(Availability.REQUESTABLE, Availability.fromStatus(null));
        assertEquals(Availability.REQUESTABLE, Availability.fromStatus(1));
        assertEquals(Availability.REQUESTABLE, Availability.fromStatus(6));
        assertEquals(Availability.REQUESTABLE, Availability.fromStatus(7));
    }
}
