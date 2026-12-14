package br.com.gameorbit;

/**
 * Details the user typed for a game (Beta 6). Stored apart from the detected game record, so automatic
 * rescans (which rewrite name, folder and executable) never overwrite them. Blank fields mean "not set";
 * {@code releaseYear} 0 means not set.
 */
public record GameMetadata(String gameId, String displayName, String genre, String description,
                           String developer, String publisher, int releaseYear) {
    public static final int MAX_TEXT = 120, MAX_DESCRIPTION = 2000;

    public GameMetadata {
        displayName = clean(displayName, MAX_TEXT);
        genre = clean(genre, MAX_TEXT);
        description = description == null ? "" : description.strip();
        if (description.length() > MAX_DESCRIPTION) description = description.substring(0, MAX_DESCRIPTION);
        developer = clean(developer, MAX_TEXT);
        publisher = clean(publisher, MAX_TEXT);
        if (releaseYear < 1950 || releaseYear > 2100) releaseYear = 0;
    }

    public static GameMetadata empty(String gameId) { return new GameMetadata(gameId, "", "", "", "", "", 0); }

    public boolean isEmpty() {
        return displayName.isEmpty() && genre.isEmpty() && description.isEmpty() && developer.isEmpty() && publisher.isEmpty() && releaseYear == 0;
    }

    private static String clean(String s, int max) {
        String v = s == null ? "" : s.replaceAll("[\\p{Cntrl}]+", " ").strip();
        return v.length() > max ? v.substring(0, max).strip() : v;
    }
}
