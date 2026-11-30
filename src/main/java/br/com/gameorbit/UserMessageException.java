package br.com.gameorbit;

import java.io.IOException;

/**
 * An {@link IOException} whose text for the user comes from the ResourceBundles.
 *
 * <p>{@link #getMessage()} keeps a short English description for logs and diagnostics; the
 * interface shows {@code LocalizationService.describe(e)}, which translates {@link #key()} in the
 * current language. This keeps data classes (GameDatabase, Library, DataMigration) free of UI code.
 */
public class UserMessageException extends IOException {
    private final String key;
    private final transient Object[] args;

    public UserMessageException(String key, String logMessage, Object... args) {
        this(key, logMessage, null, args);
    }

    public UserMessageException(String key, String logMessage, Throwable cause, Object... args) {
        super(logMessage, cause);
        this.key = key;
        this.args = args == null ? new Object[0] : args.clone();
    }

    /** ResourceBundle key of the message shown to the user. */
    public String key() {
        return key;
    }

    public Object[] args() {
        return args.clone();
    }
}
