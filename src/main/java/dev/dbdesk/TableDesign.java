package dev.dbdesk;

import java.sql.*;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import static dev.dbdesk.Db.*;

/**
 * A table's structure as the Modify Table dialog edits it, and the SQL that turns the table as loaded into the table
 * as edited. Loaded parts keep a copy of how they were loaded; new parts have none, dropped parts move to
 * {@link #dropped}. Statements use the names as loaded and rename the table last, so each one finds what it changes.
 * A design made by {@link #create} is a new table, which Create Table turns into CREATE TABLE.
 */
final class TableDesign {
    enum Kind{
        COLUMN("Columns"),KEY("Keys"),FOREIGN_KEY("Foreign Keys"),INDEX("Indexes"),CHECK("Checks");
        final String folder;
        Kind(String folder){this.folder=folder;}
    }
    static final List<String> ACTIONS=List.of("NO ACTION","RESTRICT","CASCADE","SET NULL","SET DEFAULT");

    /** A column, key, foreign key, index or check. The dialog's fields write into it. */
    static final class Part{
        final Kind kind;
        /** The part as loaded, or null for a new one. */
        final Part original;
        String name="",comment="";
        String type="",defaultValue="";
        boolean notNull;
        /** An identity or generated column's clause, shown instead of a default and not editable. */
        String generated="";
        /**
         * Key and foreign key columns, as a comma separated list. A loaded key lists the columns as they were loaded
         * until the user edits the list: {@link TableDesign#columns} gives them under their current names.
         */
        String columns="";
        boolean columnsEdited;
        boolean primary;
        /** A foreign key's table as SQL, its columns, and its actions. */
        String target="",targetColumns="",onUpdate="NO ACTION",onDelete="NO ACTION";
        /** An index's columns in parentheses, with USING, INCLUDE or WHERE when it has them. */
        String definition="";
        boolean unique;
        /** A check's condition. */
        String expression="";
        /** Why the part cannot change, or empty. */
        String locked="";

        Part(Kind kind){this(kind,null);}
        private Part(Kind kind,Part original){this.kind=kind;this.original=original;}
        /** This part as loaded: the copy keeps its values while the dialog changes this one. */
        Part loaded(){
            var copy=new Part(kind,null);
            copy.copyFrom(this);
            var part=new Part(kind,copy);
            part.copyFrom(this);
            return part;
        }
        private void copyFrom(Part p){
            name=p.name;comment=p.comment;type=p.type;defaultValue=p.defaultValue;notNull=p.notNull;generated=p.generated;
            columns=p.columns;primary=p.primary;target=p.target;targetColumns=p.targetColumns;onUpdate=p.onUpdate;
            onDelete=p.onDelete;definition=p.definition;unique=p.unique;expression=p.expression;locked=p.locked;
        }
        boolean isNew(){return original==null;}
        /** What the part is apart from its name and comment: a change here drops and creates it again. */
        String shape(){
            return switch(kind){
                case COLUMN->type+"|"+defaultValue+"|"+notNull;
                case KEY->primary+"|"+names(columns);
                case FOREIGN_KEY->names(columns)+"|"+target.strip()+"|"+names(targetColumns)+"|"+onUpdate+"|"+onDelete;
                case INDEX->unique+"|"+definition.strip();
                case CHECK->expression.strip();
            };
        }
        String describe(){return kind+"|"+name+"|"+comment+"|"+shape()+"|"+generated+"|"+locked;}
        /** The label in the dialog's tree. */
        String label(){
            return switch(kind){
                case COLUMN->name;
                case KEY->name.isBlank()?(primary?"primary key":"unique"):name;
                case FOREIGN_KEY,INDEX,CHECK->name.isBlank()?"unnamed":name;
            };
        }
        /** The detail after the label: a column's type, a key's columns as {@code columns} names them. */
        String detail(String columns){
            return switch(kind){
                case COLUMN->type+(notNull?" NOT NULL":"");
                case KEY->(primary && !name.isBlank()?"primary key ":"")+"("+String.join(", ",names(columns))+")";
                case FOREIGN_KEY->"("+String.join(", ",names(columns))+") → "+target+
                    (targetColumns.isBlank()?"":" ("+String.join(", ",names(targetColumns))+")");
                case INDEX->(unique?"unique ":"")+definition;
                case CHECK->expression;
            };
        }
    }

    final boolean postgres;
    final Table table;
    /** Whether this is a new table: then its name and schema are free and every part is new. */
    final boolean creating;
    String name,comment="",schema;
    final String originalComment;
    final List<Part> parts=new ArrayList<>();
    final List<Part> dropped=new ArrayList<>();

    TableDesign(boolean postgres,Table table,String comment,List<Part> loaded){this(postgres,table,comment,loaded,false);}
    private TableDesign(boolean postgres,Table table,String comment,List<Part> loaded,boolean creating){
        this.postgres=postgres;
        this.table=table;
        this.creating=creating;
        this.name=table.name();
        this.schema=table.schema();
        this.comment=comment==null?"":comment;
        this.originalComment=this.comment;
        for(var p:loaded)parts.add(p.loaded());
    }
    /** A new table in {@code schema}, with an id column for its primary key to start with. */
    static TableDesign create(boolean postgres,String schema){
        var design=new TableDesign(postgres,new Table(postgres?schema:"","new_table",false),"",List.of(),true);
        var id=design.add(Kind.COLUMN);
        id.name="id";id.type=postgres?"integer":"INTEGER";id.notNull=true;
        var key=design.add(Kind.KEY);
        key.name="";key.columns="id";key.primary=true;
        return design;
    }

    List<Part> parts(Kind kind){return parts.stream().filter(p->p.kind==kind).toList();}

    /** Adds a new part with a name no other part has. */
    Part add(Kind kind){
        var p=new Part(kind);
        String base=switch(kind){
            case COLUMN->"column";
            case KEY->parts(Kind.KEY).stream().anyMatch(k->k.primary)?name+"_key":name+"_pk";
            case FOREIGN_KEY->name+"_fk";
            case INDEX->name+"_idx";
            case CHECK->name+"_check";
        };
        Set<String> taken=new HashSet<>();
        for(var other:parts)taken.add(other.name.toLowerCase(Locale.ROOT));
        for(var other:dropped)taken.add(other.name.toLowerCase(Locale.ROOT));
        String candidate=kind==Kind.COLUMN?base+"1":base;
        for(int n=2;taken.contains(candidate.toLowerCase(Locale.ROOT));n++)candidate=base+n;
        p.name=candidate;
        if(kind==Kind.COLUMN)p.type=postgres?"text":"TEXT";
        if(kind==Kind.KEY)p.primary=parts(Kind.KEY).stream().noneMatch(k->k.primary);
        if(kind==Kind.INDEX)p.definition="()";
        int at=0;
        for(int i=0;i<parts.size();i++)if(parts.get(i).kind.ordinal()<=kind.ordinal())at=i+1;
        parts.add(at,p);
        return p;
    }
    /** Removes a part: a new one is gone, a loaded one will be dropped. */
    void remove(Part p){
        if(!p.locked.isEmpty())throw new IllegalArgumentException(p.locked);
        if(!postgres && !p.isNew() && p.kind!=Kind.COLUMN && p.kind!=Kind.INDEX)
            throw new IllegalArgumentException("SQLite cannot drop a "+p.kind.folder.toLowerCase(Locale.ROOT)+" item without rebuilding the table");
        parts.remove(p);
        if(!p.isNew())dropped.add(p.original);
    }
    /** Whether the dialog may edit this field of the part: SQLite changes only the name and NOT NULL of an existing column. */
    boolean editable(Part p,String field){
        if(!p.locked.isEmpty())return false;
        if(p.kind==Kind.COLUMN && !p.generated.isEmpty() && field.equals("default"))return false;
        if(postgres || p.isNew())return true;
        return p.kind==Kind.COLUMN?field.equals("name") || field.equals("notNull") && !primary(p):p.kind==Kind.INDEX;
    }
    /** Whether a loaded column is in the primary key. */
    private boolean primary(Part column){
        return parts(Kind.KEY).stream().anyMatch(k->k.primary && names(columns(k)).stream().anyMatch(n->n.equalsIgnoreCase(column.name)));
    }
    boolean changed(){
        return creating || !dropped.isEmpty() || !name.equals(table.name()) || !comment.equals(originalComment) || parts.stream().anyMatch(this::changed);
    }
    /** Whether a part differs from how it was loaded; a key that only follows a renamed column has not changed. */
    boolean changed(Part p){
        var o=p.original;
        return o==null || !p.name.equals(o.name) || !p.comment.equals(o.comment) || !shape(p).equals(loadedShape(p));
    }
    /** Whether the part must be dropped and created again, or created: its definition differs from the loaded one. */
    private boolean redefined(Part p){return p.isNew() || !shape(p).equals(loadedShape(p));}
    /** The loaded columns under their current names: what each loaded column is called now. */
    private Map<String,String> renamed(){
        Map<String,String> renamed=new HashMap<>();
        for(var c:parts)if(c.kind==Kind.COLUMN && c.original!=null)renamed.put(c.original.name,c.name);
        return renamed;
    }
    /**
     * A key's or foreign key's columns under their current names. The database renames a column in its keys itself,
     * so a loaded key the user has not edited follows its columns; an edited or new one lists what the user wrote.
     */
    String columns(Part p){
        if(p.original==null || p.columnsEdited)return p.columns;
        var renamed=renamed();
        return join(names(p.columns).stream().map(n->renamed.getOrDefault(n,n)).toList());
    }
    private String shape(Part p){
        if(p.kind!=Kind.KEY && p.kind!=Kind.FOREIGN_KEY)return p.shape();
        var copy=p.loaded().original;
        copy.columns=columns(p);
        return copy.shape();
    }
    /** The part's loaded definition, its columns under their current names. */
    private String loadedShape(Part p){
        var o=p.original;
        if(p.kind!=Kind.KEY && p.kind!=Kind.FOREIGN_KEY)return o.shape();
        var renamed=renamed();
        var copy=o.loaded().original;
        copy.columns=join(names(o.columns).stream().map(n->renamed.getOrDefault(n,n)).toList());
        return copy.shape();
    }
    /** Renames a column; the keys that list it follow, see {@link #columns}. */
    void renameColumn(Part column,String name){column.name=name;}

    // ---- SQL

    /** The statements to run, in order. Throws IllegalArgumentException with a message the dialog shows. */
    List<String> plan(){
        validate();
        if(creating)return createPlan();
        String alter="ALTER TABLE "+ref();
        List<String> drops=new ArrayList<>(),columnDrops=new ArrayList<>(),alters=new ArrayList<>(),renames=new ArrayList<>(),
            adds=new ArrayList<>(),comments=new ArrayList<>(),partRenames=new ArrayList<>(),creates=new ArrayList<>();
        List<Part> dropping=new ArrayList<>(dropped),creating=new ArrayList<>();
        for(var p:parts){
            var o=p.original;
            if(p.kind==Kind.COLUMN){
                if(o==null){
                    adds.add(alter+" ADD COLUMN "+column(p));
                    if(!p.comment.isEmpty())comments.add("COMMENT ON COLUMN "+ref()+"."+id(p.name)+" IS "+literal(p.comment));
                    continue;
                }
                String column=alter+" ALTER COLUMN "+id(o.name);
                if(!p.type.strip().equals(o.type.strip()))
                    alters.add(column+" TYPE "+p.type.strip()+" USING "+id(o.name)+"::"+p.type.strip());
                if(!p.defaultValue.strip().equals(o.defaultValue.strip()))
                    alters.add(column+(p.defaultValue.isBlank()?" DROP DEFAULT":" SET DEFAULT "+p.defaultValue.strip()));
                if(p.notNull!=o.notNull)alters.add(column+(p.notNull?" SET NOT NULL":" DROP NOT NULL"));
                if(!p.comment.equals(o.comment))
                    comments.add("COMMENT ON COLUMN "+ref()+"."+id(p.name)+" IS "+literal(p.comment));
                continue;
            }
            if(o==null){creating.add(p);continue;}
            // SQLite has no way to rename an index: it is dropped and created again.
            boolean renamed=!p.name.equals(o.name);
            if(redefined(p) || renamed && !postgres){dropping.add(o);creating.add(p);}
            else if(renamed)partRenames.add(p.kind==Kind.INDEX?"ALTER INDEX "+schemaPrefix()+id(o.name)+" RENAME TO "+id(p.name):
                alter+" RENAME CONSTRAINT "+id(o.name)+" TO "+id(p.name));
        }
        renames.addAll(renames(alter));
        // Foreign keys go first and come back last: they may use the keys dropped and created here.
        dropping.sort(Comparator.comparingInt(p->List.of(Kind.FOREIGN_KEY,Kind.CHECK,Kind.KEY,Kind.INDEX,Kind.COLUMN).indexOf(p.kind)));
        creating.sort(Comparator.comparingInt(p->List.of(Kind.KEY,Kind.INDEX,Kind.CHECK,Kind.FOREIGN_KEY).indexOf(p.kind)));
        for(var p:dropping){
            if(p.kind==Kind.COLUMN)columnDrops.add(alter+" DROP COLUMN "+id(p.name));
            else if(p.kind==Kind.INDEX)drops.add("DROP INDEX "+schemaPrefix()+id(p.name));
            else drops.add(alter+" DROP CONSTRAINT "+id(p.name));
        }
        for(var p:creating)creates.add(create(p,alter));
        var plan=new ArrayList<String>();
        plan.addAll(drops);plan.addAll(columnDrops);plan.addAll(alters);plan.addAll(renames);plan.addAll(adds);
        plan.addAll(comments);plan.addAll(partRenames);plan.addAll(creates);
        if(!comment.equals(originalComment))plan.add("COMMENT ON TABLE "+ref()+" IS "+literal(comment));
        if(!name.equals(table.name()))plan.add(alter+" RENAME TO "+id(name));
        return plan;
    }
    /**
     * The column renames. When a column takes the name another one gives up, as in a swap, every renamed column first
     * gets a temporary name, so that no rename meets a name still in use.
     */
    private List<String> renames(String alter){
        java.util.function.Function<String,String> key=n->postgres?n:n.toLowerCase(Locale.ROOT);
        List<Part> moved=new ArrayList<>();
        Set<String> loaded=new HashSet<>();
        for(var p:parts)if(p.kind==Kind.COLUMN && p.original!=null){
            loaded.add(key.apply(p.original.name));
            if(!p.name.equals(p.original.name))moved.add(p);
        }
        boolean clash=moved.stream().anyMatch(p->loaded.contains(key.apply(p.name)) && !key.apply(p.name).equals(key.apply(p.original.name)));
        List<String> plan=new ArrayList<>();
        if(!clash){
            for(var p:moved)plan.add(alter+" RENAME COLUMN "+id(p.original.name)+" TO "+id(p.name));
            return plan;
        }
        Set<String> taken=new HashSet<>(loaded);
        for(var p:parts)if(p.kind==Kind.COLUMN)taken.add(key.apply(p.name));
        List<String> temporary=new ArrayList<>();
        for(var p:moved){
            String name="tmp_"+p.original.name;
            for(int n=2;taken.contains(key.apply(name));n++)name="tmp"+n+"_"+p.original.name;
            taken.add(key.apply(name));
            temporary.add(name);
            plan.add(alter+" RENAME COLUMN "+id(p.original.name)+" TO "+id(name));
        }
        for(int i=0;i<moved.size();i++)plan.add(alter+" RENAME COLUMN "+id(temporary.get(i))+" TO "+id(moved.get(i).name));
        return plan;
    }
    /** The table as it was loaded, as the statements that would create it. */
    List<String> definition(){
        var loaded=new ArrayList<Part>();
        for(var p:parts)if(p.original!=null)loaded.add(p.original);
        var design=new TableDesign(postgres,table,originalComment,loaded,true);
        return design.createPlan();
    }
    /** A new table: CREATE TABLE with its columns and constraints, then its indexes and comments. */
    private List<String> createPlan(){
        var lines=new ArrayList<String>();
        for(var c:parts(Kind.COLUMN))lines.add(column(c));
        for(var kind:List.of(Kind.KEY,Kind.CHECK,Kind.FOREIGN_KEY))for(var p:parts(kind))lines.add(constraint(p));
        var plan=new ArrayList<String>();
        plan.add("CREATE TABLE "+ref()+" (\n    "+String.join(",\n    ",lines)+"\n)");
        for(var p:parts(Kind.INDEX))plan.add(create(p,""));
        if(postgres){
            if(!comment.isBlank())plan.add("COMMENT ON TABLE "+ref()+" IS "+literal(comment));
            for(var c:parts(Kind.COLUMN))if(!c.comment.isBlank())plan.add("COMMENT ON COLUMN "+ref()+"."+id(c.name)+" IS "+literal(c.comment));
        }
        return plan;
    }
    private String create(Part p,String alter){
        if(p.kind==Kind.INDEX)
            return "CREATE "+(p.unique?"UNIQUE ":"")+"INDEX "+(p.name.isBlank()?"":id(p.name)+" ")+"ON "+ref()+" "+p.definition.strip();
        return alter+" ADD "+constraint(p);
    }
    /** A key, foreign key or check as a table constraint. */
    private String constraint(Part p){
        String named=p.name.isBlank()?"":"CONSTRAINT "+id(p.name)+" ";
        return named+switch(p.kind){
            case KEY->(p.primary?"PRIMARY KEY ":"UNIQUE ")+list(columns(p));
            case FOREIGN_KEY->"FOREIGN KEY "+list(columns(p))+" REFERENCES "+p.target.strip()+
                (p.targetColumns.isBlank()?"":" "+list(p.targetColumns))+
                (p.onUpdate.equals("NO ACTION")?"":" ON UPDATE "+p.onUpdate)+(p.onDelete.equals("NO ACTION")?"":" ON DELETE "+p.onDelete);
            case CHECK->"CHECK ("+p.expression.strip()+")";
            case INDEX,COLUMN->throw new IllegalStateException();
        };
    }
    private String column(Part p){
        return id(p.name)+(p.type.isBlank()?"":" "+p.type.strip())+
            (p.defaultValue.isBlank()?"":" DEFAULT "+p.defaultValue.strip())+(p.generated.isBlank()?"":" "+p.generated)+(p.notNull?" NOT NULL":"");
    }
    private void validate(){
        if(name.isBlank())throw new IllegalArgumentException("Enter the table name");
        if(creating && postgres && schema.isBlank())throw new IllegalArgumentException("Choose the schema");
        var columns=parts(Kind.COLUMN);
        if(creating && columns.isEmpty())throw new IllegalArgumentException("Add a column");
        Set<String> seen=new HashSet<>();
        for(var c:columns){
            if(c.name.isBlank())throw new IllegalArgumentException("Enter a name for each column");
            if(!seen.add(postgres?c.name:c.name.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException("Column "+c.name+" is defined twice");
            if(postgres && c.type.isBlank())throw new IllegalArgumentException("Enter the data type of "+c.name);
            plain(c.type,"data type of "+c.name);
            plain(c.defaultValue,"default of "+c.name);
        }
        if(!postgres && !creating){
            if(!comment.equals(originalComment))throw new IllegalArgumentException("SQLite has no table comments");
            for(var p:parts){
                var o=p.original;
                if(p.kind==Kind.COLUMN && o!=null && (!p.type.strip().equals(o.type.strip()) || !p.defaultValue.strip().equals(o.defaultValue.strip())))
                    throw new IllegalArgumentException("SQLite cannot change the type or default of "+o.name+" without rebuilding the table");
                if(p.kind==Kind.COLUMN && !p.comment.equals(o==null?"":o.comment))throw new IllegalArgumentException("SQLite has no column comments");
                if(p.kind!=Kind.COLUMN && p.kind!=Kind.INDEX && changed(p))
                    throw new IllegalArgumentException("SQLite cannot change keys, foreign keys or checks without rebuilding the table");
            }
        }
        Predicate<Part> redefined=this::redefined;
        if(parts(Kind.KEY).stream().filter(k->k.primary).count()>1)throw new IllegalArgumentException("A table has one primary key");
        for(var p:parts){
            if(p.kind==Kind.COLUMN || !redefined.test(p))continue;
            String what=p.kind.folder.substring(0,p.kind.folder.length()-(p.kind==Kind.INDEX?2:1)).toLowerCase(Locale.ROOT)+" "+p.label();
            switch(p.kind){
                case KEY,FOREIGN_KEY->{
                    var names=names(columns(p));
                    if(names.isEmpty())throw new IllegalArgumentException("Enter the columns of "+what);
                    for(String n:names)if(columns.stream().noneMatch(c->postgres?c.name.equals(n):c.name.equalsIgnoreCase(n)))
                        throw new IllegalArgumentException("No column "+n+" for "+what);
                    if(p.kind==Kind.FOREIGN_KEY){
                        if(p.target.isBlank())throw new IllegalArgumentException("Enter the table that "+what+" references");
                        plain(p.target,"target of "+what);
                        if(!p.targetColumns.isBlank() && names(p.targetColumns).size()!=names.size())
                            throw new IllegalArgumentException(what+" needs as many target columns as columns");
                    }
                }
                case INDEX->{
                    if(!p.definition.contains("(") || p.definition.strip().equals("()"))
                        throw new IllegalArgumentException("Enter the columns of "+what+" in parentheses");
                    plain(p.definition,"definition of "+what);
                }
                case CHECK->{
                    if(p.expression.isBlank())throw new IllegalArgumentException("Enter the condition of "+what);
                    plain(p.expression,"condition of "+what);
                }
                default->{}
            }
        }
    }
    /** One expression only: a semicolon would end the statement. */
    private static void plain(String sql,String what){
        if(sql.indexOf(';')>=0)throw new IllegalArgumentException("The "+what+" cannot contain a semicolon");
    }

    /** The table as SQL: as loaded, or as named here for a new one. */
    String ref(){
        String n=creating?name.strip():table.name();
        return postgres?schemaPrefix()+id(n):id(n);
    }
    private String schemaPrefix(){return postgres?id(creating?schema.strip():table.schema())+".":"";}
    /** An identifier as SQL: PostgreSQL names are quoted only when they must be, SQLite names always. */
    String id(String name){return postgres?pgId(name):quote(name);}
    static String pgId(String name){
        if(name.matches("[a-z_][a-z0-9_$]*") && !RESERVED.contains(name))return name;
        return quote(name);
    }
    static String literal(String text){return text.isEmpty()?"NULL":"'"+text.replace("'","''")+"'";}
    private String list(String columns){
        return "("+names(columns).stream().map(this::id).collect(Collectors.joining(", "))+")";
    }
    /** The names in a comma separated list; double quotes keep a comma or spaces in a name. */
    static List<String> names(String text){
        var result=new ArrayList<String>();
        var current=new StringBuilder();
        boolean quoted=false;
        for(int i=0;i<text.length();i++){
            char ch=text.charAt(i);
            if(ch=='"'){
                if(quoted && i+1<text.length() && text.charAt(i+1)=='"'){current.append('"');i++;}
                else quoted=!quoted;
            }else if(ch==',' && !quoted){add(result,current);}
            else if(quoted || !Character.isWhitespace(ch) || !current.isEmpty())current.append(ch);
        }
        add(result,current);
        return result;
    }
    private static void add(List<String> names,StringBuilder current){
        String name=current.toString().strip();
        if(!name.isEmpty())names.add(name);
        current.setLength(0);
    }
    /** Names for a comma separated list: quoted when they would not read back as they are. */
    static String join(List<String> names){
        return names.stream().map(n->n.matches("[^\",\\s]+")?n:quote(n)).collect(Collectors.joining(", "));
    }
    private static final Set<String> RESERVED=Set.of(("all analyse analyze and any array as asc asymmetric authorization binary "+
        "both case cast check collate collation column concurrently constraint create cross current_catalog current_date "+
        "current_role current_schema current_time current_timestamp current_user default deferrable desc distinct do else "+
        "end except false fetch for foreign freeze from full grant group having ilike in initially inner intersect into is "+
        "isnull join lateral leading left like limit localtime localtimestamp natural not notnull null offset on only or "+
        "order outer overlaps placing primary references returning right select session_user similar some symmetric "+
        "system_user table tablesample then to trailing true union unique user using variadic verbose when where window with").split(" "));

    // ---- Loading and applying

    /** All the loaded parts, for telling whether the table changed since it was loaded. */
    String signature(){
        var all=new ArrayList<Part>();
        for(var p:parts)if(p.original!=null)all.add(p.original);
        all.addAll(dropped);
        return table+"|"+originalComment+"|"+all.stream().map(Part::describe).sorted().collect(Collectors.joining("\n"));
    }

    static TableDesign load(Db db,Table table)throws SQLException{
        return db.pg?loadPostgres(db,table):loadSqlite(db,table);
    }
    private static TableDesign loadPostgres(Db db,Table table)throws SQLException{
        var parts=new ArrayList<Part>();
        String comment;
        var c=db.connection;
        try(var ps=c.prepareStatement("SELECT obj_description(?::regclass,'pg_class')")){
            ps.setString(1,table.sql());
            try(var r=ps.executeQuery()){r.next();comment=r.getString(1);}
        }
        try(var ps=c.prepareStatement("""
                SELECT a.attname, format_type(a.atttypid,a.atttypmod), pg_get_expr(d.adbin,d.adrelid), a.attnotnull,
                       col_description(a.attrelid,a.attnum), a.attidentity, a.attgenerated
                FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
                WHERE a.attrelid=?::regclass AND a.attnum>0 AND NOT a.attisdropped ORDER BY a.attnum
                """)){
            ps.setString(1,table.sql());
            try(var r=ps.executeQuery()){
                while(r.next()){
                    var p=new Part(Kind.COLUMN);
                    p.name=r.getString(1);p.type=r.getString(2);p.notNull=r.getBoolean(4);
                    p.comment=Objects.requireNonNullElse(r.getString(5),"");
                    String expression=Objects.requireNonNullElse(r.getString(3),"");
                    String identity=Objects.requireNonNullElse(r.getString(6),""),generated=Objects.requireNonNullElse(r.getString(7),"");
                    if(identity.equals("a") || identity.equals("d"))
                        p.generated="GENERATED "+(identity.equals("a")?"ALWAYS":"BY DEFAULT")+" AS IDENTITY";
                    else if(!generated.isEmpty())p.generated="GENERATED ALWAYS AS ("+expression+")"+(generated.equals("s")?" STORED":"");
                    else p.defaultValue=expression;
                    parts.add(p);
                }
            }
        }
        try(var ps=c.prepareStatement("""
                SELECT k.conname, k.contype, pg_get_constraintdef(k.oid),
                       ARRAY(SELECT a.attname FROM unnest(k.conkey) WITH ORDINALITY u(n,i)
                             JOIN pg_attribute a ON a.attrelid=k.conrelid AND a.attnum=u.n ORDER BY u.i),
                       CASE WHEN k.confrelid<>0 THEN k.confrelid::regclass::text END,
                       ARRAY(SELECT a.attname FROM unnest(k.confkey) WITH ORDINALITY u(n,i)
                             JOIN pg_attribute a ON a.attrelid=k.confrelid AND a.attnum=u.n ORDER BY u.i),
                       k.confupdtype, k.confdeltype
                FROM pg_constraint k WHERE k.conrelid=?::regclass AND k.contype IN ('p','u','f','c')
                ORDER BY k.contype='f', k.contype='c', k.contype<>'p', k.conname
                """)){
            ps.setString(1,table.sql());
            try(var r=ps.executeQuery()){
                while(r.next()){
                    String type=r.getString(2);
                    var p=new Part(switch(type){case "f"->Kind.FOREIGN_KEY;case "c"->Kind.CHECK;default->Kind.KEY;});
                    p.name=r.getString(1);
                    p.columns=join(Arrays.asList((String[])r.getArray(4).getArray()));
                    switch(type){
                        case "p"->p.primary=true;
                        case "f"->{
                            p.target=r.getString(5);
                            p.targetColumns=join(Arrays.asList((String[])r.getArray(6).getArray()));
                            p.onUpdate=action(r.getString(7));
                            p.onDelete=action(r.getString(8));
                        }
                        case "c"->{
                            p.columns="";
                            p.expression=checkCondition(r.getString(3));
                        }
                        default->{}
                    }
                    parts.add(p);
                }
            }
        }
        try(var ps=c.prepareStatement("""
                SELECT i.relname, x.indisunique, pg_get_indexdef(x.indexrelid)
                FROM pg_index x JOIN pg_class i ON i.oid=x.indexrelid
                WHERE x.indrelid=?::regclass AND NOT EXISTS (
                    SELECT 1 FROM pg_constraint k WHERE k.conindid=x.indexrelid AND k.conrelid=x.indrelid AND k.contype IN ('p','u','x'))
                ORDER BY i.relname
                """)){
            ps.setString(1,table.sql());
            try(var r=ps.executeQuery()){
                while(r.next()){
                    var p=new Part(Kind.INDEX);
                    p.name=r.getString(1);p.unique=r.getBoolean(2);
                    p.definition=Modify.body(r.getString(3)).replaceFirst("^USING btree ","");
                    parts.add(p);
                }
            }
        }
        return new TableDesign(true,table,comment,parts);
    }
    private static String action(String code){
        return switch(code==null?"a":code){
            case "r"->"RESTRICT";case "c"->"CASCADE";case "n"->"SET NULL";case "d"->"SET DEFAULT";default->"NO ACTION";
        };
    }
    /** The condition of {@code CHECK ((price > 0))}, without the parentheses PostgreSQL adds. */
    static String checkCondition(String definition){
        String text=definition.strip();
        int open=text.indexOf('(');
        if(open<0)return text;
        int close=closing(text,open);
        String inner=close<0?text.substring(open):text.substring(open+1,close).strip();
        while(inner.startsWith("(") && closing(inner,0)==inner.length()-1)inner=inner.substring(1,inner.length()-1).strip();
        return inner;
    }
    private static int closing(String text,int open){
        int depth=0;
        char quote=0;
        for(int i=open;i<text.length();i++){
            char ch=text.charAt(i);
            if(quote!=0){if(ch==quote)quote=0;continue;}
            if(ch=='\'' || ch=='"'){quote=ch;continue;}
            if(ch=='(')depth++;
            if(ch==')' && --depth==0)return i;
        }
        return -1;
    }
    private static TableDesign loadSqlite(Db db,Table table)throws SQLException{
        var parts=new ArrayList<Part>();
        var c=db.connection;
        String sql;
        try(var ps=c.prepareStatement("SELECT sql FROM sqlite_schema WHERE name=? AND type='table'")){
            ps.setString(1,table.name());
            try(var r=ps.executeQuery()){
                if(!r.next())throw new SQLException("Table "+table+" not found");
                sql=Objects.requireNonNullElse(r.getString(1),"");
            }
        }
        var primary=new TreeMap<Integer,String>();
        try(var ps=c.prepareStatement("SELECT name,type,\"notnull\",dflt_value,pk,hidden FROM pragma_table_xinfo(?) ORDER BY cid")){
            ps.setString(1,table.name());
            try(var r=ps.executeQuery()){
                while(r.next()){
                    var p=new Part(Kind.COLUMN);
                    p.name=r.getString(1);p.type=Objects.requireNonNullElse(r.getString(2),"");p.notNull=r.getBoolean(3);
                    p.defaultValue=Objects.requireNonNullElse(r.getString(4),"");
                    if(r.getInt(5)>0)primary.put(r.getInt(5),p.name);
                    int hidden=r.getInt(6);
                    if(hidden==1)continue;
                    if(hidden>=2){p.generated="GENERATED";p.locked="A generated column cannot change without rebuilding the table";}
                    parts.add(p);
                }
            }
        }
        String rebuild="SQLite cannot change this without rebuilding the table";
        if(!primary.isEmpty()){
            var p=new Part(Kind.KEY);
            p.primary=true;p.columns=join(List.copyOf(primary.values()));p.locked=rebuild;
            parts.add(p);
        }
        try(var ps=c.prepareStatement("""
                SELECT i.name,i.origin,(SELECT group_concat(x.name,char(1)) FROM pragma_index_info(i.name) x),s.sql,i."unique"
                FROM pragma_index_list(?) i LEFT JOIN sqlite_schema s ON s.name=i.name ORDER BY i.name
                """)){
            ps.setString(1,table.name());
            try(var r=ps.executeQuery()){
                while(r.next()){
                    String origin=r.getString(2);
                    var names=r.getString(3)==null?List.<String>of():List.of(r.getString(3).split("\u0001"));
                    if(origin.equals("u")){
                        var p=new Part(Kind.KEY);
                        p.columns=join(names);p.locked=rebuild;
                        parts.add(p);
                    }else if(origin.equals("c") && r.getString(4)!=null){
                        var p=new Part(Kind.INDEX);
                        p.name=r.getString(1);p.unique=r.getBoolean(5);
                        p.definition=Modify.body(r.getString(4));
                        parts.add(p);
                    }
                }
            }
        }
        try(var ps=c.prepareStatement("""
                SELECT id,group_concat("from",char(1)),"table",group_concat("to",char(1)),on_update,on_delete
                FROM (SELECT * FROM pragma_foreign_key_list(?) ORDER BY id,seq) GROUP BY id ORDER BY id
                """)){
            ps.setString(1,table.name());
            try(var r=ps.executeQuery()){
                while(r.next()){
                    var p=new Part(Kind.FOREIGN_KEY);
                    p.columns=join(List.of(r.getString(2).split("\u0001")));
                    p.target=quote(r.getString(3));
                    p.targetColumns=r.getString(4)==null?"":join(List.of(r.getString(4).split("\u0001")));
                    p.onUpdate=r.getString(5);p.onDelete=r.getString(6);p.locked=rebuild;
                    parts.add(p);
                }
            }
        }
        for(var check:SqliteObjects.checks(sql)){
            var p=new Part(Kind.CHECK);
            p.expression=checkCondition(check.description());p.locked=rebuild;
            parts.add(p);
        }
        parts.sort(Comparator.comparingInt(p->p.kind.ordinal()));
        return new TableDesign(false,table,"",parts);
    }

    /** Runs the plan in one transaction, after checking that the table is still as it was loaded. */
    void apply(Db db,List<String> plan)throws SQLException{
        if(plan.isEmpty())throw new SQLException("No changes");
        var c=db.connection;
        c.setAutoCommit(false);
        try(var statement=c.createStatement()){
            if(!creating && !signature().equals(load(db,table).signature()))
                throw new SQLException("The table changed since Modify Table opened. Open it again.");
            for(String sql:plan)statement.execute(sql);
            c.commit();
        }catch(SQLException | RuntimeException e){
            c.rollback();
            throw e;
        }finally{c.setAutoCommit(true);}
    }
}
