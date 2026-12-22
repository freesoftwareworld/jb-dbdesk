package dev.dbdesk;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.*;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import dev.dbdesk.ObjectDesign.Field;
import dev.dbdesk.ObjectDesign.Kind;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.util.List;

/**
 * A Create dialog of the New menu, as in Database Tools: the new object's properties above, the SQL that will run
 * below. Execute closes it with the plan; Open in Console closes it with {@link #NEXT_USER_EXIT_CODE}.
 */
final class CreateObjectDialog extends DialogWrapper {
    private final Project project;
    final ObjectDesign design;
    private final EditorEx preview;
    private final DialogWrapperAction console;
    private final java.util.Map<String,Component> components=new java.util.HashMap<>();
    private List<String> plan=List.of();
    private JComponent first;

    /** {@code title} names the dialog; {@code error} is shown first, such as why the last attempt failed. */
    CreateObjectDialog(Project project,ObjectDesign design,String title,String error){
        super(project,true);
        this.project=project;
        this.design=design;
        preview=SqlEditor.viewer(project,getDisposable());
        console=new DialogWrapperAction("Open in Console"){
            @Override protected void doAction(ActionEvent e){if(!plan.isEmpty())close(NEXT_USER_EXIT_CODE);}
        };
        setTitle(title);
        setOKButtonText(design.kind==Kind.VIRTUAL_VIEW?"Save":"Execute");
        init();
        refresh();
        if(error!=null)setErrorText(error);
    }

    /** The statements Execute closed the dialog with. */
    List<String> plan(){return plan;}
    /** The statements for a console, a password hidden. */
    String script(){
        var shown=design.preview();
        String hint=design.get("password").isEmpty()?"":"-- The password is not copied: type it in place of "+ObjectDesign.HIDDEN+"\n";
        return hint+String.join(";\n",shown)+";\n";
    }
    /** A field's component, for tests. */
    Component component(String key){return components.get(key);}

    @Override protected String getDimensionServiceKey(){return "dev.dbdesk.CreateObject";}
    @Override public JComponent getPreferredFocusedComponent(){return first;}
    @Override protected Action[] createLeftSideActions(){return new Action[]{console};}

    @Override protected JComponent createCenterPanel(){
        var form=FormBuilder.createFormBuilder();
        JPanel checks=null;
        for(var field:design.fields){
            JComponent component=switch(field.type()){
                case TEXT,NUMBER->text(field,new JBTextField());
                case PASSWORD->text(field,new JBPasswordField());
                case CHECK->check(field);
                case CHOICE->choice(field);
                case COMBO->combo(field);
                case SQL->sql(field);
            };
            components.put(field.key(),component);
            if(first==null)first=component;
            // Flags that follow each other share rows, two by two.
            if(field.type()==ObjectDesign.Type.CHECK){
                if(checks==null){
                    checks=new JPanel(new GridLayout(0,2,JBUI.scale(16),JBUI.scale(2)));
                    form.addComponentToRightColumn(checks);
                }
                checks.add(component);
                continue;
            }
            checks=null;
            if(field.type()==ObjectDesign.Type.SQL)form.addLabeledComponent(field.label(),component,true);
            else form.addLabeledComponent(field.label(),component);
            if(!field.hint().isEmpty())form.addComponentToRightColumn(note(field.hint()));
        }
        var properties=form.addComponentFillVertically(new JPanel(),0).getPanel();
        properties.setBorder(JBUI.Borders.emptyBottom(8));
        var bottom=new JPanel(new BorderLayout(0,JBUI.scale(4)));
        bottom.add(new TitledSeparator(design.kind==Kind.VIRTUAL_VIEW?"Query DB Desk Runs":"SQL Preview"),BorderLayout.NORTH);
        var editor=preview.getComponent();
        editor.setBorder(JBUI.Borders.customLine(JBColor.border(),1));
        bottom.add(editor);
        if(design.kind==Kind.VIRTUAL_VIEW)
            bottom.add(note("Kept in .idea/"+VirtualViews.NAME+": the database does not change."),BorderLayout.SOUTH);
        // The properties as tall as they need, the preview below them.
        int top=properties.getPreferredSize().height+JBUI.scale(6);
        int height=Math.min(top+JBUI.scale(180),JBUI.scale(820));
        var split=new JBSplitter(true,Math.clamp((float)top/height,0.2f,0.8f));
        split.setFirstComponent(ScrollPaneFactory.createScrollPane(properties,true));
        split.setSecondComponent(bottom);
        split.setPreferredSize(new Dimension(JBUI.scale(660),height));
        return split;
    }

    private JComponent text(Field field,JTextField box){
        box.setText(design.get(field.key()));
        box.getDocument().addDocumentListener(new DocumentAdapter(){
            @Override protected void textChanged(javax.swing.event.DocumentEvent e){
                design.set(field.key(),box instanceof JPasswordField password?new String(password.getPassword()):box.getText());
                refresh();
            }
        });
        return box;
    }
    private JComponent check(Field field){
        var box=new JBCheckBox(field.label(),design.on(field.key()));
        box.addActionListener(e->{design.set(field.key(),String.valueOf(box.isSelected()));refresh();});
        return box;
    }
    private JComponent choice(Field field){
        var box=new ComboBox<>(new DefaultComboBoxModel<>(field.options().toArray(String[]::new)));
        box.setMinimumAndPreferredWidth(JBUI.scale(200));
        box.setSelectedItem(design.get(field.key()));
        box.setRenderer(new SimpleListCellRenderer<String>(){
            @Override public void customize(JList<? extends String> list,String value,int index,boolean selected,boolean focus){
                setText(value==null || value.isEmpty()?"(none)":value);
            }
        });
        box.addActionListener(e->{design.set(field.key(),(String)box.getSelectedItem());refresh();});
        return box;
    }
    private JComponent combo(Field field){
        var box=new ComboBox<>(new DefaultComboBoxModel<>(field.options().toArray(String[]::new)));
        box.setMinimumAndPreferredWidth(JBUI.scale(260));
        box.setEditable(true);
        var editor=(JTextComponent)box.getEditor().getEditorComponent();
        box.setSelectedItem(design.get(field.key()));
        editor.setText(design.get(field.key()));
        editor.getDocument().addDocumentListener(new DocumentAdapter(){
            @Override protected void textChanged(javax.swing.event.DocumentEvent e){design.set(field.key(),editor.getText());refresh();}
        });
        box.addActionListener(e->{
            if(box.getSelectedItem() instanceof String s && !s.equals(editor.getText()))editor.setText(s);
        });
        return box;
    }
    /** An editor with SQL highlighting for a view's query. */
    private JComponent sql(Field field){
        var editor=SqlEditor.input(project,getDisposable(),design.get(field.key()));
        Document document=editor.getDocument();
        document.addDocumentListener(new DocumentListener(){
            @Override public void documentChanged(DocumentEvent event){design.set(field.key(),document.getText());refresh();}
        },getDisposable());
        var component=editor.getComponent();
        component.setBorder(JBUI.Borders.customLine(JBColor.border(),1));
        component.setPreferredSize(JBUI.size(480,190));
        return component;
    }
    private static JBLabel note(String text){
        var label=new JBLabel("<html>"+text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")+"</html>");
        label.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        label.setFontColor(UIUtil.FontColor.BRIGHTER);
        label.setAllowAutoWrapping(true);
        label.setCopyable(false);
        label.setBorder(JBUI.Borders.emptyLeft(3)); // level with the frame of the field above it
        return label;
    }

    private void refresh(){
        String text,error=null;
        try{
            plan=design.plan();
            var shown=design.preview();
            text=String.join(";\n",shown)+";";
        }catch(IllegalArgumentException e){
            plan=List.of();
            error=e.getMessage();
            text="-- "+error;
        }
        String content=text;
        WriteCommandAction.runWriteCommandAction(project,()->preview.getDocument().setText(content));
        setErrorText(error);
        setOKActionEnabled(!plan.isEmpty());
        console.setEnabled(!plan.isEmpty());
    }
}
