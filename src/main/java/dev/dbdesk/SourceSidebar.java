package dev.dbdesk;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import static dev.dbdesk.Ui.*;

final class SourceSidebar extends JPanel {
    private final ConnectionDialog dialog;
    private final JPanel project=section("Project Data Sources"),global=section("Global Data Sources");
    private final JButton scope=Desk.button("",()->{}),remove=Desk.button("",()->{});
    private final JButton back=Desk.button("",()->{}),next=Desk.button("",()->{});
    private final List<Row> rows=new ArrayList<>();
    Row selected;
    boolean profilesChanged;

    final class Row extends JLabel {
        Source source;
        boolean shared,saved;
        Row(Source s,boolean shared,boolean saved){
            this.source=s;this.shared=shared;this.saved=saved;
            putClientProperty("html.disable",true);
            setAlignmentX(LEFT_ALIGNMENT);
            setBorder(pad(0,14,0,10));
            setIconTextGap(px(7));
            setPreferredSize(new Dimension(px(200),px(26)));
            setMaximumSize(new Dimension(Integer.MAX_VALUE,px(26)));
            setMinimumSize(new Dimension(0,px(26)));
            display(s.name(),s.postgres());
            addMouseListener(new MouseAdapter(){
                private void popup(MouseEvent e){
                    if(!e.isPopupTrigger())return;
                    if(!dialog.apply.isEnabled())select(Row.this);
                    menu().show(Row.this,e.getX(),e.getY());
                }
                @Override public void mousePressed(MouseEvent e){
                    if(SwingUtilities.isLeftMouseButton(e) && !e.isPopupTrigger())select(Row.this);
                    popup(e);
                }
                @Override public void mouseReleased(MouseEvent e){popup(e);}
            });
        }
        DeskMenu menu(){
            var menu=new DeskMenu();
            menu.add(scopeTitle(shared),shared?"project":"global",()->moveRow(this));
            menu.separator();
            menu.add("Remove Data Source…","delete",()->delete(this));
            return menu;
        }
        void display(String title,boolean postgres){
            setText(title);
            setToolTipText(title);
            setIcon(icon(postgres?"postgres":"sqlite"));
        }
        private boolean active;
        void highlight(boolean on){
            active=on;
            setForeground(UIManager.getColor(on?"List.selectionForeground":"List.foreground"));
            repaint();
        }
        @Override protected void paintComponent(Graphics g){
            if(active){
                var p=(Graphics2D)g.create();
                p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                p.setColor(UIManager.getColor("List.selectionBackground"));
                p.fillRoundRect(px(6),0,getWidth()-px(12),getHeight(),px(8),px(8));
                p.dispose();
            }
            super.paintComponent(g);
        }
    }

    SourceSidebar(ConnectionDialog dialog){
        super(new BorderLayout());
        this.dialog=dialog;
        setPreferredSize(new Dimension(px(210),px(480)));
        setBorder(BorderFactory.createMatteBorder(0,0,0,1,line()));
        var top=new JPanel(new BorderLayout());
        JPanel tools=Desk.bar();
        var add=tool(Desk.button("",()->{}),"add","New Data Source");
        add.addActionListener(e->dialog.driverMenu(add,true));
        tools.add(add);
        tools.add(tool(remove,"delete","Remove Data Source…"));
        remove.addActionListener(e->delete(selected));
        tools.add(tool(scope,"global","Make Global"));
        scope.addActionListener(e->moveRow(selected));
        tools.add(Desk.separator());
        tools.add(tool(back,"back","Previous Data Source"));
        tools.add(tool(next,"next","Next Data Source"));
        back.addActionListener(e->step(-1));
        next.addActionListener(e->step(1));
        top.add(tools);
        top.setBorder(BorderFactory.createMatteBorder(0,0,1,0,line()));
        add(top,BorderLayout.NORTH);
        var groups=new JPanel();
        groups.setLayout(new BoxLayout(groups,BoxLayout.Y_AXIS));
        groups.add(project);
        groups.add(global);
        groups.setBorder(pad(0,0,10,0));
        var content=new JPanel(new BorderLayout());
        content.add(groups,BorderLayout.NORTH);
        var pane=scroll(content);
        pane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        pane.getVerticalScrollBar().setUnitIncrement(px(26));
        add(pane);
        groups.setFocusable(true);
        groups.registerKeyboardAction(e->selected.menu().show(selected,18,selected.getHeight()),
            KeyStroke.getKeyStroke(KeyEvent.VK_F10,InputEvent.SHIFT_DOWN_MASK),WHEN_FOCUSED);
        for(int key:new int[]{KeyEvent.VK_UP,KeyEvent.VK_DOWN,KeyEvent.VK_DELETE,KeyEvent.VK_BACK_SPACE}){
            groups.registerKeyboardAction(e->{
                if(key==KeyEvent.VK_UP || key==KeyEvent.VK_DOWN)step(key==KeyEvent.VK_UP?-1:1);
                else delete(selected);
            },KeyStroke.getKeyStroke(key,0),WHEN_FOCUSED);
        }
    }
    private static JPanel section(String title){
        var group=new JPanel();
        group.setLayout(new BoxLayout(group,BoxLayout.Y_AXIS));
        group.setAlignmentX(LEFT_ALIGNMENT);
        var heading=new JLabel(title);
        heading.setAlignmentX(LEFT_ALIGNMENT);
        heading.setForeground(muted());
        heading.setBorder(pad(10,14,5,8));
        group.add(heading);
        return group;
    }
    /** A group without data sources has no heading either. */
    private void tidy(){
        for(var group:List.of(project,global))group.setVisible(group.getComponentCount()>1);
    }
    private static String scopeTitle(boolean global){return global?"Move to Project":"Make Global";}
    void populate(Source initial,boolean postgres){
        Row match=null;
        for(Source s:dialog.owner.databases.keySet()){
            Row row=append(s,dialog.owner.profiles.global(s),true);
            if(s.equals(initial))match=row;
        }
        if(match!=null)select(match);else dialog.addSource(postgres);
    }
    private Row append(Source source,boolean shared,boolean saved){
        Row row=new Row(source,shared,saved);
        rows.add(row);
        (shared?global:project).add(row);
        rows.sort(java.util.Comparator.comparing(r->r.shared));
        tidy();
        return row;
    }
    void addDraft(Source source){
        if(!canLeave())return;
        selectRow(append(source,false,false));
    }
    private boolean canLeave(){
        if(selected==null)return true;
        if(dialog.owner.busy || !dialog.test.isEnabled())return false;
        return !dialog.apply.isEnabled() || confirm(dialog,"Discard Changes","The changes to "+selected.getText()+" are not saved.","Discard","Keep Editing");
    }
    void select(Row row){
        if(row==selected || (selected!=null && !canLeave()))return;
        selectRow(row);
    }
    private void selectRow(Row row){
        if(selected!=null){
            selected.highlight(false);
            selected.display(selected.source.name(),selected.source.postgres());
        }
        selected=row;
        row.highlight(true);
        dialog.load(row.source);
        project.getParent().requestFocusInWindow();
        updateTools();
        reveal(row);
    }
    private void reveal(Row row){
        SwingUtilities.invokeLater(()->{
            if(row.isShowing() && row.getVisibleRect().height<row.getHeight())
                row.scrollRectToVisible(new Rectangle(0,0,1,row.getHeight()));
        });
    }
    private void updateTools(){
        int index=rows.indexOf(selected);
        back.setEnabled(index>0);
        next.setEnabled(index>=0 && index<rows.size()-1);
        scope.setIcon(icon(selected.shared?"project":"global"));
        scope.setToolTipText(scopeTitle(selected.shared));
        scope.getAccessibleContext().setAccessibleName(scope.getToolTipText());
    }
    void step(int delta){
        int index=rows.indexOf(selected)+delta;
        if(index>=0 && index<rows.size())select(rows.get(index));
    }
    void moveRow(Row row){
        if(!dialog.test.isEnabled() || dialog.owner.busy)return;
        if(row.saved && !dialog.owner.moveSource(row.source,!row.shared))return;
        if(row.saved)profilesChanged=true;
        row.shared=!row.shared;
        (row.shared?global:project).add(row);
        rows.remove(row);
        rows.add(row);
        rows.sort(java.util.Comparator.comparing(r->r.shared));
        tidy();
        updateTools();
        revalidate();repaint();
        reveal(row);
    }
    void delete(Row row){
        if(!dialog.test.isEnabled() || dialog.owner.busy)return;
        if(row.saved && !dialog.owner.removeSource(row.source,dialog))return;
        if(row.saved)profilesChanged=true;
        int index=rows.indexOf(row);
        rows.remove(row);
        row.getParent().remove(row);
        tidy();
        if(rows.isEmpty()){dialog.dispose();return;}
        if(row==selected)selectRow(rows.get(Math.min(index,rows.size()-1)));
        else updateTools();
        revalidate();repaint();
    }
}
