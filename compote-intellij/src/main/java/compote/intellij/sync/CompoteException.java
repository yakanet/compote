package compote.intellij.sync;

/** A failure of Compote or of its output, its message ready to show to the user. */
final class CompoteException extends RuntimeException {

    CompoteException(String message) {
        super(message);
    }
}
