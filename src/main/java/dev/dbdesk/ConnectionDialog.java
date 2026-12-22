package dev.dbdesk;

import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.ui.ColorChooserService;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.*;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import static dev.dbdesk.Ui.*;

/** The data sources of the project and the IDE, and the settings of the selected one. */
final class ConnectionDialog extends JDialog {
    private static final String TITLE="Data Sources";
    final Explorer owner;
    final SourceSidebar sidebar;
    final JTextField name=new JBTextField(),comment=new JBTextField(),host=new JBTextField(),
        port=new JBTextField(),user=new JBTextField(),url=new JBTextField(),file=new JBTextField(),
        schema=new JBTextField(),mapping=new JBTextField();
    final JPasswordField password=new JBPasswordField();
    final JComboBox<String> db=new ComboBox<>(),ssl=new ComboBox<>(new String[]{"prefer","disable","allow","require","verify-ca","verify-full"}),
        save=new ComboBox<>(new String[]{"For this session","Forever"}),auth=new ComboBox<>(new String[]{"User & Password","No password"});
    final JCheckBox readOnly=new JBCheckBox("Read-only connection");
    final JSpinner timeout=new JSpinner(new SpinnerNumberModel(10,1,3600,1));
    final JTabbedPane tabs=new JBTabbedPane();
    final JPanel schemaList=new JPanel();
    final Set<String> selectedSchemas=new LinkedHashSet<>();
    final JPanel cards=new JPanel(new CardLayout(){
        /** As tall as the card in view, so that the form below it follows at once. */
        @Override public Dimension preferredLayoutSize(Container parent){
            for(var card:parent.getComponents())if(card.isVisible())return card.getPreferredSize();
            return super.preferredLayoutSize(parent);
        }
    });
    final JButton driver=Desk.textButton("PostgreSQL",()->{}),color=Desk.textButton("Color",this::colorMenu),
        test=new JButton("Test Connection"),ok=new JButton("OK"),apply=new JButton("Apply");
    /** Saves the profile after its connection failed, for a server that cannot be reached now. */
    private final JButton keep=new JButton("Save Anyway");
    final Status feedback=new Status();
    Source previous;
    boolean pg,loading,typedUrl;
    String tint="";
    int revision;
    /** The password already entered for the profile in the form, as it is without a change. */
    private Source.Login unreachable;

    ConnectionDialog(Explorer owner,Source selected,boolean postgres){
        super(SwingUtilities.getWindowAncestor(owner),TITLE,ModalityType.APPLICATION_MODAL);
        this.owner=owner;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        db.setEditable(true);
        var body=new JPanel(new BorderLayout());
        sidebar=new SourceSidebar(this);
        body.add(sidebar,BorderLayout.WEST);
        ((FlatButton)driver).dropdown();
        ((FlatButton)color).dropdown();
        var main=new JPanel(new BorderLayout());
        var heading=new Form().row("Name:",name,null,color).row("Comment:",comment);
        heading.setBorder(pad(10,22,8,22)); // in line with the fields of the tabs
        main.add(heading,BorderLayout.NORTH);
        tabs.addTab("General",page(general()));
        tabs.addTab("Options",page(new Form().row("",readOnly).hint("DB Desk and the server both refuse to change data.")
            .row("DDL directory:",browse(mapping,true)).hint("Go to DDL can save the SQL of a table to this folder.")));
        tabs.addTab("SSL",page(new Form().row("SSL mode:",ssl).hint("Passed to the PostgreSQL JDBC driver as sslmode.")
            .hint("For an SSH tunnel, enter its forwarded host and port in General.")));
        schemaList.setLayout(new BoxLayout(schemaList,BoxLayout.Y_AXIS));
        JPanel schemas=new JPanel(new BorderLayout());
        schemas.add(new Form().row("Current schema:",schema).hint("Names without a schema are looked up here first.")
            .alone(new TitledSeparator("Show in the Tree")),BorderLayout.NORTH);
        var top=new JPanel(new BorderLayout());
        top.add(schemaList,BorderLayout.NORTH);
        schemas.add(scroll(top));
        tabs.addTab("Schemas",schemas);
        tabs.addTab("Advanced",page(new Form().row("Timeout, seconds:",timeout).hint("For PostgreSQL, how long to wait for a connection; for SQLite, for a lock.")));
        main.add(tabs);
        JPanel checks=new JPanel(new BorderLayout(px(4),0));
        checks.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,0,line()),pad(8,19,8,19)));
        var testing=new JPanel(new BorderLayout());
        testing.add(test,BorderLayout.NORTH);
        checks.add(testing,BorderLayout.WEST);
        feedback.setBorder(pad(6,8,4,8));
        checks.add(feedback);
        var keeping=new JPanel(new BorderLayout());
        keeping.add(keep,BorderLayout.NORTH);
        checks.add(keeping,BorderLayout.EAST);
        keep.setVisible(false);
        keep.addActionListener(e->{
            if(unreachable!=null && owner.store(unreachable,previous,sidebar.selected.shared))dispose();
        });
        main.add(checks,BorderLayout.SOUTH);
        body.add(main);
        JPanel footer=new JPanel(new FlowLayout(FlowLayout.RIGHT,px(8),0));
        footer.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,0,line()),pad(10,8,10,6)));
        JButton cancel=new JButton("Cancel");
        cancel.addActionListener(e->dispose());
        for(var b:List.of(cancel,apply,ok)){
            b.setPreferredSize(new Dimension(Math.max(px(84),b.getPreferredSize().width),b.getPreferredSize().height));
            footer.add(b);
        }
        body.add(footer,BorderLayout.SOUTH);
        setContentPane(body);
        getRootPane().setDefaultButton(ok);
        getRootPane().registerKeyboardAction(e->dispose(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        test.addActionListener(e->submit(false,false));
        apply.addActionListener(e->submit(true,false));
        ok.addActionListener(e->{
            if(sidebar.profilesChanged && sidebar.selected.saved && !apply.isEnabled())dispose();
            else submit(true,true);
        });
        auth.addActionListener(e->{password.setEnabled(auth.getSelectedIndex()==0);dirty();});
        driver.addActionListener(e->driverMenu(driver,false));
        for(var input:List.of(host,port,user,password,name,comment,file,schema,mapping,url,(JTextField)db.getEditor().getEditorComponent())){
            input.getDocument().addDocumentListener(new DocumentListener(){
                public void insertUpdate(DocumentEvent e){
                    changed();
                    if(input==url && !loading && pg && e.getLength()>1){
                        String pasted=url.getText();
                        SwingUtilities.invokeLater(()->{
                            if(url.getText().equals(pasted))tryImportUrl();
                        });
                    }
                }
                public void removeUpdate(DocumentEvent e){changed();}
                public void changedUpdate(DocumentEvent e){changed();}
                void changed(){
                    if(loading)return;
                    if(input==name && sidebar.selected!=null)sidebar.selected.setText(name.getText());
                    if(input==url)typedUrl=true;
                    else if(input==host || input==port || input==file || input==db.getEditor().getEditorComponent()){
                        typedUrl=false;syncUrl();
                    }
                    dirty();
                }
            });
        }
        url.addFocusListener(new FocusAdapter(){
            @Override public void focusLost(FocusEvent e){if(!e.isTemporary())tryImportUrl();}
        });
        for(var combo:List.of(save,ssl))combo.addActionListener(e->dirty());
        timeout.addChangeListener(e->dirty());
        readOnly.addActionListener(e->dirty());
        sidebar.populate(selected,postgres);
        setMinimumSize(JBUI.size(700,600));
        setSize(JBUI.size(840,640));
        setLocationRelativeTo(SwingUtilities.getWindowAncestor(owner));
    }
    /** Labels and fields in shared columns: every page of the dialog lines up with the others. */
    private static final class Form extends JPanel {
        private int row;
        Form(){
            super(new GridBagLayout());
            setBorder(pad(10,14,8,14));
            var c=new GridBagConstraints();
            c.gridx=0;c.gridy=row++;
            add(Box.createHorizontalStrut(px(118)),c);
        }
        private void put(Component component,int x,int width,double weight,int left,int top){
            var c=new GridBagConstraints();
            c.gridx=x;c.gridy=row;c.gridwidth=width;c.weightx=weight;
            c.anchor=GridBagConstraints.WEST;c.fill=GridBagConstraints.HORIZONTAL;
            c.insets=new Insets(px(top),px(left),px(top),0);
            add(component,c);
        }
        Form row(String label,JComponent field){return row(label,field,null,null);}
        /** A field, and a short one after it with a label of its own, if any. */
        Form row(String label,JComponent field,String second,JComponent other){
            var name=new JBLabel(label);
            name.setLabelFor(field);
            put(name,0,1,0,0,3);
            put(field,1,other==null?3:1,1,0,3);
            if(other!=null){
                put(new JBLabel(second==null?"":second),2,1,0,second==null?0:14,3);
                if(second!=null)other.setPreferredSize(new Dimension(px(156),other.getPreferredSize().height));
                put(other,3,1,0,8,3);
            }
            row++;
            return this;
        }
        Form alone(JComponent component){
            put(component,0,4,1,0,3);
            row++;
            return this;
        }
        Form hint(String text){
            var hint=new JBLabel(text,UIUtil.ComponentStyle.SMALL,UIUtil.FontColor.BRIGHTER);
            hint.setBorder(pad(0,3,6,0)); // level with the frame of the field above it
            put(hint,1,3,1,0,0);
            row++;
            return this;
        }
    }
    private static JComponent page(JComponent form){
        var page=new JPanel(new BorderLayout());
        page.add(form,BorderLayout.NORTH);
        return page;
    }
    private static final Map<String,String> COLORS=new LinkedHashMap<>();
    static{
        COLORS.put("Red","#db5c5c");COLORS.put("Orange","#e08855");COLORS.put("Yellow","#d6ae58");COLORS.put("Green","#5fad65");
        COLORS.put("Blue","#548af7");COLORS.put("Violet","#a571e6");COLORS.put("Gray","#868a91");
    }
    /** A swatch of a color, or its outline for none. */
    private static Icon swatch(Color fill){
        return new Icon(){
            public int getIconWidth(){return px(14);}
            public int getIconHeight(){return px(14);}
            public void paintIcon(Component c,Graphics g,int x,int y){
                var p=(Graphics2D)g.create();
                p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                int size=px(12),arc=px(4);
                p.setColor(fill==null?muted():fill);
                if(fill==null)p.drawRoundRect(x+1,y+1,size-1,size-1,arc,arc);
                else p.fillRoundRect(x+1,y+1,size,size,arc,arc);
                p.dispose();
            }
        };
    }
    private void colorMenu(){
        var menu=new DeskMenu();
        menu.add("No Color",swatch(null),()->tint(""));
        COLORS.forEach((label,hex)->menu.add(label,swatch(parse(hex)),()->tint(hex)));
        menu.separator();
        menu.add("Custom…",(Icon)null,()->{
            Color c=ColorChooserService.getInstance().showDialog(owner.project,this,"Data Source Color",parse(tint),false,List.of(),false);
            if(c!=null)tint(String.format("#%06x",c.getRGB()&0xffffff));
        });
        menu.show(color,0,color.getHeight());
    }
    private void tint(String next){
        tint=next;
        color.setIcon(swatch(parse(tint)));
        dirty();
    }
    void dirty(){
        if(loading)return;
        revision++;
        apply.setEnabled(true);
        keep.setVisible(false);
    }
    void driverMenu(JButton anchor,boolean add){
        var menu=new DeskMenu();
        for(String text:List.of("PostgreSQL","SQLite")){
            boolean postgres=text.equals("PostgreSQL");
            menu.add(text,postgres?"postgres":"sqlite",()->{
                if(add)addSource(postgres);
                else {setDriver(postgres);typedUrl=false;syncUrl();dirty();}
            });
        }
        menu.show(anchor,0,anchor.getHeight());
    }
    void addSource(boolean postgres){
        String title=postgres?"PostgreSQL":"SQLite";
        // Save: Forever by default, as in Database Tools: a password saved for the session is gone after a restart.
        Source s=new Source(title,postgres,"localhost",5432,postgres?"postgres":"","postgres","prefer",
            postgres?Source.Options.DEFAULT.remembered():Source.Options.DEFAULT);
        sidebar.addDraft(s);
    }
    void showSchemas(List<String> names){
        schemaList.removeAll();
        JCheckBox all=new JCheckBox("All schemas",selectedSchemas.isEmpty());
        schemaList.add(all);
        List<JCheckBox> boxes=new ArrayList<>();
        for(String text:names){
            JCheckBox box=new JCheckBox(text,all.isSelected() || selectedSchemas.contains(text));
            box.setEnabled(pg);
            box.addActionListener(e->{
                selectedSchemas.clear();
                boxes.stream().filter(AbstractButton::isSelected).forEach(b->selectedSchemas.add(b.getText()));
                if(selectedSchemas.isEmpty()){box.setSelected(true);selectedSchemas.add(text);}
                all.setSelected(selectedSchemas.size()==names.size());
                if(all.isSelected())selectedSchemas.clear();
                dirty();
            });
            boxes.add(box);schemaList.add(box);
        }
        all.setEnabled(pg && !names.isEmpty());
        all.addActionListener(e->{
            selectedSchemas.clear();
            for(var box:boxes)box.setSelected(all.isSelected());
            if(!all.isSelected() && !boxes.isEmpty()){
                var first=boxes.getFirst();first.setSelected(true);selectedSchemas.add(first.getText());
            }
            dirty();
        });
        if(names.isEmpty()){
            var unknown=new JBLabel("Test the connection to list the schemas",UIUtil.ComponentStyle.REGULAR,UIUtil.FontColor.BRIGHTER);
            unknown.setBorder(pad(4,2,0,0));
            schemaList.add(unknown);
            all.setVisible(false);
        }
        for(var box:boxes)box.setBorder(pad(3,18,3,0));
        all.setBorder(pad(3,0,3,0));
        schemaList.setBorder(pad(0,14,8,14));
        schemaList.revalidate();schemaList.repaint();
    }
    void setDriver(boolean postgres){
        pg=postgres;driver.setText(pg?"PostgreSQL":"SQLite");
        ((CardLayout)cards.getLayout()).show(cards,driver.getText());
        tabs.setEnabledAt(2,pg);schema.setEnabled(pg);
        if(!pg && (tabs.getSelectedIndex()==2 || tabs.getSelectedIndex()==3))tabs.setSelectedIndex(0);
        driver.setIcon(icon(pg?"postgres":"sqlite"));
        feedback.info(" ");
        if(!loading && sidebar.selected!=null)sidebar.selected.display(name.getText(),pg);
    }
    void load(Source s){
        loading=true;
        previous=sidebar.selected.saved?s:null;
        keep.setVisible(false);
        setDriver(s.postgres());
        name.setText(s.name());comment.setText(s.options().comment());
        tint(s.options().color());
        host.setText(s.host().isBlank()?"localhost":s.host());port.setText(""+(s.port()==0?5432:s.port()));
        user.setText(s.user());password.setText(owner.passwords.getOrDefault(s,""));
        ((JBPasswordField)password).getEmptyText().setText(previous!=null && s.options().remember() && !owner.passwords.containsKey(s)?"Saved":"");
        auth.setSelectedIndex(0);save.setSelectedIndex(s.options().remember()?1:0);
        ssl.setSelectedItem(pg?s.ssl():"prefer");
        db.removeAllItems();owner.databases.getOrDefault(s,List.of()).forEach(db::addItem);
        db.setSelectedItem(pg?s.database():"postgres");file.setText(pg?"":s.database());
        selectedSchemas.clear();selectedSchemas.addAll(s.options().visibleSchemas());
        // The schemas of a connected database are known: list them all, not only the ones chosen.
        var known=new ArrayList<String>(owner.schemas.containsKey(s)?owner.schemas.get(s).schemaNames():List.of());
        for(String chosen:selectedSchemas)if(!known.contains(chosen))known.add(chosen);
        schema.setText(pg?s.options().schema():"main");showSchemas(pg?known:List.of("main"));mapping.setText(s.options().ddlDirectory());
        timeout.setValue(s.options().timeout());readOnly.setSelected(s.options().readOnly());
        typedUrl=false;syncUrl();loading=false;apply.setEnabled(false);revision++;
        tabs.setSelectedIndex(0);
    }
    private JComponent browse(JTextField input,boolean folder){
        return new TextFieldWithBrowseButton(input,e->{
            var chosen=Ide.open(this,folder,input.getText().strip());
            if(chosen!=null)input.setText(chosen.toString());
        });
    }
    private JComponent general(){
        var postgres=new Form().row("Host:",host,"Port:",port).row("Authentication:",auth)
            .row("User:",user).row("Password:",password,"Save:",save).row("Database:",db);
        var sqlite=new Form().row("File:",browse(file,false));
        cards.add(postgres,"PostgreSQL");cards.add(sqlite,"SQLite");
        for(var form:List.of(postgres,sqlite))form.setBorder(pad(0,14,0,14));
        var type=new JPanel(new BorderLayout());
        type.add(driver,BorderLayout.WEST);
        var page=new JPanel(new BorderLayout());
        var top=new Form().row("Driver:",type);
        top.setBorder(pad(8,14,0,14));
        page.add(top,BorderLayout.NORTH);
        page.add(cards);
        var bottom=new Form().row("URL:",url).hint("Paste a URL here to fill in the fields above.");
        bottom.setBorder(pad(6,14,4,14));
        page.add(bottom,BorderLayout.SOUTH);
        return page(page);
    }
    void syncUrl(){
        boolean was=loading;loading=true;
        url.setText(pg?"jdbc:postgresql://"+host.getText()+":"+port.getText()+"/"+db.getEditor().getItem():"jdbc:sqlite:"+file.getText());
        url.setCaretPosition(0);loading=was;
    }
    void tryImportUrl(){
        if(!pg || !typedUrl || loading)return;
        try{importUrl();}
        catch(IllegalArgumentException ignored){ /* Validate incomplete input on submit. */ }
    }
    void importUrl(){
        var parsed=PostgresUrl.parse(url.getText());
        loading=true;
        try{
            host.setText(parsed.host());
            port.setText(Integer.toString(parsed.port()));
            if(parsed.database()!=null)db.setSelectedItem(parsed.database());
            if(parsed.user()!=null)user.setText(parsed.user());
            if(parsed.password()!=null){
                auth.setSelectedIndex(0);
                password.setText(parsed.password());
            }
            if(parsed.sslMode()!=null)ssl.setSelectedItem(parsed.sslMode());
            if(parsed.schema()!=null)schema.setText(parsed.schema());
            if(parsed.timeout()!=null)timeout.setValue(parsed.timeout());
            typedUrl=false;
            syncUrl();
        }finally{loading=false;}
    }
    /** A field with a value that cannot be used. */
    private static final class Invalid extends IllegalArgumentException {
        final transient JComponent field;
        Invalid(String message,JComponent field){super(message);this.field=field;}
    }
    private int port(){
        try{
            int number=Integer.parseInt(port.getText().strip());
            if(number>0 && number<65536)return number;
        }catch(NumberFormatException ignored){}
        throw new Invalid("The port is a number from 1 to 65535",port);
    }
    Source.Login login()throws Exception{
        if(pg && typedUrl)importUrl();
        String title=name.getText().strip(),address=host.getText().strip();
        String database=pg?String.valueOf(db.getEditor().getItem()).strip():file.getText().strip();
        int number=pg?port():0;
        if(!pg && typedUrl){
            String raw=url.getText().strip();
            if(!raw.startsWith("jdbc:sqlite:"))throw new IllegalArgumentException("Expected a SQLite JDBC URL");
            database=raw.substring(12);
        }
        if(pg){
            if(address.isBlank())throw new Invalid("Enter the host",host);
            if(user.getText().isBlank())throw new Invalid("Enter the user",user);
            if(database.isBlank())throw new Invalid("Enter the database",(JComponent)db.getEditor().getEditorComponent());
        }else if(database.isBlank())throw new Invalid("Choose a SQLite file",file);
        if(!pg){
            if(owner.project!=null && owner.project.getBasePath()!=null && !Path.of(database).isAbsolute())
                database=Path.of(owner.project.getBasePath()).resolve(database).toString();
            if(!Files.isRegularFile(Path.of(database)))throw new Invalid("There is no file "+database,file);
            database=Path.of(database).toRealPath().toString();
        }
        if(title.isEmpty())title=pg?database+"@"+address:Path.of(database).getFileName().toString();
        var opts=new Source.Options(comment.getText(),tint,pg && save.getSelectedIndex()==1 && auth.getSelectedIndex()==0,
            readOnly.isSelected(),pg?schema.getText():"",(Integer)timeout.getValue(),mapping.getText(),pg?List.copyOf(selectedSchemas):List.of());
        Source s=new Source(title,pg,pg?address:"",number,database,pg?user.getText():"",pg?ssl.getSelectedItem().toString():"",opts);
        return new Source.Login(s,pg && auth.getSelectedIndex()==0?new String(password.getPassword()):"");
    }
    void submit(boolean store,boolean close){
        try{
            var input=login();
            int version=revision;
            Source old=previous;
            var row=sidebar.selected;
            if(store && owner.databases.containsKey(input.source()) && !input.source().equals(old))throw new Invalid("There is already a data source with these settings",name);
            boolean changed=apply.isEnabled();
            test.setEnabled(false);apply.setEnabled(false);ok.setEnabled(false);
            keep.setVisible(false);
            feedback.info("Connecting to "+(pg?input.source().host()+":"+input.source().port():Path.of(input.source().database()).getFileName())+"…");
            new SwingWorker<Source.Login,Void>(){
                final List<String> names=new ArrayList<>(),databases=new ArrayList<>();
                protected Source.Login doInBackground()throws Exception{
                    var login=input;
                    if(old!=null && old.options().remember() && input.password().isEmpty() && authMode(input.source(),old)){
                        String saved=Secrets.read(old);
                        if(saved!=null)login=new Source.Login(input.source(),saved);
                    }
                    try(Db connection=Db.open(login)){
                        connection.query("SELECT 1",null,1);
                        databases.addAll(connection.databases(login.source()));
                        if(connection.pg){
                            var result=connection.query("SELECT nspname FROM pg_namespace WHERE nspname !~ '^pg_' AND nspname <> 'information_schema' AND has_schema_privilege(oid,'USAGE') ORDER BY 1",null,10000);
                            for(var row:result.rows())names.add(row[0].toString());
                        }else names.add("main");
                    }
                    return login;
                }
                protected void done(){
                    if(!isDisplayable())return;
                    test.setEnabled(true);ok.setEnabled(true);apply.setEnabled(true);
                    if(revision!=version){feedback.info("The settings changed: test again");return;}
                    try{
                        var login=get();
                        if(pg){
                            loading=true;
                            db.removeAllItems();databases.forEach(db::addItem);
                            db.setSelectedItem(login.source().database());
                            loading=false;
                        }
                        showSchemas(names);
                        apply.setEnabled(changed);
                        feedback.success("Connected");
                        if(store){
                            owner.connect(login,old,row.shared,()->{
                                row.saved=true;
                                row.source=login.source();
                                if(sidebar.selected==row){
                                    previous=login.source();
                                    if(revision==version)apply.setEnabled(false);
                                }
                            });
                            if(close)dispose();
                        }
                    }catch(Exception e){
                        failure(e.getCause()==null?e:e.getCause());
                        unreachable=input;
                        keep.setVisible(store);
                    }
                }
            }.execute();
        }catch(Exception e){failure(e);}
    }
    static boolean authMode(Source a,Source b){
        return a.options().remember() && a.host().equals(b.host()) && a.user().equals(b.user()) &&
            a.port()==b.port() && a.ssl().equals(b.ssl()) && a.database().equals(b.database());
    }
    void failure(Throwable e){
        if(e instanceof Invalid invalid && invalid.field!=null){
            tabs.setSelectedIndex(0);
            invalid.field.requestFocusInWindow();
        }
        feedback.error(e instanceof IllegalArgumentException?message(e):"Connection failed · "+message(e));
    }
}
