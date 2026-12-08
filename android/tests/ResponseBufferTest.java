package fr.ialocale.mobile;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class ResponseBufferTest {
    private static void equal(Object expected,Object actual) {
        if(!java.util.Objects.equals(expected,actual))
            throw new AssertionError("Expected "+expected+"; got "+actual);
    }
    public static void main(String[] args) {
        ResponseBuffer b=new ResponseBuffer();
        equal(null,b.take());
        byte[] full="Salut é 🌸".getBytes(StandardCharsets.UTF_8);
        b.onSnapshot(Arrays.copyOf(full,full.length-1));
        equal("Salut é ",b.take());
        b.onSnapshot(full);
        equal("Salut é 🌸",b.take());
        equal(null,b.take());
        b.onSnapshot(new byte[]{65});b.onSnapshot(new byte[]{65,66});
        equal("AB",b.take());
        long m=1024L*1024L;
        equal(true,ResponseBuffer.shouldCache(100*m,1400*m,false,false));
        equal(false,ResponseBuffer.shouldCache(100*m,1200*m,false,false));
        equal(false,ResponseBuffer.shouldCache(100*m,4096*m,true,false));
        equal(false,ResponseBuffer.shouldCache(100*m,4096*m,false,true));
        equal(false,ResponseBuffer.shouldCache(1100*m,8192*m,false,false));
        equal(false,ResponseBuffer.shouldCache(0,8192*m,false,false));
        java.util.concurrent.atomic.AtomicInteger signals=new java.util.concurrent.atomic.AtomicInteger();
        ResponseBuffer notified=new ResponseBuffer(signals::incrementAndGet);
        notified.onSnapshot(new byte[]{65});
        notified.onSnapshot(new byte[]{65});
        notified.onSnapshot(new byte[]{65,66});
        equal(2,signals.get());
        equal("AB",notified.take());
        equal(1,ResponseBuffer.workerThreads(1,false,0));
        equal(1,ResponseBuffer.workerThreads(2,false,0));
        equal(3,ResponseBuffer.workerThreads(4,false,0));
        equal(3,ResponseBuffer.workerThreads(8,false,0));
        equal(2,ResponseBuffer.workerThreads(8,true,0));
        equal(2,ResponseBuffer.workerThreads(8,false,2));
        equal(1,ResponseBuffer.workerThreads(8,false,3));
        System.out.println("PASS: UTF-8 partial tokens, coalesced snapshots, conservative cache and adaptive worker policy");
    }
}
