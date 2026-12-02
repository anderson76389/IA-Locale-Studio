package fr.ialocale.mobile;
public final class UpdateMetadataTest {
    private static void require(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        require(UpdateMetadata.newer("0.2.10","0.2.9"));
        require(!UpdateMetadata.newer("0.2.9","0.2.10"));
        require(!UpdateMetadata.newer("preview-hash","0.2.0"));
        require(!UpdateMetadata.newer("0.2.0","0.2.0"));
        String valid=UpdateMetadata.releaseUrl("0.2.10",UpdateMetadata.ASSET);
        require(UpdateMetadata.allowed(valid));
        require(!UpdateMetadata.allowed("https://github.com.evil.example/"));
        require(!UpdateMetadata.allowed("http://github.com/"+UpdateMetadata.REPO+"/releases/download/v0.2.10/a"));
        require(!UpdateMetadata.allowed("https://github.com/other/project/releases/download/v1/a"));
        String hash="a".repeat(64),line=hash+"  "+UpdateMetadata.ASSET+"\n";
        require(hash.equals(UpdateMetadata.digest(line,UpdateMetadata.ASSET)));
        boolean rejected=false;try{UpdateMetadata.digest(line+line,UpdateMetadata.ASSET);}catch(java.io.IOException e){rejected=true;}
        require(rejected);
        System.out.println("PASS: versions, official origins and unique SHA-256");
    }
}
