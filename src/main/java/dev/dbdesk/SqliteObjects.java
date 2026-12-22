package dev.dbdesk;

import java.sql.*;
import java.util.*;
import static dev.dbdesk.Db.*;

final class SqliteObjects {
    static final Table MASTER=new Table("","sqlite_master",false);
    record Detail(String icon,String name,String description){
        public String toString(){return name+" "+description;}
    }
    final Map<Table,List<Detail>> foreign=new HashMap<>(),checks=new HashMap<>(),unique=new HashMap<>();
    final Map<Table,Set<String>> indexed=new HashMap<>();
    final Map<Table,Set<String>> references=new HashMap<>();
    final Map<String,List<String>> server=new LinkedHashMap<>();
    static SqliteObjects load(Statement s,Map<Table,List<Column>> tables,Map<Table,List<Index>> indexes)throws SQLException{
        var data=new SqliteObjects();
        try(var r=s.executeQuery("SELECT name,type FROM pragma_table_info('sqlite_master') ORDER BY cid")){
            var columns=new ArrayList<Column>();
            while(r.next())columns.add(new Column(r.getString(1),r.getString(2),false,false,null));
            tables.put(MASTER,columns);
            indexes.put(MASTER,List.of());
        }
        try(var r=s.executeQuery("""
            SELECT DISTINCT m.name,x.name FROM sqlite_schema m JOIN pragma_index_list(m.name) i
            JOIN pragma_index_info(i.name) x WHERE m.type='table' AND x.name IS NOT NULL
            """)){
            while(r.next())data.indexed.computeIfAbsent(new Table("",r.getString(1),false),
                k->new HashSet<>()).add(r.getString(2));
        }
        try(var r=s.executeQuery("""
            SELECT m.name,f.id,group_concat(f."from",', ' ORDER BY f.seq),f."table",
                   group_concat(f."to",', ' ORDER BY f.seq)
            FROM sqlite_schema m JOIN pragma_foreign_key_list(m.name) f
            WHERE m.type='table' GROUP BY m.name,f.id ORDER BY m.name,f.id DESC
            """)){
            while(r.next()){
                var t=new Table("",r.getString(1),false);
                var keys=data.foreign.computeIfAbsent(t,k->new ArrayList<>());
                String to=r.getString(5);
                keys.add(new Detail("fk","foreign-key #"+(keys.size()+1),"("+r.getString(3)+") → "+r.getString(4)+(to==null?"":" ("+to+")")));
                data.references.computeIfAbsent(t,k->new HashSet<>()).addAll(Arrays.asList(r.getString(3).split(", ")));
            }
        }
        try(var r=s.executeQuery("""
            SELECT m.name,group_concat(x.name,', ' ORDER BY x.seqno)
            FROM sqlite_schema m JOIN pragma_index_list(m.name) i JOIN pragma_index_info(i.name) x
            WHERE m.type='table' AND i.origin='u' GROUP BY m.name,i.name ORDER BY m.name,i.name
            """)){
            while(r.next()){
                var t=new Table("",r.getString(1),false);
                var keys=data.unique.computeIfAbsent(t,k->new ArrayList<>());
                int n=keys.size()+1+(tables.getOrDefault(t,List.of()).stream().anyMatch(Column::key)?1:0);
                keys.add(new Detail("unique","key #"+n,"("+r.getString(2)+")"));
            }
        }
        try(var r=s.executeQuery("SELECT name,sql FROM sqlite_schema WHERE type='table' AND sql LIKE '%check%'")){
            while(r.next()){
                var t=new Table("",r.getString(1),false);
                var constraints=checks(r.getString(2));
                if(!constraints.isEmpty())data.checks.put(t,constraints);
            }
        }
        data.group(s,"Collations","SELECT name FROM pragma_collation_list ORDER BY name");
        data.group(s,"Packages","SELECT name FROM pragma_module_list ORDER BY name");
        data.group(s,"Functions","SELECT DISTINCT name FROM pragma_function_list ORDER BY name");
        return data;
    }
    void group(Statement s,String name,String sql)throws SQLException{
        try(var r=s.executeQuery(sql)){
            var values=new ArrayList<String>();
            while(r.next())values.add(r.getString(1));
            if(!values.isEmpty())server.put(name,values);
        }
    }
    // Only display complete CHECK expressions, ignoring quoted text and comments.
    static List<Detail> checks(String sql){
        var result=new ArrayList<Detail>();
        int depth=0,start=-1;
        char quote=0;
        for(int i=0;i<sql.length();i++){
            char ch=sql.charAt(i);
            if(quote!=0){
                if(ch==quote)quote=0;
                continue;
            }
            if(ch=='\'' || ch=='"' || ch=='`' || ch=='['){quote=ch=='['?']':ch;continue;}
            if(sql.startsWith("--",i)){i=sql.indexOf('\n',i);if(i<0)break;continue;}
            if(sql.startsWith("/*",i)){i=sql.indexOf("*/",i+2);if(i<0)break;i++;continue;}
            if(start<0 && sql.regionMatches(true,i,"check",0,5) && (i==0 || !Character.isJavaIdentifierPart(sql.charAt(i-1)))){
                int j=i+5;
                while(j<sql.length() && Character.isWhitespace(sql.charAt(j)))j++;
                if(j<sql.length() && sql.charAt(j)=='('){start=j;i=j;depth=1;}
            }else if(start>=0){
                if(ch=='(')depth++;
                if(ch==')' && --depth==0){
                    result.add(new Detail("check","check #"+(result.size()+1),sql.substring(start,i+1)));
                    start=-1;
                }
            }
        }
        return result;
    }
}
