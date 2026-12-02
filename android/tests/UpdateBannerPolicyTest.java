package fr.ialocale.mobile;
public final class UpdateBannerPolicyTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(UpdateBannerPolicy.due(true,true,true,-1,100));
        check(!UpdateBannerPolicy.due(false,true,true,-1,100));
        check(!UpdateBannerPolicy.due(true,false,true,-1,100));
        check(!UpdateBannerPolicy.due(true,true,false,-1,100));
        check(!UpdateBannerPolicy.due(true,true,true,100,101));
        check(UpdateBannerPolicy.due(true,true,true,100,100+UpdateBannerPolicy.INTERVAL));
        check("".equals(UpdateBannerPolicy.version("0.2.40","0.2.39","0.2.40")));
        check("0.2.41".equals(UpdateBannerPolicy.version("0.2.40","0.2.41","")));
        check("0.2.42".equals(UpdateBannerPolicy.version("0.2.40","0.2.41","0.2.42")));
        check(!UpdateBannerPolicy.show("0.2.41","0.2.41",false));
        check(UpdateBannerPolicy.show("0.2.42","0.2.41",false));
        check(UpdateBannerPolicy.show("0.2.41","0.2.41",true));
        check(!UpdateBannerPolicy.show("","",false));
        check(UpdateBannerPolicy.delay(false)==90_000L);
        check(UpdateBannerPolicy.delay(true)==UpdateBannerPolicy.INTERVAL);
        check(UpdateBannerPolicy.cacheValid(100,101));
        check(!UpdateBannerPolicy.cacheValid(100,99));
        check(!UpdateBannerPolicy.cacheValid(100,101+UpdateBannerPolicy.CACHE_MAX_AGE));
        String cert="a".repeat(64),other="b".repeat(64);
        check(cert.equals(UpdateMetadata.announcedCertificate("Notes\nAndroid certificate (debug): "+cert+"\n")));
        check(UpdateMetadata.certificateMismatch(cert,other));
        check(!UpdateMetadata.certificateMismatch(cert,cert.toUpperCase()));
        check(!UpdateMetadata.certificateMismatch(cert,""));
        check(UpdateMetadata.announcedCertificate("Android certificate (debug): "+cert+"\nAndroid certificate (production): "+other).isEmpty());
        System.out.println("PASS: foreground retry, metadata cache, certificate warning and dismissal by version");
    }
}
