package dev.dbdesk;

import java.awt.event.KeyEvent;
import java.nio.file.*;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.swing.*;
import static dev.dbdesk.Db.*;
import static dev.dbdesk.Integration.check;
import static dev.dbdesk.Integration.step;

/** Statements of a console, edits of the grid, and what a data tab does when things go wrong. */
public class Editing {
    private static List<String> parts(String sql){
        return SqlText.statements(sql).stream().map(r->sql.substring(r.start(),r.end())).toList();
    }
    @org.junit.Test public void statements(){
        check(parts("SELECT 1; SELECT 2 ;\n\n;").equals(List.of("SELECT 1","SELECT 2")),"two statements");
        check(parts("SELECT ';', \"a;b\" -- x; y\n; /* ; */ SELECT 2").equals(List.of("SELECT ';', \"a;b\"","SELECT 2")),"quotes and comments");
        check(parts("DO $$ BEGIN a; b; END $$; SELECT $q$;$$;$q$").equals(List.of("DO $$ BEGIN a; b; END $$","SELECT $q$;$$;$q$")),"dollar quotes");
        String trigger="CREATE TRIGGER t AFTER INSERT ON a BEGIN UPDATE a SET x=CASE WHEN 1 THEN 2 END; DELETE FROM b; END";
        check(parts(trigger+"; SELECT 1").equals(List.of(trigger,"SELECT 1")),"trigger body");
        check(parts("BEGIN; UPDATE a SET x=1; COMMIT").size()==3,"a transaction is three statements");
        check(parts("SELECT E'it\\'s; ok'; SELECT 'it''s; ok'").size()==2,"escapes");
        check(parts("  -- only a comment\n").isEmpty(),"comments only");
        String two="SELECT 1;\n\nSELECT 2;\n";
        for(var at:Map.of(0,"SELECT 1",9,"SELECT 1",10,"SELECT 2",15,"SELECT 2",two.length(),"SELECT 2").entrySet()){
            var range=SqlText.at(two,at.getKey());
            check(two.substring(range.start(),range.end()).equals(at.getValue()),"statement at "+at);
        }
        check(SqlText.verb("/* a */ -- b\n (select 1)").equals("SELECT"),"verb");
        check(SqlText.expression("name = 'a;b' AND \"x;\" > 1 -- ;") && !SqlText.expression("1; DROP TABLE a") && !SqlText.expression("a;"),"expression");
    }
    @org.junit.Test public void brokenProfiles() throws Exception {
        var profiles=new SourceProfiles("""
            [{"name":"A","postgres":true},{"postgres":false,"database":"/tmp/x.sqlite","options":{"color":"what","timeout":0,"visibleSchemas":[null,"a"]}},null]
            """,value->{},new SourceProfiles.Shared("[]",value->{}));
        var all=List.copyOf(profiles.all());
        var a=all.get(0);
        check(all.size()==2 && a.host().isEmpty() && a.user().isEmpty() && a.port()==5432 && a.ssl().equals("prefer") && a.options()!=null,"missing fields "+a);
        var b=all.get(1);
        check(b.name().equals("/tmp/x.sqlite") && b.options().color().isEmpty() && b.options().timeout()==10 && b.options().comment().isEmpty()
            && b.options().visibleSchemas().equals(List.of("a")),"broken options "+b.options());
        check(b.url().startsWith("jdbc:sqlite:"),"usable");
        try{a.url();throw new AssertionError("a URL without a host");}
        catch(IllegalArgumentException e){check(e.getMessage().contains("A has no host"),e.getMessage());}
    }
    private static Grid grid(Object[]... rows){
        var grid=new Grid();
        grid.load(new Page(new Table("","t",false),List.of("id","name","n"),List.of(rows),false,"",List.of("INTEGER","TEXT","NUMERIC")));
        return grid;
    }
    private static void edit(Grid grid,int row,int col,String text){
        check(grid.editCellAt(row,col),"editor at "+row+","+col);
        if(text!=null)((JTextField)grid.getEditorComponent()).setText(text);
        grid.finishEdit();
    }
    @org.junit.Test public void edits() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var grid=grid(new Object[]{1,"a",10L},new Object[]{2,null,9L},new Object[]{3,"c",new java.math.BigDecimal("9.5")});
            edit(grid,1,1,null);edit(grid,0,0,null);edit(grid,2,2,null);
            check(!grid.dirty() && grid.getValueAt(1,1)==null && grid.getValueAt(0,0).equals(1),"an untouched editor changes nothing");
            edit(grid,1,1,"b");
            check(grid.pending()==1 && grid.changes().size()==1,"one edit");
            edit(grid,0,2,"100");
            check(grid.getValueAt(0,2) instanceof Number,"a number stays a number: "+grid.getValueAt(0,2).getClass());
            edit(grid,0,2,"10");
            check(grid.pending()==1,"a value typed back is no change: "+grid.changes().size());
            grid.changeSelection(0,1,false,false);
            grid.setNull();
            check(grid.getValueAt(0,1)==null && grid.pending()==2,"set NULL");
            grid.accept();
            check(!grid.dirty() && grid.changes().isEmpty(),"written edits are not edits");
            grid.changeSelection(2,1,false,false);
            check(!grid.typed((char)KeyEvent.VK_ESCAPE) && grid.typed('x') && ((JTextField)grid.getEditorComponent()).getText().equals("x"),"typing replaces");
            grid.finishEdit();
            check(grid.getValueAt(2,1).equals("x"),"typed value");
            grid.insert();
            check(grid.pending()==2 && grid.getRowCount()==4,"row added");
            grid.changeSelection(3,0,false,false);
            grid.delete();
            check(grid.pending()==1,"an added row that is deleted leaves no change: "+grid.pending());
            grid.lock(true);
            check(!grid.isCellEditable(0,1),"locked while busy");
        });
    }
    @org.junit.Test public void reloadKeepsPlace() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var rows=new ArrayList<Object[]>();
            for(int i=0;i<300;i++)rows.add(new Object[]{i,i%2==0?"even":"odd",(long)i});
            var page=new Page(new Table("","t",false),List.of("id","name","n"),rows,false,"",List.of("INTEGER","TEXT","NUMERIC"));
            var grid=new Grid();
            grid.load(page);
            var pane=new JScrollPane(grid);
            pane.setSize(300,400);
            Integration.layout(pane);
            grid.filterValues(1,Set.of("odd"));
            Integration.layout(pane);
            grid.changeSelection(60,1,false,false);
            ((JViewport)grid.getParent()).setViewPosition(new java.awt.Point(0,1500));
            grid.load(page,true);
            check(grid.getRowCount()==150 && grid.getSelectedRow()==60 && grid.getSelectedColumn()==1,"filter and selection stay");
            check(((JViewport)grid.getParent()).getViewPosition().y==1500,"scroll stays");
            grid.load(page);
            check(grid.getRowCount()==300 && ((JViewport)grid.getParent()).getViewPosition().y==0,"another page starts at the top");
        });
    }
    @org.junit.Test public void findAndCopy() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var grid=grid(new Object[]{1,"Берлин",1L},new Object[]{2,null,2L},new Object[]{3,"берег",3L});
            var bar=new FindBar(grid);
            bar.open();
            bar.field.setText("БЕР");
            bar.search();
            check(bar.count.getText().equals("2 matches"),bar.count.getText());
            bar.step(1);
            check(grid.getSelectedRow()==0 && bar.count.getText().equals("1 of 2"),"first match "+bar.count.getText());
            bar.step(1);bar.step(1);
            check(grid.getSelectedRow()==0,"around the end");
            bar.step(-1);
            check(grid.getSelectedRow()==2,"backwards");
            bar.field.setText("nothing");bar.search();
            check(bar.count.getText().startsWith("No matches"),bar.count.getText());
            bar.close();
            check(!grid.matches(0,1),"no highlight once closed");
            grid.setRowSelectionInterval(0,1);grid.setColumnSelectionInterval(1,2);
            check(grid.selectedText().equals("Берлин\t1\n\t2"),"copied text: "+grid.selectedText());
        });
    }
    @org.junit.Test public void export() throws Exception {
        var dir=Files.createTempDirectory("db-desk-export");
        try{
            SwingUtilities.invokeAndWait(()->{
                var grid=grid(new Object[]{1,"a,\"b\"\nc",1L},new Object[]{2,null,2L});
                try{for(String kind:List.of("csv","tsv","json"))grid.write(dir.resolve("t."+kind));}
                catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
            });
            check(Files.readString(dir.resolve("t.csv")).replace("\r\n","\n").equals("id,name,n\n1,\"a,\"\"b\"\"\nc\",1\n2,,2\n"),"CSV "+Files.readString(dir.resolve("t.csv")));
            check(Files.readString(dir.resolve("t.tsv")).startsWith("id\tname\tn"),"TSV");
            check(Files.readString(dir.resolve("t.json")).equals("{\"columns\":[\"id\",\"name\",\"n\"],\"rows\":[[1,\"a,\\\"b\\\"\\nc\",1],[2,null,2]]}"),"JSON "+Files.readString(dir.resolve("t.json")));
        }finally{for(String kind:List.of("csv","tsv","json"))Files.deleteIfExists(dir.resolve("t."+kind));Files.delete(dir);}
    }
    static Desk desk(Source source,String password,Table table,String sql)throws Exception{
        Desk[] made=new Desk[1];
        SwingUtilities.invokeAndWait(()->made[0]=new Desk(new Source.Login(source,password),table,sql,()->{},()->{}));
        settle(made[0]);
        return made[0];
    }
    /** Waits until the tab has done what it started, with the jobs that follow from it. */
    static void settle(Desk d)throws Exception{
        for(int i=0;i<5;i++){d.worker.submit(()->{}).get();SwingUtilities.invokeAndWait(()->{});}
    }
    static void close(Desk d)throws Exception{
        SwingUtilities.invokeAndWait(d::dispose);
        d.worker.awaitTermination(5,TimeUnit.SECONDS);
    }
    /** The IDE's editor starts with this text, and a query file is saved from that editor. */
    @org.junit.Test public void consoleKeepsWholeText() throws Exception {
        Path path=Files.createTempFile("db-desk-console",".sqlite");
        String text="-- report\nSELECT 1;\n\nSELECT 2;\n/* end */\n";
        for(String initial:List.of(text,text.replace("\n","\r\n"),"-- only a comment","")){
            Desk d=desk(Source.sqlite(path),"",null,initial);
            try{
                SwingUtilities.invokeAndWait(()->check(d.consoleText().equals(initial.replace("\r\n","\n")),"console text: "+d.consoleText()));
            }finally{close(d);}
        }
        Files.delete(path);
    }
    @org.junit.Test public void sqliteTab() throws Exception {
        Path path=Files.createTempFile("db-desk-edit",".sqlite");
        try(var c=DriverManager.getConnection("jdbc:sqlite:"+path);var s=c.createStatement()){
            s.execute("CREATE TABLE t(id INTEGER PRIMARY KEY,name TEXT)");
            s.execute("INSERT INTO t(name) VALUES ('a;b'),('c'),(NULL)");
        }
        var table=new Table("","t",false);
        Desk d=desk(Source.sqlite(path),"",table,"");
        try{
            int[] told=new int[1];
            SwingUtilities.invokeAndWait(()->{
                d.edited=()->told[0]++;
                d.filter.setText("name = 'a;b'");
            });
            step(d,d::filter);
            SwingUtilities.invokeAndWait(()->check(d.grid.getRowCount()==1,"a semicolon in a string: "+d.status.getText()));
            step(d,()->{d.filter.setText("");d.filter();});
            SwingUtilities.invokeAndWait(()->{d.grid.setValueAt("z",1,1);d.updateEdits();});
            check(told[0]==1 && d.grid.dirty() && d.status.getText().contains("1 changed row to submit"),"edit shown: "+d.status.getText());
            SwingUtilities.invokeAndWait(d::save);
            settle(d);
            SwingUtilities.invokeAndWait(()->check(!d.grid.dirty() && d.status.getText().startsWith("1 row saved") && "z".equals(d.grid.getValueAt(1,1)),d.status.getText()));
            check(told[0]==2,"written edits told: "+told[0]);
            SwingUtilities.invokeAndWait(()->{d.filter.setText("nope = 1");d.filter();});
            settle(d);
            SwingUtilities.invokeAndWait(()->check(!d.busy && d.status.getText().contains("failed") && d.grid.getRowCount()==3,"a wrong filter keeps the rows: "+d.status.getText()));
        }finally{close(d);}
        Desk console=desk(Source.sqlite(path),"",null,"");
        try{
            var log=new ArrayList<String>();
            SwingUtilities.invokeAndWait(()->{
                console.log=(text,error)->log.add((error?"! ":"")+text);
                console.sql.setText("INSERT INTO t(name) VALUES ('d')");
                console.runSql();
            });
            settle(console);
            check(log.size()==2 && log.get(1).startsWith("Affected rows: 1 in "),"log "+log);
            SwingUtilities.invokeAndWait(()->{console.sql.setText("SELEC 1");console.runSql();});
            settle(console);
            check(log.getLast().startsWith("! ") && !console.busy,"error in the log "+log);
        }finally{close(console);Files.deleteIfExists(path);}
    }
    @org.junit.Test public void postgresTab() throws Exception {
        String port=System.getenv("DESK_TEST_PORT"),password=System.getenv("DESK_TEST_PASS");
        org.junit.Assume.assumeNotNull(port);
        var server=new Source("postgres",true,"127.0.0.1",Integer.parseInt(port),"postgres","desk","disable");
        var source=server.withDatabase("desk_edit");
        try(Db admin=new Db(server.url(),server.user(),password)){
            admin.query("DROP DATABASE IF EXISTS desk_edit WITH (FORCE)",null,1);
            admin.query("CREATE DATABASE desk_edit",null,1);
            try(Db db=new Db(source.url(),source.user(),password)){
                for(String sql:List.of("CREATE TABLE items(id integer,data json,doc jsonb,spot point,price money,note xml,tags text[],big numeric)",
                    "INSERT INTO items VALUES (1,'{\"a\": 1}','{\"b\":2}','(1,2)','12.50','<a/>','{x,y}',12345678901234567890.123),(2,NULL,NULL,NULL,NULL,NULL,NULL,NULL)",
                    "CREATE MATERIALIZED VIEW cached AS SELECT id,big FROM items",
                    "CREATE UNIQUE INDEX cached_id ON cached(id)",
                    "CREATE TABLE booked(room int,during int4range,CONSTRAINT no_overlap EXCLUDE USING gist (during WITH &&))",
                    "CREATE TABLE parts(id int,made date NOT NULL) PARTITION BY RANGE (made)"))db.query(sql,null,1);
                String cached=db.ddl(new Table("public","cached",true));
                check(cached.startsWith("CREATE MATERIALIZED VIEW public.cached AS") && cached.contains("CREATE UNIQUE INDEX cached_id"),cached);
                String booked=db.ddl(new Table("public","booked",false)),parts=db.ddl(new Table("public","parts",false));
                check(booked.contains("ADD CONSTRAINT no_overlap EXCLUDE USING gist"),booked);
                check(parts.contains(") PARTITION BY RANGE (made);"),parts);
                // The DDL runs as it is, statement by statement.
                db.query("DROP TABLE booked,parts",null,1);
                for(String text:List.of(booked,parts))for(var at:SqlText.statements(text))db.query(text.substring(at.start(),at.end()),null,1);
                check(db.ddl(new Table("public","booked",false)).equals(booked),"the same again");
            }
            Desk d=desk(source,password,new Table("public","items",false),"");
            try{
                SwingUtilities.invokeAndWait(()->{
                    check(d.grid.getRowCount()==2,d.status.getText());
                    int first=d.grid.getValueAt(0,0).equals(1)?0:1;
                    d.grid.setValueAt("{\"a\": 5}",first,1);
                    d.grid.setValueAt("7",1-first,0);
                    d.save();
                });
                settle(d);
                SwingUtilities.invokeAndWait(()->check(!d.grid.dirty() && d.status.getText().startsWith("2 rows saved"),"json, money and point rows: "+d.status.getText()));
                // The server drops the connection, as after a restart: the next read opens a new one by itself.
                admin.query("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='desk_edit'",null,1);
                step(d,()->d.filter());
                SwingUtilities.invokeAndWait(()->check(d.grid.getRowCount()==2,"reconnected: "+d.status.getText()));
            }finally{close(d);}
            Desk console=desk(source,password,null,"");
            try{
                step(console,()->console.mode(Transaction.Mode.MANUAL));
                check(console.mode.manual(),"manual transactions");
                admin.query("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='desk_edit'",null,1);
                SwingUtilities.invokeAndWait(()->{console.sql.setText("INSERT INTO items(id) VALUES (9)");console.runSql();});
                settle(console);
                SwingUtilities.invokeAndWait(()->check(console.status.getText().contains("connection was lost") && console.mode.manual(),
                    "a write is not repeated on a new connection: "+console.status.getText()));
                step(console,()->{console.sql.setText("SELECT count(*) FROM items");console.runSql();});
                SwingUtilities.invokeAndWait(()->check(console.grid.getValueAt(0,0).equals(2L),"nothing was written twice, or at all"));
                int[] place={-1};
                var plain=console.sql;
                console.sql=new Desk.SqlInput(){
                    public void setText(String text){plain.setText(text);}
                    public String query(){return "SELECT 1;\nSELECT nope";}
                    public JComponent focus(){return plain.focus();}
                    public void failure(int offset){place[0]=offset;}
                };
                SwingUtilities.invokeAndWait(console::runSql);
                settle(console);
                check(place[0]==17,"the error's place in the text: "+place[0]);
            }finally{close(console);}
        }finally{
            try(Db admin=new Db(server.url(),server.user(),password)){admin.query("DROP DATABASE IF EXISTS desk_edit WITH (FORCE)",null,1);}
        }
    }
}
