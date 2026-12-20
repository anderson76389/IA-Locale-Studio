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
    private int offset,slots;
    private long started;
    private static final long FRAME_NS=16_666_667L;
    private long stepNs=FRAME_NS;
    private java.text.BreakIterator boundaries;
    private boolean simple;
    private static boolean simpleText(String value){
        // CR + LF is the only multi-unit grapheme in ASCII.
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            if(c>127||c=='\r')return false;
        }
        return true;
    }

    boolean hasTail(){return offset<batch.length();}

    String nextFrame(long nanos,int intervalMs){
        return nextFrame(nanos,intervalMs,false);
    }

    // Only the text cadence changes. Touch and scrolling keep the display's
    // native refresh rate. Latch the step per snapshot so a late frame
    // cannot rewind the cursor or extend the burst.
    String nextFrame(long nanos,int intervalMs,boolean compact){
        boolean pace=intervalMs>0;
        String fresh=take();
        if(fresh!=null){
            boolean behind=hasTail();
            batch=behind?batch.substring(offset)+fresh:fresh;
            offset=0;
            started=nanos;
            // Spread a normal burst over its model interval. Dividing by a
            // fixed chunk size used to leave a large gap for 8-12 characters.
            stepNs=compact?2*FRAME_NS:FRAME_NS;
            slots=Math.min(11,Math.max(1,(intervalMs*(compact?30:60)+500)/1000));
            // Do not pace a backlog after scrolling or resuming the app.
            pace=pace&&!behind&&batch.length()<=64;
            if(pace){
                simple=simpleText(batch);
                if(!simple){
                    if(boundaries==null)boundaries=java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT);
                    boundaries.setText(batch);
                }
            }
        }
        if(!hasTail())return null;
        long age=Math.max(0,nanos-started);
        int end=batch.length();
        if(pace&&age<intervalMs*1_000_000L){
            int elapsedFrames=(int)((age+FRAME_NS/2)/stepNs);
            int frameCount=Math.min(slots,batch.length());
            int target=(batch.length()*(elapsedFrames+1)+frameCount-1)/frameCount;
            // Faster displays may tick twice per slot. Never submit the same
            // text twice or exhaust the batch early on a 120 Hz phone.
            if(target<=offset)return null;
            if(target<end){
                // Don't reveal a partial emoji, combining mark or surrogate.
                int boundary=simple?target:boundaries.following(target-1);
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
