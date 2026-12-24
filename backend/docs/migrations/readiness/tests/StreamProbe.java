import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** Synthetic process fixture: no database, network, backup or output files. */
class StreamProbe {
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "args" -> {
                for(int i=1;i<args.length;i++)
                    System.out.println("ARG:"+Base64.getEncoder().encodeToString(args[i].getBytes(StandardCharsets.UTF_8)));
            }
            case "stdin", "flood" -> {
                if(args[0].equals("flood")) {
                    byte[] filler=new byte[1024*1024];
                    java.util.Arrays.fill(filler,(byte)'X');
                    System.err.write(filler); System.err.flush();
                    System.out.write(filler); System.out.flush();
                }
                var digest=MessageDigest.getInstance("SHA-256");
                byte[] buffer=new byte[81920]; int read; long length=0;
                while((read=System.in.read(buffer))!=-1) { digest.update(buffer,0,read); length+=read; }
                System.out.println("RESULT:"+length+":"+java.util.HexFormat.of().formatHex(digest.digest()));
            }
            case "hash" -> {
                byte[] bytes=new byte[256];
                for(int i=0;i<bytes.length;i++) bytes[i]=(byte)i;
                for(int i=0;i<8192;i++) System.out.write(bytes);
            }
            case "sqlerror" -> {
                System.err.println("ERROR 1064 (42000) at line 17: SENSITIVE_SYNTHETIC_MARKER");
                System.exit(1);
            }
            case "reject" -> { }
            case "sleep" -> Thread.sleep(10000);
            default -> throw new IllegalArgumentException("Unknown synthetic probe");
        }
    }
}
