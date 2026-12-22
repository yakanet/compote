package demo.greeter;

/** A problem of a configuration file, its message starting with the file and, when known, the line. */
final class ConfigException extends RuntimeException {

    ConfigException(String message) {
        super(message);
    }
}
