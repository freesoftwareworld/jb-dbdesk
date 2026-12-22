package dev.dbdesk;

import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.*;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Objects;
import static dev.dbdesk.Db.*;

/**
 * One column or index with its DDL, for what Modify Table does not cover: an index of a materialized view can change,
 * a view's columns and the objects of a read-only data source are only shown.
 */
final class ModifyItemDialog extends DialogWrapper {
    private final Source source;
    private final Table table;
    private final Object item;
    private final Modify.Definition current;
    private final JBTextField name=new JBTextField(),type=new JBTextField(),value=new JBTextField(),definition=new JBTextField();
    private final JBCheckBox toggle=new JBCheckBox();
    private final EditorEx preview;
    private List<String> plan=List.of();

    ModifyItemDialog(Project project,Source source,Table table,Object item,Modify.Definition current){
        super(project,true);
        this.source=source;
        this.table=table;
        this.item=item;
        this.current=current;
        preview=SqlEditor.viewer(project,getDisposable());
        boolean column=item instanceof Column;
        setTitle((current.locked()?"":"Modify ")+(column?"Column":"Index")+" · "+table);
        if(item instanceof Column c){
            name.setText(c.name());
            type.setText(c.type());
            value.setText(Objects.requireNonNullElse(c.defaultValue(),""));
            toggle.setText("Not null");
            toggle.setSelected(c.required());
        }else if(item instanceof Index i){
            name.setText(i.name());
            toggle.setText("Unique");
            toggle.setSelected(i.unique());
            try{definition.setText(Modify.body(i.definition()));}
            catch(RuntimeException e){definition.setText(Objects.requireNonNullElse(i.definition(),""));}
        }
        boolean postgres=source.postgres();
        name.setEditable(!current.locked());
        definition.setEditable(!current.locked());
        type.setEditable(postgres && !current.locked());
        for(var field:List.of(name,type,value,definition))field.setCaretPosition(0);
        value.setEditable(postgres && !current.locked());
        toggle.setEnabled(!current.locked() && !(item instanceof Column c && c.key()));
        for(var field:List.of(name,type,value,definition))field.getDocument().addDocumentListener(new DocumentAdapter(){
            @Override protected void textChanged(javax.swing.event.DocumentEvent e){refresh();}
        });
        toggle.addActionListener(e->refresh());
        setOKButtonText(current.locked()?"Close":"Execute");
        init();
        refresh();
    }
    /** The statements Execute closed the dialog with. */
    List<String> plan(){return plan;}
    @Override protected String getDimensionServiceKey(){return "dev.dbdesk.ModifyItem";}
    @Override public JComponent getPreferredFocusedComponent(){return name;}
    @Override protected Action[] createActions(){return current.locked()?new Action[]{getOKAction()}:super.createActions();}
    @Override protected JComponent createCenterPanel(){
        var form=FormBuilder.createFormBuilder().addLabeledComponent("Name:",name);
        if(item instanceof Column)form.addLabeledComponent("Type:",type).addLabeledComponent("Default:",value);
        else form.addLabeledComponent("Columns:",definition);
        form.addComponentToRightColumn(toggle);
        var fields=form.getPanel();
        fields.setBorder(JBUI.Borders.emptyBottom(8));
        var bottom=new JPanel(new BorderLayout(0,JBUI.scale(4)));
        bottom.add(new TitledSeparator(current.locked()?"DDL":"SQL Preview"),BorderLayout.NORTH);
        var editor=preview.getComponent();
        editor.setBorder(JBUI.Borders.customLine(JBColor.border(),1));
        bottom.add(editor);
        var panel=new JPanel(new BorderLayout());
        panel.add(fields,BorderLayout.NORTH);
        panel.add(bottom);
        panel.setPreferredSize(JBUI.size(560,340));
        return panel;
    }
    private void refresh(){
        if(current.locked()){SqlEditor.show(preview,current.sql());return;}
        String error=null;
        try{
            if(item instanceof Column c)plan=Modify.columnPlan(source.postgres(),table,c,name.getText(),type.getText(),value.getText(),toggle.isSelected());
            else{
                var i=(Index)item;
                boolean same=name.getText().equals(i.name()) && toggle.isSelected()==i.unique() && definition.getText().equals(Modify.body(i.definition()));
                plan=same?List.of():Modify.indexPlan(table,i,name.getText(),toggle.isSelected(),definition.getText());
            }
        }catch(IllegalArgumentException e){plan=List.of();error=e.getMessage();}
        SqlEditor.show(preview,error!=null?"-- "+error:plan.isEmpty()?"-- No changes":String.join(";\n",plan)+";");
        setErrorText(error);
        setOKActionEnabled(!plan.isEmpty());
    }
}
