package bazinga.seerr;

/** Falha ao falar com o Seerr. {@code httpStatus} é 0 quando a falha foi de rede. */
public class SeerrException extends RuntimeException {

    private final int httpStatus;

    public SeerrException(String message, int httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
