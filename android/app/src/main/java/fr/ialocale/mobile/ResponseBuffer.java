package fr.ialocale.mobile;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Bounded, latest-value mailbox shared by inference and the UI thread. */
final class ResponseBuffer {
    private static final long MIB = 1024L * 1024L;
    private final AtomicReference<String> latest = new AtomicReference<>();
    private final Runnable signal;
    private String previous="";
    ResponseBuffer(){this(()->{});}
    ResponseBuffer(Runnable signal){this.signal=signal;}

    // Decode cumulative UTF-8 on the inference worker, never on the UI.
    public void onSnapshot(byte[] bytes) {
        CharBuffer result = CharBuffer.allocate(bytes.length);
        // A token may end in the middle of a UTF-8 sequence. Leave an
        // incomplete suffix pending until a subsequent cumulative snapshot.
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .decode(ByteBuffer.wrap(bytes), result, false);
        result.flip();
        String text=result.toString();
        if(text.equals(previous))return;
        previous=text;
        latest.set(text);
        signal.run();
    }

    String take(){return latest.getAndSet(null);}

    static int workerThreads(int processors,boolean powerSave,int thermalStatus){
        return InferencePolicy.choose(InferencePolicy.AUTO,processors,powerSave,thermalStatus).threads;
    }

    static boolean shouldCache(long fileBytes, long availableBytes, boolean lowRam, boolean lowMemory) {
        return !lowRam && !lowMemory && fileBytes > 0 && fileBytes <= 1024L * MIB
            && availableBytes >= 2L * fileBytes + 1024L * MIB;
    }
}
