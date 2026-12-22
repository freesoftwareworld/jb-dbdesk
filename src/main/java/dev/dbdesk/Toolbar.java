package dev.dbdesk;

import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import static dev.dbdesk.Ui.*;

/** Buttons in a row. Those that do not fit wait in a menu at the end, as in the IDE's own toolbars. */
final class Toolbar extends JPanel {
    private final JButton rest=tool(Desk.button("",this::rest),"rest","More Actions");
    /** What does not fit, in its order. */
    final List<Component> hidden=new ArrayList<>();

    Toolbar(){
        super(null);
        setBorder(pad(3,5,3,5));
        rest.setVisible(false);
        add(rest);
    }
    private List<Component> items(){
        return Arrays.stream(getComponents()).filter(c->c!=rest && c.isVisible()).toList();
    }
    /** A label, unlike a button, may be cut short. */
    private static int width(Component c){return c instanceof JLabel?0:c.getPreferredSize().width+px(1);}
    @Override public Dimension getPreferredSize(){
        var in=getInsets();
        int width=0,height=px(26);
        for(var c:items()){
            var size=c.getPreferredSize();
            width+=size.width+px(1);
            height=Math.max(height,size.height);
        }
        return new Dimension(width+in.left+in.right,height+in.top+in.bottom);
    }
    @Override public Dimension getMinimumSize(){return new Dimension(0,getPreferredSize().height);}
    @Override public void doLayout(){
        var in=getInsets();
        int x=in.left,end=getWidth()-in.right,height=getHeight()-in.top-in.bottom;
        var items=items();
        boolean fits=items.stream().mapToInt(Toolbar::width).sum()<=end-x+px(1);
        int room=fits?end:end-rest.getPreferredSize().width;
        hidden.clear();
        for(var c:items){
            var size=c.getPreferredSize();
            int width=c instanceof JLabel?Math.min(size.width,Math.max(0,room-x)):size.width;
            if(!hidden.isEmpty() || !fits && x+width>room){hidden.add(c);continue;}
            c.setBounds(x,in.top+(height-size.height)/2,width,size.height);
            x+=width+px(1);
        }
        // They keep a place under the arrow, for the menus that some of them open.
        for(var c:hidden)c.setBounds(x,in.top,0,height);
        if(rest.isVisible()==hidden.isEmpty())rest.setVisible(!hidden.isEmpty());
        rest.setBounds(x,in.top+(height-px(26))/2,px(26),px(26));
    }
    private void rest(){
        var menu=new DeskMenu();
        for(var c:hidden){
            if(c instanceof JButton button)menu.button(button);
            else if(!(c instanceof JLabel))menu.separator();
        }
        menu.show(rest,0,rest.getHeight());
    }
}
