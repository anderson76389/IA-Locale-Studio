package fr.ialocale.mobile;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class ResponseBufferTest {
    private static void equal(Object expected,Object actual) {
        if(!java.util.Objects.equals(expected,actual))
            throw new AssertionError("Expected "+expected+"; got "+actual);
    }
    public static void main(String[] args) throws InterruptedException {
        ResponseBuffer b=new ResponseBuffer();
        equal(null,b.take());
        byte[] full="Salut é 🌸".getBytes(StandardCharsets.UTF_8);
        b.onChunk(Arrays.copyOf(full,full.length-1));
        equal("Salut é ",b.take());
        b.onChunk(Arrays.copyOfRange(full,full.length-1,full.length));
        equal("🌸",b.take());
        equal(null,b.take());
        b.onChunk(new byte[]{65});b.onChunk(new byte[]{66});
        equal("AB",b.take());
        for(int split=0;split<=full.length;split++){
            b.onChunk(Arrays.copyOf(full,split));
            b.onChunk(Arrays.copyOfRange(full,split,full.length));
            equal("Salut é 🌸",b.take());
        }
        String longText="🙂é test ".repeat(1200);
        byte[] all=longText.getBytes(StandardCharsets.UTF_8);
        b.onChunk(Arrays.copyOf(all,1));
        b.onChunk(Arrays.copyOfRange(all,1,all.length));
        equal(longText,b.take());
        for(byte v:all)b.onChunk(new byte[]{v});
        equal(longText,b.take());
        equal(null,b.take());
        b.onChunk(new byte[]{(byte)0xff,65,65});
        equal("�AA",b.take());
        ResponseBuffer shared=new ResponseBuffer();
        Thread producer=new Thread(()->{
            for(byte v:all)shared.onChunk(new byte[]{v});
        });
        StringBuilder received=new StringBuilder();
        producer.start();
        while(producer.isAlive()){
            String part=shared.take();
            if(part!=null)received.append(part);
            else Thread.yield();
        }
        producer.join();
        String tail=shared.take();
        if(tail!=null)received.append(tail);
        equal(longText,received.toString());
        ResponseBuffer paced=new ResponseBuffer();
        paced.onChunk("🌸éxyz".getBytes(StandardCharsets.UTF_8));
        equal("🌸",paced.nextFrame(0,180));
        equal(null,paced.nextFrame(16_666_666L,180));
        equal("é",paced.nextFrame(33_333_333L,180));
        equal("xyz",paced.nextFrame(130_000_000L,180));
        equal(false,paced.hasTail());
        equal(null,paced.nextFrame(150_000_000L,180));
        paced.onChunk("abcde".getBytes(StandardCharsets.UTF_8));
        equal("a",paced.nextFrame(160_000_000L,180));
        paced.onChunk("fgh".getBytes(StandardCharsets.UTF_8));
        equal("bcdefgh",paced.nextFrame(170_000_000L,180));
        paced.onChunk(all);
        equal(longText,paced.nextFrame(180_000_000L,180));
        paced.onChunk(full);
        equal("Salut é 🌸",paced.nextFrame(190_000_000L,0));
        for(int size=1;size<=64;size++){
            String value="x".repeat(size);
            paced.onChunk(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder visible=new StringBuilder();
            int frames=0;
            do{
                String piece=paced.nextFrame(frames*16_666_667L,180);
                equal(true,piece!=null&&!piece.isEmpty());
                visible.append(piece);
                if(++frames>11)throw new AssertionError("unbounded reveal");
            }while(paced.hasTail());
            equal(value,visible.toString());
            equal(Math.min(size,11),frames);
        }
        paced.onChunk("12345678901".getBytes(StandardCharsets.UTF_8));
        equal("1",paced.nextFrame(0,180));
        equal(null,paced.nextFrame(8_333_333L,180));
        equal(true,paced.hasTail());
        equal("23456",paced.nextFrame(83_333_335L,180));
        equal("78901",paced.nextFrame(200_000_000L,180));
        paced.onChunk("1234567".getBytes(StandardCharsets.UTF_8));
        equal("1",paced.nextFrame(0,120));
        equal("234567",paced.nextFrame(103_000_000L,120));
        for(int interval:new int[]{96,64,166}){
            int ticks=interval==166?10:interval==96?6:4;
            String burst="abcdefghijklmnopqrstuvwx0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
            paced.onChunk(burst.getBytes(StandardCharsets.UTF_8));
            for(int i=0;i<ticks;i++){
                equal(burst.substring(i*60/ticks,(i+1)*60/ticks),paced.nextFrame(i*16_666_667L,interval));
                equal(null,paced.nextFrame(i*16_666_667L+8_000_000L,interval));
            }
            equal(false,paced.hasTail());
        }
        // A constrained renderer does at most three text layouts per
        // normal 96 ms burst and catches up on the first frame after a fling.
        paced.onChunk("abcdefghijkl".getBytes(StandardCharsets.UTF_8));
        equal("abcd",paced.nextFrame(0,96,true));
        equal(null,paced.nextFrame(16_666_667L,96,false));
        equal("efgh",paced.nextFrame(33_333_334L,96,false));
        equal("ijkl",paced.nextFrame(130_000_000L,96,true));
        paced.onChunk("🌸éxy".getBytes(StandardCharsets.UTF_8));
        equal("🌸",paced.nextFrame(0,96,true));
        equal("é",paced.nextFrame(33_333_334L,96,true));
        paced.onChunk(" z".getBytes(StandardCharsets.UTF_8));
        equal("xy z",paced.nextFrame(42_000_000L,96,true));
        for(int hz:new int[]{60,90,120,144}){
            for(int interval:new int[]{64,96,166}){
                for(int size=1;size<=64;size++){
                    String value="v".repeat(size);
                    paced.onChunk(value.getBytes(StandardCharsets.UTF_8));
                    StringBuilder seen=new StringBuilder();
                    int layouts=0;
                    for(long time=0;time<=180_000_000L;time+=1_000_000_000L/hz){
                        String part=paced.nextFrame(time,interval,true);
                        if(part!=null){seen.append(part);layouts++;}
                        if(!paced.hasTail())break;
                    }
                    equal(value,seen.toString());
                    equal(Math.min(size,interval==166?5:interval==64?2:3),layouts);
                }
            }
        }
        // A gesture interrupts an ASCII batch. Rejoin it with newly
        // decoded Unicode in a single traversal and resume ordinary pacing.
        paced.onChunk("hello".getBytes(StandardCharsets.UTF_8));
        equal("h",paced.nextFrame(0,166));
        paced.onChunk(" 🌸é".getBytes(StandardCharsets.UTF_8));
        equal("ello 🌸é",paced.nextFrame(500_000_000L,0));
        equal(false,paced.hasTail());
        paced.onChunk("a\r\nb".getBytes(StandardCharsets.UTF_8));
        equal("a",paced.nextFrame(600_000_000L,166));
        equal("\r\n",paced.nextFrame(616_666_667L,166));
        equal("b",paced.nextFrame(680_000_000L,166));
        paced.onChunk("ok".getBytes(StandardCharsets.UTF_8));
        equal("o",paced.nextFrame(700_000_000L,96));
        equal("k",paced.nextFrame(716_666_667L,96));
        long m=1024L*1024L;
        equal(true,ResponseBuffer.shouldCache(100*m,1400*m,false,false));
        equal(false,ResponseBuffer.shouldCache(100*m,1200*m,false,false));
        equal(false,ResponseBuffer.shouldCache(100*m,4096*m,true,false));
        equal(false,ResponseBuffer.shouldCache(100*m,4096*m,false,true));
        equal(false,ResponseBuffer.shouldCache(1100*m,8192*m,false,false));
        equal(false,ResponseBuffer.shouldCache(0,8192*m,false,false));
        java.util.concurrent.atomic.AtomicInteger signals=new java.util.concurrent.atomic.AtomicInteger();
        ResponseBuffer notified=new ResponseBuffer(signals::incrementAndGet);
        notified.onChunk(new byte[]{65});
        notified.onChunk(new byte[0]);
        notified.onChunk(new byte[]{66});
        equal(2,signals.get());
        equal("AB",notified.take());
        equal(1,ResponseBuffer.workerThreads(1,false,0));
        equal(1,ResponseBuffer.workerThreads(2,false,0));
        equal(2,ResponseBuffer.workerThreads(4,false,0));
        equal(3,ResponseBuffer.workerThreads(8,false,0));
        equal(2,ResponseBuffer.workerThreads(8,true,0));
        equal(2,ResponseBuffer.workerThreads(8,false,2));
        equal(1,ResponseBuffer.workerThreads(8,false,3));
        System.out.println("PASS: UTF-8 partial tokens, coalesced snapshots, conservative cache and adaptive worker policy");
    }
}
