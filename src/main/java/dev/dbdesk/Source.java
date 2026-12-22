package dev.dbdesk;

import java.io.File;
import java.net.URI;
import java.nio.file.Path;

record Source(String name,boolean postgres,String host,int port,String database,String user,String ssl,Options options) {
    record Options(String comment,String color,boolean remember,boolean readOnly,String schema,int timeout,String ddlDirectory,java.util.List<String> visibleSchemas){
        // The profile file may be edited by hand: what is missing or cannot be read there gets its default.
        Options{
            comment=comment==null?"":comment;
            color=Ui.parse(color)==null?"":color.strip();
            schema=schema==null?"":schema;
            timeout=timeout<1?10:Math.min(timeout,3600);
            ddlDirectory=ddlDirectory==null?"":ddlDirectory;
            visibleSchemas=visibleSchemas==null?java.util.List.of():visibleSchemas.stream().filter(java.util.Objects::nonNull).toList();
        }
        static final Options DEFAULT=new Options("","",false,false,"",10,"",java.util.List.of());
        /** These options with the password saved in the IDE's password safe, so that it outlives a restart. */
        Options remembered(){return new Options(comment,color,true,readOnly,schema,timeout,ddlDirectory,visibleSchemas);}
    }
    Source {
        host=host==null?"":host;
        database=database==null?"":database;
        user=user==null?"":user;
        ssl=ssl==null || ssl.isBlank()?(postgres?"prefer":""):ssl;
        port=postgres && (port<1 || port>65535)?5432:port;
        name=name==null || name.isBlank()?(database.isBlank()?"unnamed":database):name;
        if(options==null)options=Options.DEFAULT;
    }
    Source(String name,boolean pg,String host,int port,String database,String user,String ssl){
        this(name,pg,host,port,database,user,ssl,Options.DEFAULT);
    }
    public String toString(){return name+"  ·  "+(postgres?"PostgreSQL":"SQLite");}
    Source withDatabase(String db){return new Source(name,postgres,host,port,db,user,ssl,options);}
    static Source sqlite(Path file)throws java.io.IOException{
        var real=file.toRealPath();
        return new Source(real.getFileName().toString(),false,"",0,real.toString(),"","");
    }
    String url() throws Exception {
        if(postgres && host.isBlank())throw new IllegalArgumentException("The data source "+name+" has no host: open its properties");
        if(database.isBlank())throw new IllegalArgumentException("The data source "+name+" has no "+(postgres?"database":"file")+": open its properties");
        if(!postgres)return "jdbc:sqlite:"+new File(database).toURI().toASCIIString()+(options.readOnly()?"?mode=ro":"?mode=rw");
        return "jdbc:"+new URI("postgresql",null,host,port,"/"+database,"sslmode="+ssl,null).toASCIIString();
    }
    record Login(Source source,String password){}
}
