package dev.dbdesk;

import java.io.IOException;
import java.nio.file.*;
import java.sql.SQLException;
import java.util.*;
import dev.dbdesk.ObjectDesign.Kind;
import static dev.dbdesk.Db.*;
import static dev.dbdesk.Integration.check;

/** The New menu: Create Table, the Create dialogs of other objects, virtual views and query files. */
public class Creation {
    static ObjectDesign design(Kind kind){
        return new ObjectDesign(kind,true,"shop",List.of("public","shop"),List.of("desk","owner"));
    }
    static void expect(ObjectDesign d,String... sql){
        var plan=d.plan();
        check(plan.equals(List.of(sql)),d.kind+" plan:\n"+String.join("\n;\n",plan));
    }
    static void error(ObjectDesign d,String text){
        try{d.plan();}
        catch(IllegalArgumentException e){check(e.getMessage().contains(text),"expected \""+text+"\", got \""+e.getMessage()+"\"");return;}
        throw new AssertionError("no error \""+text+"\" for "+d.kind);
    }
    static void error(TableDesign d,String text){
        try{d.plan();}
        catch(IllegalArgumentException e){check(e.getMessage().contains(text),"expected \""+text+"\", got \""+e.getMessage()+"\"");return;}
        throw new AssertionError("no error \""+text+"\"");
    }

    @org.junit.Test public void objectPlans(){
        var view=design(Kind.VIEW);
        error(view,"Enter the query");
        view.set("query","SELECT id FROM shop.orders;\n");
        expect(view,"CREATE VIEW shop.new_view AS\nSELECT id FROM shop.orders");
        view.set("name","Order View");view.set("replace","true");view.set("barrier","true");
        view.set("checkOption","LOCAL");view.set("comment","Ann's view");
        expect(view,"CREATE OR REPLACE VIEW shop.\"Order View\" WITH (security_barrier) AS\nSELECT id FROM shop.orders\nWITH LOCAL CHECK OPTION",
            "COMMENT ON VIEW shop.\"Order View\" IS 'Ann''s view'");
        check(view.label().equals("view shop.Order View"),"label: "+view.label());
        view.set("schema","");
        error(view,"Choose the schema");

        var materialized=design(Kind.MATERIALIZED_VIEW);
        materialized.set("query","SELECT 1");
        expect(materialized,"CREATE MATERIALIZED VIEW shop.new_materialized_view AS\nSELECT 1");
        materialized.set("data","false");
        expect(materialized,"CREATE MATERIALIZED VIEW shop.new_materialized_view AS\nSELECT 1\nWITH NO DATA");

        var sequence=design(Kind.SEQUENCE);
        expect(sequence,"CREATE SEQUENCE shop.new_sequence");
        for(var entry:Map.of("type","integer","increment","5","min","1","max","1000","start","10","cache","20",
                "cycle","true","owner","shop.orders.id").entrySet())sequence.set(entry.getKey(),entry.getValue());
        expect(sequence,"CREATE SEQUENCE shop.new_sequence AS integer INCREMENT BY 5 MINVALUE 1 MAXVALUE 1000 START WITH 10 CACHE 20 CYCLE OWNED BY shop.orders.id");
        sequence.set("start","ten");
        error(sequence,"Start must be a whole number");
        sequence.set("start","1");sequence.set("owner","x; DROP TABLE y");
        error(sequence,"cannot contain a semicolon");

        var collation=design(Kind.COLLATION);
        error(collation,"Enter the locale");
        collation.set("provider","icu");collation.set("locale","und-u-ks-level2");collation.set("deterministic","false");
        expect(collation,"CREATE COLLATION shop.new_collation (provider = icu, locale = 'und-u-ks-level2', deterministic = false)");
        collation.set("from","C");
        expect(collation,"CREATE COLLATION shop.new_collation FROM \"C\"");
        collation.set("from","pg_catalog.\"POSIX\"");
        expect(collation,"CREATE COLLATION shop.new_collation FROM pg_catalog.\"POSIX\"");

        var schema=design(Kind.SCHEMA);
        check(schema.fields.stream().noneMatch(f->f.key().equals("schema")),"a schema is in no schema");
        schema.set("name","Sales");schema.set("owner","owner");schema.set("comment","x");
        expect(schema,"CREATE SCHEMA \"Sales\" AUTHORIZATION owner","COMMENT ON SCHEMA \"Sales\" IS 'x'");

        var language=design(Kind.LANGUAGE);
        expect(language,"CREATE LANGUAGE new_language");
        language.set("validator","v");
        error(language,"Enter the handler");
        language.set("handler","h");language.set("inline","i");language.set("trusted","true");language.set("replace","true");
        expect(language,"CREATE OR REPLACE TRUSTED LANGUAGE new_language HANDLER h INLINE i VALIDATOR v");

        var database=design(Kind.DATABASE);
        check(!database.transactional() && design(Kind.ROLE).transactional(),"CREATE DATABASE runs outside a transaction");
        for(var entry:Map.of("owner","owner","template","template0","encoding","UTF8","collate","C","ctype","C","limit","5").entrySet())
            database.set(entry.getKey(),entry.getValue());
        expect(database,"CREATE DATABASE new_database OWNER owner TEMPLATE template0 ENCODING 'UTF8' LC_COLLATE 'C' LC_CTYPE 'C' CONNECTION LIMIT 5");

        var role=design(Kind.ROLE);
        expect(role,"CREATE ROLE new_role");
        for(var entry:Map.of("login","true","createdb","true","inherit","false","password","s3cr'et","until","2027-01-01",
                "member","desk, \"Read Only\"","limit","3","comment","c").entrySet())role.set(entry.getKey(),entry.getValue());
        expect(role,"CREATE ROLE new_role LOGIN CREATEDB NOINHERIT CONNECTION LIMIT 3 PASSWORD 's3cr''et' VALID UNTIL '2027-01-01' IN ROLE desk, \"Read Only\"",
            "COMMENT ON ROLE new_role IS 'c'");
        check(role.preview().getFirst().contains("PASSWORD 'xxxxxx'") && !String.join("",role.preview()).contains("s3cr"),
            "the preview hides the password: "+role.preview());

        var user=design(Kind.USER);
        expect(user,"CREATE USER new_user");
        user.set("login","false");user.set("comment","u");
        expect(user,"CREATE USER new_user NOLOGIN","COMMENT ON ROLE new_user IS 'u'");

        var operator=design(Kind.OPERATOR);
        error(operator,"Enter the function");
        for(var entry:Map.of("function","texteq","left","text","right","text","commutator","===","negator","!==",
                "restrict","eqsel","join","eqjoinsel","hashes","true","comment","same text").entrySet())operator.set(entry.getKey(),entry.getValue());
        expect(operator,"CREATE OPERATOR shop.=== (\n    FUNCTION = texteq,\n    LEFTARG = text,\n    RIGHTARG = text,\n    COMMUTATOR = ===,\n"+
            "    NEGATOR = !==,\n    RESTRICT = eqsel,\n    JOIN = eqjoinsel,\n    HASHES\n)","COMMENT ON OPERATOR shop.=== (text, text) IS 'same text'");
        operator.set("left","");
        check(operator.plan().getLast().equals("COMMENT ON OPERATOR shop.=== (NONE, text) IS 'same text'"),"prefix operator comment");
        operator.set("name","a=b");
        error(operator,"An operator is made of");
        operator.set("name","=--");
        error(operator,"An operator is made of");

        var sqliteView=new ObjectDesign(Kind.VIEW,false,"",List.of(),List.of());
        check(sqliteView.fields.stream().map(ObjectDesign.Field::key).toList().equals(List.of("name","query")),"SQLite view fields");
        sqliteView.set("query","SELECT 1");
        expect(sqliteView,"CREATE VIEW \"new_view\" AS\nSELECT 1");
        try{new ObjectDesign(Kind.SEQUENCE,false,"",List.of(),List.of());throw new AssertionError("a SQLite sequence");}
        catch(IllegalArgumentException expected){}

        var virtual=new ObjectDesign(Kind.VIRTUAL_VIEW,true,"shop",List.of(),List.of());
        virtual.set("query","SELECT 2 AS two;");
        expect(virtual,"SELECT * FROM (\nSELECT 2 AS two\n) AS new_virtual_view");
        check(virtual.query().equals("SELECT 2 AS two"),"a virtual view keeps its query without the semicolon");
    }

    @org.junit.Test public void createTablePlan(){
        var d=TableDesign.create(true,"shop");
        d.name="Orders";
        check(d.changed() && d.plan().equals(List.of("CREATE TABLE shop.\"Orders\" (\n    id integer NOT NULL,\n    PRIMARY KEY (id)\n)")),"start: "+d.plan());
        d.name="orders";
        var title=d.add(TableDesign.Kind.COLUMN);
        title.name="title";title.defaultValue="'-'";title.comment="Shown name";
        var key=d.add(TableDesign.Kind.KEY);
        key.columns="title";
        check(!key.primary && key.name.equals("orders_key"),"a second key is unique: "+key.name);
        d.add(TableDesign.Kind.CHECK).expression="length(title) > 0";
        var fk=d.add(TableDesign.Kind.FOREIGN_KEY);
        fk.columns="id";fk.target="shop.customers";fk.onDelete="CASCADE";
        d.add(TableDesign.Kind.INDEX).definition="(title DESC)";
        d.comment="All orders";
        check(d.plan().equals(List.of(
            "CREATE TABLE shop.orders (\n    id integer NOT NULL,\n    title text DEFAULT '-',\n    PRIMARY KEY (id),\n"+
                "    CONSTRAINT orders_key UNIQUE (title),\n    CONSTRAINT orders_check CHECK (length(title) > 0),\n"+
                "    CONSTRAINT orders_fk FOREIGN KEY (id) REFERENCES shop.customers ON DELETE CASCADE\n)",
            "CREATE INDEX orders_idx ON shop.orders (title DESC)",
            "COMMENT ON TABLE shop.orders IS 'All orders'",
            "COMMENT ON COLUMN shop.orders.title IS 'Shown name'")),"full table:\n"+String.join("\n;\n",d.plan()));
        fk.columns="missing";
        error(d,"No column missing for foreign key orders_fk");
        fk.columns="id";
        d.schema=" ";
        error(d,"Choose the schema");
        d.schema="shop";
        for(var p:List.copyOf(d.parts))if(p.kind==TableDesign.Kind.COLUMN)d.remove(p);
        error(d,"Add a column");

        var lite=TableDesign.create(false,"ignored");
        check(lite.ref().equals("\"new_table\"") && lite.plan().getFirst().equals("CREATE TABLE \"new_table\" (\n    \"id\" INTEGER NOT NULL,\n    PRIMARY KEY (\"id\")\n)"),
            "SQLite start: "+lite.plan());
        var check=lite.add(TableDesign.Kind.CHECK);
        lite.remove(check);
        check(lite.parts(TableDesign.Kind.CHECK).isEmpty(),"a new SQLite table drops what it added");
    }

    @org.junit.Test public void createOnSqlite()throws Exception{
        Path path=Files.createTempFile("db-desk-create",".sqlite");
        try(Db db=Db.open(new Source.Login(Source.sqlite(path),""))){
            var customers=TableDesign.create(false,"");
            customers.name="customers";
            var name=customers.add(TableDesign.Kind.COLUMN);
            name.name="name";name.notNull=true;
            customers.apply(db,customers.plan());

            var orders=TableDesign.create(false,"");
            orders.name="orders";
            var customer=orders.add(TableDesign.Kind.COLUMN);
            customer.name="customer_id";customer.type="INTEGER";
            var fk=orders.add(TableDesign.Kind.FOREIGN_KEY);
            fk.columns="customer_id";fk.target="\"customers\"";fk.targetColumns="id";fk.onDelete="CASCADE";
            orders.add(TableDesign.Kind.KEY).columns="customer_id";
            orders.add(TableDesign.Kind.CHECK).expression="customer_id > 0";
            orders.add(TableDesign.Kind.INDEX).definition="(customer_id DESC)";
            var plan=orders.plan();
            check(plan.getFirst().equals("CREATE TABLE \"orders\" (\n    \"id\" INTEGER NOT NULL,\n    \"customer_id\" INTEGER,\n"+
                "    PRIMARY KEY (\"id\"),\n    CONSTRAINT \"orders_key\" UNIQUE (\"customer_id\"),\n    CONSTRAINT \"orders_check\" CHECK (customer_id > 0),\n"+
                "    CONSTRAINT \"orders_fk\" FOREIGN KEY (\"customer_id\") REFERENCES \"customers\" (\"id\") ON DELETE CASCADE\n)"),"SQLite table: "+plan.getFirst());
            orders.apply(db,plan);

            var loaded=TableDesign.load(db,new Table("","orders",false));
            check(loaded.parts(TableDesign.Kind.COLUMN).size()==2 && loaded.parts(TableDesign.Kind.KEY).size()==2 &&
                loaded.parts(TableDesign.Kind.FOREIGN_KEY).size()==1 && loaded.parts(TableDesign.Kind.INDEX).size()==1 &&
                loaded.parts(TableDesign.Kind.CHECK).size()==1 && loaded.plan().isEmpty(),"the new table loads back as designed");
            db.query("INSERT INTO customers(id,name) VALUES (1,'Ann')",null,1);
            db.query("INSERT INTO orders(id,customer_id) VALUES (1,1)",null,1);
            expectSql(()->db.query("INSERT INTO orders(id,customer_id) VALUES (2,7)",null,1),"FOREIGN KEY");
            expectSql(()->db.query("INSERT INTO orders(id,customer_id) VALUES (3,-1)",null,1),"CHECK");

            // A failing statement leaves nothing of the new table behind.
            var broken=TableDesign.create(false,"");
            broken.name="broken";
            broken.add(TableDesign.Kind.INDEX).definition="(no_such_column)";
            expectSql(()->{broken.apply(db,broken.plan());return null;},"no_such_column");
            check(db.catalog().tables().keySet().stream().noneMatch(t->t.name().equals("broken")),"rolled back");

            var view=new ObjectDesign(Kind.VIEW,false,"",List.of(),List.of());
            view.set("name","order_names");
            view.set("query","SELECT o.id, c.name FROM orders o JOIN customers c ON c.id = o.customer_id;");
            view.apply(db,view.plan());
            check(db.catalog().tables().containsKey(new Table("","order_names",true)),"SQLite view created");

            var virtual=new ObjectDesign(Kind.VIRTUAL_VIEW,false,"",List.of(),List.of());
            virtual.set("query","SELECT * FROM nowhere");
            expectSql(()->{virtual.apply(db,virtual.plan());return null;},"nowhere");
            virtual.set("query","SELECT name FROM customers");
            virtual.apply(db,virtual.plan());
        }finally{Files.deleteIfExists(path);}
    }
    interface Sql{Object run()throws SQLException;}
    static void expectSql(Sql sql,String text){
        try{sql.run();}
        catch(SQLException e){check(e.getMessage().contains(text),"expected \""+text+"\", got \""+e.getMessage()+"\"");return;}
        throw new AssertionError("no error \""+text+"\"");
    }

    @org.junit.Test public void virtualViews()throws Exception{
        Path idea=Files.createTempDirectory("db-desk-idea");
        Path path=Files.createTempFile("db-desk-virtual",".sqlite");
        try(Db db=Db.open(new Source.Login(Source.sqlite(path),""))){
            db.query("CREATE TABLE goods(id INTEGER PRIMARY KEY, title TEXT, price REAL)",null,1);
            db.query("INSERT INTO goods(title,price) VALUES ('pen',2),('book',12),('cup',4),('lamp',30)",null,1);
            var lite=Source.sqlite(path);
            var pg=new Source("Reporting",true,"db.example",5433,"sales","reader","prefer");
            check(VirtualViews.key(pg).equals("postgresql://db.example:5433/sales") && VirtualViews.key(lite).startsWith("sqlite:/"),"keys");

            var views=new VirtualViews(idea);
            var cheap=new VirtualViews.View(VirtualViews.key(lite),"","cheap","SELECT * FROM goods WHERE price < 10");
            views.save(null,cheap);
            views.save(null,new VirtualViews.View(VirtualViews.key(pg),"public","cheap","SELECT 1"));
            check(Files.readString(idea.resolve(VirtualViews.NAME)).contains("\"query\": \"SELECT * FROM goods WHERE price < 10\""),"readable file");

            var again=new VirtualViews(idea);
            check(again.of(lite).equals(List.of(cheap)) && again.of(pg).size()==1,"read back, by database");
            var table=cheap.table();
            check(table.virtual() && table.view() && again.find(lite,table).equals(cheap) && again.find(lite,new Table("","cheap",true))==null,"found by its node");
            try{again.save(null,new VirtualViews.View(VirtualViews.key(lite),"","cheap","SELECT 1"));throw new AssertionError("duplicate");}
            catch(IOException e){check(e.getMessage().contains("already exists"),e.getMessage());}

            // Browsing, filters, sorting and paging read the query as a view.
            var slice=db.tablePage(table,List.of(),"price > 1","price DESC",0,1);
            check(slice.page().rows().size()==1 && slice.page().more() && slice.page().rows().getFirst()[1].equals("cup"),"a virtual view browses");
            check(db.query("SELECT count(*) FROM "+table.sql(),null,1).rows().getFirst()[0].equals(2),"counts");
            check(db.ddl(table).endsWith("SELECT * FROM goods WHERE price < 10;"),"its DDL is its query");

            var renamed=new VirtualViews.View(cheap.database(),"","cheaper",cheap.query());
            again.save(cheap,renamed);
            check(new VirtualViews(idea).of(lite).equals(List.of(renamed)),"renamed in place");
            again.remove(renamed);
            again.remove(again.of(pg).getFirst());
            check(!Files.exists(idea.resolve(VirtualViews.NAME)),"the last view takes the file with it");

            Files.writeString(idea.resolve(VirtualViews.NAME),"{ not json");
            var broken=new VirtualViews(idea);
            check(broken.of(lite).isEmpty(),"a broken file shows nothing");
            try{broken.save(null,cheap);throw new AssertionError("saved over a broken file");}
            catch(IOException e){check(e.getMessage().contains("cannot be read"),e.getMessage());}
            check(Files.readString(idea.resolve(VirtualViews.NAME)).equals("{ not json"),"a broken file is left as it is");

            var memory=new VirtualViews(null);
            memory.save(null,cheap);
            check(memory.of(lite).size()==1,"without a project folder, views stay in memory");
        }finally{
            Files.deleteIfExists(path);
            try(var files=Files.list(idea)){for(var f:files.toList())Files.delete(f);}
            Files.delete(idea);
        }
    }

    @org.junit.Test public void sessionKeepsQueryFiles(){
        var lite=new Source("local",false,"",0,"/tmp/local.sqlite","","");
        var virtual=new Table("","cheap",true,"SELECT 1");
        var session=new DeskSession(List.of(lite),List.of(
            new DeskSession.Tab(lite,"/tmp/local.sqlite",null,"",true,"/work/queries/report.sql"),
            new DeskSession.Tab(lite,"/tmp/local.sqlite",virtual,"",false)));
        var read=DeskSession.read(session.json());
        check(read.tabs().getFirst().file().equals("/work/queries/report.sql") && read.tabs().get(1).file()==null,"query file kept");
        check(read.tabs().get(1).table().equals(virtual),"a virtual view tab keeps its query");
        var old=DeskSession.read("{\"connected\":[],\"tabs\":[{\"instance\":{\"name\":\"local\",\"postgres\":false,\"host\":\"\",\"port\":0,"+
            "\"database\":\"/tmp/local.sqlite\",\"user\":\"\",\"ssl\":\"\"},\"database\":\"/tmp/local.sqlite\",\"table\":{\"schema\":\"\",\"name\":\"t\",\"view\":false},"+
            "\"sql\":\"\",\"selected\":true}]}");
        check(old.tabs().getFirst().file()==null && old.tabs().getFirst().table().equals(new Table("","t",false)),"a session without query files still reads");
    }

    /** Every Create dialog's SQL against a real server, in databases and roles of its own. */
    @org.junit.Test public void postgresCreate()throws Exception{
        String port=System.getenv("DESK_TEST_PORT");
        org.junit.Assume.assumeNotNull(port);
        var server=new Source("postgres",true,"127.0.0.1",Integer.parseInt(port),"postgres","desk","disable");
        String password=System.getenv("DESK_TEST_PASS");
        Runnable cleanup=()->{
            try(Db admin=new Db(server.url(),server.user(),password)){
                for(String sql:List.of("DROP DATABASE IF EXISTS desk_create WITH (FORCE)","DROP DATABASE IF EXISTS desk_made WITH (FORCE)",
                        "DROP ROLE IF EXISTS desk_made_role","DROP ROLE IF EXISTS desk_made_user"))admin.query(sql,null,1);
            }catch(Exception e){throw new RuntimeException(e);}
        };
        cleanup.run();
        try{
            try(Db admin=new Db(server.url(),server.user(),password)){admin.query("CREATE DATABASE desk_create",null,1);}
            Source source=server.withDatabase("desk_create");
            try(Db db=new Db(source.url(),source.user(),password)){
                var roles=db.roles();
                check(roles.contains("desk") && roles.stream().noneMatch(r->r.startsWith("pg_")),"roles: "+roles);
                var schema=new ObjectDesign(Kind.SCHEMA,true,"",List.of(),roles);
                schema.set("name","shop");schema.set("owner","desk");schema.set("comment","The shop");
                schema.apply(db,schema.plan());
                check(value(db,"SELECT obj_description('shop'::regnamespace,'pg_namespace')").equals("The shop"),"schema");

                var customers=TableDesign.create(true,"shop");
                customers.name="customers";
                customers.add(TableDesign.Kind.COLUMN).name="name";
                customers.apply(db,customers.plan());
                var orders=TableDesign.create(true,"shop");
                orders.name="orders";
                var customer=orders.add(TableDesign.Kind.COLUMN);
                customer.name="customer_id";customer.type="integer";customer.comment="Who ordered";
                var total=orders.add(TableDesign.Kind.COLUMN);
                total.name="total";total.type="numeric(10, 2)";total.defaultValue="0";total.notNull=true;
                var fk=orders.add(TableDesign.Kind.FOREIGN_KEY);
                fk.columns="customer_id";fk.target="shop.customers";fk.targetColumns="id";fk.onDelete="SET NULL";
                orders.add(TableDesign.Kind.KEY).columns="customer_id, total";
                orders.add(TableDesign.Kind.CHECK).expression="total >= 0";
                orders.add(TableDesign.Kind.INDEX).definition="(total DESC) WHERE total > 0";
                orders.comment="All orders";
                orders.apply(db,orders.plan());
                var loaded=TableDesign.load(db,new Table("shop","orders",false));
                check(loaded.plan().isEmpty() && loaded.comment.equals("All orders") && loaded.parts.size()==orders.parts.size(),
                    "the new table loads back as designed: "+loaded.parts.size());
                check(part(loaded,TableDesign.Kind.COLUMN,"customer_id").comment.equals("Who ordered") &&
                    part(loaded,TableDesign.Kind.FOREIGN_KEY,"orders_fk").onDelete.equals("SET NULL"),"comment and foreign key");

                var broken=TableDesign.create(true,"shop");
                broken.name="broken";
                broken.add(TableDesign.Kind.INDEX).definition="(no_such_column)";
                Creation.expectSql(()->{broken.apply(db,broken.plan());return null;},"no_such_column");
                check(value(db,"SELECT to_regclass('shop.broken')::text")==null,"a failed Create Table leaves nothing");

                var view=new ObjectDesign(Kind.VIEW,true,"shop",List.of("shop"),roles);
                view.set("name","big_orders");view.set("query","SELECT * FROM shop.orders WHERE total > 100");
                view.set("checkOption","CASCADED");view.set("barrier","true");view.set("comment","Over 100");
                view.apply(db,view.plan());
                check(value(db,"SELECT obj_description('shop.big_orders'::regclass,'pg_class')").equals("Over 100"),"view");
                Creation.expectSql(()->db.query("INSERT INTO shop.big_orders(id,total) VALUES (1,5)",null,1),"check option");

                var materialized=new ObjectDesign(Kind.MATERIALIZED_VIEW,true,"shop",List.of(),roles);
                materialized.set("query","SELECT count(*) FROM shop.orders");materialized.set("data","false");
                materialized.apply(db,materialized.plan());
                check(value(db,"SELECT ispopulated::text FROM pg_matviews WHERE matviewname='new_materialized_view'").equals("false"),"materialized view");

                var sequence=new ObjectDesign(Kind.SEQUENCE,true,"shop",List.of(),roles);
                for(var entry:Map.of("name","order_numbers","type","integer","start","100","increment","10","cycle","true",
                        "min","100","max","1000","owner","shop.orders.customer_id").entrySet())sequence.set(entry.getKey(),entry.getValue());
                sequence.apply(db,sequence.plan());
                check(value(db,"SELECT nextval('shop.order_numbers')::text").equals("100") && value(db,"SELECT nextval('shop.order_numbers')::text").equals("110"),"sequence");

                var copy=new ObjectDesign(Kind.COLLATION,true,"shop",List.of(),roles);
                copy.set("name","plain");copy.set("from","C");
                copy.apply(db,copy.plan());
                var collation=new ObjectDesign(Kind.COLLATION,true,"shop",List.of(),roles);
                collation.set("locale","C");collation.set("comment","libc C");
                collation.apply(db,collation.plan());
                check(value(db,"SELECT count(*)::text FROM pg_collation WHERE collnamespace='shop'::regnamespace").equals("2"),"collations");

                var language=new ObjectDesign(Kind.LANGUAGE,true,"",List.of(),roles);
                language.set("name","plpgsql_copy");language.set("trusted","true");
                language.set("handler","plpgsql_call_handler");language.set("inline","plpgsql_inline_handler");language.set("validator","plpgsql_validator");
                language.apply(db,language.plan());
                db.query("CREATE FUNCTION shop.twice(x integer) RETURNS integer LANGUAGE plpgsql_copy AS 'BEGIN RETURN x * 2; END'",null,1);
                check(value(db,"SELECT shop.twice(21)::text").equals("42"),"language runs functions");

                var operator=new ObjectDesign(Kind.OPERATOR,true,"shop",List.of(),roles);
                for(var entry:Map.of("function","texteq","left","text","right","text","commutator","===","negator","!==",
                        "restrict","eqsel","join","eqjoinsel","comment","same text").entrySet())operator.set(entry.getKey(),entry.getValue());
                operator.apply(db,operator.plan());
                check(value(db,"SELECT ('a' OPERATOR(shop.===) 'a')::text").equals("true"),"operator");

                var role=new ObjectDesign(Kind.ROLE,true,"",List.of(),roles);
                for(var entry:Map.of("name","desk_made_role","login","true","password","made pass","createdb","true","limit","4",
                        "member","pg_read_all_data","comment","Made by a test").entrySet())role.set(entry.getKey(),entry.getValue());
                role.apply(db,role.plan());
                var user=new ObjectDesign(Kind.USER,true,"",List.of(),roles);
                user.set("name","desk_made_user");user.set("login","false");
                user.apply(db,user.plan());
                check(value(db,"SELECT rolcanlogin::text||rolcreatedb::text||rolconnlimit FROM pg_roles WHERE rolname='desk_made_role'").equals("truetrue4") &&
                    value(db,"SELECT rolcanlogin::text FROM pg_roles WHERE rolname='desk_made_user'").equals("false"),"roles");
                try(Db made=new Db(source.url(),"desk_made_role","made pass")){
                    check(value(made,"SELECT count(*)::text FROM shop.orders").equals("0"),"the new role logs in and reads through pg_read_all_data");
                }

                var database=new ObjectDesign(Kind.DATABASE,true,"",List.of(),roles);
                for(var entry:Map.of("name","desk_made","owner","desk_made_role","template","template0","encoding","UTF8",
                        "collate","C","ctype","C","limit","5","comment","Made database").entrySet())database.set(entry.getKey(),entry.getValue());
                database.apply(db,database.plan());
                check(value(db,"SELECT pg_get_userbyid(datdba)||' '||datcollate||' '||datconnlimit FROM pg_database WHERE datname='desk_made'")
                    .equals("desk_made_role C 5"),"database");
                check(value(db,"SELECT shobj_description(oid,'pg_database') FROM pg_database WHERE datname='desk_made'").equals("Made database"),"database comment");

                var again=new ObjectDesign(Kind.SCHEMA,true,"",List.of(),roles);
                again.set("name","shop");
                Creation.expectSql(()->{again.apply(db,again.plan());return null;},"already exists");

                var virtual=new ObjectDesign(Kind.VIRTUAL_VIEW,true,"shop",List.of(),roles);
                virtual.set("query","SELECT id, total FROM shop.orders");
                virtual.apply(db,virtual.plan());
                var catalog=db.catalog();
                check(catalog.tables().containsKey(new Table("shop","big_orders",true)) && catalog.tables().containsKey(new Table("shop","new_materialized_view",true)),
                    "views in the catalog");
            }
        }finally{cleanup.run();}
    }
    static TableDesign.Part part(TableDesign d,TableDesign.Kind kind,String name){return Integration.part(d,kind,name);}
    static String value(Db db,String sql)throws SQLException{
        var row=db.query(sql,null,1).rows();
        return row.isEmpty() || row.getFirst()[0]==null?null:row.getFirst()[0].toString();
    }
}
