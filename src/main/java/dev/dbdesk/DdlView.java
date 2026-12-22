package dev.dbdesk;

import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.nio.file.*;

/** The DDL of a table or view, highlighted, to copy or to save to the data source's DDL folder. */
final class DdlView extends DialogWrapper {
    private final String text;
    private final JComponent editor;
    private final Source source;
    private final Db.Table table;

    static void show(Component parent,Source source,Db.Table table,String text){new DdlView(parent,source,table,text).show();}

    private DdlView(Component parent,Source source,Db.Table table,String text){
        super(parent,true);
        this.source=source;
        this.table=table;
        this.text=text.strip();
        var viewer=SqlEditor.viewer(Ide.project(parent),getDisposable());
        SqlEditor.show(viewer,this.text);
        viewer.setVerticalScrollbarVisible(true);
        editor=viewer.getComponent();
        editor.setBorder(JBUI.Borders.customLine(com.intellij.ui.JBColor.border(),1));
        editor.setPreferredSize(JBUI.size(680,420));
        setTitle("DDL · "+table);
        setOKButtonText("Close");
        init();
    }
    @Override protected JComponent createCenterPanel(){return editor;}
    @Override protected String getDimensionServiceKey(){return "dev.dbdesk.Ddl";}
    @Override protected Action[] createActions(){return new Action[]{getOKAction()};}
    @Override protected Action[] createLeftSideActions(){
        var copy=new AbstractAction("Copy"){
            public void actionPerformed(ActionEvent e){
                CopyPasteManager.getInstance().setContents(new StringSelection(text));
                putValue(NAME,"Copied");
                var back=new Timer(1500,done->putValue(NAME,"Copy"));
                back.setRepeats(false);
                back.start();
            }
        };
        if(source.options().ddlDirectory().isBlank())return new Action[]{copy};
        return new Action[]{copy,new AbstractAction("Save to DDL Mapping"){
            public void actionPerformed(ActionEvent e){save();}
        }};
    }
    private void save(){
        Path output=Path.of(source.options().ddlDirectory()).resolve(table.name().replaceAll("[^\\p{L}\\p{N}._-]","_")+".sql");
        try{
            boolean exists=Files.exists(output);
            if(!Ui.confirm(editor,"Save DDL",(exists?"Replace ":"Save the DDL to ")+output+"?",exists?"Replace":"Save"))return;
            Files.createDirectories(output.getParent());
            Files.writeString(output,text+"\n");
            DbEditorProvider.Tab.refresh(output);
        }catch(Exception e){Ide.error(editor,"Save DDL",Ui.message(e));}
    }
}
