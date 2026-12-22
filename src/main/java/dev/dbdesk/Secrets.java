package dev.dbdesk;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.ide.passwordSafe.PasswordSafe;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class Secrets {
    private static CredentialAttributes key(Source s){
        String id=String.join("\n",s.host(),String.valueOf(s.port()),s.database(),s.user(),s.name(),s.ssl());
        return new CredentialAttributes("DB Desk "+UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)),s.user());
    }
    static String read(Source s){return PasswordSafe.getInstance().getPassword(key(s));}
    static void update(Source previous,Source.Login login){
        Source s=login.source();
        if(s.options().remember())PasswordSafe.getInstance().setPassword(key(s),login.password());
        if(previous!=null && previous.options().remember() && (!s.options().remember() || !key(previous).equals(key(s))))forget(previous);
    }
    static void forget(Source s){if(s.options().remember())PasswordSafe.getInstance().set(key(s),null);}
}
