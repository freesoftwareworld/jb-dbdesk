package dev.dbdesk;

import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;
import static dev.dbdesk.TableDesign.literal;
import static dev.dbdesk.TableDesign.names;
import static dev.dbdesk.TableDesign.pgId;

/**
 * A new view, sequence, schema, role or other database object, as a Create dialog of the New menu edits it: its
 * fields and their values, and the SQL that creates it. Tables have their own design, {@link TableDesign}.
 */
final class ObjectDesign {
    enum Kind{
        MATERIALIZED_VIEW("Materialized View","materializedView","new_materialized_view"),
        VIEW("View","view","new_view"),
        OPERATOR("Operator","operator","==="),
        SEQUENCE("Sequence","sequence","new_sequence"),
        COLLATION("Collation","collation","new_collation"),
        SCHEMA("Schema","schema","new_schema"),
        LANGUAGE("Language","language","new_language"),
        DATABASE("Database","database","new_database"),
        ROLE("Role","role","new_role"),
        USER("User","user","new_user"),
        VIRTUAL_VIEW("Virtual View","virtualView","new_virtual_view");
        final String title,icon,initial;
        Kind(String title,String icon,String initial){this.title=title;this.icon=icon;this.initial=initial;}
        /** Whether SQLite has it: views, and the virtual views DB Desk keeps itself. */
        boolean sqlite(){return this==VIEW || this==VIRTUAL_VIEW;}
        /** Whether it belongs to a schema. */
        boolean inSchema(){return switch(this){case MATERIALIZED_VIEW,VIEW,OPERATOR,SEQUENCE,COLLATION,VIRTUAL_VIEW->true;default->false;};}
    }
    enum Type{TEXT,PASSWORD,NUMBER,CHECK,CHOICE,COMBO,SQL}
    record Field(String key,String label,Type type,List<String> options,String hint){
        Field(String key,String label,Type type){this(key,label,type,List.of(),"");}
    }
    static final List<String> PG_TYPES=List.of("integer","bigint","smallint","numeric","numeric(10, 2)","real",
        "double precision","boolean","text","varchar(255)","char(1)","date","time","timestamp","timestamptz","interval",
        "uuid","json","jsonb","bytea","serial","bigserial");
    static final String HIDDEN="xxxxxx";

    final Kind kind;
    final boolean postgres;
    final List<Field> fields=new ArrayList<>();
    private final Map<String,String> values=new HashMap<>();

    /**
     * A design with the usual defaults. {@code schemas} and {@code roles} are offered in the schema and owner fields;
     * {@code schema} is the schema chosen first.
     */
    ObjectDesign(Kind kind,boolean postgres,String schema,List<String> schemas,List<String> roles){
        if(!postgres && !kind.sqlite())throw new IllegalArgumentException("SQLite has no "+kind.title.toLowerCase(Locale.ROOT)+" objects");
        this.kind=kind;
        this.postgres=postgres;
        var owners=new ArrayList<String>();
        owners.add("");
        owners.addAll(roles);
        field("name",kind==Kind.OPERATOR?"Operator:":"Name:",Type.TEXT,List.of(),
            kind==Kind.OPERATOR?"Symbols such as === or <~>":"");
        set("name",kind.initial);
        if(postgres && kind.inSchema()){
            field("schema","Schema:",Type.COMBO,schemas,"");
            set("schema",schema==null?"":schema);
        }
        switch(kind){
            case VIEW,MATERIALIZED_VIEW,VIRTUAL_VIEW->{
                field("query","Query:",Type.SQL);
                if(kind==Kind.VIRTUAL_VIEW)break;
                if(kind==Kind.MATERIALIZED_VIEW){field("data","Fill with data now",Type.CHECK);set("data","true");}
                if(kind==Kind.VIEW && postgres){
                    field("checkOption","Check option:",Type.CHOICE,List.of("","LOCAL","CASCADED"),"Rejects rows the view would not show");
                    field("replace","Or replace",Type.CHECK);
                    field("barrier","Security barrier",Type.CHECK);
                }
            }
            case SEQUENCE->{
                field("type","Type:",Type.CHOICE,List.of("bigint","integer","smallint"),"");
                set("type","bigint");
                field("start","Start:",Type.NUMBER);
                field("increment","Increment:",Type.NUMBER);set("increment","1");
                field("min","Min value:",Type.NUMBER);
                field("max","Max value:",Type.NUMBER);
                field("cache","Cache:",Type.NUMBER);set("cache","1");
                field("cycle","Cycle",Type.CHECK);
                field("owner","Owned by:",Type.TEXT,List.of(),"A column, as table.column: the sequence is dropped with it");
            }
            case COLLATION->{
                field("from","Copy of:",Type.COMBO,List.of("","C","POSIX","ucs_basic","und-x-icu"),"An existing collation, or empty to define one");
                field("provider","Provider:",Type.CHOICE,List.of("libc","icu"),"");set("provider","libc");
                field("locale","Locale:",Type.TEXT,List.of(),"e.g. en_US.UTF-8, or und-u-ks-level2 with ICU");
                field("deterministic","Deterministic",Type.CHECK);set("deterministic","true");
            }
            case SCHEMA->field("owner","Owner:",Type.COMBO,owners,"");
            case LANGUAGE->{
                field("handler","Handler:",Type.TEXT,List.of(),"A function returning language_handler");
                field("inline","Inline handler:",Type.TEXT,List.of(),"Runs DO blocks; optional");
                field("validator","Validator:",Type.TEXT,List.of(),"Checks new functions; optional");
                field("trusted","Trusted",Type.CHECK);
                field("replace","Or replace",Type.CHECK);
            }
            case DATABASE->{
                field("owner","Owner:",Type.COMBO,owners,"");
                field("template","Template:",Type.COMBO,List.of("","template1","template0"),"");
                field("encoding","Encoding:",Type.COMBO,List.of("","UTF8","LATIN1","WIN1251","SQL_ASCII"),"");
                field("collate","Collation:",Type.TEXT,List.of(),"LC_COLLATE, e.g. en_US.UTF-8; a template0 copy may change it");
                field("ctype","Character type:",Type.TEXT,List.of(),"LC_CTYPE");
                field("limit","Connection limit:",Type.NUMBER);
            }
            case ROLE,USER->{
                field("password","Password:",Type.PASSWORD);
                field("until","Valid until:",Type.TEXT,List.of(),"e.g. 2027-01-01");
                field("limit","Connection limit:",Type.NUMBER);
                field("member","Member of:",Type.TEXT,List.of(),"Comma separated roles");
                field("login","Can log in",Type.CHECK);if(kind==Kind.USER)set("login","true");
                field("inherit","Inherit privileges",Type.CHECK);set("inherit","true");
                field("superuser","Superuser",Type.CHECK);
                field("createdb","Create databases",Type.CHECK);
                field("createrole","Create roles",Type.CHECK);
                field("replication","Replication",Type.CHECK);
                field("bypassrls","Bypass row-level security",Type.CHECK);
            }
            case OPERATOR->{
                field("function","Function:",Type.TEXT,List.of(),"Takes the operands, returns the result");
                field("left","Left operand:",Type.COMBO,with(PG_TYPES),"Empty for a prefix operator");
                field("right","Right operand:",Type.COMBO,PG_TYPES,"");
                field("commutator","Commutator:",Type.TEXT,List.of(),"The operator with the operands swapped");
                field("negator","Negator:",Type.TEXT,List.of(),"The operator with the opposite result");
                field("restrict","Restrict:",Type.CHOICE,List.of("","eqsel","neqsel","scalarltsel","scalarlesel","scalargtsel","scalargesel"),"");
                field("join","Join:",Type.CHOICE,List.of("","eqjoinsel","neqjoinsel","scalarltjoinsel","scalarlejoinsel","scalargtjoinsel","scalargejoinsel"),"");
                field("hashes","Hashes",Type.CHECK);
                field("merges","Merges",Type.CHECK);
            }
        }
        if(postgres && kind!=Kind.VIRTUAL_VIEW)field("comment","Comment:",Type.TEXT);
    }
    private static List<String> with(List<String> list){
        var result=new ArrayList<String>();result.add("");result.addAll(list);return result;
    }
    private void field(String key,String label,Type type){field(key,label,type,List.of(),"");}
    private void field(String key,String label,Type type,List<String> options,String hint){
        fields.add(new Field(key,label,type,options,hint));
    }

    String get(String key){return values.getOrDefault(key,"");}
    boolean on(String key){return get(key).equals("true");}
    void set(String key,String value){values.put(key,value==null?"":value);}
    String name(){return get("name").strip();}
    String schema(){return get("schema").strip();}

    // ---- SQL

    /** The statements to run. Throws IllegalArgumentException with a message the dialog shows. */
    List<String> plan(){return plan(false);}
    /** The statements as the dialog shows them and a console gets them: a password reads {@value #HIDDEN}. */
    List<String> preview(){return plan(true);}
    /** CREATE DATABASE cannot run inside a transaction. */
    boolean transactional(){return kind!=Kind.DATABASE;}
    /** How the status line names the new object. */
    String label(){
        String name=name();
        return kind.title.toLowerCase(Locale.ROOT)+" "+(postgres && kind.inSchema() && kind!=Kind.OPERATOR?schema()+"."+name:name);
    }

    private List<String> plan(boolean shown){
        String name=name();
        if(name.isEmpty())throw new IllegalArgumentException(kind==Kind.OPERATOR?"Enter the operator":"Enter the name");
        if(postgres && kind.inSchema() && schema().isEmpty())throw new IllegalArgumentException("Choose the schema");
        String ref=kind==Kind.OPERATOR?pgId(schema())+"."+operator(name):ref(name);
        var plan=new ArrayList<String>();
        switch(kind){
            case VIEW->{
                if(!postgres){plan.add("CREATE VIEW "+ref+" AS\n"+query());break;}
                String option=get("checkOption");
                plan.add("CREATE "+(on("replace")?"OR REPLACE ":"")+"VIEW "+ref+(on("barrier")?" WITH (security_barrier)":"")+
                    " AS\n"+query()+(option.isEmpty()?"":"\nWITH "+option+" CHECK OPTION"));
            }
            case MATERIALIZED_VIEW->plan.add("CREATE MATERIALIZED VIEW "+ref+" AS\n"+query()+(on("data")?"":"\nWITH NO DATA"));
            case VIRTUAL_VIEW->plan.add("SELECT * FROM (\n"+query()+"\n) AS "+(postgres?pgId(name):Db.quote(name)));
            case SEQUENCE->{
                var sql=new StringBuilder("CREATE SEQUENCE "+ref);
                if(!get("type").equals("bigint"))sql.append(" AS ").append(get("type"));
                String increment=number("increment","Increment");
                if(!increment.isEmpty() && !increment.equals("1"))sql.append(" INCREMENT BY ").append(increment);
                append(sql," MINVALUE ",number("min","Min value"));
                append(sql," MAXVALUE ",number("max","Max value"));
                append(sql," START WITH ",number("start","Start"));
                String cache=number("cache","Cache");
                if(!cache.isEmpty() && !cache.equals("1"))sql.append(" CACHE ").append(cache);
                if(on("cycle"))sql.append(" CYCLE");
                append(sql," OWNED BY ",plain("owner","Owned by"));
                plan.add(sql.toString());
            }
            case COLLATION->{
                String from=get("from").strip();
                if(!from.isEmpty())plan.add("CREATE COLLATION "+ref+" FROM "+(from.contains(".") || from.startsWith("\"")?plain("from","Copy of"):pgId(from)));
                else{
                    String locale=get("locale").strip();
                    if(locale.isEmpty())throw new IllegalArgumentException("Enter the locale, or choose a collation to copy");
                    var options=new ArrayList<String>();
                    if(get("provider").equals("icu"))options.add("provider = icu");
                    options.add("locale = "+literal(locale));
                    if(!on("deterministic"))options.add("deterministic = false");
                    plan.add("CREATE COLLATION "+ref+" ("+String.join(", ",options)+")");
                }
            }
            case SCHEMA->{
                String owner=get("owner").strip();
                plan.add("CREATE SCHEMA "+ref+(owner.isEmpty()?"":" AUTHORIZATION "+pgId(owner)));
            }
            case LANGUAGE->{
                String handler=plain("handler","Handler"),inline=plain("inline","Inline handler"),validator=plain("validator","Validator");
                if(handler.isEmpty() && !(inline.isEmpty() && validator.isEmpty()))
                    throw new IllegalArgumentException("Enter the handler: the inline handler and the validator go with it");
                var sql=new StringBuilder("CREATE "+(on("replace")?"OR REPLACE ":"")+(on("trusted")?"TRUSTED ":"")+"LANGUAGE "+ref);
                append(sql," HANDLER ",handler);
                append(sql," INLINE ",inline);
                append(sql," VALIDATOR ",validator);
                plan.add(sql.toString());
            }
            case DATABASE->{
                var sql=new StringBuilder("CREATE DATABASE "+ref);
                String owner=get("owner").strip(),template=get("template").strip();
                if(!owner.isEmpty())sql.append(" OWNER ").append(pgId(owner));
                if(!template.isEmpty())sql.append(" TEMPLATE ").append(pgId(template));
                for(var option:List.of(List.of("encoding","ENCODING"),List.of("collate","LC_COLLATE"),List.of("ctype","LC_CTYPE"))){
                    String value=get(option.get(0)).strip();
                    if(!value.isEmpty())sql.append(" ").append(option.get(1)).append(" ").append(literal(value));
                }
                append(sql," CONNECTION LIMIT ",number("limit","Connection limit"));
                plan.add(sql.toString());
            }
            case ROLE,USER->{
                var sql=new StringBuilder("CREATE "+(kind==Kind.USER?"USER ":"ROLE ")+ref);
                boolean login=on("login");
                if(login!=(kind==Kind.USER))sql.append(login?" LOGIN":" NOLOGIN");
                for(String flag:List.of("superuser","createdb","createrole"))if(on(flag))sql.append(" ").append(flag.toUpperCase(Locale.ROOT));
                if(!on("inherit"))sql.append(" NOINHERIT");
                for(String flag:List.of("replication","bypassrls"))if(on(flag))sql.append(" ").append(flag.toUpperCase(Locale.ROOT));
                append(sql," CONNECTION LIMIT ",number("limit","Connection limit"));
                String password=get("password");
                if(!password.isEmpty())sql.append(" PASSWORD ").append(literal(shown?HIDDEN:password));
                String until=get("until").strip();
                if(!until.isEmpty())sql.append(" VALID UNTIL ").append(literal(until));
                var member=names(get("member"));
                if(!member.isEmpty())sql.append(" IN ROLE ").append(member.stream().map(TableDesign::pgId).collect(Collectors.joining(", ")));
                plan.add(sql.toString());
            }
            case OPERATOR->{
                String function=plain("function","Function"),left=plain("left","Left operand"),right=plain("right","Right operand");
                if(function.isEmpty())throw new IllegalArgumentException("Enter the function");
                if(right.isEmpty())throw new IllegalArgumentException("Choose the type of the right operand");
                var options=new ArrayList<String>();
                options.add("FUNCTION = "+function);
                if(!left.isEmpty())options.add("LEFTARG = "+left);
                options.add("RIGHTARG = "+right);
                String commutator=get("commutator").strip(),negator=get("negator").strip();
                if(!commutator.isEmpty())options.add("COMMUTATOR = "+operator(commutator));
                if(!negator.isEmpty())options.add("NEGATOR = "+operator(negator));
                if(!get("restrict").isEmpty())options.add("RESTRICT = "+get("restrict"));
                if(!get("join").isEmpty())options.add("JOIN = "+get("join"));
                if(on("hashes"))options.add("HASHES");
                if(on("merges"))options.add("MERGES");
                plan.add("CREATE OPERATOR "+ref+" (\n    "+String.join(",\n    ",options)+"\n)");
                ref+=" ("+(left.isEmpty()?"NONE":left)+", "+right+")";
            }
        }
        String comment=get("comment");
        if(postgres && !comment.isBlank() && kind!=Kind.VIRTUAL_VIEW)
            plan.add("COMMENT ON "+(kind==Kind.USER?"ROLE":kind.title.toUpperCase(Locale.ROOT))+" "+ref+" IS "+literal(comment));
        return plan;
    }
    private String ref(String name){
        if(!postgres)return Db.quote(name);
        return kind.inSchema()?pgId(schema())+"."+pgId(name):pgId(name);
    }
    /** The query of a view, without the semicolon that may end it. */
    String query(){
        String query=get("query").strip();
        while(query.endsWith(";"))query=query.substring(0,query.length()-1).stripTrailing();
        if(query.isEmpty())throw new IllegalArgumentException("Enter the query");
        return query;
    }
    /** An operator's name: symbols only, as PostgreSQL allows them. */
    private static String operator(String name){
        if(!name.matches("[+\\-*/<>=~!@#%^&|`?]{1,63}") || name.contains("--") || name.contains("/*"))
            throw new IllegalArgumentException("An operator is made of + - * / < > = ~ ! @ # % ^ & | ` ? and has no -- or /*");
        return name;
    }
    private String number(String key,String label){
        String value=get(key).strip();
        if(!value.isEmpty() && !value.matches("-?\\d{1,19}"))throw new IllegalArgumentException(label+" must be a whole number");
        return value;
    }
    /** A field written into the SQL as it is: one name or type, so no semicolon. */
    private String plain(String key,String label){
        String value=get(key).strip();
        if(value.indexOf(';')>=0)throw new IllegalArgumentException(label+" cannot contain a semicolon");
        return value;
    }
    private static void append(StringBuilder sql,String keyword,String value){
        if(!value.isEmpty())sql.append(keyword).append(value);
    }

    // ---- Running

    /**
     * Runs the plan: in one transaction when it can, statement by statement otherwise. A virtual view's plan is its
     * query, read once without rows to check it.
     */
    void apply(Db db,List<String> plan)throws SQLException{
        if(plan.isEmpty())throw new SQLException("Nothing to create");
        var c=db.connection;
        if(kind==Kind.VIRTUAL_VIEW){
            try(var statement=c.createStatement()){
                statement.setMaxRows(1);
                statement.executeQuery("SELECT * FROM ("+plan.getFirst()+") AS checked LIMIT 0").close();
            }
            return;
        }
        if(!transactional()){
            try(var statement=c.createStatement()){for(String sql:plan)statement.execute(sql);}
            return;
        }
        c.setAutoCommit(false);
        try(var statement=c.createStatement()){
            for(String sql:plan)statement.execute(sql);
            c.commit();
        }catch(SQLException | RuntimeException e){
            c.rollback();
            throw e;
        }finally{c.setAutoCommit(true);}
    }
}
