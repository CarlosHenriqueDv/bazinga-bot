package bazinga.seerr;

/**
 * Uma temporada de série e a situação dela no Seerr.
 *
 * @param number       número da temporada (a 0, de especiais, não é listada)
 * @param episodeCount quantidade de episódios segundo o TMDB
 */
public record SeasonInfo(int number, int episodeCount, Availability availability) {
}
