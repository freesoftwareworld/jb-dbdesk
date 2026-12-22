package dev.dbdesk;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import static dev.dbdesk.Ui.*;

final class Pagination extends JPanel {
    private static final int BOTTOM_GAP=px(16);
    final JButton first,previous,range,next,last;
    private final JButton more;
    private final Desk desk;

    static JComponent overlay(Desk desk,JScrollPane scroll){
        var pager=new Pagination(desk,scroll);
        var grid=(Grid)scroll.getViewport().getView();
        // Leave enough scrollable space to bring the last row above the floating controls.
        grid.bottomSpace=pager.getPreferredSize().height+BOTTOM_GAP+px(6);
        var layer=new JLayeredPane(){
            @Override public Dimension getPreferredSize(){return scroll.getPreferredSize();}
            @Override public void doLayout(){
                scroll.setBounds(0,0,getWidth(),getHeight());
                scroll.doLayout();
                var size=pager.getPreferredSize();
                // Anchor to the visible editor, independent of the total width of its columns.
                var viewport=scroll.getViewport().getBounds();
                int x=switch(DeskOptions.now().pager){
                    case LEFT -> viewport.x+BOTTOM_GAP;
                    case RIGHT -> viewport.x+viewport.width-size.width-BOTTOM_GAP;
                    case CENTER -> (getWidth()-size.width)/2;
                };
                x=Math.max(0,x);
                int y=Math.max(0,viewport.y+viewport.height-size.height-BOTTOM_GAP);
                pager.setBounds(x,y,size.width,size.height);
            }
        };
        layer.add(scroll,JLayeredPane.DEFAULT_LAYER);
        layer.add(pager,JLayeredPane.PALETTE_LAYER);
        pager.addMouseWheelListener(event->{
            scroll.dispatchEvent(SwingUtilities.convertMouseEvent(pager,event,scroll));
            event.consume();
        });
        return layer;
    }
    /** The border grows clearer while the pointer is over the controls. */
    private final Fade hover=new Fade(this,140);
    @Override protected void paintComponent(Graphics g){
        var p=(Graphics2D)g.create();
        p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        int arc=px(14),w=getWidth()-1,h=getHeight()-1;
        p.setColor(mix(toolbar(),editorText(),dark()?5:0));
        p.fillRoundRect(0,0,w,h,arc,arc);
        p.setColor(mix(toolbar(),editorText(),Math.round((dark()?18:20)+14*hover.value())));
        p.drawRoundRect(0,0,w,h,arc,arc);
        p.dispose();
    }
    private Pagination(Desk desk,JComponent scope){
        super(new FlowLayout(FlowLayout.LEFT,0,0));
        this.desk=desk;
        setOpaque(false);
        setBorder(pad(4,5,4,4));
        add(first=nav("First Page","pageFirst",()->desk.navigate(0,desk.size)));
        add(previous=nav("Previous Page","pagePrevious",()->desk.navigate(Math.max(0,desk.offset-desk.size),desk.size)));
        add(range=Desk.textButton("0 rows",this::sizes));
        ((FlatButton)range).dropdown();
        range.setToolTipText("Change Page Size");
        add(next=nav("Next Page","pageNext",()->desk.navigate(desk.offset+desk.size,desk.size)));
        add(last=nav("Last Page","pageLast",()->desk.navigate(Db.LAST,desk.size)));
        add(Desk.separator());
        add(more=nav("More Actions","more",this::options));
        var pointer=new MouseAdapter(){
            @Override public void mouseEntered(MouseEvent event){hover.to(1);}
            @Override public void mouseExited(MouseEvent event){
                if(!contains(SwingUtilities.convertPoint(event.getComponent(),event.getPoint(),Pagination.this)))hover.to(0);
            }
        };
        addMouseListener(pointer);
        for(Component child:getComponents())child.addMouseListener(pointer);
        bind(scope,KeyEvent.VK_UP,previous);
        bind(scope,KeyEvent.VK_DOWN,next);
        desk.pagers.add(this);
        refresh();
    }
    private static JButton nav(String label,String icon,Runnable action){
        var button=tool(Desk.button(label,action),icon,label);
        Icon enabled=button.getIcon();
        if(enabled!=null)button.setDisabledIcon(new Icon(){
            public int getIconWidth(){return enabled.getIconWidth();}
            public int getIconHeight(){return enabled.getIconHeight();}
            public void paintIcon(Component c,Graphics g,int x,int y){
                var p=(Graphics2D)g.create();
                p.setComposite(AlphaComposite.SrcOver.derive(0.32f));
                enabled.paintIcon(c,p,x,y);
                p.dispose();
            }
        });
        return button;
    }
    private static void bind(JComponent scope,int key,JButton button){
        String name=button.getToolTipText();
        scope.getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(
            KeyStroke.getKeyStroke(key,InputEvent.CTRL_DOWN_MASK|InputEvent.ALT_DOWN_MASK),name);
        scope.getActionMap().put(name,new AbstractAction(){
            public void actionPerformed(ActionEvent e){button.doClick(0);}
        });
    }
    void refresh(){
        var page=desk.page;
        boolean data=page!=null && !page.names().isEmpty();
        boolean live=data && !desk.busy && !desk.disposed && (desk.target!=null || desk.hasResult);
        first.setEnabled(live && desk.offset>0);
        previous.setEnabled(first.isEnabled());
        next.setEnabled(live && page.more());
        last.setEnabled(next.isEnabled());
        range.setEnabled(live);
        setVisible(data);
        range.setText(desk.size==Db.ALL?"All Rows":desk.size+(desk.size==1?" row":" rows"));
        int n=data?page.rows().size():0;
        range.setToolTipText("Change Page Size"+(n==0?"":" · Rows "+(desk.offset+1)+"–"+(desk.offset+n)));
    }
    private void options(){
        var menu=new DeskMenu();
        if(first.isEnabled()){
            menu.add("First Page","pageFirst",first::doClick);
            menu.add("Previous Page","pagePrevious",previous::doClick);
        }
        if(next.isEnabled()){
            menu.add("Next Page","pageNext",next::doClick);
            menu.add("Last Page","pageLast",last::doClick);
        }
        if(first.isEnabled() || next.isEnabled())menu.separator();
        if(desk.target!=null)menu.add("Reload Page","refresh",desk::refresh);
        menu.add("Change Page Size…","",this::sizes);
        menu.above(more);
    }
    private void sizes(){
        var menu=new DeskMenu();
        for(int n:new int[]{10,50,100,200,500,1000,5000})
            menu.add(n+" rows",n==desk.size?"check":"",()->desk.navigate(0,n));
        menu.separator();
        menu.add("Custom…","",()->{
            Integer n=Ide.number(this,"Page Size","Rows per page:",desk.size==Db.ALL?1000:desk.size,Db.ALL-1);
            if(n!=null)desk.navigate(0,n);
        });
        menu.add("All Rows",desk.size==Db.ALL?"check":"",()->desk.navigate(0,Db.ALL));
        menu.above(range);
    }
}
