package dev.dbdesk;

import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.options.*;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.*;
import com.intellij.ui.components.*;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UIUtil;
import javax.swing.*;
import java.awt.*;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import dev.dbdesk.DeskOptions.*;

/** Settings | Tools | DB Desk: how the data editor shows and pages data. */
public final class DeskConfigurable implements SearchableConfigurable {
    private static final Map<String,String> GROUPING=new LinkedHashMap<>(), DECIMAL=new LinkedHashMap<>();
    static {
        GROUPING.put("","None");GROUPING.put(" ","Space  (1 234 567)");GROUPING.put(",","Comma  (1,234,567)");
        GROUPING.put(".","Period  (1.234.567)");GROUPING.put("'","Apostrophe  (1'234'567)");
        DECIMAL.put(".","Period  (0.5)");DECIMAL.put(",","Comma  (0,5)");
    }
    private final ComboBox<Align> numberAlign=choice(Align.values(),DeskConfigurable::label);
    private final ComboBox<Align> textAlign=choice(Align.values(),DeskConfigurable::label);
    private final JSpinner cellPadding=spinner(5,0,30);
    private final JBTextField nullText=new JBTextField(12);
    private final ComboBox<Booleans> booleans=choice(Booleans.values(),b->b==Booleans.TEXT?"Text (true / false)":"Checkboxes");
    private final ComboBox<String> grouping=choice(GROUPING.keySet().toArray(String[]::new),GROUPING::get);
    private final ComboBox<String> decimal=choice(DECIMAL.keySet().toArray(String[]::new),DECIMAL::get);
    private final JBLabel example=new JBLabel();
    private final ComboBox<String> datePattern=pattern("yyyy-MM-dd","dd.MM.yyyy","dd/MM/yyyy","MM/dd/yyyy","d MMM yyyy");
    private final ComboBox<String> timePattern=pattern("HH:mm:ss","HH:mm","HH:mm:ss.SSS","h:mm:ss a");
    private final ComboBox<String> dateTimePattern=pattern("yyyy-MM-dd HH:mm:ss","dd.MM.yyyy HH:mm:ss","dd.MM.yyyy HH:mm",
        "dd/MM/yyyy HH:mm:ss","MM/dd/yyyy h:mm:ss a","yyyy-MM-dd'T'HH:mm:ss");
    private final JBLabel dateExample=new JBLabel();
    private static final String SYSTEM_ZONE="System default";
    private final ComboBox<String> timeZone=zones();
    private final JBCheckBox showOffset=new JBCheckBox("Show the UTC offset (+03:00)");
    private final JBLabel zoneExample=new JBLabel();
    private final ComboBox<String> fontFamily=new ComboBox<>();
    private final JSpinner fontSize=spinner(13,6,72);
    private final JSpinner lineSpacing=new JSpinner(new SpinnerNumberModel(1.0,0.6,3.0,0.1));
    private final JBCheckBox striped=new JBCheckBox("Alternate row colors");
    private final JBCheckBox rowNumbers=new JBCheckBox("Show row numbers");
    private final JBCheckBox animate=new JBCheckBox("Animate highlights and the progress bar");
    private final JSpinner tablePageSize=spinner(200,1,1_000_000);
    private final JSpinner consolePageSize=spinner(1000,1,1_000_000);
    private final JBCheckBox sortViaOrderBy=new JBCheckBox("Sort tables via ORDER BY");
    private final ComboBox<Pager> pager=choice(Pager.values(),p->switch(p){
        case CENTER -> "Grid bottom, center";
        case LEFT -> "Grid bottom, left";
        case RIGHT -> "Grid bottom, right";
    });
    private final JSpinner filterHistory=spinner(30,0,500);
    private JPanel panel;

    @Override public String getId(){return "dev.dbdesk.settings";}
    @Override public String getDisplayName(){return "DB Desk";}

    /** Opens this page in the Settings dialog. */
    static void open(Component context){
        var project=CommonDataKeys.PROJECT.getData(DataManager.getInstance().getDataContext(context));
        ShowSettingsUtil.getInstance().showSettingsDialog(project,DeskConfigurable.class);
    }

    @Override public JComponent createComponent(){
        var families=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        Collections.addAll(families,GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        families.forEach(fontFamily::addItem);
        fontFamily.setSwingPopup(false);
        Runnable preview=()->example.setText("Example:  "+read().text(new java.math.BigDecimal("-1234567.89")));
        grouping.addActionListener(e->preview.run());
        decimal.addActionListener(e->preview.run());
        example.setForeground(UIUtil.getContextHelpForeground());
        dateExample.setForeground(UIUtil.getContextHelpForeground());
        zoneExample.setForeground(UIUtil.getContextHelpForeground());
        for(var shown:List.of(example,dateExample,zoneExample))shown.setBorder(com.intellij.util.ui.JBUI.Borders.emptyLeft(3));
        Runnable dates=()->{dateExample.setText(dateExample());zoneExample.setText(zoneExample());};
        showOffset.addActionListener(e->dates.run());
        for(var box:List.of(datePattern,timePattern,dateTimePattern,timeZone)){
            box.addActionListener(e->dates.run());
            ((javax.swing.text.JTextComponent)box.getEditor().getEditorComponent()).getDocument().addDocumentListener(new DocumentAdapter(){
                @Override protected void textChanged(javax.swing.event.DocumentEvent e){dates.run();}
            });
        }
        lineSpacing.setEditor(new JSpinner.NumberEditor(lineSpacing,"0.0"));
        var font=new JPanel(new FlowLayout(FlowLayout.LEFT,0,0));
        font.add(fontFamily);font.add(Box.createHorizontalStrut(8));font.add(new JBLabel("Size:"));
        font.add(Box.createHorizontalStrut(6));font.add(fontSize);
        var padding=new JPanel(new FlowLayout(FlowLayout.LEFT,0,0));
        padding.add(cellPadding);padding.add(Box.createHorizontalStrut(6));padding.add(new JBLabel("px from the left and right borders"));
        var defaults=new JButton("Restore Defaults");
        defaults.addActionListener(e->show(new DeskOptions()));
        var reset=new JPanel(new FlowLayout(FlowLayout.LEFT,0,0));
        reset.add(defaults);
        panel=FormBuilder.createFormBuilder()
            .addComponent(new TitledSeparator("Alignment"))
            .addLabeledComponent("Numbers:",numberAlign)
            .addLabeledComponent("Text, dates and other values:",textAlign)
            .addLabeledComponent("Cell padding:",padding)
            .addComponent(new TitledSeparator("Values"))
            .addLabeledComponent("Show NULL as:",nullText)
            .addLabeledComponent("Show boolean values as:",booleans)
            .addLabeledComponent("Digit grouping separator:",grouping)
            .addLabeledComponent("Decimal separator:",decimal)
            .addComponentToRightColumn(example)
            .addComponent(new TitledSeparator("Date and Time"))
            .addLabeledComponent("Date:",datePattern)
            .addLabeledComponent("Time:",timePattern)
            .addLabeledComponent("Date and time:",dateTimePattern)
            .addComponentToRightColumn(dateExample)
            .addComponentToRightColumn(note("yyyy year, MM month, MMM month name, dd day,<br>HH hours, h with a for AM/PM, mm minutes,<br>"+
                "ss seconds, SSS milliseconds, 'text' as is.<br>SQLite: columns declared DATE, DATETIME, TIMESTAMP, TIME."))
            .addLabeledComponent("Time zone:",timeZone)
            .addComponent(showOffset)
            .addComponentToRightColumn(zoneExample)
            .addComponentToRightColumn(note("For values with a time zone: PostgreSQL timestamptz and<br>SQLite text with an offset (Z, +03:00)."+
                "<br>Dates and times without a time zone are shown as stored."))
            .addComponent(new TitledSeparator("Appearance"))
            .addLabeledComponent("Font:",font)
            .addLabeledComponent("Line spacing:",lineSpacing)
            .addComponent(striped)
            .addComponent(rowNumbers)
            .addComponent(animate)
            .addComponent(under(animate,"Power Save Mode turns the animation off as well."),0)
            .addComponent(new TitledSeparator("Behavior"))
            .addLabeledComponent("Rows per page in tables:",tablePageSize)
            .addLabeledComponent("Rows per page in query results:",consolePageSize)
            .addComponent(sortViaOrderBy)
            .addComponent(under(sortViaOrderBy,"When off, clicking a column header sorts only the rows of the current page."),0)
            .addLabeledComponent("Pagination control position:",pager)
            .addLabeledComponent("Filter history size:",filterHistory)
            .addVerticalGap(8)
            .addComponent(reset)
            .addComponentFillVertically(new JPanel(),0)
            .getPanel();
        reset();
        return panel;
    }

    @Override public boolean isModified(){return panel!=null && !read().normalized().equals(DeskOptions.now());}

    @Override public void apply()throws ConfigurationException{
        var options=read();
        if(options.decimalSeparator.equals(options.groupingSeparator))
            throw new ConfigurationException("The digit grouping and decimal separators must differ.");
        String problem=patternProblem(options);
        if(problem!=null)throw new ConfigurationException(problem);
        String zone=DeskOptions.zoneProblem(options.timeZone);
        if(zone!=null)throw new ConfigurationException("Time zone: "+zone);
        DeskOptions.set(options);
    }

    @Override public void reset(){show(DeskOptions.now());}

    @Override public void disposeUIResources(){panel=null;}

    private void show(DeskOptions o){
        numberAlign.setSelectedItem(o.numberAlign);
        textAlign.setSelectedItem(o.textAlign);
        cellPadding.setValue(o.cellPadding);
        nullText.setText(o.nullText);
        booleans.setSelectedItem(o.booleans);
        grouping.setSelectedItem(o.groupingSeparator);
        decimal.setSelectedItem(o.decimalSeparator);
        datePattern.setSelectedItem(o.datePattern);
        timePattern.setSelectedItem(o.timePattern);
        dateTimePattern.setSelectedItem(o.dateTimePattern);
        timeZone.setSelectedItem(o.timeZone.isEmpty()?systemZone():o.timeZone);
        showOffset.setSelected(o.showOffset);
        if(((DefaultComboBoxModel<String>)fontFamily.getModel()).getIndexOf(o.fontFamily)<0)fontFamily.addItem(o.fontFamily);
        fontFamily.setSelectedItem(o.fontFamily);
        fontSize.setValue(o.fontSize);
        lineSpacing.setValue(o.lineSpacing);
        striped.setSelected(o.striped);
        rowNumbers.setSelected(o.rowNumbers);
        animate.setSelected(o.animate);
        tablePageSize.setValue(o.tablePageSize);
        consolePageSize.setValue(o.consolePageSize);
        sortViaOrderBy.setSelected(o.sortViaOrderBy);
        pager.setSelectedItem(o.pager);
        filterHistory.setValue(o.filterHistory);
    }

    private DeskOptions read(){
        var o=new DeskOptions();
        o.numberAlign=(Align)numberAlign.getSelectedItem();
        o.textAlign=(Align)textAlign.getSelectedItem();
        o.cellPadding=number(cellPadding);
        o.nullText=nullText.getText();
        o.booleans=(Booleans)booleans.getSelectedItem();
        o.groupingSeparator=(String)grouping.getSelectedItem();
        o.decimalSeparator=(String)decimal.getSelectedItem();
        o.datePattern=text(datePattern);
        o.timePattern=text(timePattern);
        o.dateTimePattern=text(dateTimePattern);
        String zone=text(timeZone);
        o.timeZone=zone.startsWith(SYSTEM_ZONE)?"":zone;
        o.showOffset=showOffset.isSelected();
        o.fontFamily=(String)fontFamily.getSelectedItem();
        o.fontSize=number(fontSize);
        o.lineSpacing=Math.round(((Number)lineSpacing.getValue()).doubleValue()*10)/10.0;
        o.striped=striped.isSelected();
        o.rowNumbers=rowNumbers.isSelected();
        o.animate=animate.isSelected();
        o.tablePageSize=number(tablePageSize);
        o.consolePageSize=number(consolePageSize);
        o.sortViaOrderBy=sortViaOrderBy.isSelected();
        o.pager=(Pager)pager.getSelectedItem();
        o.filterHistory=number(filterHistory);
        return o;
    }

    /** A small grey hint, level with the frames of the fields above it. */
    private static JBLabel note(String text){
        var note=new JBLabel("<html>"+text+"</html>",UIUtil.ComponentStyle.SMALL,UIUtil.FontColor.BRIGHTER);
        note.setBorder(com.intellij.util.ui.JBUI.Borders.empty(0,3,4,0));
        return note;
    }
    /** A hint for a check box, right under its text. */
    private static JBLabel under(JBCheckBox box,String text){
        var note=note(text);
        note.setBorder(BorderFactory.createEmptyBorder(0,UIUtil.getCheckBoxTextHorizontalOffset(box),com.intellij.util.ui.JBUI.scale(4),0));
        return note;
    }
    private static JSpinner spinner(int value,int min,int max){
        var spinner=new JSpinner(new SpinnerNumberModel(value,min,max,1));
        spinner.setEditor(new JSpinner.NumberEditor(spinner,"#")); // no grouping: 1000, not 1,000
        return spinner;
    }
    private static int number(JSpinner spinner){return ((Number)spinner.getValue()).intValue();}

    private static ComboBox<String> pattern(String... presets){
        var box=new ComboBox<>(presets);
        box.setEditable(true);
        box.setMinimumAndPreferredWidth(com.intellij.util.ui.JBUI.scale(230));
        return box;
    }
    /** The pattern as typed, before the combo box commits it. */
    private static String text(ComboBox<String> box){return String.valueOf(box.getEditor().getItem()).strip();}

    private static String patternProblem(DeskOptions o){
        String date=DeskOptions.problem(o.datePattern,DeskOptions.SAMPLE.toLocalDate());
        if(date!=null)return "Date format: "+date;
        String time=DeskOptions.problem(o.timePattern,DeskOptions.SAMPLE.toLocalTime());
        if(time!=null)return "Time format: "+time;
        String both=DeskOptions.problem(o.dateTimePattern,DeskOptions.SAMPLE);
        return both==null?null:"Date and time format: "+both;
    }
    private String dateExample(){
        var o=read();
        String problem=patternProblem(o);
        if(problem!=null)return "Invalid: "+problem;
        return "Example:  "+o.date(DeskOptions.SAMPLE.toLocalDate())+"   ·   "+o.time(DeskOptions.SAMPLE.toLocalTime().withNano(250_000_000))+
            "   ·   "+o.dateTime(DeskOptions.SAMPLE);
    }

    private String zoneExample(){
        var o=read();
        String problem=DeskOptions.zoneProblem(o.timeZone);
        if(problem!=null)return "Invalid: "+problem;
        if(patternProblem(o)!=null)return "";
        var moment=DeskOptions.SAMPLE.toInstant(ZoneOffset.UTC);
        // Two lines: with the offset shown, one line is wider than the page.
        return "<html>Example:  "+DeskOptions.SAMPLE.toString().replace('T',' ')+" UTC<br>is shown as  "+
            com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(o.zoned(moment))+"</html>";
    }

    private static String systemZone(){return SYSTEM_ZONE+" ("+ZoneId.systemDefault().getId()+")";}

    /** The system time zone, UTC and the region zones; editable for any other ID, such as +03:00. */
    private static ComboBox<String> zones(){
        var box=new ComboBox<String>();
        box.addItem(systemZone());
        box.addItem("UTC");
        ZoneId.getAvailableZoneIds().stream()
            .filter(id->id.matches("(Africa|America|Antarctica|Asia|Atlantic|Australia|Europe|Indian|Pacific)/.+"))
            .sorted().forEach(box::addItem);
        box.setEditable(true);
        box.setMinimumAndPreferredWidth(com.intellij.util.ui.JBUI.scale(300));
        return box;
    }

    private static String label(Align align){
        return switch(align){case LEFT -> "Left";case CENTER -> "Center";case RIGHT -> "Right";};
    }

    private static <T> ComboBox<T> choice(T[] values,Function<T,String> label){
        var box=new ComboBox<>(values);
        box.setRenderer(com.intellij.ui.dsl.listCellRenderer.BuilderKt.<T>textListCellRenderer(
            value->value==null?"":label.apply(value)));
        return box;
    }
}
