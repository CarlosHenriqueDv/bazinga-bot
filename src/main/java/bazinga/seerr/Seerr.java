package bazinga.seerr;

import java.util.List;

/**
 * As operações do Seerr que o bot usa.
 *
 * <p>Especificação: https://github.com/seerr-team/seerr/blob/develop/seerr-api.yml
 */
public interface Seerr {

    /** Nome do usuário dono da API key. Serve para conferir a conexão na partida. */
    String currentUserName();

    /** Busca filmes e séries (pessoas são descartadas). */
    List<SearchResult> search(String query);

    /** Temporadas de uma série, com a situação de cada uma. Especiais (temporada 0) ficam de fora. */
    List<SeasonInfo> seasons(int tmdbId);

    /** Situação de um filme no servidor; pedido aberto conta como "pedido" mesmo antes de o status mudar. */
    Availability movieAvailability(int tmdbId);

    /**
     * Cria um pedido.
     *
     * @param season    temporada pedida (séries pedem uma por vez); {@code null} para filmes
     * @param profileId perfil de qualidade, ou {@code null} para usar o padrão do Seerr
     * @return id do pedido criado, ou 0 se não havia nada novo para pedir
     * @throws SeerrException com {@code httpStatus} 409 se já existe pedido para o título
     */
    long request(MediaType type, int tmdbId, Integer season, Integer profileId);
}
