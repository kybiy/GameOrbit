package br.com.gameorbit;

import com.sun.jna.platform.win32.Crypt32Util;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

final class Credential {
    static final String PREFIX="dpapi:v1:";

    /** Seals and opens the SteamGridDB key; injectable so DPAPI failures can be simulated in tests. */
    interface Codec {
        /** Never returns plaintext for a non-empty input: either a sealed value or an exception. */
        String protect(String plain) throws IOException;
        /** Returns null when the sealed value cannot be opened (other user/machine, DPAPI error). */
        String unlock(String sealed);
    }

    static final Codec DPAPI = new Codec() {
        @Override public String protect(String plain) throws IOException { return Credential.protect(plain); }
        @Override public String unlock(String sealed) { return unlockOrNull(sealed); }
    };

    /** Credential persistence state shown to the user once per change. */
    enum Status { OK, PROTECT_FAILED, UNLOCK_FAILED }

    static String protect(String plain)throws IOException{
        if(plain.isEmpty())return "";
        try{return PREFIX+Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(plain.getBytes(StandardCharsets.UTF_8)));}
        catch(RuntimeException | LinkageError e){throw new IOException("DPAPI unavailable");}
    }
    static String unlock(String sealed){
        String plain=unlockOrNull(sealed);
        return plain==null?"":plain;
    }
    static String unlockOrNull(String sealed){
        try{return new String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(sealed.substring(PREFIX.length()))),StandardCharsets.UTF_8);}
        catch(RuntimeException | LinkageError e){return null;}
    }
}
