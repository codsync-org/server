package app.codepulse.common;

public class FetchException extends RuntimeException {
    public FetchException(String message) { super(message); }
    public FetchException(String message, Throwable cause) { super(message, cause); }

    /** The handle or page does not exist on the platform. */
    public static class NotFound extends FetchException {
        public NotFound(String url) { super("Not found: " + url); }
    }
}
