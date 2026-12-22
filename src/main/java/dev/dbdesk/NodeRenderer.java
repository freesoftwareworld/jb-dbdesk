package dev.dbdesk;

import com.intellij.execution.runners.ExecutionUtil;
import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.speedSearch.SpeedSearchUtil;
import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import java.util.Locale;
import static dev.dbdesk.Db.*;

final class NodeRenderer extends ColoredTreeCellRenderer {
    private static final SimpleTextAttributes SECONDARY=new SimpleTextAttributes(
        SimpleTextAttributes.STYLE_SMALLER,new com.intellij.ui.JBColor(0x818594,0x6f737a));
    /** A table or view the user may not SELECT from: shown, greyed. */
    static final class Unreadable extends DefaultMutableTreeNode {
        Unreadable(Table table){super(table);}
    }
    static final class FieldNode extends DefaultMutableTreeNode {
        final boolean foreign,indexed;
        FieldNode(Column c,boolean foreign,boolean indexed){
            super(c);this.foreign=foreign;this.indexed=indexed;
        }
        String artwork(Column c){
            if(c.key())return "rowKey";
            if(foreign)return c.required()?(indexed?"foreignDotIndex":"foreignDot"):(indexed?"foreignIndex":"rowForeign");
            if(c.required())return indexed?"requiredIndex":"required";
            return indexed?"indexed":"rowField";
        }
    }
    @Override public void customizeCellRenderer(JTree tree,Object value,boolean selected,
            boolean expanded,boolean leaf,int row,boolean focus){
        setIconTextGap(Ui.px(5));
        var node=(DefaultMutableTreeNode)value;
        Object item=node.getUserObject();
        if(item==null)return;
        String label=item.toString(),detail="",kind="schema";
        var style=SimpleTextAttributes.REGULAR_ATTRIBUTES;
        String tip=item.toString();
        if(item instanceof Explorer.Instance i){
            label=i.source().name();
            detail=i.databases()>1?i.databases()+" databases":"";
            kind=i.source().postgres()?"postgres":"sqlite";
            var color=Ui.parse(i.source().options().color());
            if(color!=null)style=new SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN,color);
            else if(!i.connected())style=SimpleTextAttributes.GRAYED_ATTRIBUTES;
            var about=i.source();
            tip=about+(i.connected()?" · connected":" · not connected")+"\n"+
                (about.postgres()?about.user()+"@"+about.host()+":"+about.port()+"/"+about.database():about.database())+
                (about.options().comment().isBlank()?"":"\n"+about.options().comment());
        }else if(item instanceof Explorer.Placeholder p){
            setIcon(null);
            append(label,p.action()?SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES:SimpleTextAttributes.GRAYED_ATTRIBUTES);
            setToolTipText(null);
            return;
        }else if(item instanceof Explorer.Database db){
            kind=db.source().postgres()?"database":"schema";
        }else if(item instanceof Table t){
            label=t.name();
            kind=t.virtual()?"virtualView":t.view()?"view":"table";
            if(t.virtual())tip="Virtual view, kept by DB Desk:\n"+t.query();
            if(node instanceof Unreadable){
                style=SimpleTextAttributes.GRAYED_ATTRIBUTES;
                tip=t+" · no SELECT privilege";
            }
        }else if(item instanceof Column c){
            label=c.name();
            detail=c.type()+(c.defaultValue()==null?"":" = "+c.defaultValue());
            kind=node instanceof FieldNode f?f.artwork(c):"rowField";
        }else if(item instanceof SqliteObjects.Detail d){
            label=d.name();kind=d.icon();detail=d.description();style=SECONDARY;
        }else if(item instanceof Index idx){
            kind=idx.unique()?"uniqueIndex":"index";
            label=idx.name();
            String sql=idx.definition();
            if(sql!=null && !sql.isBlank()){
                try{detail=Modify.body(sql).replace(" DESC)"," desc)").replace(" ASC)"," asc)").replace(") WHERE ",") where ");}catch(IllegalArgumentException ignored){detail="("+sql+")";}
            }
            tip=sql;
        }else if(label.equals("Server Objects")){
            kind="serverFolder";
        }else if(!leaf && label.endsWith(")") && label.contains(" (")){
            int at=label.lastIndexOf(" (");
            detail=label.substring(at+2,label.length()-1);
            label=label.substring(0,at).toLowerCase(Locale.ROOT);
            kind="folder";
        }else if(leaf)kind="ddl";
        Icon icon=Ui.icon(kind);
        // The green dot the IDE puts on what is running marks an open data source.
        setIcon(item instanceof Explorer.Instance i && i.connected()?ExecutionUtil.getLiveIndicator(icon):icon);
        append(label,style);
        if(item instanceof Explorer.Instance i && i.global())append("  Global",SECONDARY);
        if(!detail.isBlank()){
            append("\u2002");
            append(kind.equals("folder")?detail:" "+detail,SECONDARY);
        }
        setToolTipText(tip==null?null:"<html>"+Ui.html(tip)+"</html>");
        SpeedSearchUtil.applySpeedSearchHighlighting(tree,this,true,selected);
    }
}
