package bazinga.bot;

import bazinga.seerr.MediaType;

/**
 * O que vai dentro de um botão. O Telegram limita {@code callback_data} a 64 bytes, então o
 * formato é curto e não leva título nenhum:
 *
 * <ul>
 *   <li>{@code p:m:603}: tocou em "Pedir" no filme 603 (mostra Dublado/Legendado)</li>
 *   <li>{@code p:t:1396}: tocou em "Pedir" na série 1396 (mostra as temporadas)</li>
 *   <li>{@code s:t:1396:3}: escolheu a temporada 3 (mostra Dublado/Legendado)</li>
 *   <li>{@code i:t:1396:1}: tocou numa temporada que já existe (só mostra um aviso)</li>
 *   <li>{@code r:m:603:d}: confirmou o filme, dublado ({@code l} = legendado)</li>
 *   <li>{@code r:t:1396:d:3}: confirmou a temporada 3 da série, dublada</li>
 * </ul>
 *
 * <p>Tudo que o bot precisa está no próprio botão, então ele não guarda estado entre cliques.
 */
record CallbackData(Action action, MediaType type, int tmdbId, Audio audio, Integer season) {

    enum Action { PICK, SEASON, INFO, REQUEST }

    enum Audio { DUBBED, SUBTITLED }

    static CallbackData pick(MediaType type, int tmdbId) {
        return new CallbackData(Action.PICK, type, tmdbId, null, null);
    }

    static CallbackData season(int tmdbId, int season) {
        return new CallbackData(Action.SEASON, MediaType.TV, tmdbId, null, season);
    }

    static CallbackData info(int tmdbId, int season) {
        return new CallbackData(Action.INFO, MediaType.TV, tmdbId, null, season);
    }

    static CallbackData request(MediaType type, int tmdbId, Audio audio, Integer season) {
        return new CallbackData(Action.REQUEST, type, tmdbId, audio, season);
    }

    String encode() {
        String prefix = switch (action) {
            case PICK -> "p";
            case SEASON -> "s";
            case INFO -> "i";
            case REQUEST -> "r";
        };
        StringBuilder out = new StringBuilder(prefix)
                .append(':').append(type == MediaType.MOVIE ? 'm' : 't')
                .append(':').append(tmdbId);
        if (audio != null) {
            out.append(':').append(audio == Audio.DUBBED ? 'd' : 'l');
        }
        if (season != null) {
            out.append(':').append(season);
        }
        return out.toString();
    }

    /**
     * {@code null} se o texto não estiver num formato válido. Isso inclui botões de versões
     * anteriores, como pedido de série sem temporada.
     */
    static CallbackData decode(String data) {
        if (data == null) {
            return null;
        }
        String[] parts = data.split(":");
        if (parts.length < 3) {
            return null;
        }
        MediaType type = switch (parts[1]) {
            case "m" -> MediaType.MOVIE;
            case "t" -> MediaType.TV;
            default -> null;
        };
        Integer tmdbId = positive(parts[2]);
        if (type == null || tmdbId == null) {
            return null;
        }
        boolean tv = type == MediaType.TV;

        return switch (parts[0]) {
            case "p" -> parts.length == 3 ? pick(type, tmdbId) : null;
            case "s", "i" -> {
                Integer season = parts.length == 4 && tv ? positive(parts[3]) : null;
                if (season == null) {
                    yield null;
                }
                yield parts[0].equals("s") ? season(tmdbId, season) : info(tmdbId, season);
            }
            case "r" -> {
                // filme: r:m:id:audio | série: r:t:id:audio:temporada
                if (parts.length != (tv ? 5 : 4)) {
                    yield null;
                }
                Audio audio = switch (parts[3]) {
                    case "d" -> Audio.DUBBED;
                    case "l" -> Audio.SUBTITLED;
                    default -> null;
                };
                Integer season = tv ? positive(parts[4]) : null;
                if (audio == null || (tv && season == null)) {
                    yield null;
                }
                yield request(type, tmdbId, audio, season);
            }
            default -> null;
        };
    }

    private static Integer positive(String raw) {
        try {
            int value = Integer.parseInt(raw);
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
