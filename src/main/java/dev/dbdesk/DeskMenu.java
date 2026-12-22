package dev.dbdesk;

import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.ui.awt.RelativePoint;
import javax.swing.*;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

final class DeskMenu {
    private final DefaultActionGroup actions;

    DeskMenu(){actions=new DefaultActionGroup();}
    private DeskMenu(String label){actions=DefaultActionGroup.createPopupGroup(()->label);}

    DeskMenu submenu(String label,String icon){
        var child=new DeskMenu(label);
        child.actions.getTemplatePresentation().setIcon(Ui.icon(icon));
        actions.add(child.actions);
        return child;
    }
    void add(String label,String icon,Runnable task){
        add(label,icon,task,null);
    }
    void add(String label,String icon,Runnable task,KeyStroke key){add(label,Ui.icon(icon),task,key);}
    void add(String label,Icon icon,Runnable task){add(label,icon,task,null);}
    private void add(String label,Icon icon,Runnable task,KeyStroke key){
        var action=DumbAwareAction.create(label,icon,event->task.run());
        action.getTemplatePresentation().setText(label,false);
        // Public API; with a null component it only sets the shortcut shown in the menu.
        if(key!=null)action.registerCustomShortcutSet(new com.intellij.openapi.actionSystem.CustomShortcutSet(key),null);
        actions.add(action);
    }
    DefaultActionGroup popup(String name,String icon){
        var group=DefaultActionGroup.createPopupGroup(()->name);
        group.getTemplatePresentation().setIcon(Ui.icon(icon));
        group.addAll(actions.getChildActionsOrStubs());
        return group;
    }
    /** A toolbar's button as an item: with its name and icon, and disabled when it is. */
    void button(JButton button){
        String text=button.getText(),name=text==null || text.isEmpty()?button.getAccessibleContext().getAccessibleName():text;
        var action=new DumbAwareAction(()->name,button.getIcon()){
            @Override public com.intellij.openapi.actionSystem.ActionUpdateThread getActionUpdateThread(){return com.intellij.openapi.actionSystem.ActionUpdateThread.EDT;}
            @Override public void update(com.intellij.openapi.actionSystem.AnActionEvent e){e.getPresentation().setEnabled(button.isEnabled());}
            @Override public void actionPerformed(com.intellij.openapi.actionSystem.AnActionEvent e){button.doClick();}
        };
        actions.add(action);
    }
    void separator(){actions.addSeparator();}
    /** A heading over the items that follow. */
    void heading(String text){actions.addSeparator(text);}
    /** One of several choices, with a check mark at the one made. */
    void choice(String label,boolean chosen,Runnable task){
        var action=new com.intellij.openapi.project.DumbAwareToggleAction(label){
            @Override public com.intellij.openapi.actionSystem.ActionUpdateThread getActionUpdateThread(){return com.intellij.openapi.actionSystem.ActionUpdateThread.EDT;}
            @Override public boolean isSelected(com.intellij.openapi.actionSystem.AnActionEvent e){return chosen;}
            @Override public void setSelected(com.intellij.openapi.actionSystem.AnActionEvent e,boolean on){task.run();}
        };
        // The IDE keeps a menu with check marks open, for more than one of them.
        action.getTemplatePresentation().setKeepPopupOnPerform(com.intellij.openapi.actionSystem.KeepPopupOnPerform.Never);
        actions.add(action);
    }
    ListPopup show(JComponent owner,int x,int y){
        var context=DataManager.getInstance().getDataContext(owner);
        var popup=JBPopupFactory.getInstance().createActionGroupPopup(null,actions,context,
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,true,"DBDeskPopup");
        popup.show(new RelativePoint(owner,new Point(x,y)));
        return popup;
    }
    /** Shows the menu over its button, for controls at the bottom of a window. */
    void above(JComponent owner){
        var popup=JBPopupFactory.getInstance().createActionGroupPopup(null,actions,DataManager.getInstance().getDataContext(owner),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH,false,"DBDeskPopup");
        int height=popup.getContent().getPreferredSize().height;
        popup.show(new RelativePoint(owner,new Point(0,-height-Ui.px(6))));
    }
    void nativeAction(String id){
        var action=com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction(id);
        if(action!=null)actions.add(action);
    }
    void installEditor(com.intellij.openapi.editor.ex.EditorEx editor){
        editor.installPopupHandler(event->{
            if(!event.getMouseEvent().isPopupTrigger())return false;
            var mouse=event.getMouseEvent();
            com.intellij.openapi.actionSystem.ActionManager.getInstance()
                .createActionPopupMenu("DBDeskSqlPopup",actions).getComponent()
                .show(mouse.getComponent(),mouse.getX(),mouse.getY());
            return true;
        });
    }
    /** Cmd on macOS and Ctrl elsewhere with {@code code}, as in Database Tools. */
    private static KeyStroke command(int code,int extra){
        return KeyStroke.getKeyStroke(code,java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()|extra);
    }
    static void installGridMenu(Desk desk,Runnable newConsole){
        var menu=new DeskMenu();
        var grid=desk.grid;
        copyItems(menu,grid);
        java.util.function.BooleanSupplier idle=()->!grid.isEditing();
        if(desk.target!=null && !desk.target.system() && !desk.target.view() && !desk.active.options().readOnly()){
            KeyStroke add=command(KeyEvent.VK_N,0),delete=command(KeyEvent.VK_BACK_SPACE,0),submit=command(KeyEvent.VK_ENTER,0),
                revert=command(KeyEvent.VK_Z,InputEvent.ALT_DOWN_MASK),empty=command(KeyEvent.VK_N,InputEvent.ALT_DOWN_MASK);
            menu.add("Edit Cell","column",()->{
                int row=grid.getSelectedRow(),col=grid.getSelectedColumn();
                if(row>=0 && col>=0 && grid.editCellAt(row,col))grid.getEditorComponent().requestFocusInWindow();
            },KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,0));
            menu.add("Set NULL","",grid::setNull,empty);
            menu.separator();
            menu.add("Add Row","add",desk.insert::doClick,add);
            menu.add("Delete Rows","delete",desk.delete::doClick,delete);
            menu.add("Submit Changes","apply",desk.apply::doClick,submit);
            menu.add("Revert Changes","revert",desk.revert::doClick,revert);
            menu.separator();
            Ide.shortcut(grid,add,()->desk.insert.isEnabled(),desk.insert::doClick);
            Ide.shortcut(grid,delete,()->idle.getAsBoolean() && desk.delete.isEnabled(),desk.delete::doClick);
            Ide.shortcut(grid,submit,()->grid.isEditing() || desk.apply.isEnabled(),desk::apply);
            Ide.shortcut(grid,revert,()->desk.revert.isEnabled(),desk.revert::doClick);
            Ide.shortcut(grid,empty,idle,grid::setNull);
            hint(desk.insert,"Add Row",add);
            hint(desk.delete,"Delete Selected Rows",delete);
            hint(desk.apply,"Submit Changes",submit);
            hint(desk.revert,"Revert Changes",revert);
        }
        menu.add("Find…","search",desk::find);
        menu.add("Refresh","refresh",desk::refresh);
        Ide.shortcut(desk,"Find",()->grid.isFocusOwner() || desk.findBar.isVisible(),desk::find);
        if(desk.target!=null)Ide.shortcut(desk,"Refresh",()->!desk.busy,desk::refresh);
        if(desk.target==null)commitKey(desk,desk);
        menu.add("New Query Console","console",newConsole);
        if(desk.target!=null)menu.add("Go to DDL","ddl",desk::ddl);
        else menu.add("Execute","connect",desk.execute::doClick);
        menu.separator();
        menu.add("Export Data…","export",desk.export::doClick);
        menu.separator();
        menu.add("Data Editor Settings…","settings",()->DeskConfigurable.open(grid));
        menu.install(grid);
    }
    /** Commits a console's transaction on the key Database Tools has for this, while the focus is in {@code where}. */
    static void commitKey(Desk desk,JComponent where){
        KeyStroke commit=command(KeyEvent.VK_ENTER,InputEvent.ALT_DOWN_MASK|InputEvent.SHIFT_DOWN_MASK);
        Ide.shortcut(where,commit,()->desk.commit.isEnabled(),desk.commit::doClick);
        hint(desk.commit,"Commit",commit);
    }
    private static void hint(JButton button,String text,KeyStroke key){
        button.setToolTipText(text+" ("+com.intellij.openapi.keymap.KeymapUtil.getKeystrokeText(key)+")");
    }
    /** Copy, View Value and Select All: what every grid offers. */
    static void copyItems(DeskMenu menu,Grid grid){
        menu.add("Copy","copy",()->TransferHandler.getCopyAction().actionPerformed(
            new java.awt.event.ActionEvent(grid,0,"copy")),command(KeyEvent.VK_C,0));
        menu.add("View Value…","eye",()->grid.openValue(grid.getSelectedRow(),grid.getSelectedColumn()));
        menu.add("Select All","",grid::selectAll);
        menu.separator();
    }
    void install(Grid grid){
        com.intellij.ui.PopupHandler.installPopupMenu(grid,actions,"DBDeskGridPopup");
    }
}
