package dev.cloudstream.next.trakt;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Per-profile encrypted OAuth state. No client secret is shipped or stored. */
final class TraktSession {
    private final SharedPreferences prefs;
    private static final String ALIAS="cloudstream.next.trakt.session.v1";
    TraktSession(Context context){prefs=context.getApplicationContext().getSharedPreferences("next.trakt.sessions",Context.MODE_PRIVATE);}
    private static synchronized SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
        java.security.Key old=store.getKey(ALIAS,null);
        if(old instanceof SecretKey)return (SecretKey)old;
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    String client(String profile){return prefs.getString(profile+".client","");}
    synchronized String binding(String profile){
        if(!connected(profile))return null;
        String key=profile+".binding";String value=prefs.getString(key,null);
        if(value==null){value=java.util.UUID.randomUUID().toString();if(!prefs.edit().putString(key,value).commit())return null;}
        return value;
    }
    boolean connected(String profile){return !client(profile).isEmpty() && prefs.contains(profile+".token");}
    JSONObject load(String profile)throws Exception {
        String encrypted=prefs.getString(profile+".token",null);if(encrypted==null)throw new IllegalStateException("Connect account");
        String[] parts=encrypted.split(":",2);Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
        cipher.updateAAD(profile.getBytes(StandardCharsets.UTF_8));
        return new JSONObject(new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8));
    }
    void save(String profile,String client,JSONObject token)throws Exception {
        if(token.optString("access_token").isEmpty()||token.optString("refresh_token").isEmpty())throw new IllegalStateException("Invalid authorization response");
        token.put("expires_at",System.currentTimeMillis()+1000L*token.optLong("expires_in",604800));
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());cipher.updateAAD(profile.getBytes(StandardCharsets.UTF_8));
        String encoded=Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(token.toString().getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
        if(!prefs.edit().putString(profile+".client",client).putString(profile+".token",encoded).commit())throw new IllegalStateException("Could not save credentials");
    }
    synchronized void clear(String profile){prefs.edit().remove(profile+".token").remove(profile+".client").remove(profile+".binding").apply();}
}
