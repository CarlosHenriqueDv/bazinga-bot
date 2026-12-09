package bazinga.seerr;

/** Tipo de mídia como o Seerr chama: "movie" ou "tv" (séries e animes são "tv"). */
public enum MediaType {
    MOVIE("movie"),
    TV("tv");

    private final String apiValue;

    MediaType(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }

    /** {@code null} para qualquer outro valor, ex.: "person" na busca. */
    public static MediaType fromApi(String value) {
        for (MediaType type : values()) {
            if (type.apiValue.equals(value)) {
                return type;
            }
        }
        return null;
    }
}
