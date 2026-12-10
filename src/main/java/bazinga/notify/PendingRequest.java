package bazinga.notify;

import bazinga.seerr.MediaType;

import java.time.Instant;
import java.util.Objects;

/**
 * Um pedido feito pelo bot que ainda não chegou no Jellyfin.
 *
 * @param chatId      chat de quem pediu, para onde vai o aviso
 * @param season      temporada pedida; {@code null} para filmes
 * @param title       título com ano, como apareceu na busca ("Matrix (1999)")
 * @param dubbed      se a pessoa escolheu dublado; {@code null} quando o título já tinha sido
 *                    pedido antes (a versão que chega é a do pedido original, que o bot não sabe)
 * @param requestedAt quando o pedido foi feito
 */
public record PendingRequest(
        long chatId,
        MediaType type,
        int tmdbId,
        Integer season,
        String title,
        Boolean dubbed,
        Instant requestedAt) {

    /** Mesma pessoa, mesmo título e mesma temporada: não vale guardar duas vezes. */
    public boolean sameAs(PendingRequest other) {
        return chatId == other.chatId
                && type == other.type
                && tmdbId == other.tmdbId
                && Objects.equals(season, other.season);
    }

    /** "Matrix (1999)" ou "Dark (2017), temporada 2". */
    public String describe() {
        return season == null ? title : title + ", temporada " + season;
    }
}
