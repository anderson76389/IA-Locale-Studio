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

    // Main-thread cursor over a single snapshot. No timer while waiting for
    // the model. A late frame or a new snapshot immediately catches up.
    private String batch="";
    private int offset,step;
    private long started;
    private final java.text.BreakIterator boundaries=
        java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT);

    boolean hasTail(){return offset<batch.length();}

    String nextFrame(long nanos,boolean pace){
        String fresh=take();
        if(fresh!=null){
            boolean behind=hasTail();
            batch=behind?batch.substring(offset)+fresh:fresh;
            offset=0;
            started=nanos;
            step=Math.max(1,(batch.length()+6)/7);
            // Do not pace a backlog after scrolling or resuming the app.
            pace=pace&&!behind&&batch.length()<=64;
            if(pace)boundaries.setText(batch);
        }
        if(!hasTail())return null;
        long age=Math.max(0,nanos-started);
        int end=batch.length();
        if(pace&&age<100_000_000L){
            int target=Math.max(offset+step,(1+(int)(age/16_666_667L))*step);
            if(target<end){
                // Don't reveal a partial emoji, combining mark or surrogate.
                int boundary=boundaries.following(target-1);
                if(boundary>offset)end=boundary;
            }
        }
        String part=batch.substring(offset,end);
        offset=end;
        return part;
    }

    static int workerThreads(int processors,boolean powerSave,int thermalStatus){
        return InferencePolicy.choose(InferencePolicy.AUTO,processors,powerSave,thermalStatus).threads;
    }

    static boolean shouldCache(long fileBytes, long availableBytes, boolean lowRam, boolean lowMemory) {
        return !lowRam && !lowMemory && fileBytes > 0 && fileBytes <= 1024L * MIB
            && availableBytes >= 2L * fileBytes + 1024L * MIB;
    }
}
