package fr.ialocale.mobile;

/** One quiet automatic request per foreground interval; a dismissal applies
 * only to the same version, never a later release. */
final class UpdateBannerPolicy {
    static final long INTERVAL=6L*60*60*1000;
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
