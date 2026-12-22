package compote.comptime;

import java.nio.file.Path;

/**
 * A {@code @Comptime} member and where its source declares it, to locate the evaluator's problems.
 *
 * @param holder the binary name of the declaring class
 * @param member the method or field name
 * @param file   the source file
 * @param line   the line of the member's name
 */
record Declaration(String holder, String member, Path file, long line) {
}
