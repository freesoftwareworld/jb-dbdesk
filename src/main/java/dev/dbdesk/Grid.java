package dev.dbdesk;

import org.apache.commons.csv.CSVFormat;
import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import static dev.dbdesk.Db.*;
import static dev.dbdesk.Ui.*;

final class Grid extends JTable {
    boolean editable;
    Runnable onFilter=()->{};
    java.util.function.IntConsumer columnFilter=this::filterPopup;
    java.util.function.IntConsumer serverSort;
    String order="";
    final Map<Integer,Set<String>> allowed=new HashMap<>();
    TableRowSorter<AbstractTableModel> sorter;
    final List<Object[]> original=new ArrayList<>(), rows=new ArrayList<>(), deleted=new ArrayList<>();
    List<String> names=List.of();
    final AbstractTableModel model=new AbstractTableModel(){
        public int getRowCount(){return rows.size();}
        public int getColumnCount(){return names.size();}
        public String getColumnName(int c){return names.get(c);}
        public Object getValueAt(int r,int c){return rows.get(r)[c];}
        public boolean isCellEditable(int r,int c){return editable && !locked && !(getValueAt(r,c) instanceof byte[]);}
        public void setValueAt(Object value,int r,int c){
            Object[] row=rows.get(r),before=original.get(r);
            row[c]=edited(value,row[c],before==null?null:before[c]);
            touch(row,before);
            fireTableCellUpdated(r,c);
        }
    };
    /** The rows that differ from the database, by identity: added or edited ones. Dropped rows are in {@link #deleted}. */
    private final Set<Object[]> touched=Collections.newSetFromMap(new IdentityHashMap<>());
    private void touch(Object[] row,Object[] before){
        if(before==null || !Arrays.deepEquals(row,before))touched.add(row);else touched.remove(row);
    }
    /**
     * The value a cell gets from an edit. Text goes back to the type the cell had, so that 5 stays a number, and text
     * that reads like the loaded value restores it, so that the row is no longer marked as changed.
     */
    static Object edited(Object value,Object current,Object loaded){
        if("\\N".equals(value))return null;
        if(!(value instanceof String text))return value;
        for(Object known:new Object[]{loaded,current})
            if(known!=null && !(known instanceof byte[]) && text.equals(known.toString()))return known;
        Object sample=loaded!=null?loaded:current;
        try{
            if(sample instanceof Integer)return new java.math.BigDecimal(text.strip()).intValueExact();
            if(sample instanceof Long)return new java.math.BigDecimal(text.strip()).longValueExact();
            if(sample instanceof java.math.BigDecimal)return new java.math.BigDecimal(text.strip());
        }catch(ArithmeticException | NumberFormatException e){return text;} // the database says what is wrong with it
        if(sample instanceof Boolean && text.strip().matches("(?i)true|false"))return Boolean.valueOf(text.strip());
        return text;
    }
    /** While the rows are being read again or written: they can be looked at and copied, not changed. */
    private boolean locked;
    void lock(boolean on){locked=on;}
    long start;
    int bottomSpace;
    @Override public Dimension getPreferredSize(){
        var size=super.getPreferredSize();
        return new Dimension(size.width,size.height+bottomSpace);
    }
    private List<String> sizedColumns=List.of();
    private int[] manualWidths;
    private JComponent numbersView;
    /** Open grids, restyled when the settings change. Touched on the EDT only. */
    private static final Set<Grid> OPEN=Collections.newSetFromMap(new WeakHashMap<>());

    static void restyleAll(DeskOptions previous){
        Runnable run=()->{for(Grid grid:List.copyOf(OPEN))grid.restyle(previous);};
        if(SwingUtilities.isEventDispatchThread())run.run();else SwingUtilities.invokeLater(run);
    }

    /** Applies the font and line spacing in effect. */
    private void applyFont(){
        var options=DeskOptions.now();
        setFont(options.font());
        int text=getFontMetrics(getFont()).getHeight();
        setRowHeight(Math.max(text+2,(int)Math.round(Math.max(text+px(6),px(27))*options.lineSpacing)));
    }

    private void restyle(DeskOptions previous){
        applyFont();
        // Local filters hold cell texts: a new NULL text or number format would hide every row.
        if(!previous.sameText(DeskOptions.now()) && !allowed.isEmpty()){
            allowed.clear();
            if(sorter!=null)sorter.setRowFilter(null);
            onFilter.run();
        }
        if(manualWidths==null)fitColumns();
        getTableHeader().resizeAndRepaint();
        if(numbersView!=null){numbersView.revalidate();numbersView.repaint();}
        revalidate();repaint();
        var scroll=SwingUtilities.getAncestorOfClass(JScrollPane.class,this);
        // The pager floats in the scroll pane's parent layer and follows the position setting.
        if(scroll!=null && scroll.getParent()!=null){scroll.getParent().revalidate();scroll.getParent().repaint();}
    }

    // Freeze the displayed widths, including any space allocated by the initial auto-fit.
    private void saveWidths(){
        sizedColumns=List.copyOf(names);
        manualWidths=new int[getColumnCount()];
        for(var col:Collections.list(getColumnModel().getColumns())){
            manualWidths[col.getModelIndex()]=col.getWidth();
            col.setPreferredWidth(col.getWidth());
        }
        revalidate();
    }
    List<Column> fields=List.of();

    @Override public void doLayout(){
        // JTable otherwise assigns the viewport's entire remaining width to the dragged column.
        if(getTableHeader()!=null && getTableHeader().getResizingColumn()!=null)return;
        if(manualWidths==null)super.doLayout();
        else if(getLayout()!=null)getLayout().layoutContainer(this);
    }

    @Override public boolean getScrollableTracksViewportWidth(){
        return manualWidths==null && getParent() instanceof JViewport view && view.getWidth()>=getPreferredSize().width;
    }

    JComponent numbers(){
        JComponent header=new JComponent(){
            @Override public Dimension getPreferredSize(){
                int width=!DeskOptions.now().rowNumbers?0:
                    Math.max(px(40),Grid.this.getFontMetrics(Grid.this.getFont()).stringWidth(Long.toString(start+getRowCount()))+px(16));
                return new Dimension(width,Grid.this.getPreferredSize().height);
            }
            @Override protected void paintComponent(Graphics graphics){
                int h=getRowHeight();
                Rectangle clip=graphics.getClipBounds();
                var g=(Graphics2D)graphics.create();
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setFont(Grid.this.getFont());
                FontMetrics fm=g.getFontMetrics();
                g.setColor(Grid.this.getBackground());
                g.fillRect(0,clip.y,getWidth(),clip.height);
                Color number=mix(Grid.this.getBackground(),Grid.this.getForeground(),45);
                for(int r=Math.max(0,clip.y/h);r<Math.min(getRowCount(),1+(clip.y+clip.height)/h);r++){
                    String text=Long.toString(start+r+1);
                    if(isRowSelected(r)){g.setColor(header());g.fillRect(0,r*h,getWidth(),h);}
                    var loaded=convertRowIndexToModel(r)<original.size() && touched.contains(rows.get(convertRowIndexToModel(r)));
                    g.setColor(loaded?changed():isRowSelected(r)?Grid.this.getForeground():number);
                    g.drawString(text,getWidth()-fm.stringWidth(text)-px(8),r*h+(h+fm.getAscent()-fm.getDescent())/2);
                    g.setColor(getGridColor());
                    g.drawLine(0,(r+1)*h-1,getWidth(),(r+1)*h-1);
                }
                g.setColor(getGridColor());
                g.drawLine(getWidth()-1,clip.y,getWidth()-1,clip.y+clip.height);
                g.dispose();
            }
        };
        // A click on a number selects its row; a drag or Shift extends the selection.
        var rowPicker=new java.awt.event.MouseAdapter(){
            private int anchor=-1;
            private void pick(java.awt.event.MouseEvent e,boolean extend){
                int row=Math.min(e.getY()/getRowHeight(),getRowCount()-1);
                if(row<0 || getColumnCount()==0)return;
                if(!extend || anchor<0 || anchor>=getRowCount())anchor=row;
                finishEdit();
                setColumnSelectionInterval(getColumnCount()-1,0);
                setRowSelectionInterval(anchor,row);
                Grid.this.requestFocusInWindow();
            }
            @Override public void mousePressed(java.awt.event.MouseEvent e){if(SwingUtilities.isLeftMouseButton(e))pick(e,e.isShiftDown());}
            @Override public void mouseDragged(java.awt.event.MouseEvent e){if(SwingUtilities.isLeftMouseButton(e))pick(e,true);}
        };
        header.addMouseListener(rowPicker);
        header.addMouseMotionListener(rowPicker);
        model.addTableModelListener(e->{header.revalidate();header.repaint();});
        getSelectionModel().addListSelectionListener(e->header.repaint());
        numbersView=header;
        return header;
    }

    Grid(){
        setModel(model);
        setAutoResizeMode(AUTO_RESIZE_OFF);
        setCellSelectionEnabled(true);
        applyFont();
        OPEN.add(this);
        setTransferHandler(new CopyHandler());
        // Typing starts an edit in keyTyped below: JTable's own way also starts one on Cmd, function keys and shortcuts.
        putClientProperty("JTable.autoStartsEdit",false);
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ENTER"),"startEditing");
        // A right click selects the cell under the pointer, so that the menu acts on what it was opened on.
        addMouseListener(new java.awt.event.MouseAdapter(){
            @Override public void mousePressed(java.awt.event.MouseEvent e){
                if(!SwingUtilities.isRightMouseButton(e) && !e.isPopupTrigger())return;
                int row=rowAtPoint(e.getPoint()),col=columnAtPoint(e.getPoint());
                if(row>=0 && col>=0 && !isCellSelected(row,col))changeSelection(row,col,false,false);
                requestFocusInWindow();
            }
        });
        addKeyListener(new java.awt.event.KeyAdapter(){
            @Override public void keyTyped(java.awt.event.KeyEvent e){
                if(!e.isMetaDown() && !e.isControlDown() && typed(e.getKeyChar()))e.consume();
            }
        });

        setShowGrid(true);
        setFillsViewportHeight(true);
        setTableHeader(new JTableHeader(getColumnModel()){
            @Override public Color getBackground(){return header();}
            private int before;
            @Override public void setResizingColumn(TableColumn column){
                var previous=getResizingColumn();
                if(previous!=null && previous.getWidth()!=before)saveWidths();
                if(column!=null)before=column.getWidth();
                super.setResizingColumn(column);
            }
            @Override public String getToolTipText(java.awt.event.MouseEvent e){
                int column=columnAtPoint(e.getPoint());
                if(column<0)return null;
                int id=convertColumnIndexToModel(column);
                if(id>=names.size())return null;
                return "<html>"+html(id<fields.size()?fields.get(id).toString():names.get(id))+"</html>";
            }
            @Override protected void processMouseEvent(java.awt.event.MouseEvent e){
                int column=columnAtPoint(e.getPoint());
                if(getResizingColumn()==null && column>=0 && columnFilter!=null && SwingUtilities.isLeftMouseButton(e)){
                    Rectangle rect=getHeaderRect(column);
                    int x=e.getX()-rect.x;
                    // The funnel follows the padding, the 16 px column icon and the 4 px gaps of the header renderer.
                    int at=DeskOptions.now().cellPadding+px(20)+getFontMetrics(Grid.this.getFont().deriveFont(Font.BOLD)).stringWidth(Grid.this.getColumnName(column));
                    if(x>=at && x<=at+px(22) && x<rect.width-px(16)){
                        if(e.getID()==java.awt.event.MouseEvent.MOUSE_CLICKED)
                            columnFilter.accept(Grid.this.convertColumnIndexToModel(column));
                        return;
                    }
                }
                super.processMouseEvent(e);
            }
        });
        getTableHeader().setDefaultRenderer((table,value,selected,focus,row,col)->{
            int id=convertColumnIndexToModel(col);
            Column field=id>=0 && id<fields.size()?fields.get(id):null;
            JPanel cell=new JPanel(new BorderLayout(px(4),0));
            cell.setBackground(header());
            int pad=DeskOptions.now().cellPadding;
            cell.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,1,1,getGridColor()),
                BorderFactory.createEmptyBorder(px(4),pad,px(4),Math.max(4,pad))));
            JLabel name=new JLabel();
            name.putClientProperty("html.disable",true);
            name.setText(String.valueOf(value));
            name.setForeground(editorText());
            name.setFont(getFont().deriveFont(Font.BOLD));
            name.setIcon(icon(field!=null && field.key()?"rowKey":"rowField"));
            name.setIconTextGap(px(4));
            cell.add(name,BorderLayout.WEST);
            JLabel funnel=new JLabel(icon("filter"),SwingConstants.LEFT);
            funnel.setIconTextGap(px(1));
            if(allowed.containsKey(id)){funnel.setText("●");funnel.setFont(funnel.getFont().deriveFont(8f));funnel.setForeground(accent());}
            cell.add(funnel);
            Icon sort=icon("arrows");
            if(id>=0 && id<names.size() && order.startsWith(quote(names.get(id))+" "))
                sort=UIManager.getIcon(order.endsWith("DESC")?"Table.descendingSortIcon":"Table.ascendingSortIcon");
            if(getRowSorter()!=null && !getRowSorter().getSortKeys().isEmpty()){
                var key=getRowSorter().getSortKeys().getFirst();
                if(key.getColumn()==id)sort=UIManager.getIcon(key.getSortOrder()==SortOrder.ASCENDING?"Table.ascendingSortIcon":"Table.descendingSortIcon");
            }
            cell.add(new JLabel(sort),BorderLayout.EAST);
            return cell;
        });
        putClientProperty("terminateEditOnFocusLost",true);
        setDefaultRenderer(Object.class,new DefaultTableCellRenderer(){
            @Override public Component getTableCellRendererComponent(JTable table,Object value,boolean selected,boolean focus,int row,int col){
                var options=DeskOptions.now();
                putClientProperty("html.disable",true);
                String text=text(convertColumnIndexToModel(col),value);
                super.getTableCellRendererComponent(table,oneLine(text),selected,focus,row,col);
                setBorder(padded(this,focus?getBorder():null));
                if(!selected){
                    boolean edited=edited(row,col);
                    setForeground(edited?changed():value==null?mix(rowColor(row),table.getForeground(),50):table.getForeground());
                    setBackground(matches(text)?mix(rowColor(row),MATCH,dark()?32:38):edited?mix(rowColor(row),changed(),14):rowColor(row));
                }
                setHorizontalAlignment(options.swing(value instanceof Number?options.numberAlign:options.textAlign));
                return this;
            }
        });
    }
    private static final Color MATCH=new Color(0xF2B135);
    /** A value on one line, as a cell shows it: line breaks as signs, and no more than fits any screen. */
    private static String oneLine(String text){
        String cut=text.length()>600?text.substring(0,600)+"…":text;
        return cut.indexOf('\n')<0 && cut.indexOf('\r')<0 && cut.indexOf('\t')<0?cut:
            cut.replace("\r\n","↵").replace('\n','↵').replace('\r','↵').replace('\t',' ');
    }

    // The colors follow the IDE's theme and editor scheme while the grid is open.
    @Override public Color getBackground(){return editorBackground();}
    @Override public Color getForeground(){return editorText();}
    @Override public Color getGridColor(){return gridLine();}

    /** What to say in place of rows, such as why there are none; null for nothing. */
    private String hint;
    void hint(String text){hint=text;repaint();}
    @Override protected void paintComponent(Graphics g){
        super.paintComponent(g);
        if(hint==null || getRowCount()>0)return;
        var p=(Graphics2D)g.create();
        p.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        p.setFont(UIManager.getFont("Label.font"));
        p.setColor(muted());
        var view=getVisibleRect();
        var metrics=p.getFontMetrics();
        int y=view.y+Math.max(metrics.getHeight()*2,view.height/3);
        for(String line:hint.split("\n")){
            p.drawString(line,view.x+Math.max(px(8),(view.width-metrics.stringWidth(line))/2),y);
            y+=metrics.getHeight()+px(4);
        }
        p.dispose();
    }

    // ---- Find

    private String needle="";
    void highlight(String text){needle=text.toLowerCase(Locale.ROOT);repaint();}
    private boolean matches(String text){return !needle.isEmpty() && text.toLowerCase(Locale.ROOT).contains(needle);}
    /** Whether the cell at a view row and column contains the text being looked for. */
    boolean matches(int row,int col){return matches(text(convertColumnIndexToModel(col),getValueAt(row,col)));}

    // ---- Editing

    /** Starts an edit with a typed character in place of the selected cell's text, or toggles a checkbox with Space. */
    boolean typed(char ch){
        int row=getSelectionModel().getLeadSelectionIndex(),col=getColumnModel().getSelectionModel().getLeadSelectionIndex();
        if(isEditing() || ch<' ' || ch==127 || ch==java.awt.event.KeyEvent.CHAR_UNDEFINED || row<0 || col<0
                || row>=getRowCount() || col>=getColumnCount() || !isCellEditable(row,col))return false;
        if(checkbox(row,col)){
            if(ch!=' ')return false;
            setValueAt(!(Boolean)getValueAt(row,col),row,col);
            return true;
        }
        if(!edit(row,col) || !(getEditorComponent() instanceof JTextField field))return false;
        field.setText(String.valueOf(ch));
        field.requestFocusInWindow();
        return true;
    }
    /** The text an editor opened with: when it is still there, the edit changed nothing. */
    private String opened;
    @Override public boolean editCellAt(int row,int col,EventObject e){
        // A text field drops line breaks, so a value with them opens in a dialog.
        if(IDE_DIALOGS && getValueAt(row,col) instanceof Object value && value.toString().indexOf('\n')>=0 && isCellEditable(row,col)
                && (!(e instanceof java.awt.event.MouseEvent mouse) || mouse.getClickCount()==2)){
            SwingUtilities.invokeLater(()->openValue(row,col));
            return false;
        }
        return edit(row,col,e);
    }
    private static final boolean IDE_DIALOGS=!GraphicsEnvironment.isHeadless();
    private boolean edit(int row,int col){return edit(row,col,null);}
    private boolean edit(int row,int col,EventObject e){
        opened=null;
        boolean started=super.editCellAt(row,col,e);
        if(started && getEditorComponent() instanceof JTextField field)opened=field.getText();
        return started;
    }
    @Override public void editingStopped(javax.swing.event.ChangeEvent e){
        // An untouched editor leaves the value as it is: NULL stays NULL, and a number does not turn into text.
        if(opened!=null && getEditorComponent() instanceof JTextField field && field.getText().equals(opened))editingCanceled(e);
        else super.editingStopped(e);
    }
    /** Shows a cell's whole text in a dialog, to edit it if the grid can be edited. */
    void openValue(int row,int col){
        if(row<0 || col<0 || row>=getRowCount() || col>=getColumnCount())return;
        finishEdit();
        Object value=getValueAt(row,col);
        int column=convertColumnIndexToModel(col);
        boolean can=isCellEditable(row,col);
        String text=value==null?"":value instanceof byte[]?text(column,value):zoned(column) && value instanceof java.sql.Timestamp t?
            DeskOptions.now().editText(t):value.toString();
        String next=Ide.value(this,names.get(column),text.replace("\r\n","\n"),can);
        if(next!=null && row<getRowCount())setValueAt(next,row,col);
    }
    /** Sets the selected cells to NULL. */
    void setNull(){
        finishEdit();
        for(int row:getSelectedRows())for(int col:getSelectedColumns())if(isCellEditable(row,col))setValueAt(null,row,col);
    }
    /** How many rows were added, changed or deleted since the page was loaded. */
    int pending(){return touched.size()+deleted.size();}
    /** Takes the edits as the rows of the database, once they are written there. */
    void accept(){
        for(int i=0;i<rows.size();i++)if(touched.contains(rows.get(i)))original.set(i,rows.get(i).clone());
        touched.clear();
        deleted.clear();
        repaint();
        if(numbersView!=null)numbersView.repaint();
    }

    /** The whole value of a cell that is too narrow for it. */
    @Override public String getToolTipText(java.awt.event.MouseEvent e){
        int row=rowAtPoint(e.getPoint()),col=columnAtPoint(e.getPoint());
        if(row<0 || col<0 || !(getValueAt(row,col) instanceof Object value))return null;
        String text=text(convertColumnIndexToModel(col),value);
        int room=getColumnModel().getColumn(col).getWidth()-2*DeskOptions.now().cellPadding;
        if(text.length()<200 && text.indexOf('\n')<0 && getFontMetrics(getFont()).stringWidth(text)<=room)return null;
        return "<html><body"+(text.length()>90?" style='width:"+px(380)+"px'":"")+">"+html(text)+"</body></html>";
    }

    /** Copies the selected cells as the grid shows them, with tabs between the columns; NULL is empty. */
    private final class CopyHandler extends TransferHandler {
        @Override public int getSourceActions(JComponent c){return COPY;}
        @Override protected java.awt.datatransfer.Transferable createTransferable(JComponent c){
            return getSelectedRowCount()==0 || getSelectedColumnCount()==0?null:new java.awt.datatransfer.StringSelection(selectedText());
        }
    }
    String selectedText(){
        var lines=new ArrayList<String>();
        int[] cols=getSelectedColumns();
        for(int row:getSelectedRows()){
            var cells=new ArrayList<String>();
            for(int col:cols){
                Object value=getValueAt(row,col);
                cells.add(value==null?"":value instanceof Number?value.toString():value instanceof byte[]?exportValue(value).toString():
                    text(convertColumnIndexToModel(col),value));
            }
            lines.add(String.join("\t",cells));
        }
        return String.join("\n",lines);
    }

    /**
     * The cell padding, inside {@code frame} if there is one (the focus border, the edit border), so that the text
     * stays in place when a cell gets the focus or is edited.
     */
    static javax.swing.border.Border padded(Component c,javax.swing.border.Border frame){
        int pad=DeskOptions.now().cellPadding;
        if(frame==null)return BorderFactory.createEmptyBorder(0,pad,0,pad);
        var in=frame.getBorderInsets(c);
        return BorderFactory.createCompoundBorder(frame,BorderFactory.createEmptyBorder(0,Math.max(0,pad-in.left),0,Math.max(0,pad-in.right)));
    }

    @Override public Component prepareEditor(TableCellEditor editor,int row,int col){
        var component=super.prepareEditor(editor,row,col);
        // The text field editors get a fresh line border each time; the padding goes inside it.
        if(component instanceof JTextField field)field.setBorder(padded(field,field.getBorder()));
        return component;
    }

    private boolean edited(int row,int col){
        int r=convertRowIndexToModel(row), c=convertColumnIndexToModel(col);
        return original.get(r)==null || !Objects.deepEquals(rows.get(r)[c],original.get(r)[c]);
    }

    /** The unselected background of a row, alternating when striped rows are on. */
    Color rowColor(int row){
        return DeskOptions.now().striped && row%2==1?mix(getBackground(),getForeground(),dark()?6:4):getBackground();
    }

    // Boolean values as checkboxes: the same cell colors, toggled by a double-click like other edits.
    private final JCheckBox check=checkBox(), editorCheck=checkBox();
    private final DefaultCellEditor checkEditor=new DefaultCellEditor(editorCheck);
    private final TableCellRenderer checkRenderer=(table,value,selected,focus,row,col)->{
        check.setSelected(Boolean.TRUE.equals(value));
        check.setHorizontalAlignment(DeskOptions.now().swing(DeskOptions.now().textAlign));
        check.setBackground(selected?getSelectionBackground():rowColor(row));
        check.setBorder(focus?padded(check,UIManager.getBorder("Table.focusCellHighlightBorder")):edited(row,col)?
            BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,2,0,changed()),padded(check,null)):padded(check,null));
        return check;
    };
    { checkEditor.setClickCountToStart(2); }

    private static JCheckBox checkBox(){
        var box=new JCheckBox();
        box.setOpaque(true);
        box.setBorderPainted(true);
        return box;
    }
    private boolean checkbox(int row,int col){
        return DeskOptions.now().booleans==DeskOptions.Booleans.CHECKBOX && getValueAt(row,col) instanceof Boolean;
    }
    @Override public TableCellRenderer getCellRenderer(int row,int col){
        return checkbox(row,col)?checkRenderer:super.getCellRenderer(row,col);
    }
    // A timestamp with time zone is edited as text in the chosen time zone, with its offset.
    private final JTextField zonedField=new JTextField();
    private Object zonedValue;
    private String zonedText;
    private final DefaultCellEditor zonedEditor=new DefaultCellEditor(zonedField){
        @Override public Component getTableCellEditorComponent(JTable table,Object value,boolean selected,int row,int col){
            zonedValue=value;
            zonedText=DeskOptions.now().editText((java.sql.Timestamp)value);
            zonedField.setBorder(new javax.swing.border.LineBorder(Color.BLACK));
            return super.getTableCellEditorComponent(table,zonedText,selected,row,col);
        }
        // Unchanged text keeps the original value, so the row is not marked as edited.
        @Override public Object getCellEditorValue(){
            String text=zonedField.getText();
            return text.equals(zonedText)?zonedValue:text;
        }
    };
    { zonedField.setName("Table.editor"); }

    @Override public TableCellEditor getCellEditor(int row,int col){
        if(zoned(convertColumnIndexToModel(col)) && getValueAt(row,col) instanceof java.sql.Timestamp)return zonedEditor;
        if(!checkbox(row,col))return super.getCellEditor(row,col);
        editorCheck.setHorizontalAlignment(DeskOptions.now().swing(DeskOptions.now().textAlign));
        editorCheck.setBackground(getSelectionBackground());
        return checkEditor;
    }

    /** Model columns whose declared type is a date or time (SQLite returns those values as text). */
    private boolean[] temporal=new boolean[0];
    private boolean temporal(int column){return column>=0 && column<temporal.length && temporal[column];}
    /** Model columns of timestamps with time zone (PostgreSQL timestamptz), shown in the chosen time zone. */
    private boolean[] zoned=new boolean[0];
    private boolean zoned(int column){return column>=0 && column<zoned.length && zoned[column];}

    /** The text of a cell in a model column as shown, also matched by the local filter and Find. */
    String text(int column,Object value){return DeskOptions.now().text(value,temporal(column),zoned(column));}

    /** Orders two values of a column. An edited column may mix types, so numbers go first, then dates, then text. */
    @SuppressWarnings({"unchecked","rawtypes"})
    int compare(int column,Object a,Object b){
        int kind=kind(a),other=kind(b);
        if(kind!=other)return Integer.compare(kind,other);
        if(kind==0)return number((Number)a,(Number)b);
        // Dates sort by value, not by their formatted text: 01.01.2027 comes after 31.12.2026.
        if(kind==1 || temporal(column) && a instanceof String && b instanceof String){
            if(a.getClass()==b.getClass() && a instanceof Comparable comparable)return comparable.compareTo(b);
            return a.getClass().getName().compareTo(b.getClass().getName());
        }
        return text(column,a).compareToIgnoreCase(text(column,b));
    }
    private static int kind(Object value){
        return value instanceof Number?0:value instanceof java.util.Date || value instanceof java.time.temporal.Temporal?1:2;
    }
    /** Exact, also for numbers past the 15 digits a double keeps. */
    private static int number(Number a,Number b){
        var x=decimal(a);
        var y=decimal(b);
        return x!=null && y!=null?x.compareTo(y):Double.compare(a.doubleValue(),b.doubleValue()); // NaN and infinity
    }
    private static java.math.BigDecimal decimal(Number n){
        if(n instanceof java.math.BigDecimal d)return d;
        if(n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte)return java.math.BigDecimal.valueOf(n.longValue());
        try{return new java.math.BigDecimal(n.toString());}catch(NumberFormatException e){return null;}
    }
    void finishEdit(){ if(isEditing()) getCellEditor().stopCellEditing(); }
    void load(Page p){load(p,false);}
    /**
     * Shows a page. With {@code stay} it is the same page read again: the rows in view, the selected cells and the
     * local filter stay as they are. Otherwise the page starts at the top.
     */
    void load(Page p,boolean stay){
        if(isEditing()) getCellEditor().cancelCellEditing();
        boolean same=stay && p!=null && p.names().equals(names);
        int[] selection={getSelectionModel().getAnchorSelectionIndex(),getSelectionModel().getLeadSelectionIndex(),
            getColumnModel().getSelectionModel().getAnchorSelectionIndex(),getColumnModel().getSelectionModel().getLeadSelectionIndex()};
        boolean selected=same && getSelectedRowCount()>0;
        var filters=same?Map.copyOf(allowed):Map.<Integer,Set<String>>of();
        int top=same && getParent() instanceof JViewport v?v.getViewPosition().y:0;
        // A reload of the same columns (sort, refresh, another page) keeps the column at the left edge in view.
        JViewport viewport=getParent() instanceof JViewport v?v:null;
        int anchor=-1,inside=0;
        if(viewport!=null && p!=null && p.names().equals(names) && viewport.getViewPosition().x>0){
            int column=columnAtPoint(viewport.getViewPosition());
            if(column>=0){
                anchor=convertColumnIndexToModel(column);
                inside=viewport.getViewPosition().x-getCellRect(0,column,true).x;
            }
        }
        original.clear(); rows.clear(); deleted.clear(); touched.clear();
        names=p==null?List.of():p.names();
        temporal=new boolean[names.size()];
        zoned=new boolean[names.size()];
        for(int i=0;p!=null && i<names.size();i++){
            // The driver's type name, or for a table the declared type from the catalog.
            String type=i<p.types().size()?p.types().get(i):"";
            for(Column field:fields)if(type.isEmpty() && field.name().equals(names.get(i)))type=field.type();
            String upper=type==null?"":type.toUpperCase(Locale.ROOT);
            temporal[i]=upper.matches(".*(DATE|TIME).*");
            zoned[i]=upper.matches(".*(TIMESTAMPTZ|TIMESTAMP WITH TIME ZONE).*");
        }
        if(p!=null && !names.equals(sizedColumns))manualWidths=null;
        editable=p!=null && p.table()!=null && !p.table().system() && !p.table().view();
        if(p!=null) for(Object[] row:p.rows()) {original.add(row);rows.add(row.clone());}
        setRowSorter(null);
        model.fireTableStructureChanged();
        allowed.clear();
        sorter=new TableRowSorter<>(model){
            @Override public void toggleSortOrder(int column){
                // With ORDER BY off, a table sorts the loaded page like a query result does.
                if(serverSort!=null && DeskOptions.now().sortViaOrderBy)serverSort.accept(column);
                else super.toggleSortOrder(column);
            }
        };
        fitColumns();
        for(int i=0;i<names.size();i++){
            int column=i;
            sorter.setComparator(i,(a,b)->compare(column,a,b));
        }
        setRowSorter(sorter);
        if(!filters.isEmpty()){
            allowed.putAll(filters);
            applyFilters();
        }
        if(rows.isEmpty() || names.isEmpty())return;
        if(selected && Math.max(selection[0],selection[1])<getRowCount() && Math.max(selection[2],selection[3])<getColumnCount()
                && Math.min(selection[0],selection[2])>=0){
            setRowSelectionInterval(selection[0],selection[1]);
            setColumnSelectionInterval(selection[2],selection[3]);
        }
        if(anchor<0){
            if(top>0)viewport.setViewPosition(new Point(0,top));else scrollRectToVisible(getCellRect(0,0,true));
            return;
        }
        // The new widths are applied on the next layout pass, so place the anchor by preferred widths;
        // the viewport layout then clamps the position if the table got narrower.
        var columns=getColumnModel();
        int x=0;
        for(int i=0;i<anchor;i++)x+=columns.getColumn(i).getPreferredWidth();
        x+=Math.min(inside,Math.max(0,columns.getColumn(anchor).getPreferredWidth()-1));
        viewport.setViewPosition(new Point(x,top));
    }
    /** Sizes the columns to their header and values, or restores the widths the user dragged. */
    private void fitColumns(){
        var metrics=getFontMetrics(getFont());
        // The limits were tuned for the 13 pt default font.
        int widest=Math.max(340,Math.round(340*getFont().getSize2D()/13));
        for(var column:Collections.list(getColumnModel().getColumns())){
            int i=column.getModelIndex();
            if(i>=names.size())continue;
            int pad=2*DeskOptions.now().cellPadding;
            int width=Math.max(px(80),getFontMetrics(getFont().deriveFont(Font.BOLD)).stringWidth(names.get(i))+px(72)+pad);
            for(Object[] row:rows) {
                if(width>=widest) break;
                String text=text(i,row[i]);
                width=text.length()>100?widest:Math.max(width,metrics.stringWidth(text)+16+pad);
            }
            column.setPreferredWidth(manualWidths==null?Math.min(widest,width):manualWidths[i]);
            if(manualWidths!=null)column.setWidth(manualWidths[i]);
        }
    }
    void filterValues(int column,Set<String> values){
        if(values.isEmpty())allowed.remove(column);else allowed.put(column,Set.copyOf(values));
        applyFilters();
        getTableHeader().repaint();repaint();onFilter.run();
    }
    private void applyFilters(){
        sorter.setRowFilter(new RowFilter<>(){
            public boolean include(Entry<? extends AbstractTableModel,? extends Integer> row){
                if(original.get(row.getIdentifier())==null)return true;
                for(var entry:allowed.entrySet())if(!entry.getValue().contains(text(entry.getKey(),row.getValue(entry.getKey()))))return false;
                return true;
            }
        });
    }
    private static final int SHOWN=300;
    /** The local filter of a column: its values on this page with their counts, to tick the ones to keep. */
    void filterPopup(int column){
        finishEdit();
        Runnable[] close={()->{}};
        var body=new JPanel(new BorderLayout(0,px(8)));
        body.setBorder(pad(10,12,10,12));
        JLabel caption=new JLabel("Local Filter · "+names.get(column));
        caption.putClientProperty("html.disable",true);
        caption.setFont(caption.getFont().deriveFont(Font.BOLD));
        JTextField find=new JTextField(18);
        find.getAccessibleContext().setAccessibleName("Find a value");
        JPanel north=new JPanel(new BorderLayout(0,px(8)));
        north.add(caption,BorderLayout.NORTH);
        north.add(find);
        var all=new JCheckBox("All values");
        JLabel total=new JLabel();
        total.setForeground(muted());
        JPanel headers=new JPanel(new BorderLayout());
        headers.add(all);headers.add(total,BorderLayout.EAST);north.add(headers,BorderLayout.SOUTH);
        body.add(north,BorderLayout.NORTH);
        var options=new JPanel();
        options.setLayout(new BoxLayout(options,BoxLayout.Y_AXIS));
        Map<String,Integer> counts=new TreeMap<>(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
        for(Object[] r:rows)counts.merge(text(column,r[column]),1,Integer::sum);
        Set<String> selected=new HashSet<>(allowed.getOrDefault(column,Set.of()));
        List<String> matching=new ArrayList<>();
        Runnable rebuild=()->{
            options.removeAll();
            String query=find.getText().toLowerCase(Locale.ROOT);
            matching.clear();
            for(String value:counts.keySet())if(value.toLowerCase(Locale.ROOT).contains(query))matching.add(value);
            all.setSelected(!matching.isEmpty() && selected.containsAll(matching));
            total.setText(matching.size()+(matching.size()==1?" value":" values"));
            // Columns of unique values would make a row for each one: the first ones show, the rest are found by typing.
            for(String option:matching.subList(0,Math.min(SHOWN,matching.size()))){
                JPanel row=new JPanel(new BorderLayout(px(10),0));
                row.setMaximumSize(new Dimension(Integer.MAX_VALUE,px(25)));
                var check=new JCheckBox();check.putClientProperty("html.disable",true);
                check.setText(option.isEmpty()?"(empty)":oneLine(option.length()>80?option.substring(0,80)+"…":option));
                check.setSelected(selected.contains(option));
                check.addActionListener(e->{
                    if(check.isSelected())selected.add(option);else selected.remove(option);
                    all.setSelected(selected.containsAll(matching));filterValues(column,selected);
                });
                var count=new JLabel(counts.get(option).toString());
                count.setForeground(muted());
                row.add(check);row.add(count,BorderLayout.EAST);
                options.add(row);
            }
            if(matching.size()>SHOWN || matching.isEmpty()){
                var more=new JLabel(matching.isEmpty()?"No such values":(matching.size()-SHOWN)+" more: type to find them");
                more.setForeground(muted());
                more.setBorder(pad(6,4,4,0));
                options.add(more);
            }
            options.revalidate();options.repaint();
        };
        all.addActionListener(e->{
            matching.forEach(all.isSelected()?selected::add:selected::remove);
            filterValues(column,selected);
            rebuild.run();
        });
        find.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void changedUpdate(javax.swing.event.DocumentEvent e){rebuild.run();}
            public void insertUpdate(javax.swing.event.DocumentEvent e){rebuild.run();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){rebuild.run();}
        });
        rebuild.run();
        var top=new JPanel(new BorderLayout());
        top.add(options,BorderLayout.NORTH);
        JScrollPane pane=Ui.scroll(top);
        pane.getVerticalScrollBar().setUnitIncrement(px(25));
        pane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        // As tall as the values need, up to nine or so of them.
        pane.setPreferredSize(new Dimension(px(260),Math.clamp(options.getPreferredSize().height,px(50),px(235))));
        body.add(pane);
        body.add(Desk.button("Clear Filter",()->{filterValues(column,Set.of());close[0].run();}),BorderLayout.SOUTH);
        Rectangle r=getTableHeader().getHeaderRect(convertColumnIndexToView(column));
        close[0]=Ide.popup(body,find,getTableHeader(),r.x+DeskOptions.now().cellPadding,r.height);
    }
    void insert(){
        finishEdit();
        int i=rows.size();
        original.add(null);
        var added=new Object[names.size()];
        rows.add(added);
        touched.add(added);
        model.fireTableRowsInserted(i,i);
        changeSelection(convertRowIndexToView(i),0,false,false);
    }
    void delete(){
        finishEdit();
        int[] indexes=Arrays.stream(getSelectedRows()).map(this::convertRowIndexToModel).sorted().toArray();
        for(int i=indexes.length-1;i>=0;i--){
            int r=indexes[i];
            Object[] before=original.remove(r);
            if(before!=null) deleted.add(before);
            touched.remove(rows.remove(r));
            model.fireTableRowsDeleted(r,r);
        }
    }
    List<Change> changes(){
        List<Change> result=new ArrayList<>();
        deleted.forEach(row->result.add(new Change(row,null)));
        for(int i=0;i<rows.size();i++) if(!Arrays.deepEquals(original.get(i),rows.get(i)))
            result.add(new Change(original.get(i),rows.get(i).clone()));
        return result;
    }
    boolean dirty(){return pending()>0;}

    /** Saves the rows in view to a CSV, TSV or JSON file; returns what was done, or null when it was cancelled. */
    String export(Component parent,String name)throws java.io.IOException{
        finishEdit();
        Path file=Ide.save(parent,"Export Data","The rows of this page as CSV, TSV or JSON",name.replaceAll("[^\\p{L}\\p{N}._-]+","_")+".csv","csv","tsv","json");
        if(file==null)return null;
        write(file);
        return "Exported "+getRowCount()+(getRowCount()==1?" row":" rows")+" to "+file;
    }
    /** Writes the rows in view, in the format of the file's extension. */
    void write(Path file)throws java.io.IOException{
        String kind=file.toString().toLowerCase(Locale.ROOT);
        try(var writer=Files.newBufferedWriter(file)){
            List<String> headers=new ArrayList<>();
            for(int i=0;i<getColumnCount();i++) headers.add(getColumnName(i));
            if(kind.endsWith(".json")){
                List<List<Object>> data=new ArrayList<>();
                for(int r=0;r<getRowCount();r++){
                    List<Object> values=new ArrayList<>();
                    for(int c=0;c<getColumnCount();c++) values.add(exported(r,c));
                    data.add(values);
                }
                var content=new LinkedHashMap<String,Object>();
                content.put("columns",headers);
                content.put("rows",data);
                new com.google.gson.GsonBuilder().serializeNulls().disableHtmlEscaping().serializeSpecialFloatingPointValues().create().toJson(content,writer);
            } else try(var csv=(kind.endsWith(".tsv")?CSVFormat.TDF:CSVFormat.DEFAULT).print(writer)){
                csv.printRecord(headers);
                for(int r=0;r<getRowCount();r++){
                    for(int c=0;c<getColumnCount();c++) csv.print(exported(r,c));
                    csv.println();
                }
            }
        }
    }
    /** A cell as a file keeps it: a moment with its offset, whatever the display format is. */
    private Object exported(int row,int col){
        Object value=getValueAt(row,col);
        return value instanceof java.sql.Timestamp t && zoned(convertColumnIndexToModel(col))?DeskOptions.now().editText(t):exportValue(value);
    }
    static Object exportValue(Object value){
        if(value instanceof byte[] bytes) return Base64.getEncoder().encodeToString(bytes);
        return value==null || value instanceof Number || value instanceof Boolean?value:value.toString();
    }
}
