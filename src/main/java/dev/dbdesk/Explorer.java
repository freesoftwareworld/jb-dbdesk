package dev.dbdesk;

import com.intellij.ide.plugins.DynamicPluginListener;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectCloseListener;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.DoubleClickListener;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.SearchTextField;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static dev.dbdesk.Db.*;

import static dev.dbdesk.Ui.*;

final class Explorer extends JPanel {
    final Project project;
    final SourceProfiles profiles;
    /** The virtual views of this project's databases, in .idea next to the data sources. */
    final VirtualViews virtualViews;
    final Runnable syncProfiles=this::syncProfiles;
    final DefaultMutableTreeNode root=new DefaultMutableTreeNode();
    final DefaultTreeModel model=new DefaultTreeModel(root);
    final Tree tree=new Tree(model);
    final SearchTextField search=new SearchTextField();
    final Status status=new Status();
    private final Progress progress=new Progress();
    final Map<Source,String> passwords=new HashMap<>();
    final Map<Source,Catalog> schemas=new HashMap<>();
    final Map<Source,List<String>> databases=new LinkedHashMap<>();
    final Map<Source,List<DbEditorProvider.Tab>> editors=new HashMap<>();
    final ExecutorService worker=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"DB Desk metadata");t.setDaemon(true);return t;
    });
    boolean rebuilding,disposed,busy;
    int consoles;
    /** Tabs of the last session whose data source is not connected yet, and the data sources to reconnect. */
    final List<DeskSession.Tab> pending=new ArrayList<>();
    final Set<Source> pendingSources=new LinkedHashSet<>();
    /** The project or the plugin is closing: the session saved last is the one to restore. */
    volatile boolean closing;
    private final com.intellij.openapi.Disposable lifetime=Disposer.newDisposable();
    private final javax.swing.Timer sessionSaver=new javax.swing.Timer(700,e->saveSession());

    record Instance(Source source,boolean connected,boolean global,int databases){
        public String toString(){return source.name();}
    }
    record Database(Source source){
        public String toString(){return source.postgres()?source.database():"main";}
    }
    /** A line in place of objects: one to double-click, or one that says why there are none. */
    record Placeholder(String text,boolean action){
        static final Placeholder CONNECT=new Placeholder("Connect…",true),LOAD=new Placeholder("Load objects…",true),
            EMPTY=new Placeholder("No objects",false),UNMATCHED=new Placeholder("No matches",false);
        public String toString(){return text;}
    }
    record Selection(Source instance,Source database,Table table,Object item){}
    record Metadata(List<String> databases,Catalog catalog){}

    Explorer(Project project,SourceProfiles profiles){
        super(new BorderLayout());
        this.project=project;
        this.profiles=profiles;
        String base=project.getBasePath();
        virtualViews=new VirtualViews(base==null?null:java.nio.file.Path.of(base,Project.DIRECTORY_STORE_FOLDER));
        for(var s:profiles.all())databases.put(s,List.of());
        profiles.shared.listeners.add(syncProfiles);
        JPanel header=new JPanel(new BorderLayout());
        header.add(ExplorerToolbar.create(this,()->{
            search.setVisible(!search.isVisible());
            if(search.isVisible())search.getTextEditor().requestFocusInWindow();
            else search.setText("");
            header.revalidate();
        }),BorderLayout.NORTH);
        header.add(search);
        header.add(progress,BorderLayout.SOUTH);
        search.setVisible(false);
        searching.setRepeats(false);
        search.getTextEditor().getDocument().addDocumentListener(new DocumentListener(){
            public void changedUpdate(DocumentEvent e){searching.restart();}
            public void insertUpdate(DocumentEvent e){searching.restart();}
            public void removeUpdate(DocumentEvent e){searching.restart();}
        });
        add(header,BorderLayout.NORTH);
        tree.setBorder(com.intellij.util.ui.JBUI.Borders.empty(5,8));
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.setRowHeight(com.intellij.util.ui.JBUI.scale(22));
        tree.setToggleClickCount(0);
        tree.setCellRenderer(new NodeRenderer());
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        ToolTipManager.sharedInstance().registerComponent(tree);
        tree.addTreeExpansionListener(new TreeExpansionListener(){
            public void treeExpanded(TreeExpansionEvent e){
                if(rebuilding)return;
                Selection s=selection(e.getPath());
                if(s.item instanceof Instance i && !i.connected || s.item instanceof Database && !schemas.containsKey(s.database))
                    SwingUtilities.invokeLater(()->activate(s));
            }
            public void treeCollapsed(TreeExpansionEvent e){}
        });
        tree.addMouseListener(new MouseAdapter(){
            void popup(MouseEvent e){
                if(!e.isPopupTrigger())return;
                // The whole row counts, as for a double click; below the rows there is nothing to act on but New.
                TreePath path=TreeRowHit.at(tree,e.getX(),e.getY());
                if(path==null)path=tree.getPathForLocation(e.getX(),e.getY());
                if(path==null){
                    tree.clearSelection();
                    newMenu().show(tree,e.getX(),e.getY());
                    return;
                }
                tree.setSelectionPath(path);
                menu(selection(path)).show(tree,e.getX(),e.getY());
            }
            public void mousePressed(MouseEvent e){popup(e);}
            public void mouseReleased(MouseEvent e){popup(e);}
        });
        new DoubleClickListener(){
            @Override protected boolean onDoubleClick(MouseEvent event){
                if(disposed || event.isPopupTrigger())return false;
                var path=TreeRowHit.at(tree,event.getX(),event.getY());
                if(path==null)return false;
                var clicked=selection(path);
                tree.setSelectionPath(path);
                activate(clicked);
                return true;
            }
        }.installOn(tree);
        tree.getInputMap().put(KeyStroke.getKeyStroke("shift ENTER"),"properties");
        tree.getActionMap().put("properties",new AbstractAction(){
            public void actionPerformed(ActionEvent e){configure(selection().instance);}
        });
        tree.getInputMap().put(MODIFY_KEY,"modifyTable");
        tree.getActionMap().put("modifyTable",new AbstractAction(){
            public void actionPerformed(ActionEvent e){
                var s=selection();
                if(modifiable(s) || s.table!=null && s.table.virtual())modifyTable(s);
            }
        });
        tree.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"openObject");
        tree.getActionMap().put("openObject",new AbstractAction(){
            public void actionPerformed(ActionEvent e){activate(selection());}
        });
        tree.getEmptyText().setText("No data sources").appendLine("New Data Source",
            com.intellij.ui.SimpleTextAttributes.LINK_ATTRIBUTES,e->connect(null))
            .appendLine("Create SQLite Demo",com.intellij.ui.SimpleTextAttributes.LINK_ATTRIBUTES,e->demo());
        JBScrollPane pane=new JBScrollPane(tree);
        pane.setBorder(BorderFactory.createEmptyBorder());
        add(pane);
        com.intellij.ui.TreeUIHelper.getInstance().installTreeSpeedSearch(tree,
            path->((DefaultMutableTreeNode)path.getLastPathComponent()).getUserObject() instanceof Object item?item.toString():"",false);
        status.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,0,line()),pad(5,10,5,8)));
        add(status,BorderLayout.SOUTH);status.setVisible(false);
        rebuild(null);
        sessionSaver.setRepeats(false);
        listen();
        restoreSession();
    }
    private void listen(){
        project.getMessageBus().connect(lifetime).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER,new FileEditorManagerListener(){
            @Override public void fileOpened(FileEditorManager source,VirtualFile file){if(file instanceof DbEditorProvider.Tab)sessionChanged();}
            @Override public void fileClosed(FileEditorManager source,VirtualFile file){if(file instanceof DbEditorProvider.Tab)sessionChanged();}
            @Override public void selectionChanged(FileEditorManagerEvent event){
                if(event.getOldFile() instanceof DbEditorProvider.Tab || event.getNewFile() instanceof DbEditorProvider.Tab)sessionChanged();
            }
        });
        var app=ApplicationManager.getApplication().getMessageBus().connect(lifetime);
        app.subscribe(ProjectCloseListener.TOPIC,new ProjectCloseListener(){
            @Override public void projectClosingBeforeSave(Project closed){if(closed==project)close();}
        });
        // An update installed without a restart unloads this version first: its tabs come back in the next one.
        app.subscribe(DynamicPluginListener.TOPIC,new DynamicPluginListener(){
            @Override public void beforePluginUnload(IdeaPluginDescriptor plugin,boolean update){
                if(plugin.getPluginId().getIdString().equals("dev.dbdesk"))close();
            }
        });
    }
    void sessionChanged(){if(!closing && !disposed)sessionSaver.restart();}

    /** Writes the connected data sources and their open tabs to the workspace, for {@link #restoreSession()}. */
    void saveSession(){
        if(closing || disposed)return;
        var files=FileEditorManager.getInstance(project);
        var selected=new HashSet<>(Arrays.asList(files.getSelectedFiles()));
        var tabs=new ArrayList<DeskSession.Tab>();
        for(var file:files.getOpenFiles()){
            if(!(file instanceof DbEditorProvider.Tab tab))continue;
            Source instance=instance(tab);
            if(instance==null)continue;
            String sql="";
            var mode=Transaction.Mode.AUTO;
            if(tab.table==null)for(var editor:files.getEditors(tab))if(editor instanceof DbEditorProvider.Editor ed){
                mode=ed.desk.mode;
                // A query file keeps its own text: the session only remembers where it is.
                if(tab.file==null && ed.desk.sql!=null)sql=ed.desk.sql.text();
            }
            tabs.add(new DeskSession.Tab(instance,tab.source.database(),tab.table,sql,selected.contains(tab),
                tab.file==null?null:tab.file.toString(),mode));
        }
        tabs.addAll(pending);
        var connected=new ArrayList<Source>();
        for(var source:databases.keySet())if(passwords.containsKey(source) || pendingSources.contains(source))connected.add(source);
        var session=new DeskSession(connected,tabs);
        PropertiesComponent.getInstance(project).setValue(DeskSession.KEY,session.isEmpty()?null:session.json());
    }
    private Source instance(DbEditorProvider.Tab tab){
        for(var entry:editors.entrySet())if(entry.getValue().contains(tab))return entry.getKey();
        return null;
    }
    /** Saves the session one last time: the editors closed after this must not empty it. */
    private void close(){
        if(closing)return;
        if(SwingUtilities.isEventDispatchThread())saveSession();
        closing=true;
        sessionSaver.stop();
    }

    /** Reconnects the data sources of the last session and reopens their tabs. */
    private void restoreSession(){
        var session=DeskSession.read(PropertiesComponent.getInstance(project).getValue(DeskSession.KEY));
        for(var source:session.connected())if(databases.containsKey(source))pendingSources.add(source);
        for(var tab:session.tabs())if(databases.containsKey(tab.instance())){pending.add(tab);pendingSources.add(tab.instance());}
        if(!pendingSources.isEmpty())SwingUtilities.invokeLater(()->reconnect(new ArrayDeque<>(pendingSources)));
    }
    /**
     * Connects data sources one by one without asking: SQLite files and profiles with a saved password.
     * A password saved for the session only is gone, so those tabs wait until the data source is connected by hand.
     */
    private void reconnect(Deque<Source> queue){
        if(disposed || closing)return;
        if(busy){
            var later=new javax.swing.Timer(300,e->reconnect(queue));
            later.setRepeats(false);
            later.start();
            return;
        }
        Source source=queue.poll();
        if(source==null){
            if(!pending.isEmpty())status.info("Connect "+String.join(", ",pending.stream().map(t->t.instance().name()).distinct().toList())+
                " to reopen "+pending.size()+(pending.size()==1?" tab":" tabs"));
            return;
        }
        if(!pendingSources.contains(source) || passwords.containsKey(source) || source.postgres() && !source.options().remember()){
            reconnect(queue);
            return;
        }
        task("Reconnecting "+source.name(),()->{
            String password=source.postgres()?Secrets.read(source):"";
            if(password==null)return null;
            var login=new Source.Login(source,password);
            return Map.entry(login,metadata(login));
        },result->{
            if(result!=null && databases.containsKey(source) && !passwords.containsKey(source)){
                var data=result.getValue();
                databases.put(source,data.databases);
                passwords.put(source,result.getKey().password());
                schemas.put(source,data.catalog);
                shown.add(source); // the tree stays as it was: nothing opens by itself after a restart
                rebuild(null);
                info(source.name()+" · "+data.catalog.tables().size()+" objects");
                reopen(source,source);
            }
            reconnect(queue);
        },error->reconnect(queue));
    }
    /** Reopens the tabs of the last session that belong to a data source just connected, as {@code source} now. */
    private void reopen(Source previous,Source source){
        pendingSources.remove(previous);
        var tabs=new ArrayList<DeskSession.Tab>();
        for(var it=pending.iterator();it.hasNext();){
            var tab=it.next();
            if(tab.instance().equals(previous)){tabs.add(tab);it.remove();}
        }
        if(!tabs.isEmpty()){
            var files=FileEditorManager.getInstance(project);
            var before=files.getSelectedFiles();
            VirtualFile chosen=null;
            for(var t:tabs){
                Source database=source.postgres()?source.withDatabase(t.database()):source;
                var selection=new Selection(source,database,t.table(),t.table());
                DbEditorProvider.Tab tab;
                if(t.file()!=null){
                    var file=java.nio.file.Path.of(t.file());
                    String text;
                    try{text=java.nio.file.Files.exists(file)?java.nio.file.Files.readString(file):null;}
                    catch(java.io.IOException e){text=null;}
                    tab=text==null?null:open(selection,null,text,false,file,t.mode());
                }else tab=open(selection,t.table(),t.table()==null?t.sql():"",false,null,t.mode());
                if(t.selected() && tab!=null)chosen=tab;
            }
            // Keep the tab that was in front: the one of the last session, or the one the IDE has restored.
            if(chosen==null && before.length>0)chosen=before[0];
            if(chosen!=null && files.isFileOpen(chosen))show(chosen,false);
        }
        sessionChanged();
    }
    void demo(){
        task("Creating demo",()->{
            var dir=com.intellij.openapi.application.PathManager.getSystemDir().resolve("db-desk").resolve(project.getLocationHash());
            java.nio.file.Files.createDirectories(dir);
            var file=dir.resolve("demo_db.sqlite");
            if(!java.nio.file.Files.exists(file))try(var input=Explorer.class.getResourceAsStream("/demo/quickstart.sqlite")){
                java.nio.file.Files.copy(Objects.requireNonNull(input),file);
            }
            return Source.sqlite(file);
        },s->connect(new Source.Login(s,""),null));
    }
    void compare(Selection s){
        Catalog catalog=schemas.get(s.database);
        if(catalog==null || s.table==null)return;
        var choices=catalog.tables().keySet().stream().filter(t->!t.system() && !t.equals(s.table)).toList();
        if(choices.isEmpty()){info("There is no other table or view to compare with");return;}
        com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createPopupChooserBuilder(choices)
            .setTitle("Compare "+s.table.name()+" With").setNamerForFiltering(Table::toString)
            .setItemChosenCallback(other->compare(s,other)).createPopup().showInCenterOf(tree);
    }
    private void compare(Selection s,Table other){
        var login=new Source.Login(s.database,passwords.get(s.instance));
        task("Loading DDL",()->{
            try(Db db=Db.open(login)){return List.of(db.ddl(s.table),db.ddl(other));}
        },texts->{
            var factory=com.intellij.diff.DiffContentFactory.getInstance();
            var type=com.intellij.openapi.fileTypes.FileTypeManager.getInstance().getFileTypeByExtension("sql");
            var request=new com.intellij.diff.requests.SimpleDiffRequest("Compare Table DDL",
                factory.create(project,texts.get(0),type),factory.create(project,texts.get(1),type),
                s.table.toString(),other.toString());
            com.intellij.diff.DiffManager.getInstance().showDiff(project,request);
        });
    }
    void ddl(Selection s){
        if(s.table==null)return;
        var login=new Source.Login(s.database,passwords.get(s.instance));
        task("Loading DDL",()->{try(Db db=Db.open(login)){return db.ddl(s.table);}},
            text->DdlView.show(this,s.database,s.table,text));
    }
    /** News that goes away by itself; an error stays until something else happens. */
    void info(String text){status.news(text);}
    void error(String text){status.error(text);}
    /** Whether a dialog has to wait: another task is running. Says which one. */
    private boolean blocked(){
        if(busy && !disposed)info("Wait: "+running+" is still running");
        return busy || disposed;
    }
    Selection selection(){return selection(tree.getSelectionPath());}
    Selection selection(TreePath path){
        Source instance=null,database=null;
        Table table=null;
        Object item=null;
        if(path!=null)for(Object p:path.getPath()){
            item=((DefaultMutableTreeNode)p).getUserObject();
            if(item instanceof Instance i) instance=i.source;
            if(item instanceof Database d) database=d.source;
            if(item instanceof Table t)table=t;
        }
        return new Selection(instance,database==null?instance:database,table,item);
    }
    void activate(Selection s){
        // A table editor has its own JDBC worker and need not wait for metadata refresh.
        if(s.item instanceof Table table){open(s,table,"");return;}
        if(blocked())return;
        if(s.item instanceof Placeholder p && !p.action())return;
        if(s.item instanceof Placeholder && tree.getSelectionPath()!=null){
            var parent=selection(tree.getSelectionPath().getParentPath());
            if(parent.item instanceof Instance || parent.item instanceof Database)activate(parent);
            return;
        }
        if(s.item instanceof Instance i && !i.connected)connect(s.instance);
        else if(s.item instanceof Database && !schemas.containsKey(s.database))load(s.instance,s.database);
        else if(s.item instanceof Column || s.item instanceof Index){
            if(modifiable(s))modifyTable(s);else modify(s);
        }
        else if(s.item!=null){
            TreePath path=tree.getSelectionPath();
            if(tree.isExpanded(path))tree.collapsePath(path);else tree.expandPath(path);
        }
    }
    DeskMenu newMenu(){
        var menu=new DeskMenu();
        var sources=menu.submenu("Data Source","database");
        sources.add("PostgreSQL","postgres",()->new ConnectionDialog(this,null,true).setVisible(true));
        sources.add("SQLite","sqlite",()->new ConnectionDialog(this,null,false).setVisible(true));
        menu.add("SQLite Demo","sqlite",this::demo);
        return menu;
    }
    DeskMenu menu(Selection s){
        var m=new DeskMenu();
        boolean connected=s.instance!=null && passwords.containsKey(s.instance);
        boolean source=s.item instanceof Instance;
        if(source){
            m.add("Data Source Properties…","sourceSettings",()->configure(s.instance));
            m.separator();
        }
        if(connected)newItems(s,m.submenu("New","add"));
        if(s.table!=null){
            String name=s.item instanceof Column c?c.name():s.item instanceof Index i?i.name():s.table.name();
            m.add("Copy","copy",()->copy(name));
            m.add("Copy Reference","",()->copy(s.item instanceof Column?s.table.sql()+"."+quote(name):
                s.item instanceof Index?quote(name):s.table.virtual()?name:s.table.sql()));
            m.add("Edit Data","table",()->open(s,s.table,""),s.item instanceof Table?KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,0):null);
            if(connected && modifiable(s))m.add("Modify Table…","settings",()->modifyTable(s),MODIFY_KEY);
            var virtual=virtualViews.find(s.database,s.table);
            if(connected && virtual!=null){
                m.add("Modify Virtual View…","settings",()->virtualView(s,virtual),MODIFY_KEY);
                m.add("Delete Virtual View…","delete",()->deleteVirtualView(s,virtual));
            }
        }
        if(connected){
            m.add("Refresh","refresh",this::refresh);
            if(source || s.item instanceof Database)m.add("Disconnect","disconnect",()->disconnect(s.instance));
            m.separator();
            m.add("Jump to Query Console","console",()->console(s));
        }else if(source)m.add("Connect","connect",()->connect(s.instance));
        if(s.table!=null){
            m.add("Go to DDL","ddl",()->ddl(s));
            if(!s.table.virtual())m.add("Compare Table DDL…","diff",()->compare(s));
            m.separator();
            var scripts=m.submenu("SQL Scripts","ddl");
            scripts.add("Copy DDL to Clipboard","copy",()->{
                var login=new Source.Login(s.database,passwords.get(s.instance));
                task("Loading DDL",()->{try(Db db=Db.open(login)){return db.ddl(s.table);}},Explorer::copy);
            });
            scripts.add("SELECT * in Console","connect",()->open(s,null,"SELECT * FROM "+s.table.sql()+";"));
            scripts.add("Count Rows","table",()->open(s,null,"SELECT count(*) FROM "+s.table.sql()+";"));
            if(!s.table.system() && (s.item instanceof Column || s.item instanceof Index)){
                String label=s.item instanceof Column?"Modify Column…":"Modify Index…";
                if(!modifiable(s))m.add(label.replace("Modify","View").replace("…",""),"settings",()->modify(s));
            }
            var tools=m.submenu("Tools","");
            tools.add("Data Source Properties…","sourceSettings",()->configure(s.instance));
            tools.add("New Query Console","console",()->console(s));
        }
        if(source){
            m.separator();
            boolean global=profiles.global(s.instance);
            m.add(global?"Move to Project":"Make Global",global?"project":"global",()->moveSource(s.instance,!global));
            m.add("Remove Data Source…","delete",()->removeSource(s.instance,this));
        }
        return m;
    }
    static void copy(String text){
        com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(new java.awt.datatransfer.StringSelection(text));
    }
    void console(Selection s){
        if(s.instance==null || !passwords.containsKey(s.instance)){info("Connect to a data source first");return;}
        open(s,null,"");
    }
    void open(Selection s,Table table,String sql){open(s,table,sql,true);}
    DbEditorProvider.Tab open(Selection s,Table table,String sql,boolean focus){return open(s,table,sql,focus,null);}
    DbEditorProvider.Tab open(Selection s,Table table,String sql,boolean focus,java.nio.file.Path file){
        return open(s,table,sql,focus,file,Transaction.Mode.AUTO);
    }
    /**
     * Opens a table or a console tab, or selects the one already open; returns it, or null for none. A console of a
     * query {@code file} saves its text into it.
     */
    private DbEditorProvider.Tab open(Selection s,Table table,String sql,boolean focus,java.nio.file.Path file,Transaction.Mode mode){
        if(disposed || !passwords.containsKey(s.instance))return null;
        var files=FileEditorManager.getInstance(project);
        if(table!=null)for(var ed:localEditors(s.instance)){
            if(table.equals(ed.desk.target)){show(ed.file,focus);return null;}
        }
        var tabs=editors.computeIfAbsent(s.instance,k->new ArrayList<>());
        tabs.removeIf(t->!files.isFileOpen(t));
        if(table!=null)for(var tab:tabs){
            if(tab.source.equals(s.database) && table.equals(tab.table)){show(tab,focus);return tab;}
        }
        if(file!=null)for(var tab:tabs){
            if(file.equals(tab.file)){show(tab,focus);return tab;}
        }
        String name=file!=null?file.getFileName().toString():table==null?(++consoles==1?"console":"console_"+consoles):table.name();
        Source source=s.database;
        var tab=new DbEditorProvider.Tab(name+" ["+(source.postgres()?source.database():source.name())+"]",source,table,file,
            ()->{
                var desk=new Desk(new Source.Login(source,passwords.get(s.instance)),table,sql,mode,
                    ()->console(s),()->load(s.instance,source));
                desk.textChanged=desk.modeChanged=this::sessionChanged;
                return desk;
            });
        tabs.add(tab);
        show(tab,focus);
        return tab;
    }
    /** Opens the file in its editor, or selects the tab if it is already open, and focuses it if asked. */
    private void show(VirtualFile file,boolean focus){
        // Stable Navigatable API: every synchronous FileEditorManager.openFile is deprecated since 2026.3,
        // and the suggested requestOpenFile is still @ApiStatus.Experimental.
        new com.intellij.openapi.fileEditor.OpenFileDescriptor(project,file).navigate(focus);
    }
    /** Cmd+F6 on macOS and Ctrl+F6 elsewhere, as Modify Table in Database Tools. */
    static final KeyStroke MODIFY_KEY=KeyStroke.getKeyStroke(KeyEvent.VK_F6,java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
    /** Whether Modify Table can change this table: a table, not a view, of a source that is not read-only. */
    boolean modifiable(Selection s){
        return s.table!=null && !s.table.system() && !s.table.view() && s.database!=null && !s.database.options().readOnly()
            && s.instance!=null && passwords.containsKey(s.instance);
    }
    /** Opens Modify Table for the selected table, on the selected column or index if there is one. */
    void modifyTable(Selection s){
        var virtual=virtualViews.find(s.database,s.table);
        if(virtual!=null){virtualView(s,virtual);return;}
        modifyTable(s,s.item);
    }
    /** Opens Modify Table on the column or index {@code focus}, or with a new item when it is a {@link TableDesign.Kind}. */
    void modifyTable(Selection s,Object focus){
        if(!modifiable(s) || blocked())return;
        var login=new Source.Login(s.database,passwords.get(s.instance));
        task("Loading "+s.table,()->{
            try(Db db=Db.open(login)){return TableDesign.load(db,s.table);}
        },design->modifyTable(s,design,focus,null));
    }
    /** Shows Modify Table and runs its plan; a failure shows it again with the edits and the error. */
    private void modifyTable(Selection s,TableDesign design,Object focus,String error){
        if(blocked() || !modifiable(s))return;
        var login=new Source.Login(s.database,passwords.get(s.instance));
        var dialog=new ModifyTableDialog(project,design,focus,targets(s,design.postgres),List.of(),error);
        dialog.show();
        if(dialog.getExitCode()==com.intellij.openapi.ui.DialogWrapper.NEXT_USER_EXIT_CODE){
            info("Changes to "+s.table+" opened in a console");
            open(s,null,dialog.script());
            return;
        }
        if(dialog.getExitCode()!=com.intellij.openapi.ui.DialogWrapper.OK_EXIT_CODE || dialog.plan().isEmpty())return;
        var plan=dialog.plan();
        boolean renamed=!design.name.equals(s.table.name());
        task("Modifying "+s.table,()->{
            try(Db db=Db.open(login)){design.apply(db,plan);return true;}
        },ok->{
            // A renamed table's tabs would query the old name; they keep their rows until opened again.
            if(!renamed)refreshTabs(s);
            load(s.instance,s.database,()->info("Modified "+s.table+" · "+plan.size()+(plan.size()==1?" statement":" statements")));
        },failure->modifyTable(s,design,null,message(failure)));
    }
    /** The tables a foreign key may reference, as SQL. */
    private List<String> targets(Selection s,boolean postgres){
        var catalog=schemas.get(s.database);
        var targets=new ArrayList<String>();
        if(catalog!=null)for(Table t:catalog.tables().keySet())
            if(!t.view() && !t.system())targets.add(postgres?TableDesign.pgId(t.schema())+"."+TableDesign.pgId(t.name()):Db.quote(t.name()));
        return targets;
    }

    // ---- New

    /**
     * The New menu of a connected data source, as in Database Tools: consoles, the items of the selected table, the
     * objects a database can create, and virtual views. A read-only data source creates only what stays in the IDE.
     */
    private void newItems(Selection s,DeskMenu create){
        create.add("Query Console","console",()->console(s));
        create.add("Query File…","queryFile",()->queryFile(s));
        boolean writable=!s.database.options().readOnly();
        boolean postgres=s.database.postgres();
        if(modifiable(s)){
            create.separator();
            for(var kind:TableDesign.Kind.values()){
                if(!postgres && kind!=TableDesign.Kind.COLUMN && kind!=TableDesign.Kind.INDEX)continue;
                create.add(ModifyTableDialog.singular(kind)+"…",ModifyTableDialog.icon(kind),()->modifyTable(s,kind));
            }
        }
        if(writable){
            create.separator();
            create.add("Table…","table",()->createTable(s));
            for(var kind:ObjectDesign.Kind.values()){
                if(kind==ObjectDesign.Kind.VIRTUAL_VIEW || !postgres && !kind.sqlite())continue;
                create.add(kind.title+"…",kind.icon,()->createObject(s,kind));
            }
        }
        create.separator();
        create.add("Virtual View…","virtualView",()->virtualView(s,null));
    }
    /** The schema the selected node is in, or the one the data source starts in; empty for SQLite. */
    String schemaOf(Selection s){
        if(s.database==null || !s.database.postgres())return "";
        if(s.table!=null)return s.table.schema();
        var names=schemaNames(s);
        var path=tree.getSelectionPath();
        if(path!=null)for(Object node:path.getPath())
            if(((DefaultMutableTreeNode)node).getUserObject() instanceof String name && names.contains(name))return name;
        String preferred=s.database.options().schema();
        if(!preferred.isBlank())return preferred;
        return names.isEmpty() || names.contains("public")?"public":names.getFirst();
    }
    private List<String> schemaNames(Selection s){
        var catalog=schemas.get(s.database);
        return catalog==null?List.of():catalog.schemaNames();
    }
    /** A table as a view's query reads it. */
    private static String reference(Table t,boolean postgres){
        if(!postgres)return Db.quote(t.name());
        return TableDesign.pgId(t.schema())+"."+TableDesign.pgId(t.name());
    }
    void createTable(Selection s){
        if(s.database!=null)createTable(s,TableDesign.create(s.database.postgres(),schemaOf(s)),null);
    }
    /** Shows Create Table; a failure shows it again with the edits and the error. */
    private void createTable(Selection s,TableDesign design,String error){
        if(!passwords.containsKey(s.instance) || blocked())return;
        var dialog=new ModifyTableDialog(project,design,null,targets(s,design.postgres),schemaNames(s),error);
        dialog.show();
        if(dialog.getExitCode()==com.intellij.openapi.ui.DialogWrapper.NEXT_USER_EXIT_CODE){
            info("New table "+design.name+" opened in a console");
            open(s,null,dialog.script());
            return;
        }
        if(dialog.getExitCode()!=com.intellij.openapi.ui.DialogWrapper.OK_EXIT_CODE || dialog.plan().isEmpty())return;
        var plan=dialog.plan();
        var login=new Source.Login(s.database,passwords.get(s.instance));
        var created=new Table(design.postgres?design.schema.strip():"",design.name.strip(),false);
        task("Creating table "+created,()->{
            try(Db db=Db.open(login)){design.apply(db,plan);return true;}
        },ok->load(s.instance,s.database,()->{
            reveal(s.database,created);
            info("Created table "+created+" · "+plan.size()+(plan.size()==1?" statement":" statements"));
        }),failure->createTable(s,design,message(failure)));
    }
    /** Shows the Create dialog of a view, sequence, schema, role or other object. */
    void createObject(Selection s,ObjectDesign.Kind kind){
        if(s.database==null || !passwords.containsKey(s.instance) || blocked())return;
        boolean postgres=s.database.postgres();
        if(!postgres){
            var design=new ObjectDesign(kind,false,"",List.of(),List.of());
            if(s.table!=null && !s.table.virtual())design.set("query","SELECT *\nFROM "+reference(s.table,false));
            showCreate(s,design,null,null);
            return;
        }
        var login=new Source.Login(s.database,passwords.get(s.instance));
        task("Loading roles",()->{
            try(Db db=Db.open(login)){return db.roles();}
        },roles->{
            var design=new ObjectDesign(kind,true,schemaOf(s),schemaNames(s),roles);
            if(s.table!=null && !s.table.virtual() && kind!=ObjectDesign.Kind.SEQUENCE)
                design.set("query","SELECT *\nFROM "+reference(s.table,true));
            showCreate(s,design,null,null);
        });
    }
    /** New › Virtual View, or Modify Virtual View for {@code existing}. */
    void virtualView(Selection s,VirtualViews.View existing){
        if(s.database==null || !passwords.containsKey(s.instance) || blocked())return;
        boolean postgres=s.database.postgres();
        var design=new ObjectDesign(ObjectDesign.Kind.VIRTUAL_VIEW,postgres,existing!=null?existing.schema():schemaOf(s),schemaNames(s),List.of());
        if(existing!=null){design.set("name",existing.name());design.set("query",existing.query());}
        else if(s.table!=null && !s.table.virtual())design.set("query","SELECT *\nFROM "+reference(s.table,postgres));
        showCreate(s,design,existing,null);
    }
    /**
     * Shows a Create dialog and runs what it closes with; a failure shows it again with the values and the error.
     * A virtual view is saved once its query reads, to {@link #virtualViews}, in place of {@code existing}.
     */
    private void showCreate(Selection s,ObjectDesign design,VirtualViews.View existing,String error){
        if(!passwords.containsKey(s.instance) || blocked())return;
        var kind=design.kind;
        var dialog=new CreateObjectDialog(project,design,(existing==null?"Create ":"Modify ")+kind.title,error);
        dialog.show();
        if(dialog.getExitCode()==com.intellij.openapi.ui.DialogWrapper.NEXT_USER_EXIT_CODE){
            info("New "+design.label()+" opened in a console");
            open(s,null,dialog.script());
            return;
        }
        if(dialog.getExitCode()!=com.intellij.openapi.ui.DialogWrapper.OK_EXIT_CODE || dialog.plan().isEmpty())return;
        var plan=dialog.plan();
        var login=new Source.Login(s.database,passwords.get(s.instance));
        boolean virtual=kind==ObjectDesign.Kind.VIRTUAL_VIEW;
        task((virtual?"Checking ":"Creating ")+design.label(),()->{
            try(Db db=Db.open(login)){design.apply(db,plan);return true;}
        },ok->{
            if(virtual){
                var view=new VirtualViews.View(VirtualViews.key(s.database),design.schema(),design.name(),design.query());
                try{virtualViews.save(existing,view);}
                catch(java.io.IOException e){showCreate(s,design,existing,e.getMessage());return;}
                rebuild(null);
                reveal(s.database,view.table());
                info((existing==null?"Saved ":"Changed ")+design.label());
                return;
            }
            String done="Created "+design.label();
            switch(kind){
                case VIEW,MATERIALIZED_VIEW->load(s.instance,s.database,()->{
                    reveal(s.database,new Table(design.postgres?design.schema():"",design.name(),true));
                    info(done);
                });
                case SCHEMA,DATABASE->load(s.instance,s.database,()->info(done));
                default->info(done);
            }
        },failure->showCreate(s,design,existing,message(failure)));
    }
    private void deleteVirtualView(Selection s,VirtualViews.View view){
        if(!confirm(this,"Delete Virtual View","Delete "+view.table()+"? DB Desk keeps it: the database does not change.","Delete"))return;
        try{virtualViews.remove(view);}
        catch(java.io.IOException e){error("Deleting "+view.name()+" failed · "+message(e));return;}
        rebuild(null);
        info("Deleted virtual view "+view.table());
    }
    /** New › Query File: a SQL file of the project, in a console of the data source that saves into it. */
    void queryFile(Selection s){
        if(s.instance==null || !passwords.containsKey(s.instance))return;
        var descriptor=new com.intellij.openapi.fileChooser.FileSaverDescriptor("New Query File",
            "A SQL file that opens in a console of "+s.database.name(),"sql");
        var dialog=com.intellij.openapi.fileChooser.FileChooserFactory.getInstance().createSaveFileDialog(descriptor,project);
        String base=project.getBasePath();
        var chosen=dialog.save(base==null?null:java.nio.file.Path.of(base),(s.database.postgres()?s.database.database():"query")+".sql");
        if(chosen!=null)openQueryFile(s,chosen.getFile().toPath());
    }
    /** Opens a console that reads and saves {@code file}, which is created empty if it is missing. */
    DbEditorProvider.Tab openQueryFile(Selection s,java.nio.file.Path file){
        file=file.toAbsolutePath().normalize();
        String text;
        try{
            if(java.nio.file.Files.exists(file))text=java.nio.file.Files.readString(file);
            else{
                java.nio.file.Files.createDirectories(file.getParent());
                java.nio.file.Files.writeString(file,"");
                text="";
            }
        }catch(java.io.IOException | RuntimeException e){
            error("Query file failed · "+message(e));
            return null;
        }
        DbEditorProvider.Tab.refresh(file);
        return open(s,null,text,true,file);
    }
    /** Selects a table, view or virtual view of {@code database} in the tree. */
    void reveal(Source database,Table table){
        var nodes=root.depthFirstEnumeration();
        while(nodes.hasMoreElements()){
            var node=(DefaultMutableTreeNode)nodes.nextElement();
            if(!table.equals(node.getUserObject()))continue;
            var path=new TreePath(node.getPath());
            if(!database.equals(selection(path).database))continue;
            tree.setSelectionPath(path);
            tree.scrollPathToVisible(path);
            return;
        }
    }
    private void refreshTabs(Selection s){
        for(var ed:localEditors(s.instance))
            if(s.table.equals(ed.desk.target) && !ed.desk.grid.dirty())ed.desk.refresh();
        for(var tab:editors.getOrDefault(s.instance,List.of())){
            if(!s.database.equals(tab.source) || !s.table.equals(tab.table))continue;
            for(var editor:FileEditorManager.getInstance(project).getEditors(tab))
                if(editor instanceof DbEditorProvider.Editor ed && !ed.desk.grid.dirty())ed.desk.refresh();
        }
    }
    /** Shows a column or index that Modify Table does not cover: one of a view, or of a read-only data source. */
    void modify(Selection s){
        if(s.table==null || blocked())return;
        if(s.table.system()){ddl(s);return;}
        var login=new Source.Login(s.database,passwords.get(s.instance));
        task("Loading DDL",()->{
            try(Db db=Db.open(login)){return Modify.definition(db,s.table,s.item);}
        },definition->{
            var current=s.database.options().readOnly()?new Modify.Definition(definition.sql(),true):definition;
            var dialog=new ModifyItemDialog(project,s.database,s.table,s.item,current);
            if(!dialog.showAndGet() || dialog.plan().isEmpty())return;
            var plan=dialog.plan();
            task("Applying changes",()->{
                try(Db db=Db.open(login)){
                    Modify.apply(db,s.table,s.item,definition,plan);
                    return true;
                }
            },ok->{
                refreshTabs(s);
                load(s.instance,s.database);
            });
        });
    }
    void refresh(){
        var s=selection();
        if(s.instance==null){info("Select a data source");return;}
        if(!passwords.containsKey(s.instance))connect(s.instance);
        else load(s.instance,s.database);
    }
    void configure(Source previous){
        if(blocked())return;
        new ConnectionDialog(this,previous,previous==null || previous.postgres()).setVisible(true);
    }
    void connect(Source previous){
        if(previous!=null && !previous.postgres() && !passwords.containsKey(previous))
            connect(new Source.Login(previous,""),previous);
        else if(previous!=null && previous.options().remember()){
            task("Opening saved profile",()->Secrets.read(previous),password->{
                if(password==null)ask(previous);else connect(new Source.Login(previous,password),previous);
            });
        }else if(previous!=null)ask(previous);
        else configure(null);
    }
    /** Asks for a password that is not saved, then connects. */
    private void ask(Source source){
        String password=com.intellij.openapi.ui.Messages.showPasswordDialog(project,
            "Password of "+source.user()+" at "+source.host()+":","Connect to "+source.name(),null);
        if(password!=null)connect(new Source.Login(source,password),source);
    }
    static Table first(Catalog catalog){return catalog.first(List.of());}
    void connect(Source.Login login,Source previous){
        connect(login,previous,previous!=null && profiles.global(previous),()->{});
    }
    void connect(Source.Login login,Source previous,boolean global,Runnable connected){
        Source source=login.source();
        task("Connecting to "+source.name(),()->metadata(login),data->{
            if(previous!=null && !databases.containsKey(previous))return;
            if(previous!=null && !previous.equals(source) && databases.containsKey(source)){
                error("Not saved · there is already a data source like "+source.name());return;
            }
            if(previous!=null && !disconnect(previous))return;
            if(previous!=null)databases.remove(previous);
            if(source.options().remember() || previous!=null && previous.options().remember())
                worker.execute(()->{
                    try{Secrets.update(previous,login);}
                    catch(Exception ex){SwingUtilities.invokeLater(()->error("Saving the password failed · "+message(ex)));}
                });
            databases.put(source,data.databases);
            passwords.put(source,login.password());
            schemas.put(source,data.catalog);
            profiles.replace(previous,source,global);
            rebuild(source);
            if(previous!=null)reopen(previous,source);else sessionChanged();
            connected.run();
            info(source.name()+" · "+data.catalog.tables().size()+" objects");
            Table t=data.catalog.first(source.options().visibleSchemas());
            if(previous==null){
                var selection=new Selection(source,source,t,t);
                console(selection);
                if(t!=null)open(selection,t,"");
            }
        });
    }
    /** Saves a profile without connecting, for a server that cannot be reached now. */
    boolean store(Source.Login login,Source previous,boolean global){
        Source source=login.source();
        if(disposed || blocked())return false;
        if(!source.equals(previous) && databases.containsKey(source)){error("Not saved · there is already a data source like "+source.name());return false;}
        if(previous!=null && passwords.containsKey(previous) && !disconnect(previous))return false;
        if(previous!=null)databases.remove(previous);
        if(source.options().remember() || previous!=null && previous.options().remember())
            worker.execute(()->{
                try{Secrets.update(previous,login);}
                catch(Exception ex){SwingUtilities.invokeLater(()->error("Saving the password failed · "+message(ex)));}
            });
        databases.put(source,List.of());
        profiles.replace(previous,source,global);
        rebuild(null);
        info("Saved "+source.name()+" · not connected");
        return true;
    }
    void load(Source instance,Source database){load(instance,database,null);}
    /** Reloads a database's objects, then runs {@code loaded}, if any. */
    void load(Source instance,Source database,Runnable loaded){
        if(!passwords.containsKey(instance))return;
        var login=new Source.Login(database,passwords.get(instance));
        task("Loading "+database.database(),()->metadata(login),data->{
            if(!passwords.containsKey(instance))return;
            databases.put(instance,data.databases);
            schemas.put(database,data.catalog);
            rebuild(database);
            info(database.database()+" · "+data.catalog.tables().size()+" objects");
            if(loaded!=null)loaded.run();
        });
    }
    static Metadata metadata(Source.Login login)throws Exception{
        try(Db db=Db.open(login)){
            return new Metadata(db.databases(login.source()),db.catalog());
        }
    }
    List<SqliteEditorProvider.Editor> localEditors(Source s){
        if(s.postgres())return List.of();
        return Arrays.stream(FileEditorManager.getInstance(project).getAllEditors())
            .filter(SqliteEditorProvider.Editor.class::isInstance).map(SqliteEditorProvider.Editor.class::cast)
            .filter(ed->ed.desk!=null && ed.desk.active.equals(s)).toList();
    }
    boolean disconnect(Source source){
        if(source==null || blocked())return false;
        var files=FileEditorManager.getInstance(project);
        var tabs=editors.getOrDefault(source,List.of());
        for(var t:List.copyOf(tabs))for(var e:files.getEditors(t))
            if(e instanceof DbEditorProvider.Editor ed && !(ed.desk.discard() && ed.desk.settled()))return false;
        var local=localEditors(source);
        for(var ed:local)if(!ed.desk.discard())return false;
        for(var ed:local)files.closeFile(ed.file);
        for(var t:tabs) files.closeFile(t);
        editors.remove(source);
        passwords.remove(source);
        for(String name:databases.getOrDefault(source,List.of()))schemas.remove(source.withDatabase(name));
        shown.removeIf(db->db.withDatabase("").equals(source.withDatabase("")));
        databases.put(source,List.of());
        rebuild(null);
        info("Disconnected from "+source.name());
        sessionChanged();
        return true;
    }
    void syncProfiles(){
        if(disposed)return;
        var current=profiles.all();
        if(current.equals(databases.keySet()))return;
        for(var s:List.copyOf(databases.keySet())){
            if(current.contains(s))continue;
            passwords.remove(s);
            for(String name:databases.remove(s))schemas.remove(s.withDatabase(name));
            // Editors in another project may contain unsaved changes. Leave them open.
        }
        for(var s:current)databases.putIfAbsent(s,List.of());
        pending.removeIf(t->!current.contains(t.instance()));
        pendingSources.retainAll(current);
        rebuild(null);
        sessionChanged();
    }
    /**
     * Applies the project's profiles as the file has them now. Data sources whose profile is unchanged stay connected;
     * a changed or removed profile leaves the tree. A file that is not valid JSON, such as one with merge
     * conflict markers, changes nothing until it is fixed.
     */
    void reloadProfiles(String json){
        if(disposed)return;
        try{
            if(!profiles.reload(json))return;
        }catch(RuntimeException e){
            var at=java.util.regex.Pattern.compile("line \\d+ column \\d+").matcher(String.valueOf(e.getMessage()));
            error(SourceFile.NAME+" is not valid JSON"+(at.find()?" at "+at.group():"")+" · data sources unchanged");
            return;
        }
        syncProfiles();
        info("Data sources reloaded from "+SourceFile.NAME);
    }
    boolean moveSource(Source source,boolean global){
        if(busy || disposed || !databases.containsKey(source))return false;
        profiles.replace(source,source,global);
        rebuild(null);
        return true;
    }
    boolean removeSource(Source source,Component parent){
        if(busy || disposed || !databases.containsKey(source))return false;
        String scope=profiles.global(source)?"all projects":"this project";
        if(!confirm(parent,"Remove Data Source","Remove "+source.name()+" from "+scope+"? The database and its data stay as they are.","Remove")
            || !disconnect(source))return false;
        profiles.replace(source,null,false);
        syncProfiles();
        if(!databases.containsKey(source))worker.execute(()->Secrets.forget(source));
        return true;
    }
    <T> void task(String label,Callable<T> work,Consumer<T> success){task(label,work,success,null);}
    private String running="";
    private record Waiting(String label,Runnable start){}
    /** Tasks asked for while another one runs, in order. */
    private final Deque<Waiting> waiting=new ArrayDeque<>();
    /**
     * Runs work off the EDT, one task at a time: a task asked for meanwhile waits for its turn. A failure shows in the
     * status and goes to {@code failure}, if any.
     */
    <T> void task(String label,Callable<T> work,Consumer<T> success,Consumer<Throwable> failure){
        if(disposed)return;
        if(busy){
            if(waiting.stream().noneMatch(w->w.label.equals(label)))waiting.add(new Waiting(label,()->task(label,work,success,failure)));
            return;
        }
        busy=true;
        running=label;
        progress.busy(true);
        announce.restart();
        worker.execute(()->{
            try{
                T result=work.call();
                SwingUtilities.invokeLater(()->{
                    if(finished())try{success.accept(result);}finally{next();}
                });
            } catch(Throwable ex){ // an OutOfMemoryError too: the tree must not stay busy
                SwingUtilities.invokeLater(()->{
                    if(!finished())return;
                    error(label+" failed · "+message(ex));
                    try{if(failure!=null)failure.accept(ex);}finally{next();}
                });
            }
        });
    }
    /** Says what is running once it takes a moment. */
    private final javax.swing.Timer announce=new javax.swing.Timer(300,e->{if(busy && !disposed)status.info(running+"…");});
    {announce.setRepeats(false);}
    private boolean finished(){
        busy=false;
        announce.stop();
        if(disposed)return false;
        progress.busy(false);
        if(status.getText().equals(running+"…"))status.setVisible(false);
        return true;
    }
    private void next(){
        if(!busy && !disposed && !waiting.isEmpty())waiting.poll().start.run();
    }
    static DefaultMutableTreeNode node(DefaultMutableTreeNode parent,Object label){
        var n=new DefaultMutableTreeNode(label);parent.add(n);return n;
    }
    static void group(DefaultMutableTreeNode parent,String name,List<?> values){
        if(values==null || values.isEmpty())return;
        var folder=node(parent,name+" ("+values.size()+")");
        values.forEach(item->node(folder,item));
    }
    static List<Object> key(TreePath path){
        if(path==null)return List.of();
        return Arrays.stream(path.getPath()).skip(1).map(n->identity(((DefaultMutableTreeNode)n).getUserObject())).toList();
    }
    /** What a node is, apart from how it is now: a data source connected or not, a folder with any number of items. */
    private static Object identity(Object item){
        if(item instanceof Instance i)return i.source;
        if(item instanceof Column c)return c.name();
        if(item instanceof Index i)return i.name();
        return item instanceof String text?text.replaceFirst(" \\(\\d+\\)$",""):item==null?"":item;
    }
    /** Databases shown before: a refresh leaves their nodes as the user has them. */
    private final Set<Source> shown=new HashSet<>();
    /** What was expanded before a search, to go back to; null when nothing is searched. */
    private Set<List<Object>> beforeSearch;
    private final javax.swing.Timer searching=new javax.swing.Timer(160,e->rebuild(null));
    void rebuild(Source focus){
        rebuilding=true;
        try{
            Set<List<Object>> expanded=new HashSet<>();
            for(int i=0;i<tree.getRowCount();i++)if(tree.isExpanded(i))expanded.add(key(tree.getPathForRow(i)));
            var selected=key(tree.getSelectionPath());
            var scrolled=tree.getVisibleRect();
            root.removeAllChildren();
            String query=search.getText().strip().toLowerCase(Locale.ROOT);
            boolean searched=beforeSearch!=null;
            if(!query.isEmpty() && !searched)beforeSearch=Set.copyOf(expanded);
            if(query.isEmpty() && searched){
                expanded=new HashSet<>(beforeSearch);
                // The object found stays in view.
                for(int i=1;i<selected.size();i++)expanded.add(selected.subList(0,i));
                beforeSearch=null;
            }
            boolean first=focus!=null && shown.add(focus);
            String opened=null;
            int explained=0;
            List<TreePath> expand=new ArrayList<>();
            TreePath target=null;
            for(var entry:databases.entrySet()){
                Source instance=entry.getKey();
                var server=node(root,new Instance(instance,passwords.containsKey(instance),profiles.global(instance),entry.getValue().size()));
                if(entry.getValue().isEmpty())node(server,Placeholder.CONNECT);
                for(String name:entry.getValue()){
                    Source db=instance.withDatabase(name);
                    var base=node(server,new Database(db));
                    if(db.equals(focus))target=new TreePath(base.getPath());
                    Catalog catalog=schemas.get(db);
                    if(catalog==null){node(base,Placeholder.LOAD);continue;}
                    // The tables of the schema most likely wanted, the first time only.
                    if(first && db.equals(focus))opened=catalog.first(db.options().visibleSchemas()) instanceof Table t?t.schema():null;
                    Map<String,DefaultMutableTreeNode> groups=new LinkedHashMap<>();
                    // Every schema the user may use, also without tables; a search shows only the schemas that match.
                    var visible=db.options().visibleSchemas();
                    if(query.isEmpty())for(String schemaName:catalog.schemaNames())
                        if(visible.isEmpty() || visible.contains(schemaName))groups.put("s:"+schemaName,node(base,schemaName));
                    for(var item:catalog.tables().entrySet()){
                        Table t=item.getKey();
                        if(!db.options().visibleSchemas().isEmpty() && !db.options().visibleSchemas().contains(t.schema()))continue;
                        var columns=item.getValue();
                        var indexes=catalog.indexes().get(t);
                        if(!query.isEmpty() && !t.toString().toLowerCase(Locale.ROOT).contains(query)
                            && columns.stream().noneMatch(c->c.name().toLowerCase(Locale.ROOT).contains(query))
                            && indexes.stream().noneMatch(i->i.name().toLowerCase(Locale.ROOT).contains(query)))continue;
                        var schema=t.schema().isEmpty()?base:groups.computeIfAbsent("s:"+t.schema(),k->node(base,t.schema()));
                        var group=groups.computeIfAbsent(t.view()+":"+t.schema(),k->node(schema,t.view()?"Views":"Tables"));
                        var table=catalog.unreadable().contains(t)?new NodeRenderer.Unreadable(t):new DefaultMutableTreeNode(t);
                        group.add(table);
                        var fields=node(table,"Columns ("+columns.size()+")");
                        var references=catalog.extra().references.getOrDefault(t,Set.of());
                        var indexed=catalog.extra().indexed.getOrDefault(t,Set.of());
                        columns.forEach(c->fields.add(new NodeRenderer.FieldNode(c,references.contains(c.name()),indexed.contains(c.name()))));
                        var primary=columns.stream().filter(Column::key).map(Column::name).toList();
                        var extra=catalog.extra();
                        var constraints=new ArrayList<SqliteObjects.Detail>();
                        if(!primary.isEmpty())constraints.add(new SqliteObjects.Detail("key","key #1","("+String.join(", ",primary)+")"));
                        constraints.addAll(extra.unique.getOrDefault(t,List.of()));
                        group(table,"Keys",constraints);
                        group(table,"Foreign keys",extra.foreign.get(t));
                        group(table,"Indexes",indexes.stream().sorted(Comparator.comparing(i->!i.name().startsWith("sqlite_autoindex_"))).toList());
                        group(table,"Checks",extra.checks.get(t));
                        // Found by a column, not by its name: the column shows why. A few of them only, as "id" is everywhere.
                        if(!query.isEmpty() && !t.toString().toLowerCase(Locale.ROOT).contains(query) && explained++<20
                            && columns.stream().anyMatch(c->c.name().toLowerCase(Locale.ROOT).contains(query)))expand.add(new TreePath(fields.getPath()));
                        if(!query.isEmpty() || first && db.equals(focus) && !t.view() && t.schema().equals(opened))expand.add(new TreePath(group.getPath()));
                    }
                    for(var view:virtualViews.of(db)){
                        Table t=view.table();
                        if(!visible.isEmpty() && !t.schema().isEmpty() && !visible.contains(t.schema()))continue;
                        if(!query.isEmpty() && !t.toString().toLowerCase(Locale.ROOT).contains(query))continue;
                        var schema=t.schema().isEmpty()?base:groups.computeIfAbsent("s:"+t.schema(),k->node(base,t.schema()));
                        groups.computeIfAbsent("virtual:"+t.schema(),k->node(schema,"Virtual Views")).add(new DefaultMutableTreeNode(t));
                    }
                    if(!catalog.extra().server.isEmpty() && query.isBlank()){
                        var objects=node(server,"Server Objects");
                        catalog.extra().server.forEach((label,items)->group(objects,label,items));
                    }
                    groups.forEach((key,group)->{
                        if(!key.startsWith("s:"))group.setUserObject(group.getUserObject()+" ("+group.getChildCount()+")");
                        else if(group.getChildCount()==0)node(group,Placeholder.EMPTY);
                    });
                    if(groups.isEmpty())node(base,query.isBlank()?Placeholder.EMPTY:Placeholder.UNMATCHED);
                }
            }
            model.reload();
            for(var p:expand)tree.expandPath(p);
            for(int i=0;i<tree.getRowCount();i++){
                TreePath p=tree.getPathForRow(i);
                if(expanded.contains(key(p)))tree.expandPath(p);
                if(selected.equals(key(p)))tree.setSelectionPath(p);
            }
            if(!first)tree.scrollRectToVisible(scrolled);
            else if(target!=null){
                tree.expandPath(target);
                if(!target.isDescendant(tree.getSelectionPath()))tree.setSelectionPath(target);
                tree.scrollPathToVisible(target);
            }
        }finally{rebuilding=false;}
    }
    void locateEditor(){
        var editor=FileEditorManager.getInstance(project).getSelectedEditor();
        var desk=editor instanceof DbEditorProvider.Editor d?d.desk:
            editor instanceof SqliteEditorProvider.Editor e?e.desk:null;
        if(desk==null)return;
        search.setText("");
        if(searching.isRunning()){searching.stop();rebuild(null);}
        var nodes=root.depthFirstEnumeration();
        while(nodes.hasMoreElements()){
            var node=(DefaultMutableTreeNode)nodes.nextElement();
            if(desk.target==null?!(node.getUserObject() instanceof Database):!desk.target.equals(node.getUserObject()))continue;
            var path=new TreePath(node.getPath());
            if(!desk.active.equals(selection(path).database))continue;
            tree.setSelectionPath(path);tree.scrollPathToVisible(path);tree.requestFocusInWindow();break;
        }
    }
    void dispose(){
        disposed=true;
        announce.stop();
        searching.stop();
        waiting.clear();
        closing=true;
        sessionSaver.stop();
        Disposer.dispose(lifetime);
        profiles.shared.listeners.remove(syncProfiles);
        passwords.clear();
        worker.shutdownNow();
        ToolTipManager.sharedInstance().unregisterComponent(tree);
    }
}
