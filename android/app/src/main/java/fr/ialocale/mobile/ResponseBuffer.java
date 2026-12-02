package fr.ialocale.mobile;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded, latest-value mailbox shared by inference and the UI thread. */
final class ResponseBuffer {
    private static final long MIB = 1024L * 1024L;
    private final AtomicReference<byte[]> latest = new AtomicReference<>();

    // Called by JNI, on the inference worker; never touch a View here.
    public void onSnapshot(byte[] snapshot) { latest.set(snapshot); }

    String take() {
        byte[] bytes = latest.getAndSet(null);
        if (bytes == null) return null;
        CharBuffer result = CharBuffer.allocate(bytes.length);
        // A token may end in the middle of a UTF-8 sequence. Leave an
        // incomplete suffix pending until a subsequent cumulative snapshot.
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .decode(ByteBuffer.wrap(bytes), result, false);
        result.flip();
        return result.toString();
    }

    static boolean shouldCache(long fileBytes, long availableBytes, boolean lowRam, boolean lowMemory) {
        return !lowRam && !lowMemory && fileBytes > 0 && fileBytes <= 1024L * MIB
            && availableBytes >= 2L * fileBytes + 1024L * MIB;
    }
}
