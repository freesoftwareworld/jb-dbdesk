package dev.dbdesk;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import static dev.dbdesk.Db.*;

final class Modify {
    record Definition(String sql,boolean locked){}
    static Definition definition(Db db, Table table,Object item)throws SQLException{
        Catalog catalog=db.catalog();
        if(!catalog.tables().containsKey(table))throw new SQLException("Table changed. Refresh first.");
        if(item instanceof Column c){
            if(!catalog.tables().get(table).contains(c))throw new SQLException("Column changed. Refresh first.");
            if(!db.pg)return new Definition(sqliteTable(db,table),table.view());
            String sql=quote(c.name())+" "+c.type()+(c.defaultValue()==null?"":" DEFAULT "+c.defaultValue())+
                (c.required()?" NOT NULL":"");
            return new Definition("-- "+table.sql()+"\n"+sql,table.view());
        }
        Index index=(Index)item;
        if(!catalog.indexes().get(table).contains(index))throw new SQLException("Index changed. Refresh first.");
        if(!db.pg && index.name().startsWith("sqlite_autoindex_"))return new Definition(sqliteTable(db,table),true);
        boolean locked=false;
        if(db.pg)try(var ps=db.connection.prepareStatement("""
                SELECT EXISTS(SELECT 1 FROM pg_constraint k JOIN pg_class i ON i.oid=k.conindid
                  JOIN pg_namespace n ON n.oid=i.relnamespace WHERE n.nspname=? AND i.relname=?)
                """)){
            ps.setString(1,table.schema());ps.setString(2,index.name());
            try(var r=ps.executeQuery()){r.next();locked=r.getBoolean(1);}
        }
        return new Definition(index.definition(),locked);
    }
    static String sqliteTable(Db db,Table table)throws SQLException{
        try(var ps=db.connection.prepareStatement("SELECT sql FROM sqlite_schema WHERE name=? AND type IN ('table','view')")){
            ps.setString(1,table.name());
            try(var r=ps.executeQuery()){
                if(!r.next())throw new SQLException("Table not found");
                return r.getString(1);
            }
        }
    }
    static List<String> columnPlan(boolean postgres,Table table,Column c,String name,String type,String value,boolean required){
        if(name.isBlank())throw new IllegalArgumentException("Enter a column name");
        String prefix="ALTER TABLE "+table.sql();
        String alter=prefix+" ALTER COLUMN "+quote(c.name());
        List<String> plan=new ArrayList<>();
        if(postgres && !type.equals(c.type())){
            if(type.isBlank())throw new IllegalArgumentException("Enter a data type");
            plan.add(alter+" TYPE "+type);
        }
        if(postgres && !value.equals(Objects.toString(c.defaultValue(),"")))
            plan.add(alter+(value.isBlank()?" DROP DEFAULT":" SET DEFAULT "+value));
        if(required!=c.required())plan.add(alter+(required?" SET":" DROP")+" NOT NULL");
        if(!name.equals(c.name()))plan.add(prefix+" RENAME COLUMN "+quote(c.name())+" TO "+quote(name));
        return validate(plan);
    }
    static List<String> validate(List<String> plan){
        if(plan.stream().anyMatch(s->s.indexOf(';')>=0))throw new IllegalArgumentException("Use one expression without semicolons");
        return plan;
    }
    static List<String> indexPlan(Table t,Index i,String name,boolean unique,String body){
        if(name.isBlank() || body.isBlank())throw new IllegalArgumentException("Enter the index name and definition");
        String schema=t.schema().isEmpty()?"":quote(t.schema())+".";
        return validate(List.of("DROP INDEX "+schema+quote(i.name()),
                "CREATE "+(unique?"UNIQUE ":"")+"INDEX "+quote(name)+" ON "+t.sql()+" "+body));
    }
    // Locate the indexed column list outside quoted identifiers.
    static String body(String sql){
        boolean quoted=false;
        for(int i=0;i<sql.length();i++){
            char ch=sql.charAt(i);
            if(ch=='"')quoted=!quoted;
            if(!quoted && ch=='('){
                var using=Pattern.compile("(?i)\\sUSING\\s+\\w+\\s*$").matcher(sql.substring(0,i));
                return using.find()?sql.substring(using.start()).strip():sql.substring(i);
            }
        }
        throw new IllegalArgumentException("Cannot parse index definition");
    }
    static void apply(Db db,Table t,Object item,Definition expected,List<String> plan)throws SQLException{
        if(expected.locked() || plan.isEmpty())throw new SQLException("No editable changes");
        db.connection.setAutoCommit(false);
        try(var statement=db.connection.createStatement()){
            if(!expected.equals(definition(db,t,item)))throw new SQLException("Definition changed. Refresh first.");
            for(String sql:validate(plan))statement.executeUpdate(sql);
            db.connection.commit();
        }catch(SQLException | RuntimeException e){
            db.connection.rollback();
            throw e;
        }finally{db.connection.setAutoCommit(true);}
    }
}
