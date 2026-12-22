package compote.comptime.evaluator;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Encodes primitive arrays as string constants, decoded at runtime through {@link ByteBuffer}. */
final class PrimitiveArrays {

    /**
     * Bytes per string constant: a char above 0x7F, or 0, takes two bytes in a class file, whose
     * constants hold at most 65535 bytes.
     */
    private static final int CHUNK = 32_767;

    private PrimitiveArrays() {
    }

    /** The big-endian bytes of a primitive array other than {@code boolean[]}, read only. */
    static byte[] bytes(Object array) {
        return switch (array) {
            case byte[] values -> values;
            case short[] values -> fill(Short.BYTES * values.length, buffer -> buffer.asShortBuffer().put(values));
            case char[] values -> fill(Character.BYTES * values.length, buffer -> buffer.asCharBuffer().put(values));
            case int[] values -> fill(Integer.BYTES * values.length, buffer -> buffer.asIntBuffer().put(values));
            case long[] values -> fill(Long.BYTES * values.length, buffer -> buffer.asLongBuffer().put(values));
            case float[] values -> fill(Float.BYTES * values.length, buffer -> buffer.asFloatBuffer().put(values));
            case double[] values -> fill(Double.BYTES * values.length, buffer -> buffer.asDoubleBuffer().put(values));
            default -> throw new IllegalArgumentException("not an encoded primitive array: " + array.getClass());
        };
    }

    /** The name of the {@code ByteBuffer} view reading {@code component}: {@code IntBuffer} for {@code int}. */
    static String bufferName(Class<?> component) {
        var name = component.getName();
        return Character.toUpperCase(name.charAt(0)) + name.substring(1) + "Buffer";
    }

    /** {@code bytes} as strings of one char per byte, at least one, each fitting a class file constant. */
    static List<String> latin1Chunks(byte[] bytes) {
        var chunks = new ArrayList<String>();
        for (var start = 0; start < bytes.length; start += CHUNK) {
            chunks.add(new String(bytes, start, Math.min(CHUNK, bytes.length - start), StandardCharsets.ISO_8859_1));
        }
        if (chunks.isEmpty()) {
            chunks.add("");
        }
        return chunks;
    }

    /** How many chunks {@link #latin1Chunks} gives at most for an array of {@code length} elements. */
    static int maxChunks(int length) {
        return Math.max(1, Math.toIntExact(Math.ceilDiv((long) Long.BYTES * length, CHUNK)));
    }

    private static byte[] fill(int size, Consumer<ByteBuffer> filler) {
        var buffer = ByteBuffer.allocate(size);
        filler.accept(buffer);
        return buffer.array();
    }
}
