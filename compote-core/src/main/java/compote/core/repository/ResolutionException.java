package compote.core.repository;

import compote.core.SourceLocation;

/**
 * Resolution failed for one artifact.
 *
 * @see #location()
 */
public final class ResolutionException extends RuntimeException {

    private final transient SourceLocation location;

    public ResolutionException(String message) {
        this(message, null, null);
    }

    public ResolutionException(String message, SourceLocation location) {
        this(message, location, null);
    }

    public ResolutionException(String message, SourceLocation location, Throwable cause) {
        super(message, cause);
        this.location = location;
    }

    /** The POM element at fault, or {@code null} when the failure is not tied to a POM line. */
    public SourceLocation location() {
        return location;
    }
}
