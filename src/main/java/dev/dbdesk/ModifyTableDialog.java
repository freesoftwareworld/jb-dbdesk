package dev.dbdesk;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.vcs.FileStatus;
import com.intellij.ui.*;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.treeStructure.Tree;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import dev.dbdesk.TableDesign.Kind;
import dev.dbdesk.TableDesign.Part;
import javax.swing.*;
import javax.swing.text.JTextComponent;
import javax.swing.tree.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;

/**
 * Modify Table, as in Database Tools: the table's columns, keys, foreign keys, indexes and checks on the left, the
 * selected one's properties on the right, and the SQL that will run below. Execute closes it with the plan; Open in
 * Console closes it with {@link #NEXT_USER_EXIT_CODE} to put the plan in a console instead. For a design made by
 * {@link TableDesign#create} it is Create Table.
 */
final class ModifyTableDialog extends DialogWrapper {
    private static final List<String> PG_TYPES=ObjectDesign.PG_TYPES;
    private static final List<String> SQLITE_TYPES=List.of("INTEGER","TEXT","REAL","NUMERIC","BLOB");

    private final Project project;
    final TableDesign design;
    private final List<String> targets,schemas;
    private final DefaultMutableTreeNode root=new DefaultMutableTreeNode();
    private final DefaultTreeModel model=new DefaultTreeModel(root);
    private final Tree tree=new Tree(model);
    private final JPanel properties=new WidthTracking();
    private final EditorEx preview;
    private final DialogWrapperAction console;
    private List<String> plan=List.of();
    private JComponent first;

    /**
     * {@code focus} is the column or index to select first, or a {@link Kind} to add one of; {@code targets} are the
     * tables a foreign key may reference, {@code schemas} those a new table may go to; {@code error} is shown first,
     * such as why the last attempt failed.
     */
    ModifyTableDialog(Project project,TableDesign design,Object focus,List<String> targets,List<String> schemas,String error){
        super(project,true);
        this.project=project;
        this.design=design;
        this.targets=targets;
        this.schemas=schemas;
        preview=SqlEditor.viewer(project,getDisposable());
        console=new DialogWrapperAction("Open in Console"){
            @Override protected void doAction(ActionEvent e){if(!plan.isEmpty())close(NEXT_USER_EXIT_CODE);}
        };
        setTitle(design.creating?"Create Table":"Modify Table "+design.table);
        setOKButtonText("Execute");
        tree.setCellRenderer(new Renderer());
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.addTreeSelectionListener(e->showProperties());
        TreeUIHelper.getInstance().installTreeSpeedSearch(tree);
        init();
        if(focus instanceof Kind kind)add(kind);
        else rebuild(design.creating?null:find(focus));
        refresh();
        if(error!=null)setErrorText(error);
    }

    /** The statements Execute or Open in Console closed the dialog with. */
    List<String> plan(){return plan;}
    String script(){return String.join(";\n",plan)+";\n";}

    @Override protected String getDimensionServiceKey(){return "dev.dbdesk.ModifyTable";}
    @Override public JComponent getPreferredFocusedComponent(){return first!=null && (design.creating || selected() instanceof Part)?first:tree;}
    @Override protected Action[] createLeftSideActions(){return new Action[]{console};}

    @Override protected JComponent createCenterPanel(){
        var toolbar=ActionManager.getInstance().createActionToolbar("DBDeskModifyTable",actions(),true);
        toolbar.setTargetComponent(tree);
        var left=new JPanel(new BorderLayout());
        left.add(toolbar.getComponent(),BorderLayout.NORTH);
        left.add(ScrollPaneFactory.createScrollPane(tree,SideBorder.TOP),BorderLayout.CENTER);
        left.setBorder(JBUI.Borders.customLine(JBColor.border(),1));
        var top=new JBSplitter(false,0.45f);
        top.setFirstComponent(left);
        top.setSecondComponent(ScrollPaneFactory.createScrollPane(properties,true));
        var bottom=new JPanel(new BorderLayout(0,JBUI.scale(4)));
        bottom.add(new TitledSeparator("SQL Preview"),BorderLayout.NORTH);
        var editor=preview.getComponent();
        editor.setBorder(JBUI.Borders.customLine(JBColor.border(),1));
        bottom.add(editor);
        var split=new JBSplitter(true,0.66f);
        split.setFirstComponent(top);
        split.setSecondComponent(bottom);
        split.setPreferredSize(JBUI.size(900,640));
        return split;
    }

    private ActionGroup actions(){
        var add=DefaultActionGroup.createPopupGroup(()->"Add");
        add.getTemplatePresentation().setIcon(AllIcons.General.Add);
        for(var kind:Kind.values()){
            if(!design.postgres && !design.creating && kind!=Kind.COLUMN && kind!=Kind.INDEX)continue;
            add.add(DumbAwareAction.create(singular(kind),Ui.icon(icon(kind)),e->add(kind)));
        }
        var remove=new DumbAwareAction("Drop","Drop the selected item",AllIcons.General.Remove){
            @Override public void actionPerformed(AnActionEvent e){remove();}
            @Override public void update(AnActionEvent e){e.getPresentation().setEnabled(removable(selected()));}
            @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
        };
        remove.registerCustomShortcutSet(new CustomShortcutSet(new KeyboardShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE,0),null),
            new KeyboardShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE,0),null)),tree);
        return new DefaultActionGroup(add,remove);
    }
    static String singular(Kind kind){
        return switch(kind){case COLUMN->"Column";case KEY->"Key";case FOREIGN_KEY->"Foreign Key";case INDEX->"Index";case CHECK->"Check";};
    }
    static String icon(Kind kind){
        return switch(kind){case COLUMN->"rowField";case KEY->"key";case FOREIGN_KEY->"fk";case INDEX->"index";case CHECK->"check";};
    }
    private String icon(Part p){
        return switch(p.kind){
            case COLUMN->design.parts(Kind.KEY).stream().anyMatch(k->k.primary && TableDesign.names(design.columns(k)).contains(p.name))?"rowKey":
                p.notNull?"required":"rowField";
            case KEY->p.primary?"key":"unique";
            case FOREIGN_KEY->"fk";
            case INDEX->p.unique?"uniqueIndex":"index";
            case CHECK->"check";
        };
    }
    private boolean removable(Object item){
        return item instanceof Part p && p.locked.isEmpty() && (design.postgres || p.isNew() || p.kind==Kind.COLUMN || p.kind==Kind.INDEX);
    }

    private Object selected(){
        var path=tree.getSelectionPath();
        return path==null?null:((DefaultMutableTreeNode)path.getLastPathComponent()).getUserObject();
    }
    /** The part the dialog opened for: a column or an index, or a key for the index it owns. */
    private Part find(Object focus){
        for(var p:design.parts){
            if(focus instanceof Db.Column c && p.kind==Kind.COLUMN && p.name.equals(c.name()))return p;
            if(focus instanceof Db.Index i && (p.kind==Kind.INDEX || p.kind==Kind.KEY) && p.name.equals(i.name()))return p;
        }
        return null;
    }
    private void rebuild(Object select){
        root.removeAllChildren();
        root.setUserObject(design);
        TreePath target=new TreePath(root);
        List<TreePath> folders=new ArrayList<>();
        for(var kind:Kind.values()){
            var folder=new DefaultMutableTreeNode(kind);
            root.add(folder);
            folders.add(new TreePath(folder.getPath()));
            for(var p:design.parts(kind)){
                var node=new DefaultMutableTreeNode(p);
                folder.add(node);
                if(p==select)target=new TreePath(node.getPath());
            }
        }
        model.reload();
        for(var path:folders)tree.expandPath(path);
        tree.setSelectionPath(target);
        tree.scrollPathToVisible(target);
    }
    private void add(Kind kind){
        var p=design.add(kind);
        rebuild(p);
        refresh();
        if(first!=null)SwingUtilities.invokeLater(()->{
            first.requestFocusInWindow();
            if(first instanceof JTextComponent text)text.selectAll();
        });
    }
    private void remove(){
        if(!(selected() instanceof Part p) || !removable(p))return;
        int at=design.parts.indexOf(p);
        design.remove(p);
        Part next=null;
        for(int i=Math.min(at,design.parts.size()-1);i>=0 && next==null;i--)if(design.parts.get(i).kind==p.kind)next=design.parts.get(i);
        rebuild(next);
        refresh();
    }

    /** Shows the selected item's fields. Every change goes straight into the design and the preview. */
    private void showProperties(){
        properties.removeAll();
        first=null;
        var form=FormBuilder.createFormBuilder();
        Object item=selected();
        if(item instanceof Kind kind){
            boolean can=design.postgres || design.creating || kind==Kind.COLUMN || kind==Kind.INDEX;
            form.addComponent(note(can?"Click + to add a "+singular(kind).toLowerCase(Locale.ROOT)+".":
                "SQLite cannot add or drop "+kind.folder.toLowerCase(Locale.ROOT)+"<br>without rebuilding the table."));
        }else if(item instanceof Part p){
            form.addLabeledComponent("Name:",text(p.name,v->p.name=v,design.editable(p,"name")));
            switch(p.kind){
                case COLUMN->{
                    form.addLabeledComponent("Type:",combo(design.postgres?PG_TYPES:SQLITE_TYPES,p.type,v->p.type=v,design.editable(p,"type")));
                    if(p.generated.isEmpty())form.addLabeledComponent("Default:",text(p.defaultValue,v->p.defaultValue=v,design.editable(p,"default")));
                    else form.addLabeledComponent("Generated:",text(p.generated,v->{},false));
                    form.addComponentToRightColumn(check("Not null",p.notNull,v->p.notNull=v,design.editable(p,"notNull")));
                    if(design.postgres)form.addLabeledComponent("Comment:",text(p.comment,v->p.comment=v,true));
                    else if(!p.isNew() && p.locked.isEmpty())
                        form.addComponent(note("SQLite cannot change the type or default<br>of an existing column without rebuilding the table."));
                }
                case KEY->{
                    form.addLabeledComponent("Columns:",text(design.columns(p),v->{p.columns=v;p.columnsEdited=true;},design.editable(p,"columns")));
                    form.addComponentToRightColumn(check("Primary key",p.primary,v->p.primary=v,design.editable(p,"primary")));
                }
                case FOREIGN_KEY->{
                    form.addLabeledComponent("Columns:",text(design.columns(p),v->{p.columns=v;p.columnsEdited=true;},design.editable(p,"columns")));
                    form.addLabeledComponent("Target table:",combo(targets,p.target,v->p.target=v,design.editable(p,"target")));
                    form.addLabeledComponent("Target columns:",text(p.targetColumns,v->p.targetColumns=v,design.editable(p,"targetColumns")));
                    var update=choice(p.onUpdate,v->p.onUpdate=v,design.editable(p,"onUpdate"));
                    var delete=choice(p.onDelete,v->p.onDelete=v,design.editable(p,"onDelete"));
                    form.addLabeledComponent("On update:",update);
                    form.addLabeledComponent("On delete:",delete);
                }
                case INDEX->{
                    form.addLabeledComponent("Columns:",text(p.definition,v->p.definition=v,design.editable(p,"definition")));
                    form.addComponentToRightColumn(note("e.g. (name, created_at DESC) WHERE active"));
                    form.addComponentToRightColumn(check("Unique",p.unique,v->p.unique=v,design.editable(p,"unique")));
                }
                case CHECK->form.addLabeledComponent("Condition:",text(p.expression,v->p.expression=v,design.editable(p,"expression")));
            }
            if(p.kind==Kind.KEY || p.kind==Kind.FOREIGN_KEY)
                form.addComponentToRightColumn(note("Comma separated column names"));
            if(!p.locked.isEmpty())form.addComponent(note(p.locked));
        }else{
            form.addLabeledComponent("Name:",text(design.name,v->design.name=v,true));
            if(design.postgres && design.creating)form.addLabeledComponent("Schema:",combo(schemas,design.schema,v->design.schema=v,true));
            if(design.postgres)form.addLabeledComponent("Comment:",text(design.comment,v->design.comment=v,true));
        }
        var panel=form.addComponentFillVertically(new JPanel(),0).getPanel();
        panel.setBorder(JBUI.Borders.empty(10,12));
        properties.add(panel);
        properties.revalidate();
        properties.repaint();
    }
    private JBTextField text(String value,Consumer<String> set,boolean editable){
        var field=new JBTextField(value);
        field.setEditable(editable);
        field.getDocument().addDocumentListener(new DocumentAdapter(){
            @Override protected void textChanged(javax.swing.event.DocumentEvent e){set.accept(field.getText());changed();}
        });
        if(first==null && editable)first=field;
        return field;
    }
    private ComboBox<String> combo(List<String> values,String value,Consumer<String> set,boolean editable){
        var box=new ComboBox<>(new DefaultComboBoxModel<>(values.toArray(String[]::new)));
        box.setEditable(true);
        box.setMinimumAndPreferredWidth(JBUI.scale(240));
        box.setSelectedItem(value);
        box.setEnabled(editable);
        var editor=(JTextComponent)box.getEditor().getEditorComponent();
        editor.setText(value);
        editor.getDocument().addDocumentListener(new DocumentAdapter(){
            @Override protected void textChanged(javax.swing.event.DocumentEvent e){set.accept(editor.getText());changed();}
        });
        box.addActionListener(e->{
            if(box.getSelectedItem() instanceof String s && !s.equals(editor.getText()))editor.setText(s);
        });
        return box;
    }
    private ComboBox<String> choice(String value,Consumer<String> set,boolean editable){
        var box=new ComboBox<>(new DefaultComboBoxModel<>(TableDesign.ACTIONS.toArray(String[]::new)));
        box.setSelectedItem(value);
        box.setEnabled(editable);
        box.addActionListener(e->{set.accept((String)box.getSelectedItem());changed();});
        return box;
    }
    private JBCheckBox check(String label,boolean value,Consumer<Boolean> set,boolean editable){
        var box=new JBCheckBox(label,value);
        box.setEnabled(editable);
        box.addActionListener(e->{set.accept(box.isSelected());changed();});
        return box;
    }
    /** A small grey hint; {@code <br>} breaks its lines. */
    private static JBLabel note(String text){
        var label=new JBLabel("<html>"+text+"</html>");
        label.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        label.setFontColor(UIUtil.FontColor.BRIGHTER);
        label.setAllowAutoWrapping(true);
        label.setCopyable(false);
        label.setBorder(JBUI.Borders.emptyLeft(3)); // level with the frame of the field above it
        return label;
    }

    private void changed(){
        var path=tree.getSelectionPath();
        if(path!=null)for(Object node:path.getPath())model.nodeChanged((TreeNode)node);
        // A changed name may change other labels, such as a column's key icon.
        tree.repaint();
        refresh();
    }
    private void refresh(){
        String text,error=null;
        try{
            plan=design.plan();
            text=plan.isEmpty()?"-- No changes":String.join(";\n",plan)+";";
        }catch(IllegalArgumentException e){
            plan=List.of();
            error=e.getMessage();
            text="-- "+error;
        }
        String shown=text;
        WriteCommandAction.runWriteCommandAction(project,()->preview.getDocument().setText(shown));
        setErrorText(error);
        setOKActionEnabled(!plan.isEmpty());
        console.setEnabled(!plan.isEmpty());
    }

    /** The properties panel: as wide as the pane, so that the fields shrink and nothing scrolls sideways. */
    private static final class WidthTracking extends JPanel implements Scrollable {
        WidthTracking(){super(new BorderLayout());}
        @Override public Dimension getPreferredScrollableViewportSize(){return getPreferredSize();}
        @Override public int getScrollableUnitIncrement(Rectangle visible,int orientation,int direction){return JBUI.scale(16);}
        @Override public int getScrollableBlockIncrement(Rectangle visible,int orientation,int direction){return visible.height;}
        @Override public boolean getScrollableTracksViewportWidth(){return true;}
        @Override public boolean getScrollableTracksViewportHeight(){return false;}
    }

    private final class Renderer extends ColoredTreeCellRenderer {
        @Override public void customizeCellRenderer(JTree tree,Object value,boolean selected,boolean expanded,boolean leaf,int row,boolean focus){
            Object item=((DefaultMutableTreeNode)value).getUserObject();
            var small=SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES;
            if(item instanceof TableDesign d){
                setIcon(Ui.icon("table"));
                boolean changed=!d.name.equals(d.table.name()) || !d.comment.equals(d.originalComment);
                append(d.name,d.creating?status(FileStatus.ADDED):changed?status(FileStatus.MODIFIED):SimpleTextAttributes.REGULAR_ATTRIBUTES);
                if(!d.comment.isBlank())append("  "+d.comment,small);
            }else if(item instanceof Kind kind){
                setIcon(Ui.icon("folder"));
                append(kind.folder.toLowerCase(Locale.ROOT));
                append("  "+((DefaultMutableTreeNode)value).getChildCount(),small);
            }else if(item instanceof Part p){
                setIcon(Ui.icon(icon(p)));
                append(p.label(),p.isNew()?status(FileStatus.ADDED):design.changed(p)?status(FileStatus.MODIFIED):
                    p.locked.isEmpty()?SimpleTextAttributes.REGULAR_ATTRIBUTES:SimpleTextAttributes.GRAYED_ATTRIBUTES);
                String detail=p.detail(design.columns(p));
                if(!detail.isBlank())append("  "+detail,small);
            }
        }
        private static SimpleTextAttributes status(FileStatus status){
            return new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN,status.getColor());
        }
    }
}
