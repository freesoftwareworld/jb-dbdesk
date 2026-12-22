package dev.dbdesk;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import javax.swing.*;
import java.util.function.*;

final class ExplorerToolbar {
    private final Explorer owner;
    private final DefaultActionGroup group=new DefaultActionGroup();

    static JComponent create(Explorer owner,Runnable filter){
        var actions=new ExplorerToolbar(owner,filter);
        var toolbar=ActionManager.getInstance().createActionToolbar("DatabaseViewToolbar",actions.group,true);
        toolbar.setTargetComponent(owner.tree);
        owner.tree.addTreeSelectionListener(event->{
            if(owner.tree.isShowing() && !owner.disposed)toolbar.updateActionsAsync();
        });
        return toolbar.getComponent();
    }

    private ExplorerToolbar(Explorer owner,Runnable filter){
        this.owner=owner;
        Predicate<Explorer.Selection> connected=s->owner.passwords.containsKey(s.instance());
        Predicate<Explorer.Selection> table=s->s.table()!=null;
        group.add(owner.newMenu().popup("New","add"));
        add("Data Sources…","sourceSettings",s->true,s->owner.configure(s.instance()));
        group.addSeparator();
        add("Refresh","refresh",connected,s->owner.refresh());
        add("Deactivate","disconnect",connected,s->owner.disconnect(s.instance()));
        group.addSeparator();
        add("Jump to Query Console…","console",connected,owner::console);
        add("Edit Data","editData",table,s->owner.open(s,s.table(),""));
        add("DDL",null,table,owner::ddl);
        // The IDE owns schema comparison. DB Desk compares the selected table's DDL.
        var schemaDiff=ActionManager.getInstance().getAction("DatabaseView.ShowDiff");
        var tableDiff=action("Compare Table DDL","diff",table,owner::compare);
        if(schemaDiff==null)group.add(tableDiff);
        else group.add(new ActionGroup(){
            @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
            @Override public AnAction[] getChildren(AnActionEvent event){
                return new AnAction[]{owner.selection().table()!=null?tableDiff:schemaDiff};
            }
        });
        group.addSeparator();
        var options=new DeskMenu();
        options.add("Collapse All","collapse",()->{
            for(int i=owner.tree.getRowCount()-1;i>=0;i--)owner.tree.collapseRow(i);
        });
        options.add("Filter Objects","search",filter);
        options.separator();
        options.add("DB Desk Settings…","settings",()->DeskConfigurable.open(owner.tree));
        group.add(options.popup("View Options","eye"));
    }

    private void add(String label,String icon,Predicate<Explorer.Selection> enabled,Consumer<Explorer.Selection> run){
        group.add(action(label,icon,enabled,run));
    }

    private AnAction action(String label,String icon,Predicate<Explorer.Selection> enabled,Consumer<Explorer.Selection> run){
        var action=new DumbAwareAction(label,null,icon==null?null:Ui.icon(icon)){
            @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
            @Override public void update(AnActionEvent event){
                event.getPresentation().setEnabled(!owner.busy && !owner.disposed && enabled.test(owner.selection()));
            }
            @Override public void actionPerformed(AnActionEvent event){run.accept(owner.selection());}
        };
        if(icon==null){
            action.getTemplatePresentation().putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR,true);
            action.getTemplatePresentation().putClientProperty(ActionUtil.USE_SMALL_FONT_IN_TOOLBAR,true);
        }
        return action;
    }
}
