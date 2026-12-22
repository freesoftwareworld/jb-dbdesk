package dev.dbdesk;

import com.intellij.icons.AllIcons;
import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.Objects;

/** Colors, sizes, icons and small components in the IDE's look; plain Swing stands in for the IDE in tests. */
final class Ui {
    private Ui() {}
    private static final boolean IDE=!GraphicsEnvironment.isHeadless();
    static boolean dark(){return UIManager.getColor("Panel.background").getRed()<130;}
    static Color editorBackground(){return IDE?Ide.editorBackground():UIManager.getColor("Table.background");}
    static Color editorText(){return IDE?Ide.editorText():UIManager.getColor("Table.foreground");}
    static Color toolbar(){return UIManager.getColor("Panel.background");}
    /** The header of a grid: a shade away from its rows. */
    static Color header(){return mix(editorBackground(),editorText(),dark()?6:4);}
    /** The lines between cells. */
    static Color gridLine(){return mix(editorBackground(),editorText(),dark()?11:13);}
    /** The border between panels. */
    static Color line(){return IDE?Ide.BORDER:gridLine();}
    static Color muted(){
        Color c=UIManager.getColor("Label.infoForeground");
        return c!=null?c:Color.GRAY;
    }
    static Color link(){return IDE?Ide.LINK:Color.BLUE;}
    static Color accent(){return IDE?Ide.ACCENT:Color.BLUE;}
    static Color error(){return IDE?Ide.ERROR:Color.RED;}
    static Color success(){return IDE?Ide.SUCCESS:Color.GREEN;}
    /** Values edited but not written yet. */
    static Color changed(){return dark()?new Color(0x6AAB73):new Color(0x067D17);}
    /** {@code percent} of {@code ink} over {@code base}. */
    static Color mix(Color base,Color ink,int percent){
        return new Color((base.getRed()*(100-percent)+ink.getRed()*percent)/100,(base.getGreen()*(100-percent)+ink.getGreen()*percent)/100,
            (base.getBlue()*(100-percent)+ink.getBlue()*percent)/100);
    }
    static Color alpha(Color color,float share){
        return new Color(color.getRed(),color.getGreen(),color.getBlue(),Math.round(color.getAlpha()*Math.clamp(share,0f,1f)));
    }
    /** A data source's color such as #548af7, or null for none or one that cannot be read. */
    static Color parse(String hex){
        if(hex==null || hex.isBlank())return null;
        try{return Color.decode(hex.strip());}catch(NumberFormatException e){return null;}
    }
    /** A size in pixels at the IDE's scale. */
    static int px(int size){return IDE?Ide.scale(size):size;}
    static javax.swing.border.Border pad(int top,int left,int bottom,int right){
        return BorderFactory.createEmptyBorder(px(top),px(left),px(bottom),px(right));
    }
    /** The font of grids and SQL, from the settings. */
    static Font mono(){return DeskOptions.now().font();}
    /** Text for an HTML tooltip or label: escaped, with its line breaks, and cut when it is very long. */
    static String html(String text){
        String cut=text.length()>1500?text.substring(0,1500)+"…":text;
        return cut.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\r\n","<br>").replace("\n","<br>").replace("  ","&nbsp; ");
    }
    /** What went wrong, in words: some exceptions have no message. */
    static String message(Throwable e){
        if(e instanceof OutOfMemoryError)return "Not enough memory. Choose a smaller page size.";
        String text=e.getMessage();
        if(text==null || text.isBlank())return e.getClass().getSimpleName();
        // PostgreSQL's further lines are indented, and the editor underlines the place that Position counts to.
        return text.strip().replaceAll("\\R\\s*Position: \\d+","").replaceAll("\\R\\s+","\n");
    }

    // ---- Dialogs

    static boolean confirm(Component parent,String title,String message,String yes,String no){
        if(IDE)return Ide.confirm(parent,title,message,yes,no);
        return JOptionPane.showConfirmDialog(parent,message,title,JOptionPane.YES_NO_OPTION)==JOptionPane.YES_OPTION;
    }
    static boolean confirm(Component parent,String title,String message,String yes){return confirm(parent,title,message,yes,"Cancel");}
    /** Asks for one of two ways: true for {@code yes}, false for {@code no}, null when the user takes neither. */
    static Boolean choose(Component parent,String title,String message,String yes,String no){
        if(IDE)return Ide.choose(parent,title,message,yes,no);
        return switch(JOptionPane.showOptionDialog(parent,message,title,JOptionPane.YES_NO_CANCEL_OPTION,JOptionPane.QUESTION_MESSAGE,null,
                new Object[]{yes,no,"Cancel"},yes)){
            case 0->true;
            case 1->false;
            default->null;
        };
    }
    /** Waits on the EDT for work done elsewhere, while events, with which it ends, go on. */
    static void await(Component parent,String title,java.util.concurrent.CompletableFuture<?> work){
        if(work.isDone())return;
        if(IDE){Ide.await(parent,title,work);return;}
        var loop=Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
        work.whenComplete((value,e)->loop.exit());
        if(!work.isDone())loop.enter();
    }

    // ---- Motion

    /** Whether the user lets the IDE animate its interface. */
    static boolean animated(){return IDE && Ide.animations();}

    /** A share from 0 to 1 that glides to its target and repaints its owner; without motion it jumps there. */
    static final class Fade {
        private final JComponent owner;
        private final int millis;
        private float value,from,target;
        private long started;
        private final Timer timer=new Timer(15,e->tick());
        Fade(JComponent owner,int millis){this(owner,millis,0);}
        Fade(JComponent owner,int millis,float initial){this.owner=owner;this.millis=millis;value=target=initial;}
        float value(){return value;}
        void set(float now){value=target=now;timer.stop();owner.repaint();}
        /** Runs when the value reaches the target of the last {@link #to}. */
        Runnable done=()->{};
        void to(float next){
            if(next==target)return;
            target=next;
            if(!owner.isShowing() || !animated()){value=next;timer.stop();owner.repaint();done.run();return;}
            from=value;
            started=System.nanoTime();
            timer.start();
        }
        private void tick(){
            float left=1-Math.min(1f,(System.nanoTime()-started)/(millis*1_000_000f));
            value=target+(from-target)*left*left*left; // quick at first, then slower
            boolean end=left<=0 || !owner.isShowing();
            if(end){value=target;timer.stop();}
            owner.repaint();
            if(end)done.run();
        }
    }

    /** The line under a toolbar. Work that lasts longer than a moment runs a thin bar along it. */
    static final class Progress extends JComponent {
        private static final int CYCLE=1300;
        private final Fade fade=new Fade(this,180);
        private final Timer delay=new Timer(250,e->start()),run=new Timer(15,e->move());
        private boolean busy;
        private long started;
        Progress(){
            delay.setRepeats(false);
            setPreferredSize(new Dimension(1,px(2)));
        }
        void busy(boolean next){
            if(busy==next || !IDE)return;
            busy=next;
            if(busy)delay.restart();
            else{delay.stop();fade.to(0);}
        }
        private void start(){
            started=System.nanoTime();
            fade.to(1);
            run.start();
            repaint();
        }
        private void move(){
            if(!isShowing() || !busy && fade.value()==0){run.stop();return;}
            if(animated())repaint();
        }
        @Override public void addNotify(){super.addNotify();if(busy)run.start();}
        @Override public void removeNotify(){run.stop();super.removeNotify();}
        @Override protected void paintComponent(Graphics g){
            int w=getWidth(),h=getHeight();
            g.setColor(line());
            g.fillRect(0,h-1,w,1);
            if(fade.value()==0)return;
            var p=(Graphics2D)g.create();
            p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            p.setColor(alpha(accent(),fade.value()));
            if(animated()){
                double t=(System.nanoTime()-started)/1e6%CYCLE/CYCLE;
                double eased=t<0.5?2*t*t:1-(2-2*t)*(2-2*t)/2,length=Math.max(px(60),w*0.28);
                p.fill(new java.awt.geom.RoundRectangle2D.Double(-length+eased*(w+length),0,length,h,h,h));
            }else p.fillRect(0,0,w,h);
            p.dispose();
        }
    }

    /** A button that can go flat, as in the IDE's toolbars: no frame, and a rounded highlight that fades in under the pointer. */
    static final class FlatButton extends JButton {
        private final Fade hover=new Fade(this,110);
        private boolean flat,dropdown;
        private Color wash;
        FlatButton(String text){super(text);}
        void flatten(){
            flat=true;
            updateUI();
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setRequestFocusEnabled(false); // a click leaves the focus in the grid; Tab still reaches the button
            getModel().addChangeListener(e->hover.to(isEnabled() && (getModel().isRollover() || getModel().isPressed())?1:0));
        }
        /** Shows that the button opens a menu, with a chevron on its right. */
        FlatButton dropdown(){
            dropdown=true;
            setBorder(pad(0,7,0,20));
            return this;
        }
        /** A lasting background: for a toggle that is on, or an action that waits to be used; null for none. */
        void wash(Color color){
            if(Objects.equals(wash,color))return;
            wash=color;
            repaint();
        }
        @Override public Dimension getPreferredSize(){
            var size=super.getPreferredSize();
            return flat && !isPreferredSizeSet()?new Dimension(size.width,px(26)):size;
        }
        @Override public void updateUI(){
            if(!flat){super.updateUI();return;}
            setUI(new javax.swing.plaf.basic.BasicButtonUI(){
                @Override protected void paintIcon(Graphics g,JComponent c,Rectangle at){
                    // Grey alone does not tell: most icons of the IDE are grey when they are enabled.
                    var p=(Graphics2D)g.create();
                    if(!isEnabled())p.setComposite(AlphaComposite.SrcOver.derive(0.45f));
                    super.paintIcon(p,c,at);
                    p.dispose();
                }
                @Override protected void paintText(Graphics g,JComponent c,Rectangle at,String text){
                    var p=(Graphics2D)g.create();
                    if(Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints") instanceof java.util.Map<?,?> hints)p.addRenderingHints(hints);
                    p.setColor(isEnabled()?getForeground():muted());
                    p.drawString(text,at.x,at.y+p.getFontMetrics().getAscent());
                    p.dispose();
                }
            });
            setFont(UIManager.getFont("Label.font"));
            setForeground(null);
        }
        @Override public Color getForeground(){
            var own=super.getForeground();
            return flat && (own==null || own instanceof javax.swing.plaf.UIResource)?UIManager.getColor("Label.foreground"):own;
        }
        @Override protected void paintComponent(Graphics g){
            if(flat && (hover.value()>0 || wash!=null || isFocusOwner())){
                var p=(Graphics2D)g.create();
                p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                int arc=px(8),gap=px(1);
                if(wash!=null){
                    p.setColor(wash);
                    p.fillRoundRect(gap,gap,getWidth()-2*gap,getHeight()-2*gap,arc,arc);
                }
                if(hover.value()>0 && IDE){
                    p.setColor(alpha(Ide.hover(getModel().isPressed()),hover.value()));
                    p.fillRoundRect(gap,gap,getWidth()-2*gap,getHeight()-2*gap,arc,arc);
                }
                if(isFocusOwner()){
                    p.setColor(accent());
                    p.drawRoundRect(gap,gap,getWidth()-2*gap-1,getHeight()-2*gap-1,arc,arc);
                }
                p.dispose();
            }
            super.paintComponent(g);
            if(dropdown && icon("dropdown") instanceof Icon chevron){
                var p=(Graphics2D)g.create();
                if(!isEnabled())p.setComposite(AlphaComposite.SrcOver.derive(0.4f));
                chevron.paintIcon(this,p,getWidth()-chevron.getIconWidth()-px(3),(getHeight()-chevron.getIconHeight())/2);
                p.dispose();
            }
        }
    }

    /**
     * What happened last: news on one line, or an error in red with its icon, on as many lines as it needs. The text
     * can be selected and copied.
     */
    static final class Status extends JPanel {
        private final JLabel mark=new JLabel();
        private final JTextArea text=new JTextArea();
        private String message="";
        private boolean failed;
        Status(){
            super(new BorderLayout(px(6),0));
            setBorder(pad(4,10,4,8));
            text.setEditable(false);
            text.setOpaque(false);
            text.setBorder(null);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            if(!GraphicsEnvironment.isHeadless())text.setCursor(Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR));
            mark.setVerticalAlignment(SwingConstants.TOP);
            mark.setVisible(false);
            add(mark,BorderLayout.WEST);
            add(text);
            addComponentListener(new java.awt.event.ComponentAdapter(){
                @Override public void componentResized(java.awt.event.ComponentEvent e){wrap();}
            });
            font();
            info(" ");
        }
        private void font(){text.setFont(UIManager.getFont("Label.font"));}
        String getText(){return message;}
        void info(String text){show(text,false);}
        void error(String text){show(text,true);}
        void success(String text){
            show(text,false);
            this.text.setForeground(Ui.success());
        }
        /** Takes what the line says now; the result says it again. */
        Runnable keep(){
            String was=message;
            boolean error=failed;
            return ()->show(was,error);
        }
        /** Shows news that fades away after a few seconds and gives its place back. */
        void news(String text){
            show(text,false);
            gone.restart();
        }
        private final Fade shown=new Fade(this,350,1);
        private final Timer gone=new Timer(6000,e->shown.to(0));
        {
            gone.setRepeats(false);
            shown.done=()->{if(shown.value()==0)setVisible(false);};
        }
        @Override protected void paintChildren(Graphics g){
            if(shown==null || shown.value()>=1){super.paintChildren(g);return;}
            var p=(Graphics2D)g.create();
            p.setComposite(AlphaComposite.SrcOver.derive(Math.clamp(shown.value(),0f,1f)));
            super.paintChildren(p);
            p.dispose();
        }
        private void show(String next,boolean error){
            message=next;
            failed=error;
            gone.stop();
            shown.set(1);
            setVisible(true);
            mark.setIcon(error && IDE?Ide.errorIcon():null);
            mark.setVisible(mark.getIcon()!=null);
            color();
            text.setRows(1);
            wrap();
        }
        private void color(){text.setForeground(failed?Ui.error():UIManager.getColor("Label.foreground"));}
        @Override public void updateUI(){
            super.updateUI();
            // The tree's update reaches the text after this and gives it a text area's own font.
            if(text!=null)SwingUtilities.invokeLater(()->{font();color();wrap();});
        }
        /** News that does not fit ends with an ellipsis; an error takes up to six lines. */
        private void wrap(){
            int room=getWidth()-getInsets().left-getInsets().right-(mark.isVisible()?mark.getPreferredSize().width+px(6):0);
            var metrics=text.getFontMetrics(text.getFont());
            String shown=failed?message.strip():message.replaceAll("\\s*\\n\\s*"," ");
            if(!failed && room>0 && metrics.stringWidth(shown)>room){
                int end=shown.length();
                while(end>1 && metrics.stringWidth(shown.substring(0,end)+"…")>room)end--;
                shown=shown.substring(0,end)+"…";
            }
            if(failed){
                var lines=shown.split("\\n");
                if(lines.length>6)shown=String.join("\n",Arrays.copyOf(lines,6))+" …";
            }
            if(!text.getText().equals(shown))text.setText(shown);
            text.setToolTipText(shown.equals(message)?null:"<html>"+html(message)+"</html>");
            if(room>0)text.setSize(room,Short.MAX_VALUE); // gives the wrapped height for this width
            revalidate();
            repaint();
        }
    }
    static Icon icon(String key){
        if(GraphicsEnvironment.isHeadless()) return null;
        for(var provider:Artwork.EP.getExtensionList()){
            Icon provided=provider.icon(key);
            if(provided!=null)return provided;
        }
        return switch(key){
            case "postgres" -> AllIcons.Providers.Postgresql;
            case "sqlite" -> AllIcons.Providers.Sqlite;
            case "global" -> AllIcons.Nodes.PpWeb;
            case "project" -> AllIcons.Nodes.Project;
            case "history" -> AllIcons.General.History;
            case "diff" -> AllIcons.Actions.Diff;
            case "eye" -> AllIcons.General.Show;
            case "console" -> Glyph.CONSOLE;
            case "sourceSettings" -> Glyph.SOURCE;
            case "plan" -> Glyph.PLAN;
            case "layout" -> Glyph.LAYOUT;
            case "copy" -> AllIcons.Actions.Copy;
            case "more" -> AllIcons.Actions.More;
            case "rest" -> AllIcons.Actions.MoreHorizontal;
            case "rowForeign" -> Glyph.ROWFOREIGN;
            case "foreignIndex" -> Glyph.FOREIGN_INDEX;
            case "foreignDot" -> Glyph.FOREIGN_REQUIRED;
            case "foreignDotIndex" -> Glyph.FOREIGN_REQUIRED_INDEX;
            case "fk" -> Glyph.FOREIGN;
            case "unique" -> Glyph.UNIQUE;
            case "uniqueIndex" -> Glyph.UNIQUE_INDEX;
            case "serverFolder" -> Glyph.SERVER_FOLDER;
            case "check" -> AllIcons.Actions.Checked;
            case "rowKey" -> Glyph.ROWKEY;
            case "rowField" -> Glyph.ROWFIELD;
            case "required" -> Glyph.REQUIRED;
            case "indexed" -> Glyph.INDEXED;
            case "requiredIndex" -> Glyph.REQUIRED_INDEX;
            case "plus" -> Glyph.PLUS;
            case "instance" -> Glyph.SERVER;
            case "settings" -> AllIcons.General.Settings;
            case "collapse" -> AllIcons.Actions.Collapseall;
            case "editData" -> Glyph.EDIT_DATA;
            case "table" -> AllIcons.Nodes.DataTables;
            case "schema" -> Glyph.SCHEMA;
            case "view","materializedView","virtualView" -> AllIcons.Actions.Preview;
            case "operator" -> AllIcons.Nodes.Lambda;
            case "sequence" -> AllIcons.Nodes.Enum;
            case "collation" -> AllIcons.ObjectBrowser.Sorted;
            case "language" -> AllIcons.Nodes.Plugin;
            case "role","user" -> AllIcons.General.User;
            case "queryFile" -> Glyph.SQL;
            case "column" -> AllIcons.Nodes.DataColumn;
            case "key" -> Glyph.KEY;
            case "folder" -> Glyph.FOLDER;
            case "database" -> Glyph.DATABASE;
            case "arrows" -> Glyph.ARROWS;
            case "index" -> Glyph.INDEX;
            case "ddl" -> Glyph.SQL;
            case "add" -> AllIcons.General.Add;
            case "delete" -> AllIcons.General.Remove;
            case "refresh" -> AllIcons.Actions.Refresh;
            case "pageFirst" -> AllIcons.Actions.Play_first;
            case "pagePrevious" -> AllIcons.Actions.Play_back;
            case "pageNext" -> AllIcons.Actions.Play_forward;
            case "pageLast" -> AllIcons.Actions.Play_last;
            case "dropdown" -> AllIcons.General.ChevronDown;
            case "up" -> AllIcons.Actions.PreviousOccurence;
            case "down" -> AllIcons.Actions.NextOccurence;
            case "close" -> AllIcons.Actions.Close;
            case "back" -> AllIcons.Actions.Back;
            case "next" -> AllIcons.Actions.Forward;
            case "revert","rollback" -> AllIcons.Actions.Rollback;
            case "commit" -> AllIcons.Actions.Checked;
            case "apply" -> AllIcons.Actions.Upload;
            case "export" -> AllIcons.General.Export;
            case "filter" -> AllIcons.General.Filter;
            case "stop" -> Glyph.STOP;
            case "connect" -> AllIcons.Actions.Execute;
            case "disconnect" -> Glyph.DISCONNECT;
            case "search" -> AllIcons.Actions.Search;
            default -> null;
        };
    }
    enum Glyph implements Icon {
        KEY, INDEX, SQL, SERVER, FOLDER, DATABASE, STOP, ARROWS, SCHEMA, CONSOLE, SOURCE, PLAN, LAYOUT, ROWKEY, ROWFIELD, PLUS, DISCONNECT, FOREIGN, UNIQUE, UNIQUE_INDEX, SERVER_FOLDER, ROWFOREIGN,
        REQUIRED, INDEXED, REQUIRED_INDEX, FOREIGN_INDEX, FOREIGN_REQUIRED, FOREIGN_REQUIRED_INDEX, EDIT_DATA;
        public int getIconWidth(){return 16;}
        public int getIconHeight(){return 16;}
        public void paintIcon(Component c,Graphics g,int x,int y){
            Graphics2D p=(Graphics2D)g.create();
            p.translate(x,y);
            p.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            p.setStroke(new BasicStroke(1.5f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            p.setColor(c!=null && !c.isEnabled()?muted():dark()?new Color(0xced0d6):new Color(0x6c707e));
            p.setStroke(new BasicStroke(1f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            if(this==FOLDER || this==INDEX || this==UNIQUE_INDEX || this==KEY ||
                this==UNIQUE || this==FOREIGN )
                p.translate(-1,0);
            if(this==EDIT_DATA){
                p.drawRoundRect(2,2,12,11,3,3);
                p.drawLine(2,5,14,5);p.drawLine(6,2,6,13);p.drawLine(10,2,10,13);
            } else if(this==SCHEMA){
                p.drawRoundRect(1,7,5,6,2,2);
                p.drawRoundRect(10,9,4,4,2,2);
                p.drawRoundRect(9,2,5,4,2,2);
                p.drawPolyline(new int[]{4,4,9},new int[]{7,4,4},3);p.drawLine(6,11,10,11);
            } else if(this==CONSOLE){
                p.translate(1,0);p.drawRoundRect(1,2,13,11,3,3);p.drawLine(2,5,13,5);
                p.drawPolygon(new int[]{4,4,8},new int[]{7,11,9},3);
            } else if(this==PLUS){
                p.drawLine(1,7,13,7);p.drawLine(7,1,7,13);
                p.fillPolygon(new int[]{11,15,15},new int[]{15,11,15},3);
            } else if(this==SOURCE){
                p.translate(2,0);p.drawOval(1,1,11,4);p.drawLine(1,3,1,11);p.drawLine(12,3,12,6);
                p.drawArc(1,5,10,4,180,118);p.drawArc(1,9,10,4,180,100);
                p.setColor(new Color(0x548af7));p.drawOval(8,8,6,6);
                for(int i=0;i<8;i++){p.drawLine(11,7,11,9);p.rotate(Math.PI/4,11,11);}
            } else if(this==DISCONNECT){
                p.translate(2,0);p.setColor(new Color(0xdb5c5c));p.drawRoundRect(1,2,11,10,2,2);
                p.setColor(toolbar());p.fillRect(6,7,8,7);
                p.setColor(editorText());p.drawArc(6,8,6,6,90,180);p.drawLine(10,8,10,14);
                p.drawLine(11,10,14,10);p.drawLine(11,12,14,12);
            } else if(this==PLAN){
                p.drawOval(2,2,12,12);p.drawOval(7,6,4,4);p.drawLine(7,6,7,12);
            } else if(this==LAYOUT){
                p.drawLine(2,2,13,2);p.drawLine(2,14,13,14);
                p.drawRoundRect(2,5,11,6,2,2);p.drawLine(5,5,5,11);
            } else if(this==ROWKEY || this==ROWFIELD || this==ROWFOREIGN || this==INDEXED ||
                      this==REQUIRED || this==REQUIRED_INDEX || this==FOREIGN_INDEX ||
                      this==FOREIGN_REQUIRED || this==FOREIGN_REQUIRED_INDEX){
                boolean foreign=this==ROWFOREIGN || this==FOREIGN_INDEX || this==FOREIGN_REQUIRED || this==FOREIGN_REQUIRED_INDEX;
                boolean required=this==REQUIRED || this==REQUIRED_INDEX || this==FOREIGN_REQUIRED || this==FOREIGN_REQUIRED_INDEX;
                boolean indexed=this==INDEXED || this==REQUIRED_INDEX || this==FOREIGN_INDEX || this==FOREIGN_REQUIRED_INDEX;
                p.translate(-1,0);
                if(indexed){
                    p.setColor(new Color(0x548af7));
                    p.drawLine(2,4,2,10);p.drawLine(3,3,5,3);
                    p.setColor(dark()?new Color(0xced0d6):editorText());
                }else p.drawLine(2,3,2,10);
                p.drawLine(6,3,6,13);p.drawLine(indexed?6:2,3,14,3);
                p.drawLine(14,3,14,foreign || this==ROWKEY?6:13);
                p.drawLine(6,13,foreign || this==ROWKEY?9:14,13);
                if(required)p.drawOval(1,11,4,4);
                else {p.drawLine(2,10,2,13);p.drawLine(2,13,6,13);}
                if(this==ROWKEY || foreign){
                    p.setColor(new Color(this==ROWKEY?0xffaf0f:0x548af7));
                    p.drawOval(11,8,4,4);p.drawLine(13,12,13,15);p.drawLine(13,14,15,14);
                }
            } else if(this==SERVER_FOLDER){
                p.drawPolyline(new int[]{10,2,2,6,8,14,14},new int[]{13,13,3,3,5,5,7},7);
                p.setColor(new Color(0x548af7));
                p.drawRect(7,8,7,2);p.drawRect(7,12,7,2);
            } else if(this==FOLDER){
                p.setColor(new Color(0x548AF7));
                p.setStroke(new BasicStroke(1f));
                var shape=new java.awt.geom.Path2D.Float();
                shape.moveTo(2,4);shape.quadTo(2,3,3,3);shape.lineTo(6,3);shape.lineTo(8,5);
                shape.lineTo(13,5);shape.quadTo(14,5,14,6);shape.lineTo(14,12);
                shape.quadTo(14,13,13,13);shape.lineTo(3,13);shape.quadTo(2,13,2,12);shape.closePath();
                p.draw(shape);
                p.setColor(new Color(0x29548AF7,true));
                p.fill(shape);
            } else if(this==DATABASE){
                p.setColor(new Color(0x548AF7));p.setStroke(new BasicStroke(1f));
                p.drawRoundRect(1,4,10,10,3,3);
                p.drawPolyline(new int[]{4,13,13},new int[]{2,2,11},3);
            } else if(this==ARROWS){
                p.setColor(muted());
                p.fillPolygon(new int[]{5,8,11},new int[]{6,3,6},3);
                p.fillPolygon(new int[]{5,8,11},new int[]{10,13,10},3);
            } else if(this==STOP){
                p.setColor(c.isEnabled()?new Color(0xDB5C5C):muted());p.fillRoundRect(2,2,12,12,3,3);
            } else if(this==SERVER){
                p.setColor(new Color(0x589DF6));
                p.drawOval(2,2,11,4);
                p.drawLine(2,4,2,12);
                p.drawLine(13,4,13,9);
                p.drawArc(2,6,11,4,180,180);
                p.drawArc(2,10,11,4,180,105);
                p.setColor(new Color(0x59AF65));
                p.fillOval(10,10,6,6);
            } else if(this==KEY || this==FOREIGN || this==UNIQUE){
                if(this!=UNIQUE)p.setColor(new Color(this==KEY?0xe5a44c:0x548af7));
                p.drawOval(4,1,7,7);p.drawLine(7,8,7,14);
                p.drawLine(7,11,10,11);p.drawLine(7,14,9,14);
            } else if(this==SQL){
                p.setColor(muted());
                p.drawPolyline(new int[]{5,2,5},new int[]{5,8,11},3);
                p.drawPolyline(new int[]{11,14,11},new int[]{5,8,11},3);
                p.drawLine(9,3,7,13);
            } else {
                p.setColor(new Color(0x6da6ed));
                p.fillOval(7,2,3,3);
                p.drawLine(5,7,8,7);p.drawLine(8,7,8,13);p.drawLine(5,13,11,13);
                if(this==UNIQUE_INDEX){
                    p.setColor(editorText());p.drawPolyline(new int[]{10,10,14,14},new int[]{9,14,14,9},4);
                }
            }
            p.dispose();
        }
    }
    /** Makes a button an icon in a toolbar; {@code hint} is its tooltip and its name for screen readers. */
    static JButton tool(JButton button,String icon,String hint){
        if(button instanceof FlatButton flat)flat.flatten();
        button.setIcon(icon(icon));
        button.setToolTipText(hint);
        button.getAccessibleContext().setAccessibleName(hint);
        button.setText(null);
        button.setPreferredSize(new Dimension(px(26),px(26)));
        button.setBorder(pad(5,5,5,5));
        return button;
    }
    static JScrollPane scroll(Component component){
        JScrollPane pane=new JScrollPane(component);
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setViewportBorder(null);
        return pane;
    }
    static JSplitPane split(int orientation,Component a,Component b,int position){
        JSplitPane pane=new JSplitPane(orientation,a,b);
        pane.setUI(new javax.swing.plaf.basic.BasicSplitPaneUI(){
            @Override public javax.swing.plaf.basic.BasicSplitPaneDivider createDefaultDivider(){
                return new javax.swing.plaf.basic.BasicSplitPaneDivider(this){
                    @Override public void paint(Graphics g){
                        g.setColor(pane.getBackground());
                        g.fillRect(0,0,getWidth(),getHeight());
                        g.setColor(line());
                        if(orientation==JSplitPane.HORIZONTAL_SPLIT) g.drawLine(getWidth()/2,0,getWidth()/2,getHeight());
                        else g.drawLine(0,getHeight()/2,getWidth(),getHeight()/2);
                    }
                };
            }
        });
        pane.setBorder(null);
        pane.setContinuousLayout(true);
        pane.setDividerSize(5);
        pane.setDividerLocation(position);
        return pane;
    }
}
