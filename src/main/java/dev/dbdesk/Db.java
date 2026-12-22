package dev.dbdesk;

import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;

final class Db implements AutoCloseable {
    /**
     * A table or view. A virtual view has a {@code query}: it lives in DB Desk, not in the database, and reads as that
     * query in parentheses, so that browsing, filters and sorting work on it as on a view.
     */
    record Table(String schema, String name, boolean view, String query) {
        Table{schema=schema==null?"":schema;query=query==null?"":query;}
        Table(String schema,String name,boolean view){this(schema,name,view,"");}
        boolean system(){return equals(SqliteObjects.MASTER);}
        boolean virtual(){return !query.isEmpty();}
        String sql() {
            if(virtual())return "(\n"+query+"\n) AS "+quote(name);
            return (schema.isEmpty() ? "" : quote(schema)+".")+quote(name);
        }
        public String toString() { return (schema.isEmpty() ? "" : schema+".")+name; }
    }
    record Column(String name, String type, boolean key, boolean required, String defaultValue) {
        public String toString() { return (key ? "◆ " : "")+name+"  "+type+(required?"  NOT NULL":"")+(defaultValue==null?"":"  = "+defaultValue); }
    }
    record Index(String name, boolean unique, String definition) {
        public String toString() { return name+(unique?"  UNIQUE":""); }
    }
    /**
     * A database's objects. {@code schemas} are all the PostgreSQL schemas the user may use, those without tables too;
     * {@code unreadable} are the tables and views shown although the user may not SELECT from them.
     */
    record Catalog(Map<Table,List<Column>> tables, Map<Table,List<Index>> indexes,SqliteObjects extra,
                   List<String> schemas,Set<Table> unreadable) {
        Catalog{schemas=List.copyOf(schemas);unreadable=Set.copyOf(unreadable);}
        Catalog(Map<Table,List<Column>> tables, Map<Table,List<Index>> indexes,SqliteObjects extra){this(tables,indexes,extra,List.of(),Set.of());}
        Catalog(Map<Table,List<Column>> tables, Map<Table,List<Index>> indexes){this(tables,indexes,new SqliteObjects());}
        /** The schemas to list: all the user may use, or, when they are not known, those that have tables. */
        List<String> schemaNames(){
            if(!schemas.isEmpty())return schemas;
            return tables.keySet().stream().map(Table::schema).filter(s->!s.isEmpty()).distinct().toList();
        }
        /** The table to open first: a readable table rather than a view, in public first, among the visible schemas. */
        Table first(List<String> visible){
            return tables.keySet().stream().filter(t->!t.system() && !unreadable.contains(t)
                    && (visible.isEmpty() || visible.contains(t.schema())))
                .min(Comparator.comparing(Table::view).thenComparing(t->!t.schema().equals("public"))).orElse(null);
        }
    }
    /** A page of rows; {@code types} are the driver's column type names (SQLite reports declared types), or empty. */
    record Page(Table table, List<String> names, List<Object[]> rows, boolean more, String message, List<String> types) {
        Page(Table table,List<String> names,List<Object[]> rows,boolean more,String message){this(table,names,rows,more,message,List.of());}
    }
    private static List<String> types(ResultSetMetaData md)throws SQLException{
        List<String> types=new ArrayList<>();
        for(int i=1;i<=md.getColumnCount();i++){
            String type;
            try{type=md.getColumnTypeName(i);}catch(SQLException e){type=null;}
            types.add(Objects.requireNonNullElse(type,""));
        }
        return types;
    }
    record Change(Object[] before, Object[] after) {}
    static String quote(String s) { return "\""+s.replace("\"","\"\"")+"\""; }
    final Connection connection;
    final boolean pg;
    volatile Statement running;

    Db(String url, String user, String password) throws SQLException {
        this(url,user,password,Source.Options.DEFAULT);
    }
    Db(String url,String user,String password,Source.Options options)throws SQLException{
        pg = url.startsWith("jdbc:postgresql:");
        Properties p = new Properties();
        if (pg) {
            p.setProperty("user",user);
            p.setProperty("password",password);
            p.setProperty("connectTimeout",String.valueOf(options.timeout()));
            p.setProperty("readOnly",String.valueOf(options.readOnly()));
            if(options.readOnly())p.setProperty("readOnlyMode","always");
            if(!options.schema().isBlank())p.setProperty("currentSchema",options.schema());
            p.setProperty("stringtype","unspecified");
            connection = new org.postgresql.Driver().connect(url,p);
        } else {
            p.setProperty("foreign_keys","true");
            p.setProperty("busy_timeout",String.valueOf(options.timeout()*1000));
            connection = new org.sqlite.JDBC().connect(url,p);
        }
        if (connection==null) throw new SQLException("Unsupported JDBC URL");
    }

    /** Whether an error means that the connection is gone, not that a statement was wrong. */
    boolean lost(Throwable e){
        for(var cause=e;cause!=null;cause=cause.getCause())
            if(cause instanceof SQLException sql && sql.getSQLState() instanceof String state &&
                (state.startsWith("08") && !state.equals("08P01") || state.matches("57P0[1-3]")))return true;
        try{return connection.isClosed();}catch(SQLException closed){return true;}
    }
    /** Where in the statement PostgreSQL found the error, counted from 1, or 0 when it does not say. */
    static int position(Throwable e){
        return e instanceof org.postgresql.util.PSQLException sql && sql.getServerErrorMessage()!=null?sql.getServerErrorMessage().getPosition():0;
    }
    static Db open(Source.Login login)throws Exception{
        return new Db(login.source().url(),login.source().user(),login.password(),login.source().options());
    }
    /** The roles a new object may be owned by or a new role may join, without the predefined pg_ ones. */
    List<String> roles()throws SQLException{
        List<String> names=new ArrayList<>();
        if(pg)try(Statement s=connection.createStatement();ResultSet r=s.executeQuery(
                "SELECT rolname FROM pg_roles WHERE rolname !~ '^pg_' ORDER BY rolname")){
            while(r.next())names.add(r.getString(1));
        }
        return names;
    }
    List<String> databases(Source source)throws SQLException{
        List<String> names=new ArrayList<>();
        names.add(source.database());
        if(pg)try(Statement s=connection.createStatement();ResultSet r=s.executeQuery("""
            SELECT datname FROM pg_database
            WHERE datallowconn AND NOT datistemplate AND datname<>current_database()
              AND has_database_privilege(oid,'CONNECT') ORDER BY datname
            """)){
            while(r.next()) names.add(r.getString(1));
        }
        return names;
    }

    private static final String PG_FIELDS = """
        SELECT n.nspname, c.relname, c.relkind IN ('v','m'), a.attname,
               format_type(a.atttypid,a.atttypmod),
               EXISTS (SELECT FROM pg_index i WHERE i.indrelid=c.oid AND i.indisprimary
                       AND a.attnum=ANY(i.indkey)), a.attnotnull, pg_get_expr(d.adbin,d.adrelid),
               has_table_privilege(c.oid,'SELECT')
        FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
        LEFT JOIN pg_attribute a ON a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped
        LEFT JOIN pg_attrdef d ON d.adrelid=c.oid AND d.adnum=a.attnum
        WHERE c.relkind IN ('r','p','v','m','f') AND n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'
          AND has_schema_privilege(n.oid,'USAGE')
        ORDER BY n.nspname,c.relname,a.attnum
        """;
    private static final String PG_SCHEMAS = """
        SELECT nspname FROM pg_namespace
        WHERE nspname !~ '^pg_' AND nspname <> 'information_schema' AND has_schema_privilege(oid,'USAGE')
        ORDER BY nspname
        """;
    private static final String SQLITE_FIELDS = """
        SELECT '', m.name, m.type='view', p.name, p.type, p.pk>0, p."notnull", p.dflt_value, 1
        FROM sqlite_schema m LEFT JOIN pragma_table_xinfo(m.name) p ON p.hidden<>1
        WHERE m.type IN ('table','view') AND m.name NOT GLOB 'sqlite_*'
        ORDER BY m.name,p.cid
        """;
    private static final String PG_INDEXES = """
        SELECT n.nspname,c.relname,c.relkind='m',idx.relname,i.indisunique,pg_get_indexdef(i.indexrelid)
        FROM pg_index i JOIN pg_class c ON c.oid=i.indrelid JOIN pg_namespace n ON n.oid=c.relnamespace
        JOIN pg_class idx ON idx.oid=i.indexrelid
        WHERE n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'
        ORDER BY idx.relname
        """;
    private static final String SQLITE_INDEXES = """
        SELECT '',m.name,0,i.name,i."unique",coalesce(s.sql,
            (SELECT group_concat(x.name, ', ' ORDER BY x.seqno) FROM pragma_index_info(i.name) x))
        FROM sqlite_schema m JOIN pragma_index_list(m.name) i LEFT JOIN sqlite_schema s ON s.name=i.name
        WHERE m.type='table' AND m.name NOT GLOB 'sqlite_*'
        ORDER BY i.name
        """;

    Catalog catalog() throws SQLException {
        Map<Table,List<Column>> tables = new LinkedHashMap<>();
        Map<Table,List<Index>> indexes = new HashMap<>();
        Set<Table> unreadable = new HashSet<>();
        List<String> schemas = new ArrayList<>();
        try (Statement s=connection.createStatement()) {
            running=s;
            try (var r=s.executeQuery(pg?PG_FIELDS:SQLITE_FIELDS)) {
                while(r.next()) {
                    Table t=new Table(r.getString(1),r.getString(2),r.getBoolean(3));
                    var columns=tables.computeIfAbsent(t,k->new ArrayList<>());
                    indexes.computeIfAbsent(t,k->new ArrayList<>());
                    if(!r.getBoolean(9))unreadable.add(t);
                    if(r.getString(4)!=null) columns.add(new Column(r.getString(4),r.getString(5),
                        r.getBoolean(6),r.getBoolean(7),r.getString(8)));
                }
            }
            try (var r=s.executeQuery(pg?PG_INDEXES:SQLITE_INDEXES)) {
                while(r.next()) {
                    var list=indexes.get(new Table(r.getString(1),r.getString(2),r.getBoolean(3)));
                    if(list!=null) list.add(new Index(r.getString(4),r.getBoolean(5),r.getString(6)));
                }
            }
            if(!pg)return new Catalog(tables,indexes,SqliteObjects.load(s,tables,indexes));
            try (var r=s.executeQuery(PG_SCHEMAS)) {
                while(r.next()) schemas.add(r.getString(1));
            }
            return new Catalog(tables,indexes,new SqliteObjects(),schemas,unreadable);
        } finally { running=null; }
    }

    Page browse(Table t,List<Column> columns,String where,int offset,int size) throws SQLException {
        return browse(t,columns,where,"",offset,size);
    }
    Page browse(Table t,List<Column> columns,String where,String orderBy,long offset,int size)throws SQLException{
        if(!SqlText.expression(where) || !SqlText.expression(orderBy))throw new SQLException("Use one expression without a semicolon");
        String keys=columns.stream().filter(Column::key).map(c -> quote(c.name)).collect(Collectors.joining(","));
        String order=orderBy.isBlank()?keys:orderBy+"\n"+(keys.isBlank()?"":", "+keys);
        return query("SELECT * FROM "+t.sql()+(where.isBlank()?"":" WHERE ("+where+"\n)")+
            (order.isEmpty()?"":" ORDER BY "+order)+" LIMIT "+(size+1)+" OFFSET "+offset,t,size);
    }

    static final long LAST=-1;
    static final int ALL=Integer.MAX_VALUE-1;
    record Slice(long offset,Page page){}
    static long lastStart(long count,int size){return Math.max(0,count-1)/size*size;}

    Slice tablePage(Table table,List<Column> columns,String where,String order,long start,int size)throws SQLException{
        if(start!=LAST){
            var page=browse(table,columns,where,order,start,size);
            if(start==0 || !page.rows().isEmpty())return new Slice(start,page);
        }
        // Count only for Last or when concurrent deletes have emptied the current page.
        String from=table.sql()+(where.isBlank()?"":" WHERE ("+where+"\n)");
        var count=(Number)query("SELECT COUNT(*) FROM "+from,null,1).rows().getFirst()[0];
        long offset=lastStart(count.longValue(),size);
        return new Slice(offset,browse(table,columns,where,order,offset,size));
    }

    // ---- Transactions of a console, on its worker

    /** Statements that write nothing, and before which PostgreSQL may still want no query, as before SET TRANSACTION. */
    private static final Set<String> QUIET=Set.of("BEGIN","START","SET","RESET","SHOW","SAVEPOINT","RELEASE","ROLLBACK","DECLARE",
        "FETCH","MOVE","CLOSE","LISTEN","UNLISTEN","DISCARD","PRAGMA","ATTACH","DETACH");
    /** Whether the server can tell if a transaction wrote something; null until it was asked. */
    private Boolean tells;
    /** SQLite: whether a transaction is open. PostgreSQL's driver knows this itself. */
    private boolean opened;
    /** Whether the open transaction wrote something, and whether statements ran since that was found out. */
    private boolean wrote,unsure;
    /** The schema chosen inside the open transaction: a rollback takes it back. */
    private String chosen;
    private Transaction.Isolation isolation=Transaction.Isolation.DEFAULT;

    private org.postgresql.core.TransactionState state()throws SQLException{
        return connection.unwrap(org.postgresql.core.BaseConnection.class).getTransactionState();
    }
    private boolean open()throws SQLException{return pg?state()!=org.postgresql.core.TransactionState.IDLE:opened;}
    interface Work<T>{T run()throws SQLException;}
    /** Runs the plugin's own work, such as reading the catalog, so that it does not begin a manual transaction. */
    <T> T aside(Work<T> work)throws SQLException{
        if(connection.getAutoCommit() || open())return work.run();
        connection.setAutoCommit(true);
        try{return work.run();}
        finally{if(!connection.isClosed())connection.setAutoCommit(false);}
    }
    private boolean truth(String sql)throws SQLException{
        try(var s=connection.createStatement();var r=s.executeQuery(sql)){return r.next() && r.getBoolean(1);}
    }
    /** Before a statement of the user. */
    private void ready()throws SQLException{
        if(!pg){
            if(!connection.getAutoCommit())opened=true;
        }else if(tells==null && !open()){
            // Asked outside a transaction: an error, as from another server that speaks the protocol, would break it.
            try{tells=aside(()->truth("SELECT to_regproc('pg_catalog.txid_current_if_assigned') IS NOT NULL"));}
            catch(SQLException e){if(lost(e))throw e;tells=false;}
        }
    }
    /** After a statement of the user. */
    private void ran(String verb,Boolean end,boolean rows)throws SQLException{
        if(end!=null){ended(end);return;}
        if(pg){if(!QUIET.contains(verb))unsure=true;}
        else if(verb.equals("BEGIN")){opened=true;wrote=false;}
        else if(opened && (!rows && !QUIET.contains(verb) || Set.of("INSERT","UPDATE","DELETE","REPLACE").contains(verb)))wrote=true;
    }
    private void ended(boolean commit)throws SQLException{
        opened=wrote=unsure=false;
        String schema=chosen;
        chosen=null;
        if(!commit && schema!=null)schema(schema);
    }
    /** The open transaction as it is now. */
    Transaction transaction()throws SQLException{
        if(!pg)return opened?new Transaction(true,false,wrote):Transaction.NONE;
        return switch(state()){
            case IDLE->{wrote=unsure=false;yield Transaction.NONE;}
            // Back at a savepoint, it may have changes again.
            case FAILED->{wrote=false;unsure=true;yield new Transaction(true,true,false);}
            case OPEN->{
                if(!wrote && unsure)wrote=!Boolean.TRUE.equals(tells) || truth("SELECT txid_current_if_assigned() IS NOT NULL");
                unsure=false;
                yield new Transaction(true,false,wrote);
            }
        };
    }
    /** Commits the open transaction or rolls it back, one that the user began with BEGIN too. */
    void finish(boolean commit)throws SQLException{
        if(!pg)closeResult(); // an open cursor keeps SQLite from committing
        if(!connection.getAutoCommit()){if(commit)connection.commit();else connection.rollback();}
        else if(open())try(var s=connection.createStatement()){s.execute(commit?"COMMIT":"ROLLBACK");}
        ended(commit);
    }
    /** Switches the transaction mode. The caller has ended the transaction if {@link Transaction.Mode#ends} says so. */
    void mode(Transaction.Mode mode)throws SQLException{
        if(pg && mode.isolation()!=isolation){
            aside(()->{try(var s=connection.createStatement()){return s.execute(mode.isolation().sql);}});
            isolation=mode.isolation();
        }
        if(!pg)closeResult();
        connection.setAutoCommit(!mode.manual());
    }
    void schema(String name)throws SQLException{
        if(open())chosen=name;
        aside(()->{connection.setSchema(name);return null;});
    }

    // Owned by the console's JDBC worker. Never replay a user's SQL to go back or forward.
    private Statement statement;
    private ResultSet cursor;
    private final List<Object[]> fetched=new ArrayList<>();
    private final List<String> labels=new ArrayList<>(), types=new ArrayList<>();
    void closeResult()throws SQLException{
        fetched.clear();
        labels.clear();
        types.clear();
        finishCursor();
    }
    private void finishCursor()throws SQLException{
        var old=statement;
        statement=null;
        cursor=null;
        if(old!=null)old.close();
    }
    Page executeConsole(String sql,int size)throws SQLException{
        closeResult();
        Boolean end=SqlText.ends(sql);
        if(!pg && end!=null && !connection.getAutoCommit()){
            // SQLite's driver begins manual transactions itself, and loses track when a statement ends them.
            finish(end);
            return new Page(null,List.of(),List.of(),false,end?"Committed":"Rolled back");
        }
        ready();
        running=statement=connection.createStatement();
        try{
            boolean rows=statement.execute(sql);
            ran(SqlText.verb(sql),end,rows);
            if(!rows){
                int count=Math.max(0,statement.getUpdateCount());
                finishCursor();
                return new Page(null,List.of(),List.of(),false,"Affected rows: "+count);
            }
            cursor=statement.getResultSet();
            var md=cursor.getMetaData();
            for(int i=1;i<=md.getColumnCount();i++)labels.add(md.getColumnLabel(i));
            types.addAll(types(md));
            return consolePage(0,size).page();
        }catch(SQLException e){closeResult();throw e;}
        finally{running=null;}
    }
    Slice consolePage(long start,int size)throws SQLException{
        running=statement;
        try{
            while(cursor!=null && (start==LAST || fetched.size()<=start+size)){
                if(!cursor.next()){finishCursor();break;}
                Object[] row=new Object[labels.size()];
                for(int i=0;i<row.length;i++)row[i]=cursor.getObject(i+1);
                fetched.add(row);
            }
            if(start==LAST)start=lastStart(fetched.size(),size);
            int end=(int)Math.min(fetched.size(),start+size);
            return new Slice(start,new Page(null,List.copyOf(labels),
                List.copyOf(fetched.subList(Math.toIntExact(start),end)),end<fetched.size(),"",List.copyOf(types)));
        }catch(SQLException e){closeResult();throw e;}
        finally{running=null;}
    }

    String ddl(Table table)throws SQLException{
        if(table.virtual())return "-- Virtual view "+table+": kept by DB Desk in .idea/"+VirtualViews.NAME+", not in the database\n"+table.query()+";";
        if(table.system())return "CREATE TABLE sqlite_master(type text, name text, tbl_name text, rootpage integer, sql text);";
        var plan=new ArrayList<String>();
        if(!pg){
            try(var ps=connection.prepareStatement("SELECT sql FROM sqlite_schema WHERE tbl_name=? AND sql IS NOT NULL ORDER BY rowid")){
                ps.setString(1,table.name());
                try(var r=ps.executeQuery()){while(r.next())plan.add(r.getString(1));}
            }
            if(plan.isEmpty())throw new SQLException(table+" no longer exists");
        }else if(table.view()){
            try(var ps=connection.prepareStatement("""
                    SELECT c.relkind='m',pg_get_viewdef(c.oid,true),
                           ARRAY(SELECT pg_get_indexdef(i.indexrelid) FROM pg_index i WHERE i.indrelid=c.oid ORDER BY i.indexrelid)
                    FROM pg_class c WHERE c.oid=?::regclass""")){
                ps.setString(1,table.sql());
                try(var r=ps.executeQuery()){
                    r.next();
                    plan.add("CREATE "+(r.getBoolean(1)?"MATERIALIZED ":"")+"VIEW "+TableDesign.pgId(table.schema())+"."+TableDesign.pgId(table.name())+
                        " AS\n"+r.getString(2).strip().replaceFirst(";$",""));
                    plan.addAll(Arrays.asList((String[])r.getArray(3).getArray()));
                }
            }
        }else{
            var design=TableDesign.load(this,table);
            plan.addAll(design.definition());
            try(var ps=connection.prepareStatement("""
                    SELECT pg_get_partkeydef(c.oid),ARRAY(SELECT quote_ident(k.conname)||' '||pg_get_constraintdef(k.oid)
                        FROM pg_constraint k WHERE k.conrelid=c.oid AND k.contype='x' ORDER BY k.conname)
                    FROM pg_class c WHERE c.oid=?::regclass""")){
                ps.setString(1,table.sql());
                try(var r=ps.executeQuery()){
                    r.next();
                    if(r.getString(1)!=null)plan.set(0,plan.getFirst()+" PARTITION BY "+r.getString(1));
                    for(String exclusion:(String[])r.getArray(2).getArray())
                        plan.add(1,"ALTER TABLE "+design.ref()+" ADD CONSTRAINT "+exclusion);
                }
            }
        }
        return String.join(";\n\n",plan)+";\n";
    }
    Page query(String sql, Table table, int size) throws SQLException {
        try (Statement s = connection.createStatement()) {
            running=s;
            s.setMaxRows(size+1);
            if (!s.execute(sql)) return new Page(null,List.of(),List.of(),false,"Affected rows: "+Math.max(0,s.getUpdateCount()));
            try (ResultSet rs = s.getResultSet()) {
                var md=rs.getMetaData();
                List<String> names=new ArrayList<>();
                List<Object[]> rows=new ArrayList<>();
                for (int i=1;i<=md.getColumnCount();i++) names.add(md.getColumnLabel(i));
                var types=types(md);
                while (rs.next()) {
                    if (rows.size()==size) return new Page(table,names,rows,true,"",types);
                    Object[] row=new Object[names.size()];
                    for (int i=0;i<row.length;i++) row[i]=rs.getObject(i+1);
                    rows.add(row);
                }
                return new Page(table,names,rows,false,"",types);
            }
        } finally { running=null; }
    }

    void apply(Table t,List<String> names,List<Change> changes) throws SQLException {apply(t,names,List.of(),changes);}
    /** Writes the changes in one transaction: all of them, or none if one fails. */
    void apply(Table t,List<String> names,List<String> types,List<Change> changes) throws SQLException {
        if (!connection.getAutoCommit()) throw new SQLException("Finish the active transaction first.");
        connection.setAutoCommit(false);
        try {
            for (Change c : changes) write(t,names,types,c);
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    /** PostgreSQL types that = does not compare, or whose value the driver gives in another type. */
    private static final Set<String> INCOMPARABLE=Set.of("xml","point","line","lseg","box","path","polygon","circle","money");
    private void write(Table t,List<String> names,List<String> types,Change c) throws SQLException {
        List<Object> args=new ArrayList<>();
        List<String> fields=new ArrayList<>(), predicates=new ArrayList<>();
        if (c.after!=null) for (int i=0;i<names.size();i++) {
            if (c.before==null ? c.after[i]==null : Objects.deepEquals(c.after[i],c.before[i])) continue;
            fields.add(quote(names.get(i))+(c.before==null?"":"=?"));
            args.add(c.after[i]);
        }
        String sql;
        if (c.before==null) {
            sql="INSERT INTO "+t.sql()+(fields.isEmpty()?" DEFAULT VALUES":" ("+String.join(",",fields)+") VALUES ("+
                String.join(",",Collections.nCopies(args.size(),"?"))+")");
        } else {
            if (c.after!=null && fields.isEmpty()) return;
            for (int i=0;i<names.size();i++) {
                String name=quote(names.get(i)),type=i<types.size()?types.get(i).replaceFirst("^_",""):"";
                Object before=c.before[i];
                if(before==null){predicates.add(name+" IS NULL");continue;}
                if(before instanceof org.postgresql.util.PGobject json && json.getType().equals("json")){
                    // json has no equality: its text is compared, which PostgreSQL keeps as it was written.
                    predicates.add(name+"::text = ?");
                    args.add(json.getValue());
                    continue;
                }
                // The other columns still tell the row; more than one match undoes the change below.
                if(pg && (INCOMPARABLE.contains(type) || type.equals("json") || before instanceof SQLXML
                    || before.getClass().getName().startsWith("org.postgresql.geometric.")))continue;
                predicates.add(name+(pg?" IS NOT DISTINCT FROM ?":" IS ?"));
                args.add(before);
            }
            sql=(c.after==null?"DELETE FROM "+t.sql():"UPDATE "+t.sql()+" SET "+String.join(",",fields))+
                " WHERE "+(predicates.isEmpty()?"true":String.join(" AND ",predicates));
        }
        try (var ps=connection.prepareStatement(sql)) {
            for(int i=0;i<args.size();i++) ps.setObject(i+1,args.get(i));
            if(ps.executeUpdate()!=1) throw new SQLException("The row was changed by someone else, or is not unique. Nothing was written: refresh and try again.");
        }
    }
    public void close() throws SQLException { try{closeResult();}finally{connection.close();} }
}
