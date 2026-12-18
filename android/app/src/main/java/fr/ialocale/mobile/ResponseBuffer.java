package fr.ialocale.mobile;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharsetDecoder;

/** One producer (JNI), one consumer (main thread). Only unread text is retained. */
final class ResponseBuffer {
    private static final long MIB = 1024L * 1024L;
    private final StringBuilder pending=new StringBuilder();
    private final CharsetDecoder decoder=StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE);
    private ByteBuffer input=ByteBuffer.allocate(256);
    private CharBuffer output=CharBuffer.allocate(256);
    private final Runnable signal;
    ResponseBuffer(){this(()->{});}
    ResponseBuffer(Runnable signal){this.signal=signal;}

    // A native chunk may split a code point. compact() retains up to three
    // incomplete bytes for the next chunk. The final JNI result is authoritative.
    public void onChunk(byte[] bytes) {
        if(input.remaining()<bytes.length){
            int size=input.position()+bytes.length;
            ByteBuffer larger=ByteBuffer.allocate(size);
            input.flip();
            larger.put(input);
            input=larger;
            output=CharBuffer.allocate(size);
        }
        input.put(bytes).flip();
        output.clear();
        decoder.decode(input,output,false);
        input.compact();
        output.flip();
        if(!output.hasRemaining())return;
        synchronized(pending){pending.append(output);}
        signal.run();
    }

    String take(){
        synchronized(pending){
            if(pending.length()==0)return null;
            String value=pending.toString();
            pending.setLength(0);
            return value;
        }
    }

    static int workerThreads(int processors,boolean powerSave,int thermalStatus){
        return InferencePolicy.choose(InferencePolicy.AUTO,processors,powerSave,thermalStatus).threads;
    }

    static boolean shouldCache(long fileBytes, long availableBytes, boolean lowRam, boolean lowMemory) {
        return !lowRam && !lowMemory && fileBytes > 0 && fileBytes <= 1024L * MIB
            && availableBytes >= 2L * fileBytes + 1024L * MIB;
    }
}
