package bazinga.seerr;

/**
 * Um filme ou série encontrado na busca do Seerr.
 *
 * @param tmdbId     id no TMDB, que é o {@code mediaId} usado para pedir
 * @param year       ano de lançamento, ou {@code null} se o TMDB não informar
 * @param posterPath caminho do pôster no TMDB, ou {@code null}
 */
public record SearchResult(
        MediaType type,
        int tmdbId,
        String title,
        String year,
        String posterPath,
        Availability availability) {

    private static final String TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p/w500";

    public String posterUrl() {
        return posterPath == null ? null : TMDB_IMAGE_BASE + posterPath;
    }

    public String titleWithYear() {
        return year == null ? title : title + " (" + year + ")";
    }
}
