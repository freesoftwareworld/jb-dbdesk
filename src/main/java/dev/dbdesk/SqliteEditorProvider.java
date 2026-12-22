package dev.dbdesk;

import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindowManager;
import javax.swing.*;
import java.awt.*;
import java.beans.PropertyChangeListener;
import java.util.List;

public final class SqliteEditorProvider implements FileEditorProvider, DumbAware {
    public boolean accept(Project p,VirtualFile f){
        if(!f.isInLocalFileSystem() || f.isDirectory())return false;
        String ext=f.getExtension();
        if("sqlite".equalsIgnoreCase(ext) || "sqlite3".equalsIgnoreCase(ext))return true;
        if(!"db".equalsIgnoreCase(ext) && !"db3".equalsIgnoreCase(ext))return false;
        return f.getFileType()==SqliteFileType.INSTANCE || "SQLite Database".equals(f.getFileType().getName());
    }
    public String getEditorTypeId(){return "dbdesk-sqlite";}
    public FileEditorPolicy getPolicy(){return FileEditorPolicy.HIDE_DEFAULT_EDITOR;}
    public FileEditor createEditor(Project p,VirtualFile f){return new Editor(p,f);}

    static final class Editor extends UserDataHolderBase implements FileEditor {
        final VirtualFile file;
        final Project project;
        final JPanel content=new JPanel(new BorderLayout());
        final JLabel message=new JLabel("Opening SQLite…",SwingConstants.CENTER);
        private final java.beans.PropertyChangeSupport listeners=new java.beans.PropertyChangeSupport(this);
        Desk desk;
        Runnable detach=()->{};
        boolean disposed;
        Editor(Project p,VirtualFile f){
            project=p;
            file=f;
            content.add(message);
            ToolWindowManager.getInstance(p).invokeLater(this::open);
        }
        void open(){
            if(!isValid())return;
            var w=ToolWindowManager.getInstance(project).getToolWindow("DB Desk");
            if(w==null){message.setText("DB Desk is unavailable.");return;}
            w.show(()->{
                if(!isValid())return;
                var panel=w.getContentManager().getContent(0);
                if(panel!=null && panel.getComponent() instanceof Explorer explorer){
                    explorer.worker.execute(()->{
                        try{
                            Source s=Source.sqlite(file.toNioPath());
                            var login=new Source.Login(s,"");
                            var metadata=Explorer.metadata(login);
                            SwingUtilities.invokeLater(()->{
                                if(isValid() && !explorer.disposed)mount(explorer,s,metadata);
                            });
                        }catch(Exception | LinkageError error){
                            SwingUtilities.invokeLater(()->message.setText("Cannot open the SQLite file: "+Ui.message(error)));
                        }
                    });
                }
            });
        }
        void mount(Explorer explorer,Source candidate,Explorer.Metadata metadata){
            Source s=explorer.databases.keySet().stream().filter(existing->!existing.postgres() &&
                existing.database().equals(candidate.database())).findFirst().orElse(candidate);
            explorer.databases.put(s,List.of(s.database()));
            explorer.schemas.put(s,metadata.catalog());
            explorer.passwords.put(s,"");
            if(!explorer.profiles.all().contains(s))explorer.profiles.replace(null,s,false);
            explorer.search.setText("");
            explorer.rebuild(s);
            explorer.info(s.name()+" · "+metadata.catalog().tables().size()+" objects");
            Db.Table t=Explorer.first(metadata.catalog());
            var selected=new Explorer.Selection(s,s,t,t);
            desk=new Desk(new Source.Login(s,""),t,"",()->explorer.console(selected),()->explorer.load(s,s));
            if(t==null)desk.sql=new SqlEditor(project,desk);
            desk.edited=()->listeners.firePropertyChange(FileEditor.getPropModified(),null,isModified());
            detach=QueryServices.attach(project,desk,file.getName());
            content.removeAll();
            content.add(desk);
            content.revalidate();
            content.repaint();
        }
        public JComponent getComponent(){return content;}
        public JComponent getPreferredFocusedComponent(){return desk==null?content:desk.target==null?desk.sql.focus():desk.grid;}
        public String getName(){return "DB Desk";}
        public VirtualFile getFile(){return file;}
        public boolean isValid(){return !disposed && file.isValid() && !project.isDisposed();}
        public boolean isModified(){return desk!=null && desk.grid.dirty();}
        public void setState(FileEditorState s){}
        public void addPropertyChangeListener(PropertyChangeListener l){listeners.addPropertyChangeListener(l);}
        public void removePropertyChangeListener(PropertyChangeListener l){listeners.removePropertyChangeListener(l);}
        public void dispose(){disposed=true;detach.run();if(desk!=null)desk.dispose();}
    }
}
