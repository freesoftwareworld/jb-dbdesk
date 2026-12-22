package dev.dbdesk;

import com.google.gson.Gson;
import java.util.List;

/**
 * What a project had open in DB Desk when it was closed: the connected data sources and the data and console tabs.
 * Those tabs live in memory only, so the IDE cannot reopen them after a restart; DB Desk does, once their data
 * source is connected again. Kept in the project's workspace file.
 */
record DeskSession(List<Source> connected,List<Tab> tabs) {
    /**
     * A tab of a data source: a table, or a console with its text when {@code table} is null, or a console of the
     * query {@code file}, which keeps the text itself. {@code mode} is how a console works with transactions.
     */
    record Tab(Source instance,String database,Db.Table table,String sql,boolean selected,String file,Transaction.Mode mode){
        Tab{sql=sql==null?"":sql;mode=mode==null?Transaction.Mode.AUTO:mode;}
        Tab(Source instance,String database,Db.Table table,String sql,boolean selected,String file){this(instance,database,table,sql,selected,file,null);}
        Tab(Source instance,String database,Db.Table table,String sql,boolean selected){this(instance,database,table,sql,selected,null);}
    }
    static final String KEY="dev.dbdesk.session";
    static final DeskSession EMPTY=new DeskSession(List.of(),List.of());
    private static final Gson JSON=new Gson();

    DeskSession{
        connected=connected==null?List.of():connected.stream().filter(java.util.Objects::nonNull).toList();
        tabs=tabs==null?List.of():tabs.stream().filter(t->t!=null && t.instance()!=null && t.database()!=null).toList();
    }

    static DeskSession read(String json){
        if(json==null || json.isBlank())return EMPTY;
        try{
            var session=JSON.fromJson(json,DeskSession.class);
            return session==null?EMPTY:session;
        }catch(RuntimeException e){
            return EMPTY; // written by another version, or edited by hand
        }
    }
    String json(){return JSON.toJson(this);}
    boolean isEmpty(){return connected.isEmpty() && tabs.isEmpty();}
}
