package dev.dbdesk;

import java.nio.file.*;
import java.util.*;
import java.sql.SQLException;
import javax.swing.*;
import java.awt.event.MouseEvent;
import static dev.dbdesk.Db.*;

public class Integration {
    @org.junit.Test public void sourceScopes() throws Exception {
        var db=Files.createTempFile("db-desk-scope",".sqlite");
        try{
            var file=Source.sqlite(db);
            var pg=new Source("Reporting",true,"localhost",5432,"postgres","reader","prefer");
            String[] settings={"[]","[]","[]"};
            var app=new SourceProfiles.Shared(settings[0],value->settings[0]=value);
            var first=new SourceProfiles(settings[1],value->settings[1]=value,app);
            var other=new SourceProfiles(settings[2],value->settings[2]=value,app);
            var updates=new ArrayList<Set<Source>>();
            app.listeners.add(()->updates.add(other.all()));
            first.replace(null,file,false);
            check(other.all().isEmpty() && updates.isEmpty(),"private by default");
            first.replace(file,file,true);
            check(other.global(file) && settings[1].equals("[]") && updates.getLast().contains(file),"make global");
            other.replace(null,pg,true);
            check(first.all().size()==2,"other project's addition");
            var restored=new SourceProfiles(settings[1],value->{},new SourceProfiles.Shared(settings[0],value->{}));
            check(restored.global(file) && restored.global(pg),"global profiles survive restart");
            first.replace(file,file,false);
            check(!other.all().contains(file) && !first.global(file) && first.all().contains(file),"move to project");
            first.replace(file,null,false);
            check(!first.all().contains(file) && Files.exists(db),"remove profile keeps SQLite file");
            other.replace(pg,null,false);
            check(first.all().isEmpty() && settings[0].equals("[]"),"remove global across projects");
        }finally{Files.deleteIfExists(db);}
    }
    @org.junit.Test public void postgresUrl(){
        var uri=PostgresUrl.parse("jdbc:postgresql://test%40app:a%40b%3Ac%23d+e@127.0.0.1:5544/sales%20db?sslmode=require&currentSchema=public&connectTimeout=12");
        check(uri.host().equals("127.0.0.1") && uri.port()==5544 && uri.database().equals("sales db"),"URL endpoint");
        check(uri.user().equals("test@app") && uri.password().equals("a@b:c#d+e"),"URL credentials");
        check(uri.sslMode().equals("require") && uri.schema().equals("public") && uri.timeout()==12,"URL options");
        var query=PostgresUrl.parse("postgresql://localhost/postgres?user=alice&password=test%26pass&ssl=true");
        check(query.port()==5432 && query.user().equals("alice") && query.password().equals("test&pass")
            && query.sslMode().equals("verify-full"),"query credentials");
        var plain=PostgresUrl.parse("jdbc:postgresql://localhost/db");
        check(plain.user()==null && plain.password()==null && plain.sslMode()==null,"preserve separate fields");
        for(String url:List.of("jdbc:postgresql://test:secret%ZZ@localhost/db","postgres://user:secret@localhost/db?sslmode=bad")){
            try{PostgresUrl.parse(url);throw new AssertionError("invalid URL accepted");}
            catch(IllegalArgumentException ex){check(!ex.toString().contains("secret"),"redacted URL errors");}
        }
    }
    @org.junit.Test public void explorerRowHit() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var root=new javax.swing.tree.DefaultMutableTreeNode("Tables");
            root.add(new javax.swing.tree.DefaultMutableTreeNode("actor"));
            root.add(new javax.swing.tree.DefaultMutableTreeNode("customers"));
            var tree=new JTree(root);
            tree.setSize(350,300);
            tree.setSelectionRow(1);
            var path=tree.getPathForRow(2);
            var row=tree.getRowBounds(2);
            int y=row.y+row.height/2;
            check(path.equals(TreeRowHit.at(tree,row.x+3,y)),"table icon");
            check(path.equals(TreeRowHit.at(tree,320,y)),"trailing row space with another selection");
            check(TreeRowHit.at(tree,row.x-1,y)==null,"disclosure area");
            check(TreeRowHit.at(tree,320,row.y+row.height)==null,"below last row");
        });
    }
    static void check(boolean value,String label) {
        if(!value) throw new AssertionError(label);
    }
    @org.junit.Test public void sqlite() throws Exception {
        Path path=Files.createTempFile("db desk #", ".sqlite");
        try { test(new Source("local",false,"",0,path.toString(),"",""),""); }
        finally { Files.deleteIfExists(path); }
    }
    @org.junit.Test public void sqliteExplorer() throws Exception {
        Path demo=Files.createTempFile("db-desk-objects",".sqlite");
        try(var in=Integration.class.getResourceAsStream("/demo/quickstart.sqlite")){
            Files.copy(in,demo,StandardCopyOption.REPLACE_EXISTING);
            try(Db db=Db.open(new Source.Login(Source.sqlite(demo),""))){
                Catalog c=db.catalog();
                check(c.tables().get(SqliteObjects.MASTER).size()==5,"SQLite system catalog");
                check(!c.extra().server.get("Collations").isEmpty(),"server metadata");
                Table customers=new Table("","customers",false), orders=new Table("","orders",false);
                check(c.extra().unique.get(customers).getFirst().description().equals("(email)"),"unique constraint");
                check(c.extra().references.get(orders).contains("customer_id"),"foreign key column");
                check(c.extra().indexed.get(orders).contains("customer_id"),"indexed foreign key");
                check(c.extra().indexed.get(new Table("","actor",false)).equals(Set.of("last_name")),"indexed column");
                check(c.extra().checks.get(orders).getFirst().description().equals("(amount>0)"),"check expression");
                check(SqliteObjects.checks("CREATE TABLE t(x TEXT DEFAULT 'CHECK(fake)' CHECK(length(x)>0))").size()==1,"nested check");
            }
        }finally{Files.deleteIfExists(demo);}
    }
    @org.junit.Test public void postgres() throws Exception {
        String port=System.getenv("DESK_TEST_PORT");
        org.junit.Assume.assumeNotNull(port);
        var server=new Source("postgres",true,"127.0.0.1",Integer.parseInt(port),"postgres","desk","disable");
        String password=System.getenv("DESK_TEST_PASS");
        // A fresh database each run: the test expects an empty catalog and leaves its tables behind.
        try(Db admin=new Db(server.url(),server.user(),password)){
            admin.query("DROP DATABASE IF EXISTS desk_test WITH (FORCE)",null,1);
            admin.query("CREATE DATABASE desk_test",null,1);
        }
        test(server.withDatabase("desk_test"),password);
        designPostgres(server,password);
    }
    // ---- Modify Table

    static TableDesign.Part part(TableDesign d,TableDesign.Kind kind,String name){
        return d.parts.stream().filter(p->p.kind==kind && p.name.equals(name)).findFirst().orElseThrow(()->new AssertionError("no "+kind+" "+name));
    }
    @org.junit.Test public void tableDesignPlan(){
        var id=new TableDesign.Part(TableDesign.Kind.COLUMN);id.name="id";id.type="integer";id.notNull=true;
        var title=new TableDesign.Part(TableDesign.Kind.COLUMN);title.name="Title";title.type="text";
        var pk=new TableDesign.Part(TableDesign.Kind.KEY);pk.name="items_pk";pk.primary=true;pk.columns="id";
        var index=new TableDesign.Part(TableDesign.Kind.INDEX);index.name="items_title_idx";index.definition="(\"Title\")";
        var titleKey=new TableDesign.Part(TableDesign.Kind.KEY);titleKey.name="order_title_key";titleKey.columns="Title";
        var d=new TableDesign(true,new Table("public","order",false),"",List.of(id,title,pk,titleKey,index));
        check(d.plan().isEmpty() && !d.changed(),"nothing changed");
        check(d.ref().equals("public.\"order\""),"reserved words quoted: "+d.ref());

        d.renameColumn(part(d,TableDesign.Kind.COLUMN,"Title"),"title");
        check(d.columns(part(d,TableDesign.Kind.KEY,"order_title_key")).equals("title") && !d.changed(part(d,TableDesign.Kind.KEY,"order_title_key")),
            "a key follows a renamed column without changing");
        part(d,TableDesign.Kind.COLUMN,"id").type="bigint";
        part(d,TableDesign.Kind.INDEX,"items_title_idx").name="items_title_index";
        var note=d.add(TableDesign.Kind.COLUMN);
        check(note.name.equals("column1") && note.type.equals("text"),"new column defaults: "+note.name);
        note.name="note";note.defaultValue="''";note.notNull=true;note.comment="It's free text";
        var fk=d.add(TableDesign.Kind.FOREIGN_KEY);
        fk.columns="id";fk.target="public.customers";fk.targetColumns="id";fk.onDelete="CASCADE";
        d.comment="Orders";d.name="orders";
        var plan=d.plan();
        check(plan.equals(List.of(
            "ALTER TABLE public.\"order\" ALTER COLUMN id TYPE bigint USING id::bigint",
            "ALTER TABLE public.\"order\" RENAME COLUMN \"Title\" TO title",
            "ALTER TABLE public.\"order\" ADD COLUMN note text DEFAULT '' NOT NULL",
            "COMMENT ON COLUMN public.\"order\".note IS 'It''s free text'",
            "ALTER INDEX public.items_title_idx RENAME TO items_title_index",
            "ALTER TABLE public.\"order\" ADD CONSTRAINT order_fk FOREIGN KEY (id) REFERENCES public.customers (id) ON DELETE CASCADE",
            "COMMENT ON TABLE public.\"order\" IS 'Orders'",
            "ALTER TABLE public.\"order\" RENAME TO orders")),"plan:\n"+String.join("\n",plan));

        d.remove(part(d,TableDesign.Kind.KEY,"items_pk"));
        var key=d.add(TableDesign.Kind.KEY);
        check(key.primary && key.name.equals("orders_pk"),"a new key is primary when the table has none: "+key.name);
        key.columns="id, note";
        plan=d.plan();
        check(plan.getFirst().equals("ALTER TABLE public.\"order\" DROP CONSTRAINT items_pk"),"the old key is dropped first");
        check(plan.indexOf("ALTER TABLE public.\"order\" ADD CONSTRAINT orders_pk PRIMARY KEY (id, note)")<
            plan.indexOf("ALTER TABLE public.\"order\" ADD CONSTRAINT order_fk FOREIGN KEY (id) REFERENCES public.customers (id) ON DELETE CASCADE"),
            "keys come back before foreign keys");
        var second=d.add(TableDesign.Kind.KEY);
        check(!second.primary && second.name.equals("orders_key"),"a second key is unique: "+second.name);
        second.primary=true;second.columns="id";
        expectError(d,"one primary key");
        second.primary=false;second.columns="missing";
        expectError(d,"No column missing");
        second.columns="id";
        part(d,TableDesign.Kind.COLUMN,"note").defaultValue="1; DROP TABLE x";
        expectError(d,"semicolon");
        part(d,TableDesign.Kind.COLUMN,"note").defaultValue="''";
        part(d,TableDesign.Kind.COLUMN,"note").name="title";
        expectError(d,"defined twice");
        part(d,TableDesign.Kind.COLUMN,"title").name="";
        expectError(d,"Enter a name");

        var swap=new TableDesign(true,new Table("public","pair",false),"",List.of(column("a"),column("b"),key("pair_a_key","a")));
        swap.renameColumn(part(swap,TableDesign.Kind.COLUMN,"a"),"");
        swap.renameColumn(part(swap,TableDesign.Kind.COLUMN,""),"tmp");
        swap.renameColumn(part(swap,TableDesign.Kind.COLUMN,"b"),"a");
        swap.renameColumn(part(swap,TableDesign.Kind.COLUMN,"tmp"),"b");
        check(swap.columns(part(swap,TableDesign.Kind.KEY,"pair_a_key")).equals("b"),"a key keeps its column through a swap");
        check(swap.plan().equals(List.of(
            "ALTER TABLE public.pair RENAME COLUMN a TO tmp_a","ALTER TABLE public.pair RENAME COLUMN b TO tmp_b",
            "ALTER TABLE public.pair RENAME COLUMN tmp_a TO b","ALTER TABLE public.pair RENAME COLUMN tmp_b TO a")),"swap plan "+swap.plan());
        check(TableDesign.names(" a, \"b, c\" ,\"d\"\"e\" ").equals(List.of("a","b, c","d\"e")),"names "+TableDesign.names(" a, \"b, c\" ,\"d\"\"e\" "));
        check(TableDesign.join(List.of("a","b c","Id")).equals("a, \"b c\", Id"),"join");
        check(TableDesign.checkCondition("CHECK ((price > (0)::numeric)) NOT VALID").equals("price > (0)::numeric"),"check condition");
        check(TableDesign.checkCondition("((a) > 0 OR (b > ')'))").equals("(a) > 0 OR (b > ')')"),"inner parentheses kept");
    }
    static TableDesign.Part column(String name){
        var p=new TableDesign.Part(TableDesign.Kind.COLUMN);p.name=name;p.type="integer";return p;
    }
    static TableDesign.Part key(String name,String columns){
        var p=new TableDesign.Part(TableDesign.Kind.KEY);p.name=name;p.columns=columns;return p;
    }
    static void expectError(TableDesign d,String text){
        try{
            var plan=d.plan();
            throw new AssertionError("expected an error with "+text+", got "+plan);
        }catch(IllegalArgumentException e){check(e.getMessage().contains(text),e.getMessage());}
    }
    @org.junit.Test public void tableDesignSqlite() throws Exception {
        Path path=Files.createTempFile("db-desk-design",".sqlite");
        try(Db db=new Db("jdbc:sqlite:"+path,"","")){
            db.query("CREATE TABLE people (id INTEGER PRIMARY KEY)",null,1);
            db.query("""
                CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT NOT NULL DEFAULT 'x', qty INTEGER, extra BLOB,
                    owner INTEGER REFERENCES people(id) ON DELETE CASCADE, UNIQUE (label), CHECK (qty > 0))""",null,1);
            db.query("CREATE INDEX ix_qty ON items (qty) WHERE qty > 1",null,1);
            db.query("INSERT INTO items(label,qty) VALUES ('a',2),('b',3)",null,1);
            var d=TableDesign.load(db,new Table("","items",false));
            check(d.parts(TableDesign.Kind.COLUMN).stream().map(p->p.name).toList().equals(List.of("id","label","qty","extra","owner")),"columns");
            check(part(d,TableDesign.Kind.COLUMN,"label").defaultValue.equals("'x'") && part(d,TableDesign.Kind.COLUMN,"label").notNull,"label");
            var keys=d.parts(TableDesign.Kind.KEY);
            check(keys.size()==2 && keys.getFirst().primary && keys.getFirst().columns.equals("id") && keys.get(1).columns.equals("label")
                && keys.stream().noneMatch(k->k.locked.isEmpty()),"keys "+keys.stream().map(TableDesign.Part::describe).toList());
            var fk=d.parts(TableDesign.Kind.FOREIGN_KEY).getFirst();
            check(fk.columns.equals("owner") && fk.target.equals("\"people\"") && fk.onDelete.equals("CASCADE"),"foreign key "+fk.describe());
            check(d.parts(TableDesign.Kind.CHECK).getFirst().expression.equals("qty > 0"),"check");
            var index=part(d,TableDesign.Kind.INDEX,"ix_qty");
            check(index.definition.equals("(qty) WHERE qty > 1") && index.locked.isEmpty(),"index "+index.definition);
            check(!d.editable(part(d,TableDesign.Kind.COLUMN,"qty"),"type") && d.editable(part(d,TableDesign.Kind.COLUMN,"qty"),"name")
                && d.editable(part(d,TableDesign.Kind.COLUMN,"qty"),"notNull") && !d.editable(part(d,TableDesign.Kind.COLUMN,"id"),"notNull"),"SQLite edits names and NOT NULL");

            part(d,TableDesign.Kind.COLUMN,"qty").type="REAL";
            expectError(d,"rebuilding");
            part(d,TableDesign.Kind.COLUMN,"qty").type="INTEGER";
            try{d.remove(keys.getFirst());check(false,"a SQLite key cannot be dropped");}catch(IllegalArgumentException expected){}

            d.renameColumn(part(d,TableDesign.Kind.COLUMN,"label"),"title");
            check(d.columns(d.parts(TableDesign.Kind.KEY).get(1)).equals("title") && !d.changed(d.parts(TableDesign.Kind.KEY).get(1)),
                "a SQLite key follows the renamed column");
            d.remove(part(d,TableDesign.Kind.COLUMN,"extra"));
            var note=d.add(TableDesign.Kind.COLUMN);note.name="note";note.defaultValue="'-'";
            index.name="ix_quantity";
            var made=d.add(TableDesign.Kind.INDEX);made.definition="(title, qty DESC)";made.unique=true;
            d.name="goods";
            var plan=d.plan();
            check(plan.equals(List.of(
                "DROP INDEX \"ix_qty\"",
                "ALTER TABLE \"items\" DROP COLUMN \"extra\"",
                "ALTER TABLE \"items\" RENAME COLUMN \"label\" TO \"title\"",
                "ALTER TABLE \"items\" ADD COLUMN \"note\" TEXT DEFAULT '-'",
                "CREATE INDEX \"ix_quantity\" ON \"items\" (qty) WHERE qty > 1",
                "CREATE UNIQUE INDEX \"items_idx\" ON \"items\" (title, qty DESC)",
                "ALTER TABLE \"items\" RENAME TO \"goods\"")),"SQLite plan:\n"+String.join("\n",plan));

            // Someone else changes the table after the dialog loaded it.
            db.query("ALTER TABLE items ADD COLUMN later TEXT",null,1);
            try{d.apply(db,plan);check(false,"a changed table must be refused");}
            catch(SQLException e){check(e.getMessage().contains("changed since"),e.getMessage());}
            check(TableDesign.load(db,new Table("","items",false)).parts(TableDesign.Kind.COLUMN).size()==6,"nothing applied");
            db.query("ALTER TABLE items DROP COLUMN later",null,1);

            d.apply(db,plan);
            var after=TableDesign.load(db,new Table("","goods",false));
            check(after.parts(TableDesign.Kind.COLUMN).stream().map(p->p.name).toList().equals(List.of("id","title","qty","owner","note")),
                "columns after "+after.parts(TableDesign.Kind.COLUMN).stream().map(p->p.name).toList());
            check(after.parts(TableDesign.Kind.INDEX).stream().map(p->p.name).sorted().toList().equals(List.of("items_idx","ix_quantity")),"indexes after");
            check(db.query("SELECT count(*) FROM goods WHERE note='-'",null,1).rows().getFirst()[0].equals(2),"rows kept");
            check(after.plan().isEmpty(),"a fresh design has no changes");
            var first=part(after,TableDesign.Kind.COLUMN,"title");
            var second=part(after,TableDesign.Kind.COLUMN,"note");
            after.renameColumn(first,"note");
            after.renameColumn(second,"title");
            after.apply(db,after.plan());
            check(db.query("SELECT count(*) FROM goods WHERE title='-'",null,1).rows().getFirst()[0].equals(2),"columns swapped on SQLite");
            var nullable=TableDesign.load(db,new Table("","goods",false));
            part(nullable,TableDesign.Kind.COLUMN,"qty").notNull=true;
            part(nullable,TableDesign.Kind.COLUMN,"note").notNull=false;
            check(nullable.plan().equals(List.of("ALTER TABLE \"goods\" ALTER COLUMN \"note\" DROP NOT NULL","ALTER TABLE \"goods\" ALTER COLUMN \"qty\" SET NOT NULL")),
                "NOT NULL on SQLite: "+nullable.plan());
            nullable.apply(db,nullable.plan());
            var changed=TableDesign.load(db,new Table("","goods",false));
            check(part(changed,TableDesign.Kind.COLUMN,"qty").notNull && !part(changed,TableDesign.Kind.COLUMN,"note").notNull,"NOT NULL changed on SQLite");
        }finally{Files.deleteIfExists(path);}
    }
    /** Modify Table against a real server, in a database of its own; also every usable schema in the catalog. */
    static void designPostgres(Source server,String password)throws Exception{
        try(Db admin=new Db(server.url(),server.user(),password)){
            admin.query("DROP DATABASE IF EXISTS desk_design",null,1);
            admin.query("CREATE DATABASE desk_design",null,1);
            admin.query("DROP ROLE IF EXISTS desk_reader",null,1);
            admin.query("CREATE ROLE desk_reader LOGIN PASSWORD 'reader'",null,1);
        }
        Source source=server.withDatabase("desk_design");
        try{
            try(Db db=new Db(source.url(),source.user(),password)){
                for(String sql:List.of(
                        "CREATE SCHEMA shop","CREATE SCHEMA empty_one","CREATE SCHEMA hidden",
                        "CREATE TABLE shop.customers (id integer PRIMARY KEY, name text)",
                        "CREATE TABLE shop.orders (id serial PRIMARY KEY, code text UNIQUE, total numeric CHECK (total >= 0),"+
                            " customer_id integer CONSTRAINT orders_customer_fk REFERENCES shop.customers(id), made timestamptz DEFAULT now(),"+
                            " n integer GENERATED ALWAYS AS IDENTITY)",
                        "CREATE INDEX orders_made_idx ON shop.orders (made DESC) WHERE total > 0",
                        "COMMENT ON TABLE shop.orders IS 'All orders'","COMMENT ON COLUMN shop.orders.code IS 'Order code'",
                        "INSERT INTO shop.customers VALUES (1,'Ann')","INSERT INTO shop.orders(code,total,customer_id) VALUES ('A1',10,1),('A2',5,1)",
                        "CREATE TABLE hidden.secret (id integer)","GRANT USAGE ON SCHEMA shop TO desk_reader",
                        "GRANT SELECT ON shop.customers TO desk_reader"))
                    db.query(sql,null,1);
                Catalog catalog=db.catalog();
                check(catalog.schemaNames().equals(List.of("empty_one","hidden","public","shop")),"every schema: "+catalog.schemaNames());
                check(catalog.unreadable().isEmpty(),"the owner reads everything");

                Table orders=new Table("shop","orders",false);
                var d=TableDesign.load(db,orders);
                check(d.comment.equals("All orders"),"table comment");
                var code=part(d,TableDesign.Kind.COLUMN,"code");
                check(code.comment.equals("Order code") && code.type.equals("text"),"column "+code.describe());
                check(part(d,TableDesign.Kind.COLUMN,"id").defaultValue.startsWith("nextval("),"serial default");
                var n=part(d,TableDesign.Kind.COLUMN,"n");
                check(n.generated.equals("GENERATED ALWAYS AS IDENTITY") && !d.editable(n,"default"),"identity "+n.describe());
                check(part(d,TableDesign.Kind.KEY,"orders_pkey").primary && part(d,TableDesign.Kind.KEY,"orders_code_key").columns.equals("code"),"keys");
                var fk=part(d,TableDesign.Kind.FOREIGN_KEY,"orders_customer_fk");
                check(fk.target.equals("shop.customers") && fk.targetColumns.equals("id"),"foreign key "+fk.describe());
                check(part(d,TableDesign.Kind.CHECK,"orders_total_check").expression.equals("total >= (0)::numeric"),"check "+
                    part(d,TableDesign.Kind.CHECK,"orders_total_check").expression);
                check(part(d,TableDesign.Kind.INDEX,"orders_made_idx").definition.equals("(made DESC) WHERE (total > (0)::numeric)"),
                    "index "+part(d,TableDesign.Kind.INDEX,"orders_made_idx").definition);
                check(d.parts(TableDesign.Kind.INDEX).size()==1,"key indexes belong to their keys");

                d.renameColumn(code,"order_code");code.comment="";
                var total=part(d,TableDesign.Kind.COLUMN,"total");
                total.type="numeric(12,2)";total.defaultValue="0";total.notNull=true;
                d.remove(part(d,TableDesign.Kind.KEY,"orders_code_key"));
                var key=d.add(TableDesign.Kind.KEY);key.name="orders_code_uq";key.columns="order_code";
                var note=d.add(TableDesign.Kind.COLUMN);note.name="Note";note.defaultValue="'none'";note.comment="Free text";
                part(d,TableDesign.Kind.INDEX,"orders_made_idx").definition="(made)";
                fk.name="orders_customer_ref";
                var positive=d.add(TableDesign.Kind.CHECK);positive.expression="total < 1000000";
                d.comment="Orders";d.name="purchases";
                var plan=d.plan();
                d.apply(db,plan);

                var after=TableDesign.load(db,new Table("shop","purchases",false));
                check(after.comment.equals("Orders"),"comment after");
                check(after.parts(TableDesign.Kind.COLUMN).stream().map(p->p.name).toList()
                    .equals(List.of("id","order_code","total","customer_id","made","n","Note")),"columns after");
                var t=part(after,TableDesign.Kind.COLUMN,"total");
                check(t.type.equals("numeric(12,2)") && t.defaultValue.equals("0") && t.notNull,"total after "+t.describe());
                check(part(after,TableDesign.Kind.COLUMN,"Note").comment.equals("Free text") && part(after,TableDesign.Kind.COLUMN,"order_code").comment.isEmpty(),"comments after");
                check(part(after,TableDesign.Kind.KEY,"orders_code_uq").columns.equals("order_code"),"new key");
                check(part(after,TableDesign.Kind.FOREIGN_KEY,"orders_customer_ref").target.equals("shop.customers"),"renamed foreign key");
                check(part(after,TableDesign.Kind.INDEX,"orders_made_idx").definition.equals("(made)"),"index recreated");
                check(part(after,TableDesign.Kind.CHECK,"orders_check").expression.equals("total < (1000000)::numeric"),"new check "+
                    after.parts(TableDesign.Kind.CHECK).stream().map(p->p.name).toList());
                check(db.query("SELECT count(*) FROM shop.purchases",null,1).rows().getFirst()[0].equals(2L),"rows kept");

                // A failing statement leaves the table as it was.
                var broken=TableDesign.load(db,new Table("shop","purchases",false));
                broken.renameColumn(part(broken,TableDesign.Kind.COLUMN,"order_code"),"code");
                part(broken,TableDesign.Kind.COLUMN,"total").type="integer[]";
                try{broken.apply(db,broken.plan());check(false,"the bad type must fail");}catch(SQLException expected){}
                check(TableDesign.load(db,new Table("shop","purchases",false)).signature().equals(after.signature()),"rolled back");
            }
            // A role that may use shop but read only customers sees the orders table greyed, and empty_one stays hidden.
            Source reader=new Source(source.name(),true,source.host(),source.port(),"desk_design","desk_reader",source.ssl());
            try(Db db=new Db(reader.url(),reader.user(),"reader")){
                Catalog catalog=db.catalog();
                check(catalog.schemaNames().equals(List.of("public","shop")),"a reader's schemas: "+catalog.schemaNames());
                check(catalog.tables().containsKey(new Table("shop","purchases",false)) &&
                    catalog.unreadable().equals(Set.of(new Table("shop","purchases",false))),"unreadable "+catalog.unreadable());
                check(new Table("shop","customers",false).equals(catalog.first(List.of())),"the first table is readable: "+catalog.first(List.of()));
            }
        }finally{
            try(Db admin=new Db(server.url(),server.user(),password)){
                admin.query("DROP DATABASE IF EXISTS desk_design WITH (FORCE)",null,1);
                admin.query("DROP ROLE IF EXISTS desk_reader",null,1);
            }
        }
    }

    static void step(Desk desk,Runnable action)throws Exception{
        SwingUtilities.invokeAndWait(action);
        desk.worker.submit(()->{}).get();
        SwingUtilities.invokeAndWait(()->check(!desk.busy && !desk.status.getText().contains("failed"),desk.status.getText()));
    }
    static void test(Source source,String password) throws Exception {
        Table t=new Table(source.postgres()?"public":"","order items",false);
        try(Db db=new Db(source.url(),source.user(),password)){
            check(db.catalog().tables().keySet().stream().allMatch(Table::system),"empty catalog");
            db.query("CREATE TABLE "+t.sql()+" (id integer primary key, label text not null default 'abc')",null,1);
            db.query("CREATE UNIQUE INDEX ix_pair ON "+t.sql()+" (label, id DESC)",null,1);
            db.query("CREATE VIEW summary AS SELECT label FROM "+t.sql(),null,1);
            db.query("WITH RECURSIVE seq(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM seq WHERE i<202) INSERT INTO "+t.sql()+"(id) SELECT i FROM seq",null,1);
            Catalog catalog=db.catalog();
            var fields=catalog.tables().get(t);
            check(fields.size()==2 && fields.getFirst().key() && fields.getLast().required(),"columns");
            check(catalog.tables().keySet().stream().filter(x->!x.system()).count()==2,"view");
            check(catalog.indexes().get(t).stream().anyMatch(i->i.unique() && i.name().equals("ix_pair")
                && i.definition().contains("DESC")),"index");
            Page first=db.browse(t,fields,"",0,200);
            check(first.more() && first.rows().size()==200,"first page");
            check(db.browse(t,fields,"",200,200).rows().size()==2,"next page");
            Page descending=db.browse(t,fields,"id > 1","id DESC",0,10);
            check(descending.more() && descending.rows().getFirst()[0].toString().equals("202"),"sort before pagination");
            var end=db.tablePage(t,fields,"id>2","id DESC",Db.LAST,100);
            check(end.offset()==100 && end.page().rows().size()==100 && !end.page().more(),"exact last filtered page");
            check(db.tablePage(t,fields,"id<5","",200,100).offset()==0,"empty page after delete");
            check(db.ddl(t).contains("ix_pair"),"index DDL");
            Object[] row=first.rows().getFirst();
            Change update=new Change(row,new Object[]{row[0],"new"});
            try {
                db.apply(t,first.names(),List.of(update,new Change(null,new Object[]{2,"duplicate"})));
                throw new AssertionError("duplicate key should fail");
            } catch(SQLException expected) {}
            db.apply(t,first.names(),List.of(update));
            check(db.browse(t,fields,"label='new'",0,200).rows().size()==1,"update");
        }
        Source safe=new Source(source.name(),source.postgres(),source.host(),source.port(),source.database(),
            source.user(),source.ssl(),new Source.Options("","",false,true,"",10,"",List.of()));
        try(Db db=Db.open(new Source.Login(safe,password))){
            check(db.catalog().tables().containsKey(t),"read-only catalog");
            try {
                db.query("INSERT INTO "+t.sql()+"(id) VALUES (203)",null,1);
                throw new AssertionError("read-only connection allowed insert");
            } catch(SQLException expected) {
                check(expected.getMessage().toLowerCase(Locale.ROOT).replace("-","").contains("readonly"),expected.getMessage());
            }
        }
        Desk[] desk=new Desk[1];
        SwingUtilities.invokeAndWait(()->{
            desk[0]=new Desk(new Source.Login(source,password),t,"",()->{},()->{});
        });
        Desk d=desk[0];
        try {
            for(int i=0;i<3;i++) {
                d.worker.submit(()->{}).get();
                SwingUtilities.invokeAndWait(()->{});
            }
            SwingUtilities.invokeAndWait(()->{
                check(d.grid.getRowCount()==200,d.status.getText());

                d.grid.filterValues(1,Set.of("new"));
                check(d.grid.getRowCount()==1,"local value filter");
                d.grid.filterValues(1,Set.of());
                check(d.grid.getRowCount()==200,"clear local filter");
                JViewport viewport=(JViewport)d.grid.getParent();
                var panel=d.pagers.getFirst();
                var layer=panel.getParent();
                for(int width:new int[]{1050,265,641}){
                    layer.setSize(width,380);
                    layer.doLayout();
                    viewport.doLayout();
                    var bounds=panel.getBounds();
                    check(Math.abs(bounds.getCenterX()-width/2.0)<=0.5,"pager centered on resize");
                    viewport.setViewPosition(new java.awt.Point(0,d.grid.getHeight()-viewport.getHeight()));
                    layer.doLayout();
                    check(panel.getBounds().equals(bounds),"pager floats over scrolled rows");
                    int rowBottom=viewport.getY()+d.grid.getRowHeight()*d.grid.getRowCount()-viewport.getViewPosition().y;
                    check(rowBottom<=panel.getY(),"last row clears pager");
                }
                viewport.setViewPosition(new java.awt.Point());
                for(int width:new int[]{1600,130,820}) {
                    viewport.setSize(width,380);
                    viewport.doLayout();
                    d.grid.doLayout();
                    int actual=d.grid.getColumnModel().getTotalColumnWidth();
                    if(width==130) check(actual>width,"horizontal scroll for narrow grid");
                    else check(actual==width,"grid fills viewport at "+width);
                }
            });
            var pager=d.pagers.getFirst();
            step(d,()->d.navigate(0,50));
            step(d,()->{
                JViewport view=(JViewport)d.grid.getParent();
                view.setSize(820,380);
                view.doLayout();d.grid.doLayout();
                var column=d.grid.getColumnModel().getColumn(0);
                var header=d.grid.getTableHeader();
                header.setSize(820,26);
                int edge=column.getWidth()-1;
                header.dispatchEvent(new MouseEvent(header,MouseEvent.MOUSE_PRESSED,1,MouseEvent.BUTTON1_DOWN_MASK,
                    edge,12,1,false,MouseEvent.BUTTON1));
                header.dispatchEvent(new MouseEvent(header,MouseEvent.MOUSE_DRAGGED,2,MouseEvent.BUTTON1_DOWN_MASK,
                    236,12,0,false,MouseEvent.NOBUTTON));
                d.grid.doLayout();
                header.dispatchEvent(new MouseEvent(header,MouseEvent.MOUSE_RELEASED,3,0,236,12,1,false,MouseEvent.BUTTON1));
                view.doLayout();d.grid.doLayout();
                check(column.getWidth()==237,"manual width after release");
                pager.next.doClick(0);
            });
            step(d,()->{
                check(d.offset==50 && d.grid.getValueAt(0,0).toString().equals("51"),"next button");
                check(d.grid.getColumnModel().getColumn(0).getWidth()==237,"width across pages");
                pager.last.doClick(0);
            });
            step(d,()->{
                check(d.offset==200 && d.grid.getRowCount()==2 && !pager.next.isEnabled(),"last button");
                pager.previous.doClick(0);
            });
            step(d,()->{
                check(d.offset==150,"previous button");
                pager.first.doClick(0);
            });
            step(d,()->{
                check(d.offset==0 && !pager.previous.isEnabled(),"first button");
                d.sort(0);
            });
            step(d,()->{
                check(d.grid.getColumnModel().getColumn(0).getWidth()==237,"width after sorting");
                d.sort(0);
            });
            step(d,()->pager.next.doClick(0));
            SwingUtilities.invokeAndWait(()->{
                check(d.grid.getValueAt(0,0).toString().equals("152"),"descending second page");
                d.refresh();
            });
            for(int i=0;i<2;i++){
                d.worker.submit(()->{}).get();
                SwingUtilities.invokeAndWait(()->{});
            }
            SwingUtilities.invokeAndWait(()->{
                check(d.offset==50 && d.grid.getColumnModel().getColumn(0).getWidth()==237,"width after refresh");
                d.filter.setText("label='new'");
                d.filter();
            });
            d.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->{
                check(d.grid.getRowCount()==1,"filtered view");
                check(d.grid.getColumnModel().getColumn(0).getWidth()==237,"width after filtering");
            });
        } finally {d.dispose(); d.worker.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
        SwingUtilities.invokeAndWait(()->desk[0]=new Desk(new Source.Login(source,password),null,
                "SELECT count(*) AS total FROM "+t.sql(),()->{},()->{}));
        Desk console=desk[0];
        try{
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(console::runSql);
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->check(console.grid.getValueAt(0,0).toString().equals("202"),"SQL grid"));
            var pager=console.pagers.getFirst();
            step(console,()->{
                console.sql.setText("WITH RECURSIVE seq(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM seq WHERE i<2003) SELECT i FROM seq");
                console.runSql();
            });
            step(console,()->{
                check(console.grid.getRowCount()==1000 && pager.next.isEnabled(),"first SQL result");
                console.sql.setText("SELECT 999");
                pager.next.doClick(0);
            });
            step(console,()->{
                check(console.grid.getValueAt(0,0).toString().equals("1001"),"next SQL page");
                pager.last.doClick(0);
            });
            step(console,()->{
                check(console.offset==2000 && console.grid.getRowCount()==3 && !pager.last.isEnabled(),"last SQL page");
                console.navigate(0,Db.ALL);
            });
            step(console,()->{
                check(console.grid.getRowCount()==2003,"all SQL rows");
                console.navigate(0,10);
            });
            SwingUtilities.invokeAndWait(console::explain);
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->{
                check(console.grid.getRowCount()>0 && !console.grid.getColumnName(0).equalsIgnoreCase("total"),"execution plan");
                console.mode(Transaction.Mode.MANUAL);
            });
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->{
                check(console.mode.manual(),"manual mode");
                console.sql.setText("INSERT INTO "+t.sql()+"(id) VALUES (203)");
                console.runSql();
            });
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->{});
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->{console.choice=(title,message,yes,no)->false;console.mode(Transaction.Mode.AUTO);});
            console.worker.submit(()->{}).get();
            SwingUtilities.invokeAndWait(()->check(!console.mode.manual() && !console.tx.open(),"auto mode"));
        }finally{console.dispose();}
        try(Db db=Db.open(new Source.Login(source,password))){
            check(db.query("SELECT count(*) FROM "+t.sql(),null,1).rows().getFirst()[0].toString().equals("202"),"manual rollback");
            check(db.databases(source).contains(source.database()),"database discovery");
            Index index=db.catalog().indexes().get(t).stream().filter(i->i.name().equals("ix_pair")).findFirst().orElseThrow();
            var old=Modify.definition(db,t,index);
            try{
                Modify.apply(db,t,index,old,Modify.indexPlan(t,index,"bad",false,"(bad_column)"));
                throw new AssertionError("invalid index must fail");
            }catch(SQLException expected){}
            check(db.catalog().indexes().get(t).contains(index),"index restored");
            Modify.apply(db,t,index,old,Modify.indexPlan(t,index,"ix_new",false,Modify.body(index.definition())));
            check(db.catalog().indexes().get(t).stream().anyMatch(i->i.name().equals("ix_new") && !i.unique()),"index changed");
            Column column=db.catalog().tables().get(t).getLast();
            var definition=Modify.definition(db,t,column);
            Modify.apply(db,t,column,definition,Modify.columnPlan(db.pg,t,column,"new label",column.type(),column.defaultValue(),false));
            var updated=db.catalog().tables().get(t).getLast();
            check(updated.name().equals("new label") && !updated.required(),"column changed");
        }
        System.out.println(source+" OK");
    }
    /** Sorting reloads the page from the database; the grid must stay on the same columns horizontally. */
    @org.junit.Test public void sortKeepsHorizontalScroll() throws Exception {
        Path path=Files.createTempFile("db-desk-scroll",".sqlite");
        try(var c=java.sql.DriverManager.getConnection("jdbc:sqlite:"+path);var s=c.createStatement()){
            var columns=new StringBuilder("id INTEGER PRIMARY KEY");
            for(int i=1;i<=20;i++)columns.append(", c").append(i).append(" TEXT");
            s.execute("CREATE TABLE wide("+columns+")");
            for(int r=1;r<=40;r++)s.execute("INSERT INTO wide(id,c1) VALUES ("+r+",'row "+r+"')");
        }
        Desk[] holder=new Desk[1];
        SwingUtilities.invokeAndWait(()->{
            try{holder[0]=new Desk(new Source.Login(Source.sqlite(path),""),new Table("","wide",false),"",()->{},()->{});}
            catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        });
        Desk d=holder[0];
        try{
            for(int i=0;i<3;i++){d.worker.submit(()->{}).get();SwingUtilities.invokeAndWait(()->{});}
            var view=(JViewport)d.grid.getParent();
            int[] anchor=new int[1];
            SwingUtilities.invokeAndWait(()->{
                d.setSize(700,450);layout(d);
                check(d.grid.getRowCount()==40,"wide table loaded");
                var cell=d.grid.getCellRect(0,12,true);
                view.setViewPosition(new java.awt.Point(cell.x+5,200));
                anchor[0]=d.grid.convertColumnIndexToModel(d.grid.columnAtPoint(view.getViewPosition()));
                check(anchor[0]==12,"scrolled to column 12");
            });
            for(String expected:List.of("1","40")){ // id ASC, then id DESC
                step(d,()->d.sort(0));
                SwingUtilities.invokeAndWait(()->{
                    layout(d);
                    var at=view.getViewPosition();
                    check(d.grid.getValueAt(0,0).toString().equals(expected),"sorted rows, first id "+d.grid.getValueAt(0,0));
                    check(at.x>0 && d.grid.convertColumnIndexToModel(d.grid.columnAtPoint(at))==anchor[0],
                        "horizontal scroll kept after sort, x="+at.x);
                    check(at.y==0,"sorted page starts at the top");
                });
            }
            SwingUtilities.invokeAndWait(()->{
                d.grid.load(new Page(null,List.of("other"),List.<Object[]>of(new Object[]{1}),false,""));
                layout(d);
                check(view.getViewPosition().x==0,"different columns start at the left");
            });
        }finally{d.dispose();d.worker.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);Files.deleteIfExists(path);}
    }
    @org.junit.Test public void dataViewOptions() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            try{
                var g=new Grid();
                var numbers=g.numbers();
                g.load(new Page(null,List.of("n","t","b","d"),List.of(
                    new Object[]{1234567.5,"abc",true,new java.math.BigDecimal("-9876543.210")},
                    new Object[]{null,"x",false,42},
                    new Object[]{7,null,null,Double.NaN}),false,""));
                check(cell(g,0,0).getHorizontalAlignment()==SwingConstants.LEFT && cell(g,0,0).getText().equals("1234567.5"),"numbers default to the left");
                check(cell(g,0,1).getHorizontalAlignment()==SwingConstants.LEFT,"text defaults to the left");
                check(cell(g,1,0).getText().equals("NULL") && cell(g,0,2).getText().equals("true"),"default NULL and boolean text");
                check(cell(g,0,1).getBackground().equals(cell(g,1,1).getBackground()),"no stripes by default");
                check(numbers.getPreferredSize().width>=40,"row numbers shown");
                int height=g.getRowHeight(), width=g.getColumnModel().getColumn(1).getPreferredWidth();

                var o=new DeskOptions();
                o.numberAlign=DeskOptions.Align.RIGHT;o.textAlign=DeskOptions.Align.CENTER;o.nullText="<null>";
                o.groupingSeparator=" ";o.decimalSeparator=",";o.booleans=DeskOptions.Booleans.CHECKBOX;
                o.striped=true;o.rowNumbers=false;o.fontSize=20;o.lineSpacing=1.5;
                DeskOptions.set(o);
                check(cell(g,0,0).getHorizontalAlignment()==SwingConstants.RIGHT,"numbers to the right");
                check(cell(g,0,0).getText().equals("1 234 567,5"),"grouped number "+cell(g,0,0).getText());
                check(cell(g,0,3).getText().equals("-9 876 543,210"),"grouped decimal "+cell(g,0,3).getText());
                check(cell(g,1,3).getText().equals("42") && cell(g,2,3).getText().equals("NaN"),"short and special numbers");
                check(cell(g,0,1).getHorizontalAlignment()==SwingConstants.CENTER,"text centered");
                check(cell(g,1,0).getText().equals("<null>") && g.text(0,null).equals("<null>"),"NULL text shown, filtered and found");
                check(cell(g,2,2).getText().equals("<null>"),"a NULL boolean stays text");
                var box=g.prepareRenderer(g.getCellRenderer(0,2),0,2);
                check(box instanceof JCheckBox c && c.isSelected() && c.getHorizontalAlignment()==SwingConstants.CENTER,"boolean checkbox");
                check(g.prepareRenderer(g.getCellRenderer(1,2),1,2) instanceof JCheckBox c && !c.isSelected(),"false checkbox");
                check(!cell(g,0,1).getBackground().equals(cell(g,1,1).getBackground()),"alternate row colors");
                check(numbers.getPreferredSize().width==0,"row numbers hidden");
                check(g.getFont().getSize()==20 && g.getRowHeight()>height,"font size and line spacing "+g.getRowHeight());
                check(g.getColumnModel().getColumn(1).getPreferredWidth()>=width,"columns refit to the new font");

                g.editable=true;
                check(g.editCellAt(1,2) && g.getEditorComponent() instanceof JCheckBox,"checkbox editor");
                ((JCheckBox)g.getEditorComponent()).doClick();
                check(Boolean.TRUE.equals(g.getValueAt(1,2)) && !g.isEditing() && g.changes().size()==1,"checkbox toggles the value");
            }finally{DeskOptions.set(new DeskOptions());}
        });
    }
    @org.junit.Test public void cellPadding() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            try{
                var g=new Grid();
                g.load(new Page(new Table("","t",false),List.of("n","t","b"),List.<Object[]>of(new Object[]{42,"a".repeat(25),true}),false,""));
                check(cell(g,0,0).getInsets().left==5 && cell(g,0,1).getInsets().right==5,"5 px by default: "+cell(g,0,0).getInsets());
                check(cell(g,0,0).getHorizontalAlignment()==SwingConstants.LEFT,"numbers on the left by default");
                int width=g.getColumnModel().getColumn(1).getPreferredWidth();

                var o=new DeskOptions();
                o.cellPadding=12;o.booleans=DeskOptions.Booleans.CHECKBOX;
                DeskOptions.set(o);
                check(cell(g,0,1).getInsets().left==12 && cell(g,0,1).getInsets().right==12,"padding from the settings");
                var focused=(JComponent)g.getCellRenderer(0,1).getTableCellRendererComponent(g,g.getValueAt(0,1),true,true,0,1);
                check(focused.getInsets().left==12,"the focus border keeps the text in place: "+focused.getInsets());
                check(((JComponent)g.prepareRenderer(g.getCellRenderer(0,2),0,2)).getInsets().left==12,"checkbox padding");
                var header=(JComponent)g.getTableHeader().getDefaultRenderer().getTableCellRendererComponent(g,"t",false,false,-1,1);
                check(header.getInsets().left==12,"the header starts where the values do: "+header.getInsets());
                check(g.getColumnModel().getColumn(1).getPreferredWidth()==width+14,
                    "columns refit to the padding: "+width+" -> "+g.getColumnModel().getColumn(1).getPreferredWidth());
                check(g.editCellAt(0,1) && g.getEditorComponent() instanceof JTextField f && f.getInsets().left==12,
                    "the text being edited stays in place: "+((JComponent)g.getEditorComponent()).getInsets());
                g.getCellEditor().cancelCellEditing();

                var none=new DeskOptions();none.cellPadding=0;
                DeskOptions.set(none);
                check(cell(g,0,1).getInsets().left==0,"no padding");
                var big=new DeskOptions();big.cellPadding=99;big.normalized();
                check(big.cellPadding==30,"padding limited to 30 px");
            }finally{DeskOptions.set(new DeskOptions());}
        });
    }
    @org.junit.Test public void deskOptions() throws Exception {
        Path path=Files.createTempFile("db-desk-options",".sqlite");
        try(var c=java.sql.DriverManager.getConnection("jdbc:sqlite:"+path);var s=c.createStatement()){
            s.execute("CREATE TABLE people(id INTEGER PRIMARY KEY, name TEXT)");
            for(int r=1;r<=12;r++)s.execute("INSERT INTO people(name) VALUES ('"+(char)('z'-r)+"')");
        }
        var o=new DeskOptions();
        o.tablePageSize=5;o.sortViaOrderBy=false;o.filterHistory=2;o.pager=DeskOptions.Pager.LEFT;
        DeskOptions.set(o);
        Desk[] holder=new Desk[1];
        try{
            SwingUtilities.invokeAndWait(()->{
                try{holder[0]=new Desk(new Source.Login(Source.sqlite(path),""),new Table("","people",false),"",()->{},()->{});}
                catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
            });
            Desk d=holder[0];
            try{
                for(int i=0;i<3;i++){d.worker.submit(()->{}).get();SwingUtilities.invokeAndWait(()->{});}
                SwingUtilities.invokeAndWait(()->{
                    check(d.size==5 && d.grid.getRowCount()==5 && d.page.more(),"table page size");
                    check(d.grid.getValueAt(0,1).equals("y"),"first page by primary key");
                    d.grid.getRowSorter().toggleSortOrder(1);
                    check(!d.busy && d.ordering.isEmpty(),"no ORDER BY query");
                    check(d.grid.getValueAt(0,1).equals("u") && d.grid.getValueAt(4,1).equals("y"),"page sorted locally");
                    d.remember("a");d.remember("b");d.remember("c");
                    check(d.recent.equals(List.of("c","b")),"filter history size "+d.recent);
                    d.setSize(700,450);layout(d);
                    var pager=find(d,Pagination.class);
                    var view=d.grid.getParent();
                    check(pager!=null && pager.getX()<SwingUtilities.convertPoint(view,0,0,pager.getParent()).x+40,"pager on the left, x="+(pager==null?-1:pager.getX()));
                    var right=new DeskOptions();
                    right.pager=DeskOptions.Pager.RIGHT;
                    DeskOptions.set(right);
                    layout(d);
                    check(pager.getX()+pager.getWidth()>pager.getParent().getWidth()-60,"pager moves right when the setting changes");
                });
                step(d,()->d.grid.getRowSorter().toggleSortOrder(1));
                SwingUtilities.invokeAndWait(()->check(d.ordering.equals("\"name\" ASC") && d.grid.getValueAt(0,1).equals("n"),
                    "ORDER BY again once the setting is on: "+d.ordering));
            }finally{d.dispose();d.worker.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
        }finally{DeskOptions.set(new DeskOptions());Files.deleteIfExists(path);}
    }
    @org.junit.Test public void dateTimeFormats(){
        var defaults=new DeskOptions();
        check(defaults.text(java.sql.Timestamp.valueOf("2026-12-31 23:59:30.25")).equals("2026-12-31 23:59:30.25"),"default keeps fractions");
        check(defaults.text(java.sql.Timestamp.valueOf("2026-12-31 23:59:30")).equals("2026-12-31 23:59:30"),"no .0 for whole seconds");
        var o=new DeskOptions();
        o.datePattern="dd.MM.yyyy";o.timePattern="HH:mm";o.dateTimePattern="dd.MM.yyyy HH:mm:ss";
        check(o.text(java.sql.Timestamp.valueOf("2026-12-31 23:59:30.25")).equals("31.12.2026 23:59:30.25"),"timestamp "+o.text(java.sql.Timestamp.valueOf("2026-12-31 23:59:30.25")));
        check(o.text(java.sql.Date.valueOf("2026-12-31")).equals("31.12.2026"),"date");
        check(o.text(java.sql.Time.valueOf("23:59:30")).equals("23:59"),"time without seconds");
        check(o.text(java.time.LocalDateTime.of(2026,12,31,8,5)).equals("31.12.2026 08:05:00"),"java.time value");
        check(o.text("2026-12-31",true).equals("31.12.2026"),"SQLite DATE text");
        check(o.text("2026-12-31T23:59:30",true).equals("31.12.2026 23:59:30"),"ISO text with T");
        check(o.text("2026-12-31 23:59:30.5",true).equals("31.12.2026 23:59:30.5"),"ISO text with a fraction");
        check(o.text("23:59:30",true).equals("23:59"),"SQLite TIME text");
        check(o.text("2026-12-31",false).equals("2026-12-31"),"text column untouched");
        var still=o.copy();still.animate=false;
        check(defaults.animate && !still.copy().animate && !still.equals(o),"the animation setting is kept");
        var utc=o.copy();utc.timeZone="UTC";utc.normalized();
        check(utc.text("2026-12-31 10:00:00+03:00",true).equals("31.12.2026 07:00:00"),"text with an offset in the chosen time zone");
        check(o.text("soon",true).equals("soon") && o.text(1767225570,true).equals("1767225570"),"not a date");
        check(o.text(new java.sql.Timestamp(org.postgresql.PGStatement.DATE_POSITIVE_INFINITY)).equals("infinity"),"PostgreSQL infinity");
        check(o.text(new java.sql.Date(org.postgresql.PGStatement.DATE_NEGATIVE_INFINITY)).equals("-infinity"),"PostgreSQL -infinity");
        check(DeskOptions.problem("dd.MM.yyyy HH",DeskOptions.SAMPLE.toLocalDate())!=null,"hours in a date format refused");
        check(DeskOptions.problem("bogus {",DeskOptions.SAMPLE)!=null,"broken pattern refused");
        var bad=new DeskOptions();
        bad.datePattern="dd.MM.yyyy HH";bad.timePattern="bogus {";bad.dateTimePattern=null;
        bad.normalized();
        check(bad.datePattern.equals(DeskOptions.DATE) && bad.timePattern.equals(DeskOptions.TIME) &&
            bad.dateTimePattern.equals(DeskOptions.DATE_TIME),"saved broken patterns fall back to the defaults");
    }
    @org.junit.Test public void timeZones(){
        var moment=java.sql.Timestamp.from(java.time.Instant.parse("2026-06-01T09:00:00.25Z"));
        var o=new DeskOptions();
        o.timeZone="UTC";o.normalized();
        check(o.text(moment,true,true).equals("2026-06-01 09:00:00.25"),"timestamptz in UTC "+o.text(moment,true,true));
        o.timeZone="Europe/Moscow";o.normalized();
        check(o.text(moment,true,true).equals("2026-06-01 12:00:00.25"),"timestamptz in Moscow "+o.text(moment,true,true));
        check(o.text(moment,true,false).equals(new DeskOptions().text(moment)),"timestamp without time zone is shown as stored");
        o.showOffset=true;
        check(o.text(moment,true,true).equals("2026-06-01 12:00:00.25 +03:00"),"offset shown "+o.text(moment,true,true));
        check(o.text(java.time.OffsetDateTime.parse("2026-06-01T09:00:00Z")).equals("2026-06-01 12:00:00 +03:00"),"OffsetDateTime value");
        check(o.text(java.time.Instant.parse("2026-06-01T09:00:00Z")).equals("2026-06-01 12:00:00 +03:00"),"Instant value");
        o.showOffset=false;o.timeZone="UTC";o.normalized();
        check(o.text("2026-06-01 12:00:00+03:00",true).equals("2026-06-01 09:00:00"),"SQLite text with an offset");
        check(o.text("2026-06-01T12:00:00.5+0300",true).equals("2026-06-01 09:00:00.5"),"offset without a colon");
        check(o.text("2026-06-01T09:00:00.123456789Z",true).equals("2026-06-01 09:00:00.123456789"),"Z suffix, nanoseconds");
        check(o.text("2026-06-01T09:00z",true).equals("2026-06-01 09:00:00"),"no seconds, lower-case z");
        check(o.text("2026-06-01 12:00:00 +03",true).equals("2026-06-01 09:00:00"),"space and an hour offset");
        check(o.text("2026-06-01 12:00:00+03:00",false).equals("2026-06-01 12:00:00+03:00"),"TEXT column untouched");
        check(o.text("12:00:00+03:00",true).equals("12:00:00+03:00"),"a time with an offset stays as it is");
        check(o.text("2026-06-01",true).equals("2026-06-01") && o.text("2026-06-01 09:00:00",true).equals("2026-06-01 09:00:00"),
            "dates and local date-times are not converted");
        check(o.text(new java.sql.Timestamp(org.postgresql.PGStatement.DATE_POSITIVE_INFINITY),true,true).equals("infinity"),"infinity stays");
        check(o.editText(moment).equals("2026-06-01 09:00:00.25+00:00"),"edit text "+o.editText(moment));
        o.timeZone="Asia/Kolkata";o.normalized();
        check(o.editText(moment).equals("2026-06-01 14:30:00.25+05:30"),"edit text with a half-hour offset "+o.editText(moment));
        check(o.editText(new java.sql.Timestamp(org.postgresql.PGStatement.DATE_NEGATIVE_INFINITY)).equals("-infinity"),"edit -infinity");
        check(!o.sameText(new DeskOptions()),"a time zone change refreshes the cells");
        check(DeskOptions.zoneProblem("Mars/Olympus")!=null && DeskOptions.zoneProblem("")==null &&
            DeskOptions.zoneProblem("+03:00")==null,"zone validation");
        var bad=new DeskOptions();
        bad.timeZone=" Mars/Olympus ";bad.normalized();
        check(bad.timeZone.isEmpty(),"an unknown saved time zone falls back to the system one");
        check(new DeskOptions().zone().equals(java.time.ZoneId.systemDefault()),"empty means the system time zone");
    }
    @org.junit.Test public void zonedGrid() throws Exception {
        var o=new DeskOptions();
        o.timeZone="UTC";
        DeskOptions.set(o);
        try{
            SwingUtilities.invokeAndWait(()->{
                var g=new Grid();
                var moment=java.sql.Timestamp.from(java.time.Instant.parse("2026-06-01T09:00:00Z"));
                var plain=java.sql.Timestamp.valueOf("2026-06-01 09:00:00");
                g.load(new Page(new Table("public","events",false),List.of("at","local"),List.<Object[]>of(new Object[]{moment,plain}),
                    false,"",List.of("timestamptz","timestamp")));
                check(cell(g,0,0).getText().equals("2026-06-01 09:00:00"),"timestamptz shown in UTC: "+cell(g,0,0).getText());
                check(cell(g,0,1).getText().equals("2026-06-01 09:00:00"),"timestamp shown as stored: "+cell(g,0,1).getText());
                check(g.getCellEditor(0,0)!=g.getCellEditor(0,1),"timestamptz has its own editor");
                check(g.editCellAt(0,0),"editable");
                check(((JTextField)g.getEditorComponent()).getText().equals("2026-06-01 09:00:00+00:00"),
                    "edit text in UTC with the offset: "+((JTextField)g.getEditorComponent()).getText());
                g.getCellEditor().stopCellEditing();
                check(g.getValueAt(0,0)==moment,"an unchanged edit keeps the value");
                g.editCellAt(0,0);
                ((JTextField)g.getEditorComponent()).setText("2026-06-01 10:00:00+00:00");
                g.getCellEditor().stopCellEditing();
                check("2026-06-01 10:00:00+00:00".equals(g.getValueAt(0,0)),"the edited text goes to the database as typed");
                var moscow=new DeskOptions();
                moscow.timeZone="Europe/Moscow";moscow.showOffset=true;
                DeskOptions.set(moscow);
                g.load(new Page(new Table("public","events",false),List.of("at"),List.<Object[]>of(new Object[]{moment}),
                    false,"",List.of("timestamp with time zone")));
                check(cell(g,0,0).getText().equals("2026-06-01 12:00:00 +03:00"),"catalog type name, Moscow: "+cell(g,0,0).getText());
            });
        }finally{
            DeskOptions.set(new DeskOptions());
        }
    }
    @org.junit.Test public void sourceFile() throws Exception {
        Path idea=Files.createTempDirectory("db-desk-project").resolve(".idea");
        var file=new SourceFile(idea);
        check(file.load(null).equals("[]") && file.load("[]").equals("[]") && !Files.exists(file.path),"nothing to move, no file");
        var pg=new Source("PostgreSQL",true,"db.example",5432,"hyperpool","me","prefer",Source.Options.DEFAULT.remembered());
        String legacy=new com.google.gson.Gson().toJson(List.of(pg));
        check(file.load(legacy).equals(legacy) && Files.exists(file.path),"workspace profiles moved to .idea/openjb-datasources");
        check(file.path.equals(idea.resolve("openjb-datasources")),"file name "+file.path);
        String text=Files.readString(file.path);
        check(text.contains("\n  {") && text.contains("\"name\": \"PostgreSQL\"") && !text.toLowerCase().contains("password\""),
            "readable JSON without a password: "+text);
        var shared=new SourceProfiles.Shared("[]",json->{});
        check(new SourceProfiles(file.load("[]"),json->{},shared).all().equals(Set.of(pg)),"the file wins over the workspace");
        var lite=new Source("local.sqlite",false,"",0,"/tmp/local.sqlite","","");
        var profiles=new SourceProfiles(file.load(null),json->{
            try{file.save(json);}catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        },shared);
        profiles.replace(null,lite,false);
        check(new SourceProfiles(file.load(null),json->{},shared).all().equals(new LinkedHashSet<>(List.of(pg,lite))),"a new profile is written to the file");
        check(!Files.exists(idea.resolve("openjb-datasources.tmp")),"no temporary file left");
        profiles.replace(lite,null,false);profiles.replace(pg,null,false);
        check(file.load(legacy).strip().equals("[]"),"an emptied file is not filled from the workspace again");
        Files.writeString(file.path,"");
        check(file.load(legacy).equals("[]") && file.read().equals("[]"),"an empty file");
        check(new SourceFile(idea.resolveSibling("elsewhere")).read().equals("[]"),"a missing file has no profiles");

        // A change outside the IDE: git pull, another editor.
        var gson=new com.google.gson.Gson();
        var live=new SourceProfiles(gson.toJson(List.of(pg)),json->{},shared);
        check(!live.reload(gson.toJson(List.of(pg))),"the same profiles change nothing");
        check(live.reload(gson.toJson(List.of(pg,lite))) && live.all().equals(new LinkedHashSet<>(List.of(pg,lite))),"a profile added outside");
        check(live.reload(gson.toJson(List.of(lite,pg))),"a new order counts as a change");
        check(live.reload("[null]") && live.all().isEmpty(),"profiles removed outside");
        live.reload(gson.toJson(List.of(pg)));
        try{
            live.reload("[{\"name\": <<<<<<< HEAD");
            check(false,"merge conflict markers must be refused");
        }catch(com.google.gson.JsonParseException expected){}
        check(live.all().equals(Set.of(pg)),"a broken file changes nothing");
        Files.writeString(file.path,"{oops");
        check(file.load(legacy).equals("[]") && Files.readString(idea.resolve("openjb-datasources.broken")).equals("{oops"),
            "a broken file is kept aside");
    }
    @org.junit.Test public void sessionRoundTrip(){
        var pg=new Source("Prod",true,"db.example",5432,"app","me","prefer",Source.Options.DEFAULT.remembered());
        var lite=new Source("local.sqlite",false,"",0,"/tmp/local.sqlite","","");
        var session=new DeskSession(List.of(pg,lite),List.of(
            new DeskSession.Tab(pg,"reports",new Table("public","orders",false),"",false),
            new DeskSession.Tab(pg,"app",null,"select 1;\n-- комментарий",true),
            new DeskSession.Tab(lite,"/tmp/local.sqlite",null,null,false)));
        var back=DeskSession.read(session.json());
        check(back.equals(session),"the session survives JSON: "+back);
        check(back.tabs().get(1).sql().equals("select 1;\n-- комментарий") && back.tabs().get(2).sql().isEmpty() &&
            back.connected().get(0).options().remember(),"tab details");
        check(DeskSession.read(null).isEmpty() && DeskSession.read("").isEmpty() && DeskSession.read("{broken").isEmpty(),
            "missing or broken session");
        check(DeskSession.read("{\"connected\":[null],\"tabs\":[{\"database\":\"x\"},null]}").isEmpty(),"incomplete entries dropped");
        check(!session.isEmpty() && DeskSession.EMPTY.isEmpty(),"isEmpty");
        check(!Source.Options.DEFAULT.remember() && Source.Options.DEFAULT.remembered().timeout()==Source.Options.DEFAULT.timeout(),
            "remembered() changes only the password option");
    }
    @org.junit.Test public void sqliteDates() throws Exception {
        Path path=Files.createTempFile("db-desk-dates",".sqlite");
        try(var c=java.sql.DriverManager.getConnection("jdbc:sqlite:"+path);var s=c.createStatement()){
            s.execute("CREATE TABLE events(id INTEGER PRIMARY KEY, happened DATE, at DATETIME, note TEXT)");
            s.execute("INSERT INTO events(happened,at,note) VALUES ('2027-01-01','2027-01-01 08:00:00','2027-01-01'),"+
                "('2026-12-31','2026-12-31 23:59:30.5','x'),('2026-02-03','2026-02-03 10:15:00',NULL)");
        }
        var o=new DeskOptions();
        o.datePattern="dd.MM.yyyy";o.dateTimePattern="dd.MM.yyyy HH:mm";o.sortViaOrderBy=false;
        DeskOptions.set(o);
        Desk[] holder=new Desk[1];
        try{
            try(Db db=Db.open(new Source.Login(Source.sqlite(path),""))){
                var page=db.executeConsole("SELECT happened, at, note, happened||'' AS expr FROM events",10);
                check(page.types().equals(List.of("DATE","DATETIME","TEXT","TEXT")),"console column types "+page.types());
            }
            SwingUtilities.invokeAndWait(()->{
                try{holder[0]=new Desk(new Source.Login(Source.sqlite(path),""),new Table("","events",false),"",()->{},()->{});}
                catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
            });
            Desk d=holder[0];
            try{
                for(int i=0;i<3;i++){d.worker.submit(()->{}).get();SwingUtilities.invokeAndWait(()->{});}
                SwingUtilities.invokeAndWait(()->{
                    var g=d.grid;
                    check(g.getRowCount()==3 && d.page.types().get(1).equals("DATE"),"table loaded with types "+d.page.types());
                    check(cell(g,0,1).getText().equals("01.01.2027") && cell(g,1,2).getText().equals("31.12.2026 23:59"),
                        "formatted "+cell(g,0,1).getText()+" / "+cell(g,1,2).getText());
                    check(cell(g,0,3).getText().equals("2027-01-01"),"TEXT column keeps ISO text");
                    check(g.getValueAt(0,1).equals("2027-01-01"),"the value itself is unchanged");
                    g.getRowSorter().toggleSortOrder(1);
                    check(g.getValueAt(0,1).equals("2026-02-03") && g.getValueAt(2,1).equals("2027-01-01"),
                        "sorted by date, not by its text: "+g.getValueAt(0,1)+" … "+g.getValueAt(2,1));
                    check(g.text(1,g.getValueAt(1,1)).equals("31.12.2026"),"filters and Find see the formatted text");
                });
            }finally{d.dispose();d.worker.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS);}
        }finally{DeskOptions.set(new DeskOptions());Files.deleteIfExists(path);}
    }
    static JLabel cell(Grid g,int row,int col){return (JLabel)g.prepareRenderer(g.getCellRenderer(row,col),row,col);}
    static <T> T find(java.awt.Component c,Class<T> type){
        if(type.isInstance(c))return type.cast(c);
        if(c instanceof java.awt.Container k)for(var child:k.getComponents()){var found=find(child,type);if(found!=null)return found;}
        return null;
    }
    /** Headless components have no peer, so validate() is a no-op: lay the tree out the way a layout pass would. */
    static void layout(java.awt.Component c){
        if(c instanceof java.awt.Container k){k.doLayout();for(var child:k.getComponents())layout(child);}
    }
}
