package dev.dbdesk;

import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import javax.swing.*;
import java.beans.PropertyChangeListener;
import java.util.function.Supplier;

public final class DbEditorProvider implements FileEditorProvider, DumbAware {
    static final class Tab extends LightVirtualFile {
        final Supplier<Desk> factory;
        final Source source;
        final Db.Table table;
        /** The query file a console saves its text into, or null. */
        final java.nio.file.Path file;
        Tab(String name,Source source,Db.Table table,Supplier<Desk> factory){this(name,source,table,null,factory);}
        Tab(String name,Source source,Db.Table table,java.nio.file.Path file,Supplier<Desk> factory){
            super(name,"");
            this.source=source;
            this.table=table;
            this.file=file;
            this.factory=factory;
        }
        /** Writes a query file's text, and lets the IDE see the change. */
        void write(Desk desk){
            if(file==null || desk.sql==null)return;
            try{
                java.nio.file.Files.writeString(file,desk.sql.text());
                refresh(file);
            }catch(java.io.IOException e){desk.error("Saving "+file.getFileName()+" failed · "+Ui.message(e));}
        }
        /** Lets the IDE see a file DB Desk wrote, from a context where the IDE may change its model. */
        static void refresh(java.nio.file.Path file){
            var app=com.intellij.openapi.application.ApplicationManager.getApplication();
            app.invokeLater(()->com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshNioFiles(java.util.List.of(file),true,false,null),
                com.intellij.openapi.application.ModalityState.nonModal());
        }
    }
    public boolean accept(Project p,VirtualFile file){ return file instanceof Tab; }
    public String getEditorTypeId(){return "dbdesk-data";}
    public FileEditorPolicy getPolicy(){return FileEditorPolicy.HIDE_DEFAULT_EDITOR;}
    public FileEditor createEditor(Project p,VirtualFile file){return new Editor(p,(Tab)file);}

    static final class Editor extends UserDataHolderBase implements FileEditor {
        final Desk desk;
        final Tab tab;
        final Runnable detach;
        /** Saves a query file a moment after the last keystroke. */
        private final javax.swing.Timer saver;
        private final java.beans.PropertyChangeSupport listeners=new java.beans.PropertyChangeSupport(this);
        Editor(Project p,Tab tab){
            this.tab=tab;desk=tab.factory.get();
            desk.title=tab.getName();
            if(desk.target==null)desk.sql=new SqlEditor(p,desk);
            detach=QueryServices.attach(p,desk,tab.getName());
            saver=new javax.swing.Timer(400,e->tab.write(desk));
            saver.setRepeats(false);
            desk.edited=()->listeners.firePropertyChange(FileEditor.getPropModified(),null,isModified());
            if(tab.file!=null){
                var changed=desk.textChanged;
                desk.textChanged=()->{changed.run();saver.restart();};
            }
        }
        public JComponent getComponent(){return desk;}
        public JComponent getPreferredFocusedComponent(){return desk.target==null?desk.sql.focus():desk.grid;}
        public String getName(){return desk.target==null?"Query Console":"Data";}
        public VirtualFile getFile(){return tab;}
        public boolean isValid(){return !desk.disposed;}
        /** Rows edited but not submitted. */
        public boolean isModified(){return desk.grid.dirty();}
        public void setState(FileEditorState state){}
        public void addPropertyChangeListener(PropertyChangeListener l){listeners.addPropertyChangeListener(l);}
        public void removePropertyChangeListener(PropertyChangeListener l){listeners.removePropertyChangeListener(l);}
        public void dispose(){
            if(saver.isRunning()){saver.stop();tab.write(desk);}
            detach.run();desk.dispose();
        }
    }
}
