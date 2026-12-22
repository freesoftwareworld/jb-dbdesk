package dev.dbdesk;

import java.awt.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.*;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Data editor options. Plain Java, so grids and tests work without the IDE; {@link DeskSettings} persists them.
 * Public mutable fields are the persisted form: treat the instance returned by {@link #now()} as read-only.
 */
public final class DeskOptions {
    public enum Align {LEFT, CENTER, RIGHT}
    public enum Booleans {TEXT, CHECKBOX}
    public enum Pager {CENTER, LEFT, RIGHT}

    public Align numberAlign=Align.LEFT;
    public Align textAlign=Align.LEFT;
    /** Space between a cell's border and its text, left and right, in pixels. */
    public int cellPadding=5;
    public String nullText="NULL";
    public Booleans booleans=Booleans.TEXT;
    public String groupingSeparator="";
    public String decimalSeparator=".";
    public String datePattern=DATE;
    public String timePattern=TIME;
    public String dateTimePattern=DATE_TIME;
    /** A time zone ID such as UTC or Europe/Berlin; empty for the system time zone. */
    public String timeZone="";
    public boolean showOffset;
    public String fontFamily="JetBrains Mono";
    public int fontSize=13;
    public double lineSpacing=1.0;
    public boolean striped;
    public boolean rowNumbers=true;
    /** Whether highlights fade and the progress bar moves. */
    public boolean animate=true;
    public int tablePageSize=200;
    public int consolePageSize=1000;
    public boolean sortViaOrderBy=true;
    public Pager pager=Pager.CENTER;
    public int filterHistory=30;

    static final String DATE="yyyy-MM-dd", TIME="HH:mm:ss", DATE_TIME="yyyy-MM-dd HH:mm:ss";
    /** Formatters of the patterns above, built on first use. Not persisted: XmlSerializer writes public fields only. */
    private DateTimeFormatter dateFormat, timeFormat, dateTimeFormat;
    private ZoneId zoneId;

    private static volatile DeskOptions current;

    /** The options in effect. In the IDE the first call loads the saved settings. */
    static DeskOptions now(){
        var value=current;
        if(value!=null)return value;
        if(!GraphicsEnvironment.isHeadless())DeskSettings.load();
        synchronized(DeskOptions.class){
            if(current==null)current=new DeskOptions();
            return current;
        }
    }

    /** The options in effect, without loading the saved settings. */
    static DeskOptions peek(){
        var value=current;
        return value!=null?value:new DeskOptions();
    }

    /** Puts a copy of the options in effect and restyles the open grids. */
    static void set(DeskOptions options){
        var previous=current;
        var next=options.copy().normalized();
        current=next;
        if(previous!=null && !previous.equals(next))Grid.restyleAll(previous);
    }

    Font font(){return new Font(fontFamily,Font.PLAIN,fontSize);}

    int swing(Align align){
        return switch(align){
            case LEFT -> javax.swing.SwingConstants.LEFT;
            case CENTER -> javax.swing.SwingConstants.CENTER;
            case RIGHT -> javax.swing.SwingConstants.RIGHT;
        };
    }

    /** The text a cell shows, also used by the local filter and Find. */
    String text(Object value){return text(value,false,false);}

    String text(Object value,boolean temporalColumn){return text(value,temporalColumn,false);}

    /**
     * The text a cell shows. {@code temporalColumn} marks a column whose declared type is a date or time:
     * SQLite keeps those values as ISO text, which is then shown in the chosen formats.
     * {@code zonedColumn} marks a timestamp with time zone (PostgreSQL timestamptz): a moment, shown in the chosen time zone.
     */
    String text(Object value,boolean temporalColumn,boolean zonedColumn){
        if(value==null)return nullText;
        if(value instanceof byte[] bytes)return "["+bytes.length+" bytes]";
        if(value instanceof Number number && (!groupingSeparator.isEmpty() || !decimalSeparator.equals(".")))return number(number);
        String temporal=temporal(value,temporalColumn,zonedColumn);
        return temporal!=null?temporal:value.toString();
    }

    // PostgreSQL's 'infinity' and '-infinity' dates and timestamps, as its JDBC driver encodes them.
    private static String infinity(long millis){
        return millis==org.postgresql.PGStatement.DATE_POSITIVE_INFINITY || millis==org.postgresql.PGStatement.DATE_POSITIVE_SMALLER_INFINITY?"infinity":
            millis==org.postgresql.PGStatement.DATE_NEGATIVE_INFINITY || millis==org.postgresql.PGStatement.DATE_NEGATIVE_SMALLER_INFINITY?"-infinity":null;
    }

    private String temporal(Object value,boolean temporalColumn,boolean zonedColumn){
        try{
            return switch(value){
                case java.sql.Timestamp t when zonedColumn -> Objects.requireNonNullElseGet(infinity(t.getTime()),()->zoned(t.toInstant()));
                case java.sql.Timestamp t -> Objects.requireNonNullElseGet(infinity(t.getTime()),()->dateTime(t.toLocalDateTime()));
                case java.sql.Date d -> Objects.requireNonNullElseGet(infinity(d.getTime()),()->date(d.toLocalDate()));
                case java.sql.Time t -> time(t.toLocalTime().withNano((int)Math.floorMod(t.getTime(),1000L)*1_000_000));
                case LocalDateTime t -> dateTime(t);
                case LocalDate d -> date(d);
                case LocalTime t -> time(t);
                case OffsetDateTime t -> zoned(t.toInstant());
                case ZonedDateTime t -> zoned(t.toInstant());
                case Instant t -> zoned(t);
                case String text when temporalColumn -> parsed(text);
                default -> null;
            };
        }catch(DateTimeException | IllegalArgumentException e){
            return null; // a value the pattern cannot show keeps its own text
        }
    }

    /** A date and time with a UTC offset, as SQLite apps write them: 2026-06-01T09:00:00Z, 2026-06-01 12:00:00+03:00. */
    private static final Pattern OFFSET_TEXT=Pattern.compile("(\\d{4}-\\d{2}-\\d{2})[T ](\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?) ?([Zz]|[+-]\\d{2}(?::?\\d{2})?)");

    /**
     * ISO date, date-time (with 'T' or a space) or time text. A date-time with a UTC offset is a moment and is shown
     * in the chosen time zone; anything else, such as a time with an offset, stays as it is.
     */
    private String parsed(String text){
        int n=text.length();
        if(n<5 || n>35 || !Character.isDigit(text.charAt(0)))return null;
        try{
            var offset=OFFSET_TEXT.matcher(text);
            if(offset.matches())return zoned(LocalDateTime.parse(offset.group(1)+"T"+offset.group(2))
                .toInstant(ZoneOffset.of(offset.group(3).toUpperCase(Locale.ROOT))));
            if(n>29)return null;
            if(n==10)return date(LocalDate.parse(text));
            if(n>10 && text.charAt(4)=='-' && (text.charAt(10)==' ' || text.charAt(10)=='T'))
                return dateTime(LocalDateTime.parse(text.substring(0,10)+"T"+text.substring(11)));
            if(text.charAt(2)==':')return time(LocalTime.parse(text));
        }catch(java.time.format.DateTimeParseException ignored){}
        return null;
    }

    String date(LocalDate value){
        if(dateFormat==null)dateFormat=DateTimeFormatter.ofPattern(datePattern);
        return dateFormat.format(value);
    }
    String time(LocalTime value){
        if(timeFormat==null)timeFormat=DateTimeFormatter.ofPattern(timePattern);
        return timeFormat.format(value)+fraction(timePattern,value.getNano());
    }
    String dateTime(LocalDateTime value){
        if(dateTimeFormat==null)dateTimeFormat=DateTimeFormatter.ofPattern(dateTimePattern);
        return dateTimeFormat.format(value)+fraction(dateTimePattern,value.getNano());
    }

    /** The time zone that moments are shown in. */
    ZoneId zone(){
        if(zoneId==null)zoneId=timeZone.isEmpty()?ZoneId.systemDefault():ZoneId.of(timeZone);
        return zoneId;
    }

    private static final DateTimeFormatter OFFSET=DateTimeFormatter.ofPattern("xxx");

    /** A moment as a date and time in the chosen time zone, with its UTC offset when that is turned on. */
    String zoned(Instant moment){
        var zone=zone();
        String text=dateTime(LocalDateTime.ofInstant(moment,zone));
        return showOffset?text+" "+OFFSET.format(zone.getRules().getOffset(moment)):text;
    }

    private static final DateTimeFormatter EDIT=new DateTimeFormatterBuilder().appendPattern("uuuu-MM-dd HH:mm:ss")
        .appendFraction(ChronoField.NANO_OF_SECOND,0,9,true).appendPattern("xxx").toFormatter();

    /**
     * The text a timestamp with time zone starts its edit with: in the chosen time zone and with the offset, so that
     * PostgreSQL reads the edited text as a moment in that zone, whatever the session time zone is.
     */
    String editText(java.sql.Timestamp value){
        String infinite=infinity(value.getTime());
        return infinite!=null?infinite:EDIT.format(value.toInstant().atZone(zone()));
    }

    /** An error message for a time zone ID that Java does not know, or null; empty means the system time zone. */
    static String zoneProblem(String id){
        if(id.isEmpty())return null;
        try{ZoneId.of(id);return null;}
        catch(DateTimeException e){return e.getMessage();}
    }

    /**
     * Fractions of a second the pattern does not show: added after the seconds, without trailing zeros,
     * so that 10:00:00 stays short and 10:00:00.25 keeps its precision.
     */
    private static String fraction(String pattern,int nanos){
        if(nanos==0 || pattern.contains("S") || !pattern.stripTrailing().endsWith("ss"))return "";
        String digits=String.format("%09d",nanos).replaceFirst("0+$","");
        return "."+digits;
    }

    /** An error message for a pattern that cannot show its kind of value, or null when it can. */
    static String problem(String pattern,java.time.temporal.TemporalAccessor sample){
        try{
            DateTimeFormatter.ofPattern(pattern).format(sample);
            return pattern.isBlank()?"the pattern is empty":null;
        }catch(IllegalArgumentException | DateTimeException e){
            return e.getMessage();
        }
    }
    static final LocalDateTime SAMPLE=LocalDateTime.of(2026,12,31,23,59,30);

    private static final Pattern PLAIN=Pattern.compile("(-?)(\\d+)(?:\\.(\\d+))?");

    String number(Number value){
        String text=value instanceof BigDecimal decimal?decimal.toPlainString():value.toString();
        var parts=PLAIN.matcher(text);
        // NaN, Infinity and scientific notation keep their digits; only the decimal point changes.
        if(!parts.matches())return text.replace(".",decimalSeparator);
        var digits=new StringBuilder(parts.group(2));
        if(!groupingSeparator.isEmpty())for(int i=digits.length()-3;i>0;i-=3)digits.insert(i,groupingSeparator);
        return parts.group(1)+digits+(parts.group(3)==null?"":decimalSeparator+parts.group(3));
    }

    /** Whether a change from these options alters the text of cells. */
    boolean sameText(DeskOptions other){
        return nullText.equals(other.nullText) && groupingSeparator.equals(other.groupingSeparator) &&
            decimalSeparator.equals(other.decimalSeparator) && datePattern.equals(other.datePattern) &&
            timePattern.equals(other.timePattern) && dateTimePattern.equals(other.dateTimePattern) &&
            timeZone.equals(other.timeZone) && showOffset==other.showOffset;
    }

    DeskOptions normalized(){
        var defaults=new DeskOptions();
        if(numberAlign==null)numberAlign=defaults.numberAlign;
        if(textAlign==null)textAlign=defaults.textAlign;
        if(booleans==null)booleans=defaults.booleans;
        if(pager==null)pager=defaults.pager;
        if(nullText==null)nullText=defaults.nullText;
        if(groupingSeparator==null || groupingSeparator.length()>1)groupingSeparator=defaults.groupingSeparator;
        if(decimalSeparator==null || decimalSeparator.length()!=1 || decimalSeparator.equals(groupingSeparator))
            decimalSeparator=defaults.decimalSeparator;
        if(decimalSeparator.equals(groupingSeparator))groupingSeparator="";
        if(datePattern==null || problem(datePattern,SAMPLE.toLocalDate())!=null)datePattern=DATE;
        if(timePattern==null || problem(timePattern,SAMPLE.toLocalTime())!=null)timePattern=TIME;
        if(dateTimePattern==null || problem(dateTimePattern,SAMPLE)!=null)dateTimePattern=DATE_TIME;
        dateFormat=timeFormat=dateTimeFormat=null;
        timeZone=timeZone==null?"":timeZone.strip();
        if(zoneProblem(timeZone)!=null)timeZone=defaults.timeZone;
        zoneId=null;
        if(fontFamily==null || fontFamily.isBlank())fontFamily=defaults.fontFamily;
        fontSize=Math.clamp(fontSize,6,72);
        cellPadding=Math.clamp(cellPadding,0,30);
        lineSpacing=Double.isNaN(lineSpacing)?1:Math.clamp(lineSpacing,0.6,3.0);
        tablePageSize=Math.clamp(tablePageSize,1,Db.ALL);
        consolePageSize=Math.clamp(consolePageSize,1,Db.ALL);
        filterHistory=Math.clamp(filterHistory,0,500);
        return this;
    }

    DeskOptions copy(){
        var copy=new DeskOptions();
        copy.numberAlign=numberAlign;copy.textAlign=textAlign;copy.cellPadding=cellPadding;copy.nullText=nullText;copy.booleans=booleans;
        copy.groupingSeparator=groupingSeparator;copy.decimalSeparator=decimalSeparator;
        copy.datePattern=datePattern;copy.timePattern=timePattern;copy.dateTimePattern=dateTimePattern;
        copy.timeZone=timeZone;copy.showOffset=showOffset;
        copy.fontFamily=fontFamily;copy.fontSize=fontSize;copy.lineSpacing=lineSpacing;
        copy.striped=striped;copy.rowNumbers=rowNumbers;copy.animate=animate;
        copy.tablePageSize=tablePageSize;copy.consolePageSize=consolePageSize;
        copy.sortViaOrderBy=sortViaOrderBy;copy.pager=pager;copy.filterHistory=filterHistory;
        return copy;
    }

    private List<Object> values(){
        return Arrays.asList(numberAlign,textAlign,cellPadding,nullText,booleans,groupingSeparator,decimalSeparator,
            datePattern,timePattern,dateTimePattern,timeZone,showOffset,fontFamily,fontSize,lineSpacing,striped,rowNumbers,animate,tablePageSize,consolePageSize,sortViaOrderBy,pager,filterHistory);
    }
    @Override public boolean equals(Object other){return other instanceof DeskOptions o && values().equals(o.values());}
    @Override public int hashCode(){return values().hashCode();}
}
