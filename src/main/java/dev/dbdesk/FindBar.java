package dev.dbdesk;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import static dev.dbdesk.Ui.*;

/** Find in the loaded rows of a grid: highlights the matching cells and steps through them. */
final class FindBar extends JPanel {
    private static final int LIMIT=10_000;
    private final Grid grid;
    final JTextField field=new JTextField(22);
    final JLabel count=new JLabel();
    private final JButton previous,next;
    /** The matching cells as view rows and columns, and which of them is selected. */
    private List<int[]> hits=List.of();
    private int at=-1;
    /** Searches a moment after the last keystroke or change of the rows. */
    private final Timer later=new Timer(120,e->search());

    FindBar(Grid grid){
        super(new BorderLayout());
        this.grid=grid;
        setVisible(false);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,1,0,line()),pad(3,8,3,4)));
        var left=new JPanel(new FlowLayout(FlowLayout.LEFT,px(2),0));
        left.setOpaque(false);
        left.add(field);
        left.add(previous=tool(Desk.button("",()->step(-1)),"up","Previous Match (Shift+Enter)"));
        left.add(next=tool(Desk.button("",()->step(1)),"down","Next Match (Enter)"));
        count.setForeground(muted());
        count.setBorder(pad(0,6,0,0));
        left.add(count);
        add(left);
        add(tool(Desk.button("",this::close),"close","Close (Esc)"),BorderLayout.EAST);
        later.setRepeats(false);
        field.getAccessibleContext().setAccessibleName("Find in data");
        field.getDocument().addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){later.restart();}
            public void removeUpdate(DocumentEvent e){later.restart();}
            public void changedUpdate(DocumentEvent e){}
        });
        key(KeyEvent.VK_ENTER,0,()->step(1));
        key(KeyEvent.VK_ENTER,InputEvent.SHIFT_DOWN_MASK,()->step(-1));
        key(KeyEvent.VK_DOWN,0,()->step(1));
        key(KeyEvent.VK_UP,0,()->step(-1));
        key(KeyEvent.VK_ESCAPE,0,this::close);
        grid.getModel().addTableModelListener(e->{if(isVisible())later.restart();});
        showCount();
    }
    private void key(int code,int modifiers,Runnable run){
        var stroke=KeyStroke.getKeyStroke(code,modifiers);
        field.getInputMap().put(stroke,stroke.toString());
        field.getActionMap().put(stroke.toString(),new AbstractAction(){
            public void actionPerformed(ActionEvent e){run.run();}
        });
    }
    void open(){
        setVisible(true);
        revalidate();
        field.requestFocusInWindow();
        field.selectAll();
        search();
    }
    void close(){
        later.stop();
        setVisible(false);
        hits=List.of();at=-1;
        grid.highlight("");
        grid.requestFocusInWindow();
    }
    /** Collects the matches; the selection moves only if it is not on one of them already. */
    void search(){
        later.stop();
        if(!isVisible())return;
        grid.highlight(field.getText());
        var found=new ArrayList<int[]>();
        at=-1;
        if(!field.getText().isEmpty())
            for(int r=0;r<grid.getRowCount() && found.size()<LIMIT;r++)for(int c=0;c<grid.getColumnCount();c++)
                if(grid.matches(r,c)){
                    if(r==grid.getSelectedRow() && c==grid.getSelectedColumn())at=found.size();
                    found.add(new int[]{r,c});
                }
        hits=found;
        if(at<0 && !hits.isEmpty() && field.hasFocus())step(1);else showCount();
    }
    /** Goes to the next match in a direction, from the selected cell and around the ends. */
    void step(int direction){
        if(later.isRunning()){
            search();
            if(at>=0)return;
        }
        if(hits.isEmpty()){showCount();return;}
        if(at<0){
            int row=grid.getSelectedRow(),col=grid.getSelectedColumn();
            at=direction>0?0:hits.size()-1;
            for(int i=0;i<hits.size() && direction>0 && row>=0;i++)
                if(hits.get(i)[0]>row || hits.get(i)[0]==row && hits.get(i)[1]>=col){at=i;break;}
        }else at=Math.floorMod(at+direction,hits.size());
        var cell=hits.get(at);
        grid.changeSelection(cell[0],cell[1],false,false);
        showCount();
    }
    private void showCount(){
        boolean none=hits.isEmpty() && !field.getText().isEmpty();
        count.setText(field.getText().isEmpty()?"":none?"No matches on this page":
            (at<0?"":(at+1)+" of ")+hits.size()+(hits.size()>=LIMIT?"+":"")+(at<0?hits.size()==1?" match":" matches":""));
        count.setForeground(none?error():muted());
        previous.setEnabled(!hits.isEmpty());
        next.setEnabled(!hits.isEmpty());
    }
}
