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
        require(auto.chatSnapshotMs()==96&&fast.chatSnapshotMs()==64,"native chat");
        for(int cores=1;cores<=2;cores++){
            InferencePolicy limited=InferencePolicy.choose("auto",cores,false,0);
            require(limited.threads==1&&limited.chatSnapshotMs()==166&&limited.snapshotMs==180,"single worker chat");
            require(InferencePolicy.choose("auto",cores,true,0).chatSnapshotMs()==250,"single worker saver");
            require(InferencePolicy.choose("auto",cores,false,3).chatSnapshotMs()==350,"single worker hot");
        }
        require(fast.snapshotMs==120&&eco.chatSnapshotMs()==250,"web and economy");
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
            require(hot.chatSnapshotMs()==350&&saver.chatSnapshotMs()==250&&moderate.chatSnapshotMs()==250,"limited chat");
            require(InferencePolicy.choose(mode,1,false,0).threads==1,"one core");
        }
        require(auto.allowCache(100*m,1400*m,false,false,true,false),"eligible foreground chat");
        require(!auto.allowCache(100*m,1400*m,false,false,false,false),"background");
        require(!auto.allowCache(100*m,1400*m,false,false,true,true),"media encoding");
        require(!eco.allowCache(100*m,1400*m,false,false,true,false),"economy cache");
        require(!auto.allowCache(100*m,1200*m,false,false,true,false),"low available RAM");
        InferencePolicy.Motion motion=new InferencePolicy.Motion();
        require(motion.delay(1000)==0&&motion.moved(1000),"first touch");
        require(!motion.moved(1016)&&motion.delay(1016)==96,"merge rapid moves");
        require(motion.moved(1032)&&motion.delay(1110)==18,"fling extends deadline");
        require(motion.delay(1128)==0,"stationary finger does not block generation");
        require(motion.follow(60,96),"auto-follow before user input");
        motion.scroll(60,6);
        require(!motion.follow(60,96),"preserve small manual scroll");
        require(!motion.follow(600,96),"hold position while the reply grows");
        motion.scroll(2,6);
        require(motion.follow(2,96),"manual return to bottom");
        motion.scroll(60,6);
        motion.moved(1130);motion.reset();
        require(motion.follow(60,96),"jump resets reading lock");
        require(motion.delay(1130)==0&&motion.moved(1131),"new session");
        motion.scroll(400,6);
        motion.jump();
        require(motion.pinned()&&motion.follow(1500,96),"jump holds through a tall buffered append");
        require(motion.delay(1131)==0,"jump clears motion delay");
        motion.releasePin();
        require(!motion.follow(1500,96),"manual navigation releases the jump");
        motion.jump();
        motion.scroll(16,6);
        require(!motion.pinned()&&!motion.follow(16,96),"short manual scroll wins");
        motion.jump();motion.reset();
        require(!motion.pinned()&&!motion.follow(1500,96),"no pin across sessions");
        System.out.println("PASS: adaptive CPU, batch and polling budgets; thermal override, bounded cache and UI delivery");
    }
}
