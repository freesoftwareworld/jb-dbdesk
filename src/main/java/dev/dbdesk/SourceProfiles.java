package dev.dbdesk;

import com.google.gson.Gson;
import java.util.*;
import java.util.function.Consumer;

/** All changes run on the EDT. Only connection settings cross project boundaries. */
final class SourceProfiles {
    private static final Gson JSON=new Gson();
    private final Set<Source> local;
    private final Consumer<String> save;
    final Shared shared;

    private static Set<Source> parse(String json){
        var parsed=JSON.fromJson(json,Source[].class);
        var result=new LinkedHashSet<Source>();
        if(parsed!=null)for(var s:parsed)if(s!=null)result.add(s);
        return result;
    }
    static final class Shared {
        final Set<Source> sources;
        final Consumer<String> save;
        final Set<Runnable> listeners=new LinkedHashSet<>();
        Shared(String json,Consumer<String> save){
            sources=parse(json);
            this.save=save;
        }
    }
    SourceProfiles(String json,Consumer<String> save,Shared shared){
        this.local=parse(json);
        this.save=save;
        this.shared=shared;
    }
    Set<Source> all(){
        var result=new LinkedHashSet<>(local);
        result.addAll(shared.sources);
        return result;
    }
    /**
     * Takes the project's profiles as changed outside the IDE, such as the profile file after a git pull.
     * Returns whether they differ from the ones in use; a JSON error leaves them as they are.
     */
    boolean reload(String json){
        var next=parse(json);
        if(List.copyOf(next).equals(List.copyOf(local)))return false;
        local.clear();
        local.addAll(next);
        return true;
    }
    boolean global(Source s){return !local.contains(s) && shared.sources.contains(s);}
    void replace(Source old,Source next,boolean global){
        // Keep identical project profiles in other projects independent of a global profile.
        boolean wasGlobal=old!=null && global(old);
        if(next!=null && next.equals(old) && wasGlobal==global)return;
        if(old!=null)(wasGlobal?shared.sources:local).remove(old);
        if(next!=null)(global?shared.sources:local).add(next);
        if(!wasGlobal || !global)save.accept(JSON.toJson(local));
        if(wasGlobal || global){
            shared.save.accept(JSON.toJson(shared.sources));
            for(var listener:List.copyOf(shared.listeners))listener.run();
        }
    }
}
