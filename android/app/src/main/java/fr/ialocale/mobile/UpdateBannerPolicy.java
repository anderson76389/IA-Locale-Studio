package fr.ialocale.mobile;

/** One quiet automatic request per foreground interval; a dismissal applies
 * only to the same version, never a later release. */
final class UpdateBannerPolicy {
    static final long INTERVAL=30L*60*1000;
    static final long RETRY=90_000L,OFFLINE_RETRY=60_000L,CACHE_MAX_AGE=24L*60*60*1000;
    static long delay(boolean success){return success?INTERVAL:RETRY;}
    static boolean cacheValid(long checked,long now){return checked>0&&now>=checked&&now-checked<=CACHE_MAX_AGE;}
    private UpdateBannerPolicy(){}
    static boolean due(boolean enabled,boolean foreground,boolean online,long last,long now){
        return enabled&&foreground&&online&&(last<0||now<last||now-last>=INTERVAL);
    }
    static String version(String current,String available,String staged){
        String best=UpdateMetadata.newer(available,current)?available:"";
        if(UpdateMetadata.newer(staged,current)&&(best.isEmpty()||UpdateMetadata.newer(staged,best)))best=staged;
        return best;
    }
    static boolean show(String version,String dismissed,boolean active){
        return version!=null&&!version.isEmpty()&&(active||!version.equals(dismissed));
    }
}
