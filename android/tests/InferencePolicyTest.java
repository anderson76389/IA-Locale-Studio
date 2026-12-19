package fr.ialocale.mobile;

public final class InferencePolicyTest {
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args){
        long m=1024L*1024;
        InferencePolicy auto=InferencePolicy.choose("auto",8,false,0);
        InferencePolicy eco=InferencePolicy.choose("eco",8,false,0);
        InferencePolicy fast=InferencePolicy.choose("fast",8,false,0);
        require(auto.threads==3&&auto.batch==256&&auto.poll==0&&auto.snapshotMs==180&&auto.cacheMs==15000,"auto");
        require(eco.threads==2&&eco.batch==128&&eco.poll==0&&eco.cacheMs==0,"eco");
        require(fast.threads==4&&fast.batch==256&&fast.poll==0&&fast.cacheMs==30000,"fast");
        for(String mode:new String[]{"auto","eco","fast","unknown",null}){
            for(int cores=4;cores<=16;cores++){
                InferencePolicy p=InferencePolicy.choose(mode,cores,false,0);
                require(p.threads<=cores-2&&p.poll==0,"render and input headroom");
            }
            InferencePolicy hot=InferencePolicy.choose(mode,8,false,3);
            require(hot.threads==1&&hot.batch==128&&hot.poll==0&&hot.cacheMs==0&&hot.snapshotMs==350,"thermal override");
            InferencePolicy saver=InferencePolicy.choose(mode,8,true,0);
            require(saver.threads<=2&&saver.cacheMs==0&&saver.poll==0,"battery saver override");
            InferencePolicy moderate=InferencePolicy.choose(mode,8,false,2);
            require(moderate.threads<=2&&moderate.cacheMs==0,"thermal moderate");
            require(InferencePolicy.choose(mode,1,false,0).threads==1,"one core");
        }
        require(auto.allowCache(100*m,1400*m,false,false,true,false),"eligible foreground chat");
        require(!auto.allowCache(100*m,1400*m,false,false,false,false),"background");
        require(!auto.allowCache(100*m,1400*m,false,false,true,true),"media encoding");
        require(!eco.allowCache(100*m,1400*m,false,false,true,false),"economy cache");
        require(!auto.allowCache(100*m,1200*m,false,false,true,false),"low available RAM");
        require(InferencePolicy.deliveryDelay(1000,-1,180)==0,"first frame");
        require(InferencePolicy.deliveryDelay(1050,1000,180)==130,"coalescing");
        require(InferencePolicy.deliveryDelay(1300,1000,180)==0,"no excess latency");
        InferencePolicy.Motion motion=new InferencePolicy.Motion();
        require(motion.delay(1000)==0&&motion.moved(1000),"first touch");
        require(!motion.moved(1016)&&motion.delay(1016)==96,"merge rapid moves");
        require(motion.moved(1032)&&motion.delay(1110)==18,"fling extends deadline");
        require(motion.delay(1128)==0,"stationary finger does not block generation");
        motion.moved(1130);motion.reset();
        require(motion.delay(1130)==0&&motion.moved(1131),"new session");
        System.out.println("PASS: adaptive CPU, batch and polling budgets; thermal override, bounded cache and UI delivery");
    }
}
