package fr.ialocale.mobile;

/** One conservative policy for the native chat and the local WebUI.
 * Modes adjust resource use, never the output token limit or model choice.
 * Thermal and system battery-saver limits take precedence over user mode. */
final class InferencePolicy {
    static final String AUTO="auto", ECO="eco", FAST="fast";
    static final long MIB=1024L*1024L;
    final int threads,batch,poll,snapshotMs;
    final long cacheMs;
    private InferencePolicy(int threads,int batch,int poll,int snapshotMs,long cacheMs){
        this.threads=threads;this.batch=batch;this.poll=poll;this.snapshotMs=snapshotMs;this.cacheMs=cacheMs;
    }
    static String normalize(String value){
        return ECO.equals(value)||FAST.equals(value)?value:AUTO;
    }
    static String title(String value){
        switch(normalize(value)){
            case ECO:return "Économie";
            case FAST:return "Rapide";
            default:return "Automatique";
        }
    }
    static InferencePolicy choose(String mode,int processors,boolean powerSave,int thermal){
        mode=normalize(mode);
        // Leave headroom for both UI and RenderThread on quad cores and
        // larger devices. These are limits, not CPU-affinity assignments.
        int spare=Math.max(1,processors-(processors>=4?2:1));
        if(thermal>=3)return new InferencePolicy(1,128,0,350,0);
        if(powerSave||thermal>=2||ECO.equals(mode))
            return new InferencePolicy(Math.min(2,spare),128,0,250,0);
        if(FAST.equals(mode))
            return new InferencePolicy(Math.min(4,spare),256,0,120,30000);
        return new InferencePolicy(Math.min(3,spare),256,0,180,15000);
    }
    // Only the foreground chat has a display-synchronised consumer. Keep
    // the WebUI cadence and all thermal / power restrictions unchanged.
    int chatSnapshotMs(){
        // A single decoder shares a core with the UI on small devices.
        // Deliver the first token immediately, then group short tokens
        // to avoid waking the renderer for each tiny fragment.
        if(snapshotMs==180)return threads==1?166:96;
        if(snapshotMs==120)return 64;
        return snapshotMs;
    }
    boolean allowCache(long fileBytes,long availableBytes,boolean lowRam,boolean lowMemory,boolean foreground,boolean media){
        // Avoid keeping weights resident while a video/audio/image is encoded
        // or while Android needs the memory for another app.
        return cacheMs>0&&foreground&&!media&&ResponseBuffer.shouldCache(fileBytes,availableBytes,lowRam,lowMemory);
    }
    /** Main thread only. Keep streaming off the scrolling path, including a
     * fling, but let a stationary press expire without waiting for ACTION_UP. */
    static final class Motion {
        private long until,nextHint;
        private boolean reading,pinned;
        void jump(){reset();pinned=true;}
        void releasePin(){pinned=false;}
        boolean pinned(){return pinned;}
        void scroll(int remaining,int slop){pinned=false;reading=remaining>slop;}
        boolean follow(int remaining,int threshold){return pinned||(!reading&&remaining<=threshold);}
        boolean moved(long now){
            until=now+96;
            if(now<nextHint)return false;
            nextHint=now+24;
            return true;
        }
        long delay(long now){return Math.max(0,until-now);}
        void reset(){until=nextHint=0;reading=pinned=false;}
    }
}
