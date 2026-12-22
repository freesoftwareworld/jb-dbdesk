package dev.dbdesk;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/**
 * The data source profiles of a project, kept as JSON in {@code .idea/openjb-datasources} next to the other project
 * files, so that they can be shared with the project. Passwords are not in it: they stay in the IDE's password safe.
 */
final class SourceFile {
    static final String NAME="openjb-datasources";
    private static final Gson JSON=new Gson();
    private static final Gson PRETTY=new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    final Path path;

    SourceFile(Path ideaDirectory){path=ideaDirectory.resolve(NAME);}

    /**
     * The profiles as JSON. Without the file, the ones found in the workspace settings ({@code legacy}) are
     * written to it first, so that none is lost. A file that cannot be read as profiles is kept aside as
     * {@code openjb-datasources.broken}.
     */
    String load(String legacy)throws IOException{
        if(Files.exists(path)){
            String json=Files.readString(path);
            if(profiles(json)!=null)return json.isBlank()?"[]":json;
            Files.move(path,path.resolveSibling(NAME+".broken"),REPLACE_EXISTING);
            return "[]";
        }
        var old=legacy==null?null:profiles(legacy);
        if(old==null || old.length==0)return "[]";
        save(legacy);
        return legacy;
    }

    /** The profiles as the file has them now, after a change made outside the IDE: none when it is gone. */
    String read()throws IOException{
        if(!Files.exists(path))return "[]";
        String json=Files.readString(path);
        return json.isBlank()?"[]":json;
    }

    /** Writes the profiles, readable and diffable, replacing the file at once. */
    void save(String json)throws IOException{
        Files.createDirectories(path.getParent());
        var temporary=path.resolveSibling(NAME+".tmp");
        Files.writeString(temporary,PRETTY.toJson(JsonParser.parseString(json))+"\n");
        Files.move(temporary,path,REPLACE_EXISTING,ATOMIC_MOVE);
    }

    private static Source[] profiles(String json){
        try{
            var parsed=JSON.fromJson(json,Source[].class);
            return parsed==null?new Source[0]:parsed;
        }catch(JsonParseException e){
            return null;
        }
    }
}
