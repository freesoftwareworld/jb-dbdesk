package dev.dbdesk;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.dbdesk.Db.Table;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/**
 * Virtual views, as in Database Tools: named queries that DB Desk shows and browses like views, while the database
 * knows nothing of them. They belong to a database, not to a profile, so they are kept by its address, in
 * {@code .idea/openjb-virtual-views} next to the data sources, to be shared with the project.
 */
final class VirtualViews {
    static final String NAME="openjb-virtual-views";
    private static final Gson JSON=new Gson();
    private static final Gson PRETTY=new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** A virtual view of the database at {@code database}, see {@link #key}. */
    record View(String database,String schema,String name,String query){
        View{
            database=Objects.requireNonNullElse(database,"");schema=Objects.requireNonNullElse(schema,"");
            name=Objects.requireNonNullElse(name,"");query=Objects.requireNonNullElse(query,"");
        }
        Table table(){return new Table(schema,name,true,query);}
    }

    private final Path path;
    private final List<View> views=new ArrayList<>();
    /** Why the file could not be read, or null: then nothing is written over it. */
    private String broken;

    /** The views of a project's {@code .idea} folder, or, without one, views kept in memory only. */
    VirtualViews(Path ideaDirectory){
        path=ideaDirectory==null?null:ideaDirectory.resolve(NAME);
        reload();
    }

    /** Reads the file again. */
    void reload(){
        views.clear();
        broken=null;
        if(path==null || !Files.exists(path))return;
        try{
            var parsed=JSON.fromJson(Files.readString(path),View[].class);
            if(parsed!=null)for(var v:parsed)if(v!=null && !v.name().isEmpty())views.add(v);
        }catch(IOException | JsonParseException e){
            broken=NAME+" cannot be read: "+e.getMessage();
        }
    }

    /** The database a view belongs to: its server and name for PostgreSQL, its file for SQLite. */
    static String key(Source database){
        return database.postgres()?"postgresql://"+database.host()+":"+database.port()+"/"+database.database():"sqlite:"+database.database();
    }
    List<View> of(Source database){
        String key=key(database);
        return views.stream().filter(v->v.database().equals(key)).toList();
    }
    /** The view behind a table node, or null. */
    View find(Source database,Table table){
        if(table==null || !table.virtual())return null;
        String key=key(database);
        return views.stream().filter(v->v.database().equals(key) && v.schema().equals(table.schema()) && v.name().equals(table.name()))
            .findFirst().orElse(null);
    }
    /**
     * Adds {@code next}, or puts it in place of {@code previous}, and writes the file. Two views of one schema cannot
     * share a name.
     */
    void save(View previous,View next)throws IOException{
        if(broken!=null)throw new IOException(broken);
        for(var v:views)if(v!=previous && !v.equals(previous) && v.database().equals(next.database())
                && v.schema().equals(next.schema()) && v.name().equals(next.name()))
            throw new IOException("A virtual view named "+next.name()+" already exists");
        int at=previous==null?-1:views.indexOf(previous);
        var before=List.copyOf(views);
        if(at>=0)views.set(at,next);else views.add(next);
        try{write();}catch(IOException e){views.clear();views.addAll(before);throw e;}
    }
    void remove(View view)throws IOException{
        if(broken!=null)throw new IOException(broken);
        var before=List.copyOf(views);
        if(!views.remove(view))return;
        try{write();}catch(IOException e){views.clear();views.addAll(before);throw e;}
    }
    private void write()throws IOException{
        if(path==null)return;
        if(views.isEmpty()){Files.deleteIfExists(path);return;}
        Files.createDirectories(path.getParent());
        var temporary=path.resolveSibling(NAME+".tmp");
        Files.writeString(temporary,PRETTY.toJson(views)+"\n");
        Files.move(temporary,path,REPLACE_EXISTING,ATOMIC_MOVE);
    }
}
