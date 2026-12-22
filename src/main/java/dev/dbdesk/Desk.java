package dev.dbdesk;


import javax.swing.*;

import java.awt.*;
import java.awt.event.*;
import java.sql.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static dev.dbdesk.Db.*;
import static dev.dbdesk.Ui.*;

final class Desk extends JPanel {
    final Table target;
    final Runnable changed;

    final Status status=new Status();
    private final Progress progress=new Progress();
    final FindBar findBar;
    final List<Pagination> pagers=new ArrayList<>();
    Consumer<Page> repage=p->{};
    boolean hasResult;
    final JTextField filter=expression("WHERE"),orderBy=expression("ORDER BY");
    final JButton historyButton=button("History",this::history),schemaButton=textButton("main",this::selectSchema);
    final List<String> recent=new ArrayList<>();
    boolean inline=true;
    /** How the console works with transactions; set again on a new connection. */
    volatile Transaction.Mode mode;
    /** The console's transaction after its last job. */
    Transaction tx=Transaction.NONE;
    /** Runs on the EDT when the user chose another mode or isolation. */
    Runnable modeChanged=()->{};
    /** The name of the tab, for questions about it. */
    String title="this console";
    final JButton transaction=textButton("",this::transactions);
    final JButton commit=button("Commit",()->finish(true)),rollback=button("Roll Back",()->finish(false));
    /** Asks for one of two ways: true, false, or null for neither. */
    interface Choice{Boolean ask(String title,String message,String yes,String no);}
    Choice choice=(title,message,yes,no)->choose(this,title,message,yes,no);
    java.util.function.BooleanSupplier stopRunning=()->confirm(this,"Current Transaction",
        "A statement of "+title+" is still running.\nStop it and roll back the current transaction?","Stop and Roll Back");
    final JButton plan=button("Explain Plan",this::explain);
    Runnable toggleResults=()->{};
    Consumer<Page> publish=p->{};
    /** Takes a line for each statement of the console: what ran, and what came of it. */
    interface Log{void add(String text,boolean error);}
    Log log=(text,error)->{};
    /** Runs on the EDT when the number of rows edited but not written changes. */
    Runnable edited=()->{};
    String ordering="";
    final Grid grid=new Grid();
    interface SqlInput {
        void setText(String text);
        /** The selected text, or the statement at the caret when nothing is selected. */
        String query();
        /** The whole text, whatever is selected. */
        default String text(){return query();}
        JComponent focus();
        default void clearMark(){}
        /** Marks the last {@link #query} as executed. */
        default void success(){}
        /** Marks the place in the last {@link #query} where the database found an error, counted from 0. */
        default void failure(int offset){}
        default void dispose(){}
    }
    SqlInput sql;
    /** The whole text of the console, not only the statement at the caret, with the line ends the IDE's editor takes. */
    String consoleText(){return sql.text().replace("\r\n","\n").replace('\r','\n');}
    /** Runs on the EDT after each change of the console text. */
    Runnable textChanged=()->{};
    final JPanel console=new JPanel(new BorderLayout());
    final Set<String> words=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread thread=new Thread(r,"DB Desk JDBC");
        thread.setDaemon(true);
        return thread;
    });
    final Catalog empty=new Catalog(Map.of(),Map.of());
    private final Source.Login login;
    /** The connection, used on the worker; null before it is made, and after it was lost. */
    volatile Db db;
    /** The schema chosen in the toolbar, set again on a new connection; null for the data source's own. */
    private volatile String schema;
    /** Whether the user asked to stop the job that is running. */
    private volatile boolean stopping;
    volatile boolean disposed;
    boolean busy;
    Source active;
    Catalog catalog=empty;
    Page page;
    long offset;
    String condition="";
    int size;
    final JButton refresh=button("Refresh",this::refresh);

    final JButton execute=button("▶ Run",this::runSql);
    final JButton cancel=button("Stop",this::cancel);
    final JButton apply=button("Apply",this::apply);
    final JButton insert=button("+ Row",grid::insert);
    final JButton delete=button("− Row",grid::delete);
    final JButton revert=button("Revert",()->{grid.load(page,true);updateEdits();});
    final JButton export=button("Export…",()->export(grid,this));
    final JButton where=button("Filter",this::filter);
    Desk(Source.Login login,Table target,String initial,Runnable newConsole,Runnable changed){
        this(login,target,initial,Transaction.Mode.AUTO,newConsole,changed);
    }
    Desk(Source.Login login,Table target,String initial,Transaction.Mode mode,Runnable newConsole,Runnable changed) {
        super(new BorderLayout());
        this.mode=mode;
        this.target=target;
        this.login=login;
        size=target==null?DeskOptions.now().consolePageSize:DeskOptions.now().tablePageSize;
        this.changed=changed;
        this.active=login.source();
        findBar=new FindBar(grid);
        status.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,0,line()),pad(4,10,4,8)));
        JPanel filters=new JPanel(new GridBagLayout());
        filters.setBorder(BorderFactory.createMatteBorder(0,0,1,0,line()));
        var cell=new GridBagConstraints();
        cell.fill=GridBagConstraints.BOTH;
        cell.weightx=0.55;
        filters.add(expressionBar("WHERE",filter,true,this::filter),cell);
        cell.weightx=0.45;
        filters.add(expressionBar("ORDER BY",orderBy,false,this::filter),cell);
        filter.addActionListener(e->filter());orderBy.addActionListener(e->filter());
        JPanel results=new JPanel(new BorderLayout());
        JScrollPane viewport=scroll(grid);
        viewport.setRowHeaderView(grid.numbers());
        viewport.setCorner(JScrollPane.UPPER_LEFT_CORNER,corner());
        results.add(findBar,BorderLayout.NORTH);
        results.add(Pagination.overlay(this,viewport));
        results.setMinimumSize(new Dimension(px(250),px(80)));
        JPanel right=new JPanel(new BorderLayout());
        JPanel actions=bar();
        if(target!=null){
            grid.serverSort=this::sort;
            grid.getModel().addTableModelListener(e->SwingUtilities.invokeLater(this::updateEdits));
            grid.getSelectionModel().addListSelectionListener(e->updateEdits());
            actions.add(tool(refresh,"refresh","Refresh"));
            actions.add(tool(historyButton,"history","Recent Filters"));
            actions.add(tool(cancel,"stop","Stop Query"));
            actions.add(separator());
            actions.add(tool(insert,"add","Add Row"));
            actions.add(tool(delete,"delete","Delete Selected Rows"));
            actions.add(tool(revert,"revert","Revert Changes"));
            actions.add(tool(apply,"apply","Submit Changes"));
            actions.add(separator());
            actions.add(textButton("DDL",this::ddl));
            actions.add(tool(button("Find",this::find),"search","Find in Data"));
            var bar=(FlatButton)button("Filters",()->{});
            Runnable shown=()->bar.wash(filters.isVisible()?mix(toolbar(),editorText(),dark()?14:10):null);
            bar.addActionListener(e->{
                filters.setVisible(!filters.isVisible());
                shown.run();
                if(filters.isVisible())filter.requestFocusInWindow();
            });
            actions.add(tool(bar,"filter","Filter and Order Bar"));
            shown.run();
            actions.add(separator());
            actions.add(tool(export,"export","Export Data…"));
            actions.add(tool(button("Console",newConsole),"console","New Query Console"));
        }else{
            actions.add(tool(execute,"connect","Execute Statement or Selection (Ctrl/⌘ Enter)"));
            actions.add(separator());
            actions.add(tool(historyButton,"history","Query History"));
            actions.add(tool(plan,"plan","Explain Plan"));
            JButton options=tool(button("",()->{}),"settings","Console Options");
            options.addActionListener(event->{
                var menu=new DeskMenu();
                menu.add("New Query Console","console",newConsole);
                menu.add("Refresh Schema","refresh",this::refresh);
                menu.add("Export Data…","export",export::doClick);
                menu.show(options,0,options.getHeight());
            });
            actions.add(options);
            actions.add(separator());
            actions.add(tool(button("Results",()->toggleResults.run()),"layout","Show Results Below the Query"));
            actions.add(separator());
            ((FlatButton)transaction).dropdown();
            showMode();
            actions.add(transaction);
            actions.add(tool(commit,"commit","Commit"));
            actions.add(tool(rollback,"rollback","Roll Back"));
            actions.add(separator());
            actions.add(tool(cancel,"stop","Stop Query"));
        }
        JPanel top=new JPanel(new BorderLayout());
        top.add(actions);
        if(target==null && active.postgres()){
            schemaButton.setText(active.options().schema().isBlank()?"public":active.options().schema());
            schemaButton.setIcon(icon("schema"));
            schemaButton.setToolTipText("Current Schema");
            ((FlatButton)schemaButton).dropdown();
            var schemas=bar();
            schemas.add(schemaButton);
            top.add(schemas,BorderLayout.EAST);
        }
        top.add(progress,BorderLayout.SOUTH);
        right.add(top,BorderLayout.NORTH);
        if(target==null){
            var text=new JTextArea(initial);
            sql=new SqlInput(){
                public String query(){
                    if(text.getSelectedText()!=null)return text.getSelectedText();
                    var at=SqlText.at(text.getText(),text.getCaretPosition());
                    return at==null?"":text.getText().substring(at.start(),at.end());
                }
                public String text(){return text.getText();}
                public void setText(String value){text.setText(value);}
                public JComponent focus(){return text;}
            };
            console.add(text);
            JSplitPane split=split(JSplitPane.VERTICAL_SPLIT,console,results,px(180));
            toggleResults=()->{
                inline=!inline;
                results.setVisible(inline);
                split.setDividerSize(inline?px(5):0);
                split.setDividerLocation(inline?px(180):Integer.MAX_VALUE);
            };
            right.add(split);
        } else {
            JPanel table=new JPanel(new BorderLayout());
            table.add(filters,BorderLayout.NORTH);
            table.add(results);
            right.add(table);
        }
        if(!GraphicsEnvironment.isHeadless())DeskMenu.installGridMenu(this,newConsole);

        add(right);
        add(status,BorderLayout.SOUTH);
        grid.onFilter=()->{if(page!=null && !busy)describe();};
        connect();
    }
    /** The corner above the row numbers, in the color of the header beside it. */
    static JComponent corner(){
        var corner=new JPanel(){
            @Override public Color getBackground(){return header();}
        };
        corner.setBorder(BorderFactory.createMatteBorder(0,0,1,0,gridLine()));
        return corner;
    }
    private void connect(){
        job(db==null?"Connecting":"Loading",this::readCatalog,c->{
            catalog=c;
            complete(c);
            if(target!=null)browse(target,condition,offset);
            else {info("Connected · "+active.database());sql.focus().requestFocusInWindow();}
        });
    }

    /** Runs on the worker. */
    private Catalog readCatalog()throws SQLException{return db.aside(()->db.catalog());}
    /** A button with text in a toolbar. */
    static JButton textButton(String label,Runnable action){
        var b=new FlatButton(label);
        b.addActionListener(e->action.run());
        b.flatten();
        b.setBorder(pad(0,7,0,7));
        return b;
    }
    static JTextField expression(String name){
        JTextField f=new JTextField(){
            @Override public Color getBackground(){return editorBackground();}
            @Override public Color getForeground(){return editorText();}
            @Override public Font getFont(){return mono();}
        };
        f.setBorder(null);
        f.getAccessibleContext().setAccessibleName(name);
        return f;
    }
    /** An expression after its keyword, with a button that clears it and reads the rows again. */
    private static JPanel expressionBar(String name,JTextField f,boolean divided,Runnable apply){
        JPanel p=new JPanel(new BorderLayout(px(8),0)){
            @Override public Color getBackground(){return editorBackground();}
        };
        p.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,0,divided?1:0,line()),pad(1,10,1,3)));
        var keyword=new JLabel(name){
            @Override public Color getForeground(){return muted();}
            @Override public Font getFont(){return mono();}
        };
        keyword.setLabelFor(f);
        var clear=tool(button("",()->{f.setText("");apply.run();f.requestFocusInWindow();}),"close","Clear");
        clear.setVisible(false);
        f.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            void show(){clear.setVisible(f.getDocument().getLength()>0);}
            public void insertUpdate(javax.swing.event.DocumentEvent e){show();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){show();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){}
        });
        p.add(keyword,BorderLayout.WEST);
        p.add(f);
        p.add(clear,BorderLayout.EAST);
        p.setPreferredSize(new Dimension(1,px(30)));
        return p;
    }
    void history(){
        if(recent.isEmpty()){info(target==null?"No queries run yet":"No filters used yet");return;}
        var menu=new DeskMenu();
        for(String text:recent){
            String line=text.strip().replaceAll("\\s+"," ");
            menu.add(line.length()>80?line.substring(0,80)+"…":line,"history",()->{
                if(target==null)sql.setText(text);
                else{filter.setText(text);filter();}
            });
        }
        menu.show(historyButton,0,historyButton.getHeight());
    }
    void remember(String text){
        if(text.isBlank())return;
        recent.remove(text);recent.addFirst(text);
        while(recent.size()>DeskOptions.now().filterHistory)recent.removeLast();
    }
    void ddl(){
        if(target!=null)job("Loading DDL",()->db.ddl(target),s->{describe();DdlView.show(this,active,target,s);});
    }
    void selectSchema(){
        if(busy)return;
        var popup=new DeskMenu();
        catalog.schemaNames().forEach(name->
            popup.add(name,name.equals(schemaButton.getText())?"check":"schema",()->job("Selecting schema",()->{
                db.schema(name);return name;
            },value->{schema=value;schemaButton.setText(value);info("Schema · "+value);})));
        popup.show(schemaButton,0,schemaButton.getHeight());
    }
    void find(){findBar.open();}
    /** Exports a grid's rows, and says so in the status. */
    void export(Grid from,Component parent){
        try{
            String done=from.export(parent,target==null?"result":target.name());
            if(done!=null)info(done);
        }catch(java.io.IOException | RuntimeException e){error("Export failed · "+message(e));}
    }
    void sort(int col){
        if(busy || page==null)return;
        String id=quote(page.names().get(col));
        String order=ordering.equals(id+" ASC")?id+" DESC":ordering.equals(id+" DESC")?"":id+" ASC";
        browse(target,condition,order,0);
    }
    static JComponent separator(){
        var line=new JComponent(){
            @Override protected void paintComponent(Graphics g){g.setColor(line());g.fillRect(getWidth()/2,0,1,getHeight());}
        };
        line.setPreferredSize(new Dimension(px(9),px(18)));
        return line;
    }
    /** A toolbar: every one has the same height and margins. */
    static JPanel bar(){return new Toolbar();}
    static JButton button(String name,Runnable action){
        JButton b=new FlatButton(name);
        b.addActionListener(e->action.run());
        return b;
    }
    void update(){
        boolean live=!busy;
        boolean table=live && page!=null && page.table()!=null;

        progress.busy(busy);
        refresh.setEnabled(live);
        cancel.setEnabled(busy);
        execute.setEnabled(live);
        transaction.setEnabled(live);
        commit.setEnabled(live && tx.open() && !tx.failed());
        rollback.setEnabled(live && tx.open());
        schemaButton.setEnabled(live);
        plan.setEnabled(live);
        grid.lock(busy);
        pagers.forEach(Pagination::refresh);
        export.setEnabled(live && page!=null && !page.names().isEmpty());
        where.setEnabled(table);
        insert.setEnabled(table && grid.editable);
        updateEdits();
        if(live && idle!=null){idle.complete(null);idle=null;}
    }
    private int pending;
    void updateEdits(){
        boolean enabled=grid.editable && !busy && page!=null && !active.options().readOnly();
        boolean dirty=enabled && grid.dirty();
        apply.setEnabled(dirty);revert.setEnabled(dirty);
        ((FlatButton)apply).wash(dirty?alpha(accent(),0.28f):null);
        delete.setEnabled(enabled && grid.getSelectedRowCount()>0);
        if(!busy && pending!=grid.pending()){
            pending=grid.pending();
            if(page!=null)describe();
            edited.run();
        }
    }
    void info(String message){status.info(message);}
    void error(String message){status.error(message);}
    /** Runs on the worker: opens the connection if there is none, as before the first job or after it was lost. */
    private void open()throws Exception{
        if(db!=null)return;
        var opened=Db.open(login);
        try{
            if(schema!=null)opened.schema(schema);
            if(target==null)opened.mode(mode);
        }catch(SQLException e){opened.close();throw e;}
        db=opened;
    }
    /** Runs on the worker: forgets the connection if the error means that it is gone. */
    private boolean drop(Exception e){
        var gone=db;
        if(gone==null || !gone.lost(e))return false;
        db=null;
        try{gone.close();}catch(SQLException ignored){}
        return true;
    }
    /** Runs on the worker: the console's transaction as a job left it. */
    private Transaction transactionNow(){
        if(target!=null || db==null)return Transaction.NONE;
        try{return db.transaction();}
        // It cannot be asked: what is open may only be rolled back.
        catch(SQLException e){return drop(e)?Transaction.NONE:new Transaction(true,true,false);}
    }
    /** Reads the catalog or a table's rows: when the connection was lost, as after a long pause, does it on a new one. */
    <T> void job(String label,Callable<T> work,Consumer<T> done){job(label,work,done,null,true);}
    private String running="";
    /** Says what is running once it takes a moment, so that quick requests do not make the status flicker. */
    private final javax.swing.Timer announce=new javax.swing.Timer(200,e->{if(busy && !disposed)info(running);});
    {announce.setRepeats(false);}
    /**
     * Runs {@code work} on the worker with a connection, then {@code done} on the EDT. A failure shows in the status and
     * goes to {@code failed}, if any. {@code again} is whether the work may run a second time on a new connection:
     * not when it writes, or when it needs what the lost session had, as an open transaction does.
     */
    <T> void job(String label,Callable<T> work,Consumer<T> done,Consumer<Throwable> failed,boolean again){
        if(busy || disposed) return;
        busy=true;
        stopping=false;
        var before=tx;
        update();
        running=label+"…";
        announce.restart();
        worker.execute(()->{
            if(disposed)return;
            try {
                T value;
                open();
                try{value=work.call();}
                catch(Exception e){
                    if(!drop(e))throw e;
                    if(!again || before.open() || stopping)throw new SQLException("The connection was lost"+
                        (before.changes()?" with the changes that were not committed":"")+". The next request opens a new one.",e);
                    open();
                    value=work.call();
                }
                T result=value;
                var now=transactionNow();
                SwingUtilities.invokeLater(()->{
                    if(disposed) return;
                    busy=false;
                    tx=now;
                    announce.stop();
                    try{done.accept(result);}finally{update();}
                });
            } catch(Throwable e) { // an OutOfMemoryError too: the tab must not stay busy
                var now=transactionNow();
                boolean closed=db==null;
                SwingUtilities.invokeLater(()->{
                    if(disposed) return;
                    busy=false;
                    tx=now;
                    announce.stop();
                    // A new connection starts without the transaction and the result of the lost one.
                    if(closed)hasResult=uncommittedObjects=false;
                    String next=tx.failed()?"The transaction failed: roll it back to go on":"";
                    if(stopping)info(label+" stopped"+(next.isEmpty()?"":" · "+next));
                    else error(label+" failed · "+message(e)+(next.isEmpty()?"":"\n"+next));
                    if(page==null)grid.hint(stopping?null:label+" failed\n"+message(e).lines().findFirst().orElse("")+
                        (target==null?"":"\nRefresh to try again"));
                    try{if(failed!=null)failed.accept(e);}finally{update();}
                });
            }
        });
    }
    private void showMode(){
        transaction.setText("Tx: "+mode);
        transaction.setToolTipText("Tx Mode ("+mode+")"+(active.postgres()?", Tx Isolation ("+mode.isolation().label+")":""));
        transaction.revalidate();
    }
    /** Whether the edits may be lost: there are none, or the user agrees. */
    boolean discard(){
        grid.finishEdit();
        int rows=grid.pending();
        return rows==0 || confirm(this,"Discard Changes",
            (rows==1?"One changed row of ":rows+" changed rows of ")+target+(rows==1?" is":" are")+" not submitted yet.","Discard","Keep Editing");
    }
    void refresh(){
        if(busy || !discard()) return;
        if(page==null && target!=null){connect();return;}
        job("Refreshing",this::readCatalog,c->{
            catalog=c;
            complete(c);
            if(target!=null){grid.load(page,true);browse(target,condition,offset);}
            else info("Schema refreshed");
        });
    }
    void complete(Catalog data){
        words.clear();
        Collections.addAll(words,"SELECT","FROM","WHERE","ORDER BY","GROUP BY","JOIN","LIMIT","INSERT","UPDATE","DELETE","CREATE TABLE");
        data.tables().forEach((t,cols)->{
            words.add(t.name());
            cols.forEach(c->words.add(c.name()));
        });

    }
    void filter(){ if(where.isEnabled()) browse(page.table(),filter.getText(),orderBy.getText(),0); }
    void browse(Table t,String clause,long start){browse(t,clause,ordering,start);}
    void browse(Table t,String clause,String order,long start){browse(t,clause,order,start,size);}
    void navigate(long start,int limit){
        if(busy || disposed || page==null || limit<=0)return;
        if(target!=null){browse(target,condition,ordering,start,limit);return;}
        if(!hasResult)return;
        hasResult=false;
        job("Reading results",()->db.consolePage(start,limit),slice->{
            hasResult=true;
            size=limit;
            offset=slice.offset();
            result(slice.page(),false);
            repage.accept(page);
        },null,false);
    }
    void browse(Table t,String clause,String order,long start,int limit){
        if(busy || !discard()) return;
        if(!t.virtual() && !catalog.tables().containsKey(t)){
            error("Reading failed · "+t+" no longer exists");
            grid.hint(t+" no longer exists");
            return;
        }
        if(!SqlText.expression(clause) || !SqlText.expression(order)) {
            error("Use one expression without a semicolon");
            return;
        }
        // The same rows read again stay where they are; other rows start at the top.
        boolean stay=page!=null && start==offset && limit==size && clause.equals(condition) && order.equals(ordering);
        job("Reading "+t,()->db.tablePage(t,catalog.tables().getOrDefault(t,List.of()),clause,order,start,limit),slice->{
            size=limit;
            offset=slice.offset();
            condition=clause;
            ordering=order;
            grid.order=order;
            remember(clause);
            if(!orderBy.hasFocus())orderBy.setText(order);
            if(!filter.hasFocus())filter.setText(clause);
            result(slice.page(),stay);
        });
    }
    void result(Page p,boolean stay){
        page=p;
        grid.start=offset;
        grid.fields=p.table()==null?List.of():catalog.tables().getOrDefault(p.table(),List.of());
        grid.load(p,stay);
        if(active.options().readOnly())grid.editable=false;
        describe();
    }
    /** News to say once before the description of the rows, such as that the changes were written. */
    private String news="";
    /** Describes the rows in the status, and an empty page in the grid. */
    private void describe(){
        int count=page.rows().size(),shown=grid.getRowCount(),edits=grid.pending();
        grid.hint(!page.message().isEmpty()?null:count>0?"All rows are hidden by the local filter":
            condition.isBlank() || target==null?"No rows":"No rows match the filter");
        var parts=new ArrayList<String>();
        if(!news.isEmpty())parts.add(news);
        news="";
        if(!page.message().isEmpty()){
            parts.add(page.message());
            if(!took.isEmpty())parts.add(took);
        }else{
            parts.add(count==0?"No rows":"Rows "+(offset+1)+"–"+(offset+count)+(page.more()?", more available":""));
            if(!grid.allowed.isEmpty())parts.add(shown+" shown by the local filter");
            parts.add(page.names().size()+(page.names().size()==1?" column":" columns"));
            if(!took.isEmpty())parts.add(took);
            if(edits>0)parts.add(edits+(edits==1?" changed row":" changed rows")+" to submit");
            else if(target!=null && !grid.editable)parts.add("Read only");
        }
        if(tx.changes())parts.add("Not committed");
        info(String.join(" · ",parts));
    }
    void transactions(){
        var menu=new DeskMenu();
        menu.heading("Transaction Mode");
        menu.choice("Auto",!mode.manual(),()->mode(mode.manual(false)));
        menu.choice("Manual",mode.manual(),()->mode(mode.manual(true)));
        if(active.postgres()){
            menu.heading("Transaction Isolation");
            for(var level:Transaction.Isolation.values())menu.choice(level.label,mode.isolation()==level,()->mode(mode.isolation(level)));
        }
        menu.show(transaction,0,transaction.getHeight());
    }
    /** Switches the transaction mode or the isolation; asks what to do with changes that this would have to end. */
    void mode(Transaction.Mode next){
        if(busy || disposed || next.equals(mode))return;
        var was=mode;
        Boolean end=null;
        // SQLite's driver begins a manual transaction itself, which it cannot do inside the user's own.
        if(tx.open() && (was.ends(next) || !active.postgres())){
            end=tx.changes()?choice.ask("Current Transaction","Commit current transaction?","Commit","Roll Back"):Boolean.valueOf(!tx.failed());
            if(end==null || busy)return;
        }
        var commit=end;
        boolean ended=commit!=null && tx.changes();
        if(!active.postgres())hasResult=false;
        job("Transaction",()->{
            if(commit!=null)db.finish(commit);
            db.mode(next);
            return true;
        },done->{
            mode=next;
            showMode();
            if(ended)log(commit?"Transaction committed":"Transaction rolled back",false);
            String news=was.isolation()!=next.isolation()?"Transaction isolation level switched to "+next.isolation().label:
                "Manual transaction mode "+(next.manual()?"ON":"OFF");
            log(news,false);
            info((ended?commit?"Committed · ":"Rolled back · ":"")+news);
            modeChanged.run();
            if(commit!=null)ended(commit);
        },e->log(message(e),true),true);
    }
    private boolean finished;
    /** Commits the open transaction or rolls it back. */
    void finish(boolean commit){
        finished=false;
        if(busy || disposed || !tx.open())return;
        if(!active.postgres())hasResult=false;
        job(commit?"Commit":"Rollback",()->{db.finish(commit);return true;},done->{
            finished=true;
            String news=commit?"Transaction committed":"Transaction rolled back";
            log(news,false);
            info(news);
            ended(commit);
        },e->log(message(e),true),false);
    }
    /** Whether the open transaction changed the objects of the database, which others see once it is committed. */
    private boolean uncommittedObjects;
    private void ended(boolean commit){
        if(!uncommittedObjects)return;
        uncommittedObjects=false;
        if(commit){changed.run();return;}
        String said=status.getText();
        job("Refreshing schema",this::readCatalog,c->{catalog=c;complete(c);info(said);});
    }
    /** Whether a statement of the user is running, rather than a job of the plugin. */
    private boolean executing;
    private CompletableFuture<Void> idle;
    /** Waits on the EDT for the jobs that run; false when the user stopped waiting for them. */
    private boolean idle(String title){
        if(!busy)return true;
        if(idle==null)idle=new CompletableFuture<>();
        await(this,title,idle);
        return !busy;
    }
    /**
     * Whether the console may close. It asks what to do with changes that are not committed, and does it; an open
     * transaction that changed nothing ends without a question.
     */
    boolean settled(){
        if(disposed || target!=null)return true;
        if(busy && !executing && tx.open() && !idle("Reading Schema"))return false;
        if(busy && executing && (tx.open() || mode.manual())){
            if(!stopRunning.getAsBoolean())return false;
            cancel();
            if(!idle("Stopping Statement"))return false;
            finish(false);
            return idle("Rolling Back");
        }
        if(!tx.changes())return true;
        Boolean commit=choice.ask("Current Transaction","The connection of "+title+" will be closed.\nCommit current transaction?","Commit","Roll Back");
        if(commit==null || busy)return false;
        finish(commit);
        return idle(commit?"Committing":"Rolling Back") && (finished || !commit);
    }
    void explain(){
        String query=sql.query();
        var statements=SqlText.statements(query);
        if(statements.size()!=1 || !Set.of("SELECT","WITH","VALUES","TABLE","INSERT","UPDATE","DELETE","MERGE").contains(verb(query,statements.getFirst()))){
            info("Put the caret in one SELECT, INSERT, UPDATE or DELETE statement to explain it");return;
        }
        executeQuery(query,statements,active.postgres()?"EXPLAIN ":"EXPLAIN QUERY PLAN ");
    }
    private static String verb(String text,SqlText.Range at){return SqlText.verb(text.substring(at.start(),at.end()));}
    void runSql(){
        if(busy)return;
        String query=sql.query();
        var statements=SqlText.statements(query);
        if(statements.isEmpty()){info("Nothing to execute");return;}
        executeQuery(query,statements,"");
    }
    /** Statements after which the objects of the database are the same. */
    private static final Set<String> DATA=Set.of("SELECT","WITH","VALUES","TABLE","INSERT","UPDATE","DELETE","MERGE","SET","RESET","SHOW",
        "EXPLAIN","ANALYZE","VACUUM","BEGIN","START","COMMIT","END","SAVEPOINT","RELEASE","TRUNCATE","LISTEN","NOTIFY","LOCK","COPY","PRAGMA");
    private String took="";
    /** How long something took, for people. */
    static String duration(long nanos){
        long ms=nanos/1_000_000;
        return ms<1000?ms+" ms":ms<60_000?String.format(Locale.ROOT,"%.1f s",ms/1000.0):ms/60_000+" min "+ms/1000%60+" s";
    }
    private record Run(Page page,String took){}
    /**
     * Runs the statements one after another until one fails, and shows the rows of the last one that has some. The
     * places in {@code statements} are those in {@code query}, the text the input marks.
     */
    private void executeQuery(String query,List<SqlText.Range> statements,String prefix){
        if(busy || disposed)return;
        remember(query.strip());
        sql.clearMark();
        hasResult=false;
        int limit=size;
        int[] current={0};
        executing=true;
        boolean schemaChanged=statements.stream().anyMatch(at->!DATA.contains(verb(query,at))) && prefix.isEmpty();
        job("Executing SQL",()->{
            Page last=null;
            long started=System.nanoTime();
            for(;current[0]<statements.size();current[0]++){
                var at=statements.get(current[0]);
                String text=prefix+query.substring(at.start(),at.end());
                long start=System.nanoTime();
                log(text,false);
                Page p=db.executeConsole(text,limit);
                String count=p.names().isEmpty()?p.message():p.rows().size()+(p.more()?"+":"")+(p.rows().size()==1?" row":" rows");
                log(count+" in "+duration(System.nanoTime()-start),false);
                last=p;
            }
            return new Run(last,duration(System.nanoTime()-started));
        },run->{
            executing=false;
            var p=run.page;
            hasResult=!p.names().isEmpty();
            offset=0;
            took=run.took;
            if(statements.size()>1)news=statements.size()+" statements";
            result(p,false);
            sql.success();
            publish.accept(p);
            boolean stale=schemaChanged || uncommittedObjects && !tx.open();
            uncommittedObjects=tx.open() && (schemaChanged || uncommittedObjects);
            if(stale)job("Refreshing schema",this::readCatalog,c->{
                catalog=c;
                complete(c);
                if(!uncommittedObjects)changed.run();
                describe();
            });
        },e->{
            executing=false;
            if(schemaChanged && tx.open())uncommittedObjects=true;
            log(stopping?"Stopped":message(e),true);
            int position=Db.position(e);
            var at=statements.get(Math.min(current[0],statements.size()-1));
            if(position>prefix.length() && !stopping)sql.failure(at.start()+position-1-prefix.length());
            publish.accept(null);
        },false);
    }
    private void log(String text,boolean error){SwingUtilities.invokeLater(()->{if(!disposed)log.add(text,error);});}
    void apply(){
        grid.finishEdit();
        int rows=grid.pending();
        if(busy || rows==0) return;
        if(confirm(this,"Submit Changes","Write "+(rows==1?"one changed row":rows+" changed rows")+" to "+page.table()+"?","Submit"))save();
    }
    /** Writes the edits, then reads the page again where it is. */
    void save(){
        var changes=grid.changes();
        if(changes.isEmpty()){grid.load(page,true);return;}
        job("Saving",()->{db.apply(page.table(),page.names(),page.types(),changes);return true;},v->{
            grid.accept();
            pending=0;
            edited.run();
            news=changes.size()+(changes.size()==1?" row saved":" rows saved");
            browse(page.table(),condition,offset);
        },null,false);
    }
    void cancel(){
        stopping=busy;
        Db current=db;
        Statement statement=current==null?null:current.running;
        if(statement!=null) Thread.startVirtualThread(()->{
            try { statement.cancel(); } catch(SQLException ignored) {}
        });
    }
    void dispose(){
        if(disposed)return;
        disposed=true;
        announce.stop();
        if(sql!=null)sql.dispose();
        cancel();
        worker.execute(()->{
            if(db==null)return;
            try(Db current=db){
                if(!current.connection.getAutoCommit())current.connection.rollback();
            }catch(SQLException ignored){}
        });
        worker.shutdown();
    }
}
