package bazinga.seerr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Cliente HTTP da API do Seerr ({@code /api/v1}, autenticado pelo header {@code X-Api-Key}). */
public final class HttpSeerrClient implements Seerr {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    /** Quantos resultados da busca mostrar. Mais que isso vira spam de pôster no chat. */
    static final int MAX_RESULTS = 5;

    private final HttpClient http;
    private final ObjectMapper json;
    private final String apiBase;
    private final String apiKey;

    public HttpSeerrClient(HttpClient http, ObjectMapper json, URI seerrUrl, String apiKey) {
        this.http = http;
        this.json = json;
        this.apiBase = seerrUrl.toString() + "/api/v1";
        this.apiKey = apiKey;
    }

    @Override
    public String currentUserName() {
        JsonNode user = send(get("/auth/me"));
        for (String field : List.of("displayName", "jellyfinUsername", "username")) {
            String value = user.path(field).asText("");
            if (!value.isBlank()) {
                return value;
            }
        }
        return "id " + user.path("id").asText("?");
    }

    @Override
    public List<SearchResult> search(String query) {
        String path = "/search?query=" + encodeQuery(query) + "&page=1&language=pt-BR";
        return parseSearchResults(send(get(path)));
    }

    @Override
    public List<SeasonInfo> seasons(int tmdbId) {
        return parseSeasons(send(get("/tv/" + tmdbId + "?language=pt-BR")));
    }

    @Override
    public Availability movieAvailability(int tmdbId) {
        return parseMovieAvailability(send(get("/movie/" + tmdbId)));
    }

    @Override
    public long request(MediaType type, int tmdbId, Integer season, Integer profileId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("mediaType", type.apiValue());
        body.put("mediaId", tmdbId);
        if (type == MediaType.TV) {
            if (season == null) {
                throw new IllegalArgumentException("pedido de série precisa de temporada");
            }
            body.put("seasons", List.of(season));
        }
        if (profileId != null) {
            body.put("profileId", profileId);
        }
        String payload;
        try {
            payload = json.writeValueAsString(body);
        } catch (IOException e) {
            throw new SeerrException("não consegui montar o pedido", 0);
        }
        HttpRequest request = builder("/request")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        return send(request).path("id").asLong();
    }

    /**
     * Codifica a busca para a URL. O {@link URLEncoder} transforma espaço em "+", o que vale
     * para formulários mas não para query string em geral; o Seerr espera "%20".
     */
    static String encodeQuery(String query) {
        return URLEncoder.encode(query.strip(), StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A");
    }

    static List<SearchResult> parseSearchResults(JsonNode response) {
        List<SearchResult> results = new ArrayList<>();
        for (JsonNode item : response.path("results")) {
            MediaType type = MediaType.fromApi(item.path("mediaType").asText());
            if (type == null || !item.hasNonNull("id")) {
                continue; // pessoas e tipos desconhecidos
            }
            String title = type == MediaType.MOVIE ? item.path("title").asText("") : item.path("name").asText("");
            if (title.isBlank()) {
                continue;
            }
            String date = type == MediaType.MOVIE ? item.path("releaseDate").asText("") : item.path("firstAirDate").asText("");
            String year = date.length() >= 4 ? date.substring(0, 4) : null;
            String poster = item.path("posterPath").asText("");
            JsonNode status = item.path("mediaInfo").path("status");
            Integer statusValue = status.isNumber() ? status.asInt() : null;

            results.add(new SearchResult(
                    type,
                    item.path("id").asInt(),
                    title,
                    year,
                    poster.isBlank() ? null : poster,
                    Availability.fromStatus(statusValue)));
            if (results.size() == MAX_RESULTS) {
                break;
            }
        }
        return results;
    }

    /**
     * Situação de um filme pela resposta de {@code GET /movie/{id}}: {@code mediaInfo.status}, e um
     * pedido aberto (1 = aguardando aprovação, 2 = aprovado) conta como "pedido" mesmo que o
     * status ainda não tenha mudado. Sem {@code mediaInfo}, o filme nunca foi pedido.
     */
    static Availability parseMovieAvailability(JsonNode movieDetails) {
        JsonNode mediaInfo = movieDetails.path("mediaInfo");
        JsonNode status = mediaInfo.path("status");
        Availability availability = Availability.fromStatus(status.isNumber() ? status.asInt() : null);
        if (availability == Availability.REQUESTABLE && hasOpenRequest(mediaInfo.path("requests"))) {
            return Availability.REQUESTED;
        }
        return availability;
    }

    private static boolean hasOpenRequest(JsonNode requests) {
        for (JsonNode request : requests) {
            int requestStatus = request.path("status").asInt();
            if (requestStatus == 1 || requestStatus == 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * Junta duas fontes da resposta de {@code GET /tv/{id}}:
     * <ul>
     *   <li>{@code seasons[]}: as temporadas que existem (TMDB);</li>
     *   <li>{@code mediaInfo.seasons[].status}: a situação de cada uma no servidor;</li>
     *   <li>{@code mediaInfo.requests[]}: pedidos ainda abertos (1 = aguardando aprovação,
     *       2 = aprovado), cujas temporadas contam como "pedida" mesmo antes de o status mudar.</li>
     * </ul>
     */
    static List<SeasonInfo> parseSeasons(JsonNode tvDetails) {
        Map<Integer, Integer> statusBySeason = new HashMap<>();
        for (JsonNode season : tvDetails.path("mediaInfo").path("seasons")) {
            statusBySeason.put(season.path("seasonNumber").asInt(), season.path("status").asInt());
        }
        Set<Integer> openRequests = new HashSet<>();
        for (JsonNode request : tvDetails.path("mediaInfo").path("requests")) {
            int requestStatus = request.path("status").asInt();
            if (requestStatus == 1 || requestStatus == 2) {
                for (JsonNode season : request.path("seasons")) {
                    openRequests.add(season.path("seasonNumber").asInt());
                }
            }
        }

        List<SeasonInfo> seasons = new ArrayList<>();
        for (JsonNode season : tvDetails.path("seasons")) {
            int number = season.path("seasonNumber").asInt();
            if (number <= 0) {
                continue; // especiais
            }
            Availability availability = Availability.fromStatus(statusBySeason.get(number));
            if (availability == Availability.REQUESTABLE && openRequests.contains(number)) {
                availability = Availability.REQUESTED;
            }
            seasons.add(new SeasonInfo(number, season.path("episodeCount").asInt(), availability));
        }
        seasons.sort(Comparator.comparingInt(SeasonInfo::number));
        return seasons;
    }

    private HttpRequest get(String path) {
        return builder(path).GET().build();
    }

    private HttpRequest.Builder builder(String path) {
        return HttpRequest.newBuilder(URI.create(apiBase + path))
                .timeout(TIMEOUT)
                .header("X-Api-Key", apiKey)
                .header("Accept", "application/json");
    }

    private JsonNode send(HttpRequest request) {
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new SeerrException("falha de rede ao falar com o Seerr (" + e.getClass().getSimpleName() + ")", 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SeerrException("interrompido", 0);
        }

        JsonNode body;
        try {
            body = response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body());
        } catch (IOException e) {
            body = json.createObjectNode();
        }

        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            String message = body.path("message").asText("");
            throw new SeerrException("Seerr respondeu HTTP " + status + (message.isBlank() ? "" : ": " + message), status);
        }
        return body;
    }
}
