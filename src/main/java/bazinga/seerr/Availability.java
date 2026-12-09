package bazinga.seerr;

/**
 * Situação de um título no Seerr, derivada de {@code mediaInfo.status}.
 *
 * <p>Valores do Seerr: 1 UNKNOWN, 2 PENDING, 3 PROCESSING, 4 PARTIALLY_AVAILABLE, 5 AVAILABLE.
 * Depois do 5 a especificação e o código do Seerr discordam (6 é DELETED na spec, BLOCKLISTED
 * no código), então qualquer outro valor é tratado como "pode pedir" e o Seerr decide.
 */
public enum Availability {
    /** Nunca pedido (ou sem informação): pode pedir. */
    REQUESTABLE,
    /** Já pedido, aguardando ou baixando. */
    REQUESTED,
    /** Série com parte das temporadas disponível. */
    PARTIAL,
    /** Já está na biblioteca. */
    AVAILABLE;

    public static Availability fromStatus(Integer status) {
        if (status == null) {
            return REQUESTABLE;
        }
        return switch (status) {
            case 2, 3 -> REQUESTED;
            case 4 -> PARTIAL;
            case 5 -> AVAILABLE;
            default -> REQUESTABLE;
        };
    }
}
