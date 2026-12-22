package dev.dbdesk;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Parsed only in the dialog. Credentials must never become part of a persisted Source URL. */
record PostgresUrl(String host,int port,String database,String user,String password,
                   String sslMode,String schema,Integer timeout) {
    @Override public String toString(){return "PostgresUrl[redacted]";}

    private static String decode(String value){
        return URLDecoder.decode(value.replace("+","%2B"),StandardCharsets.UTF_8);
    }

    static PostgresUrl parse(String input){
        String address=input.strip();
        if(address.startsWith("jdbc:"))address=address.substring(5);
        URI uri;
        try{uri=URI.create(address);}
        catch(IllegalArgumentException ex){
            // URI exceptions include the original input, which can contain a password.
            throw new IllegalArgumentException("Invalid PostgreSQL URL. Percent-encode special characters in credentials.");
        }
        if(!("postgresql".equalsIgnoreCase(uri.getScheme()) || "postgres".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost()==null || uri.getRawFragment()!=null)
            throw new IllegalArgumentException("Expected jdbc:postgresql://host:port/database. Encode @ as %40 and # as %23 in passwords.");
        int port=uri.getPort()==-1?5432:uri.getPort();
        if(port<1 || port>65535)throw new IllegalArgumentException("Invalid PostgreSQL port");
        String path=uri.getRawPath();
        if(path.indexOf('/',1)>=0)throw new IllegalArgumentException("Expected a single database name");
        String database=path.length()>1?decode(path.substring(1)):null;
        String user=null,password=null,mode=null,schema=null;
        Integer timeout=null;
        if(uri.getRawUserInfo()!=null){
            String[] parts=uri.getRawUserInfo().split(":",2);
            user=decode(parts[0]);
            if(parts.length==2)password=decode(parts[1]);
        }
        if(uri.getRawQuery()!=null)for(String pair:uri.getRawQuery().split("&")){
            if(pair.isEmpty())continue;
            String[] parts=pair.split("=",2);
            String key=decode(parts[0]).toLowerCase(Locale.ROOT);
            String value=parts.length==2?decode(parts[1]):"";
            switch(key){
                case "user" -> user=value;
                case "password" -> password=value;
                case "sslmode" -> mode=switch(value.toLowerCase(Locale.ROOT)){
                    case "disable","allow","prefer","require","verify-ca","verify-full" -> value.toLowerCase(Locale.ROOT);
                    default -> throw new IllegalArgumentException("Invalid sslmode");
                };
                case "ssl" -> {
                    if(mode==null)mode=switch(value.toLowerCase(Locale.ROOT)){
                        case "","true" -> "verify-full";
                        case "false" -> "disable";
                        default -> throw new IllegalArgumentException("Invalid ssl value");
                    };
                }
                case "currentschema" -> schema=value;
                case "connecttimeout" -> {
                    try{timeout=Integer.valueOf(value);}
                    catch(NumberFormatException e){throw new IllegalArgumentException("Invalid connectTimeout");}
                    if(timeout<1 || timeout>3600)throw new IllegalArgumentException("connectTimeout must be 1–3600 seconds");
                }
                default -> throw new IllegalArgumentException("Supported URL parameters: user, password, sslmode, ssl, currentSchema, connectTimeout");
            }
        }
        return new PostgresUrl(uri.getHost(),port,database,user,password,mode,schema,timeout);
    }
}
