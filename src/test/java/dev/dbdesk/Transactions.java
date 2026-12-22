package dev.dbdesk;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;
import dev.dbdesk.Transaction.*;
import static dev.dbdesk.Editing.*;
import static dev.dbdesk.Integration.check;

/** A console's transactions: the mode, the isolation, Commit and Roll Back, and what closing it asks. */
public class Transactions {
    private static void on(Runnable action)throws Exception{SwingUtilities.invokeAndWait(action);}
    /** Does something in the console and waits for it. */
    private static void act(Desk d,Runnable action)throws Exception{on(action);settle(d);}
    private static void run(Desk d,String sql)throws Exception{act(d,()->{d.sql.setText(sql);d.runSql();});}
    /** Runs a console's text with every statement in it, as a selection of them all. */
    private static void script(Desk d,String sql)throws Exception{
        var plain=d.sql;
        d.sql=new Desk.SqlInput(){
            public void setText(String text){plain.setText(text);}
            public String query(){return sql;}
            public JComponent focus(){return plain.focus();}
        };
        act(d,d::runSql);
        d.sql=plain;
    }
    private static String status(Desk d)throws Exception{
        var text=new String[1];
        on(()->text[0]=d.status.getText());
        return text[0];
    }
    /** Checks the transaction, and that the buttons follow it. */
    private static void state(Desk d,boolean open,boolean failed,boolean changes,String what)throws Exception{
        on(()->{
            check(d.tx.equals(new Transaction(open,failed,changes)),what+": "+d.tx+" · "+d.status.getText());
            check(d.commit.isEnabled()==(open && !failed) && d.rollback.isEnabled()==open,what+": buttons");
        });
    }
    /** Answers the console's questions, and counts them. */
    private static AtomicInteger answer(Desk d,Boolean with){
        var asked=new AtomicInteger();
        d.choice=(title,message,yes,no)->{asked.incrementAndGet();return with;};
        return asked;
    }
    private static boolean settled(Desk d)throws Exception{
        var result=new boolean[1];
        on(()->result[0]=d.settled());
        settle(d);
        return result[0];
    }
    private static long count(Db db)throws Exception{return ((Number)db.query("SELECT count(*) FROM items",null,1).rows().getFirst()[0]).longValue();}

    /** What PostgreSQL and SQLite have in common. */
    private static void both(Source source,String password)throws Exception{
        var changed=new AtomicInteger();
        var made=new Desk[1];
        on(()->made[0]=new Desk(new Source.Login(source,password),null,"",()->{},changed::incrementAndGet));
        Desk d=made[0];
        settle(d);
        try(Db other=Db.open(new Source.Login(source,password))){
            var log=new ArrayList<String>();
            on(()->d.log=(text,error)->log.add(text));
            state(d,false,false,false,"a new console");
            check(d.transaction.getText().equals("Tx: Auto"),d.transaction.getText());
            run(d,"INSERT INTO items VALUES (1)");
            state(d,false,false,false,"auto commits by itself");
            check(count(other)==1,"written at once");

            act(d,()->d.mode(Mode.MANUAL));
            check(d.transaction.getText().equals("Tx: Manual") && log.contains("Manual transaction mode ON"),log.toString());
            state(d,false,false,false,"manual, before a statement");
            act(d,d::refresh);
            state(d,false,false,false,"reading the catalog begins nothing");
            run(d,"SELECT * FROM items");
            state(d,true,false,false,"a query opens a transaction");
            run(d,"INSERT INTO items VALUES (2)");
            state(d,true,false,true,"changes");
            check(status(d).contains("Not committed"),status(d));
            check(count(other)==1,"not seen by others");
            act(d,()->d.rollback.doClick(0));
            state(d,false,false,false,"rolled back");
            check(status(d).equals("Transaction rolled back") && log.contains("Transaction rolled back"),status(d));
            run(d,"INSERT INTO items VALUES (2)");
            act(d,()->d.commit.doClick(0));
            state(d,false,false,false,"committed");
            check(count(other)==2 && log.contains("Transaction committed"),"seen by others");

            // Typed instead of clicked.
            run(d,"INSERT INTO items VALUES (3)");
            run(d,"ROLLBACK");
            state(d,false,false,false,"typed rollback");
            run(d,"INSERT INTO items VALUES (3)");
            run(d,"commit");
            state(d,false,false,false,"typed commit");
            check(count(other)==3,"typed commit writes");

            // New objects are told to others once they are committed.
            changed.set(0);
            run(d,"CREATE TABLE later(id integer)");
            check(changed.get()==0 && d.catalog.tables().keySet().stream().anyMatch(t->t.name().equals("later")),"only this console sees it");
            act(d,()->d.finish(false));
            check(changed.get()==0 && d.catalog.tables().keySet().stream().noneMatch(t->t.name().equals("later")),"it is gone again");
            run(d,"CREATE TABLE later(id integer)");
            act(d,()->d.finish(true));
            check(changed.get()==1,"committed objects");
            run(d,"DROP TABLE later");
            run(d,"COMMIT");
            check(changed.get()==2,"committed by a statement: "+changed);

            // Switching to Auto has to end the transaction.
            run(d,"INSERT INTO items VALUES (4)");
            var asked=answer(d,null);
            act(d,()->d.mode(Mode.AUTO));
            check(asked.get()==1 && d.mode.manual(),"cancelled");
            state(d,true,false,true,"nothing happened");
            answer(d,true);
            act(d,()->d.mode(Mode.AUTO));
            check(!d.mode.manual() && count(other)==4,"committed and switched");
            state(d,false,false,false,"auto again");
            act(d,()->d.mode(Mode.MANUAL));
            run(d,"SELECT * FROM items");
            asked=answer(d,null);
            act(d,()->d.mode(Mode.AUTO));
            check(asked.get()==0 && !d.mode.manual(),"nothing to ask about after a query");

            // A transaction the user begins in Auto.
            run(d,"BEGIN");
            run(d,"INSERT INTO items VALUES (5)");
            state(d,true,false,true,"begun by a statement");
            act(d,()->d.rollback.doClick(0));
            state(d,false,false,false,"and rolled back by the button");
            check(count(other)==4,"nothing written");

            // Closing.
            act(d,()->d.mode(Mode.MANUAL));
            asked=answer(d,null);
            check(settled(d) && asked.get()==0,"nothing open");
            run(d,"SELECT * FROM items");
            check(settled(d) && asked.get()==0,"only a query");
            run(d,"INSERT INTO items VALUES (5)");
            check(!settled(d) && asked.get()==1,"stays open");
            state(d,true,false,true,"with its changes");
            answer(d,false);
            check(settled(d) && count(other)==4,"closes without them");
            run(d,"INSERT INTO items VALUES (5)");
            answer(d,true);
            check(settled(d) && count(other)==5,"closes with them");
        }finally{close(d);}
    }
    @org.junit.Test public void sqlite()throws Exception{
        Path file=Files.createTempFile("db-desk-tx",".sqlite");
        try(var c=java.sql.DriverManager.getConnection("jdbc:sqlite:"+file);var s=c.createStatement()){s.execute("CREATE TABLE items(id integer)");}
        both(Source.sqlite(file),"");
    }
    @org.junit.Test public void ends(){
        check(SqlText.ends("commit") && SqlText.ends("END TRANSACTION") && !SqlText.ends("rollback") && !SqlText.ends("ABORT"),"ends");
        check(SqlText.ends("ROLLBACK TO SAVEPOINT a")==null && SqlText.ends("SELECT 1")==null,"goes on");
        check(new Mode(true,null).isolation()==Isolation.DEFAULT,"a session without the level");
    }
    /** What does not fit on a toolbar goes to its menu, and comes back. */
    @org.junit.Test public void narrowToolbar()throws Exception{
        Path file=Files.createTempFile("db-desk-bar",".sqlite");
        Desk d=desk(Source.sqlite(file),"",null,"");
        try{
            on(()->{
                var bar=(Toolbar)d.commit.getParent();
                bar.setSize(bar.getPreferredSize());
                bar.doLayout();
                check(bar.hidden.isEmpty() && d.cancel.getWidth()>0,"all fit");
                bar.setSize(bar.getWidth()-60,bar.getHeight());
                bar.doLayout();
                check(bar.hidden.contains(d.cancel) && !bar.hidden.contains(d.transaction) && d.cancel.getWidth()==0,"the last ones wait in the menu");
                bar.setSize(bar.getPreferredSize());
                bar.doLayout();
                check(bar.hidden.isEmpty() && d.cancel.getWidth()>0,"all are back");
            });
        }finally{close(d);Files.deleteIfExists(file);}
    }
    @org.junit.Test public void session(){
        var pg=new Source("pg",true,"h",1,"d","u","");
        var mode=new Mode(true,Isolation.SERIALIZABLE);
        var back=DeskSession.read(new DeskSession(List.of(pg),List.of(new DeskSession.Tab(pg,"d",null,"x",true,null,mode))).json());
        check(back.tabs().getFirst().mode().equals(mode),"remembered");
        check(DeskSession.read(new DeskSession(List.of(pg),List.of(new DeskSession.Tab(pg,"d",null,"x",true))).json().replaceAll(",\"mode\":\\{[^}]*}",""))
            .tabs().getFirst().mode().equals(Mode.AUTO),"a session saved before modes");
    }
    @org.junit.Test public void postgres()throws Exception{
        String port=System.getenv("DESK_TEST_PORT"),password=System.getenv("DESK_TEST_PASS");
        org.junit.Assume.assumeTrue(port!=null);
        Source server=new Source("pg",true,"127.0.0.1",Integer.parseInt(port),"postgres","desk","disable"),source=server.withDatabase("desk_tx");
        try(Db admin=new Db(server.url(),server.user(),password)){
            admin.query("DROP DATABASE IF EXISTS desk_tx WITH (FORCE)",null,1);
            admin.query("CREATE DATABASE desk_tx",null,1);
            try(Db db=new Db(source.url(),source.user(),password)){
                db.query("CREATE TABLE items(id integer)",null,1);
                db.query("CREATE SCHEMA side",null,1);
                db.query("CREATE TABLE picky(id integer UNIQUE DEFERRABLE INITIALLY DEFERRED)",null,1);
            }
            both(source,password);
            only(admin,source,password);
        }finally{
            try(Db admin=new Db(server.url(),server.user(),password)){admin.query("DROP DATABASE IF EXISTS desk_tx WITH (FORCE)",null,1);}
        }
    }
    private static String shown(Desk d,String sql)throws Exception{
        run(d,sql);
        var value=new String[1];
        on(()->value[0]=d.grid.getRowCount()==0?d.status.getText():String.valueOf(d.grid.getValueAt(0,0)));
        return value[0];
    }
    /** What only PostgreSQL has. */
    private static void only(Db admin,Source source,String password)throws Exception{
        Desk d=desk(source,password,null,"");
        try(Db other=Db.open(new Source.Login(source,password))){
            other.query("DELETE FROM items",null,1);
            // A failed statement leaves a transaction that only a rollback ends.
            act(d,()->d.mode(Mode.MANUAL));
            run(d,"INSERT INTO items VALUES (1)");
            run(d,"SELECT nope");
            state(d,true,true,false,"failed");
            check(status(d).contains("nope") && status(d).contains("roll it back to go on"),status(d));
            var asked=answer(d,null);
            check(settled(d) && asked.get()==0,"nothing left to commit");
            act(d,()->d.finish(false));
            state(d,false,false,false,"usable again");
            check(shown(d,"SELECT count(*) FROM items").equals("0"),"nothing written");
            act(d,()->d.finish(true));

            // Back at a savepoint the changes made before it count again.
            script(d,"INSERT INTO items VALUES (1);SAVEPOINT a");
            run(d,"SELECT nope");
            run(d,"ROLLBACK TO a");
            run(d,"SELECT 1");
            state(d,true,false,true,"after the savepoint");
            act(d,()->d.finish(false));

            // A query that writes.
            other.query("CREATE FUNCTION add_item() RETURNS integer LANGUAGE sql AS 'INSERT INTO items VALUES (7) RETURNING id'",null,1);
            run(d,"SELECT add_item()");
            state(d,true,false,true,"a function with changes");
            act(d,()->d.finish(false));

            // The first statement of a transaction may set its isolation.
            run(d,"SET TRANSACTION ISOLATION LEVEL SERIALIZABLE");
            check(shown(d,"SHOW transaction_isolation").equals("serializable"),status(d));
            act(d,()->d.finish(false));

            // Isolation.
            for(var level:Isolation.values()){
                act(d,()->d.mode(d.mode.isolation(level)));
                check(d.mode.isolation()==level && d.mode.manual(),status(d));
                String expected=level==Isolation.DEFAULT?"read committed":level.label.toLowerCase(Locale.ROOT);
                check(shown(d,"SHOW transaction_isolation").equals(expected),level+": "+status(d));
                act(d,()->d.finish(false));
                check(shown(d,"SHOW transaction_isolation").equals(expected),level+" after a rollback: "+status(d));
            }
            act(d,()->d.mode(new Mode(true,Isolation.REPEATABLE_READ)));
            check(d.transaction.getToolTipText().contains("Repeatable Read"),d.transaction.getToolTipText());
            check(shown(d,"SELECT count(*) FROM items").equals("0"),"a snapshot");
            other.query("INSERT INTO items VALUES (1)",null,1);
            check(shown(d,"SELECT count(*) FROM items").equals("0"),"the same snapshot");
            act(d,()->d.finish(true));
            check(shown(d,"SELECT count(*) FROM items").equals("1"),"the next one");
            act(d,()->d.finish(true));

            // The rows of a result outlive the transaction.
            run(d,"SELECT generate_series(1,2500)");
            act(d,()->d.finish(true));
            act(d,()->d.navigate(1000,1000));
            on(()->check(d.grid.getValueAt(0,0).equals(1001),d.status.getText()));

            // A schema chosen inside a transaction stays after it is rolled back.
            run(d,"INSERT INTO items VALUES (2)");
            act(d,()->d.job("Selecting schema",()->{d.db.schema("side");return "side";},v->{}));
            act(d,()->d.finish(false));
            check(shown(d,"SELECT current_schema()").equals("side"),"the chosen schema");
            act(d,()->d.finish(false));

            // A commit the server refuses.
            run(d,"SET search_path TO public");
            script(d,"INSERT INTO picky VALUES (1);INSERT INTO picky VALUES (1)");
            state(d,true,false,true,"not checked yet");
            answer(d,true);
            check(!settled(d) && status(d).contains("picky_id_key"),"stays open and tells why: "+status(d));
            state(d,false,false,false,"the server ended it");

            // The connection is lost with the changes; the console stays in its mode on the new one.
            run(d,"INSERT INTO public.items VALUES (3)");
            state(d,true,false,true,"before the loss");
            admin.query("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='desk_tx' AND state LIKE 'idle in transaction%'",null,1);
            act(d,d::refresh);
            check(status(d).contains("connection was lost with the changes that were not committed"),status(d));
            state(d,false,false,false,"lost");
            check(shown(d,"SHOW transaction_isolation").equals("repeatable read"),"the same isolation");
            state(d,true,false,false,"and still manual");
            act(d,()->d.finish(false));

            // Closing while a statement runs.
            var stopped=new AtomicInteger();
            on(()->{
                d.stopRunning=()->{stopped.incrementAndGet();return false;};
                d.sql.setText("INSERT INTO items SELECT 9 FROM pg_sleep(20)");
                d.runSql();
            });
            for(int i=0;i<100 && (d.db==null || d.db.running==null);i++)Thread.sleep(20);
            on(()->check(!d.settled() && d.busy,"goes on"));
            on(()->{
                d.stopRunning=()->{stopped.incrementAndGet();return true;};
                check(d.settled() && !d.busy,"stopped: "+d.status.getText());
            });
            check(stopped.get()==2,"asked twice");
            state(d,false,false,false,"rolled back");
            check(count(other)==1,"nothing written");
        }finally{close(d);}
        // A restored console starts in its mode.
        var made=new Desk[1];
        on(()->made[0]=new Desk(new Source.Login(source,password),null,"",new Mode(true,Isolation.SERIALIZABLE),()->{},()->{}));
        settle(made[0]);
        try{
            check(made[0].transaction.getText().equals("Tx: Manual"),"restored");
            check(shown(made[0],"SHOW transaction_isolation").equals("serializable"),"restored isolation");
            state(made[0],true,false,false,"restored mode");
        }finally{close(made[0]);}
    }
}
