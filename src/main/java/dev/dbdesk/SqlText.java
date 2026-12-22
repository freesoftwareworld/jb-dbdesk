package dev.dbdesk;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Where the statements of a SQL text begin and end. */
final class SqlText {
    private SqlText(){}
    /** A statement's place in the text, without the spaces around it and without its semicolon. */
    record Range(int start,int end){}

    /**
     * The statements of a text. A semicolon ends one unless it is in a string, a quoted name, a dollar-quoted body or a
     * comment, or between the BEGIN and END of a trigger or function. Parts with nothing but comments are left out.
     */
    static List<Range> statements(String sql){
        var result=new ArrayList<Range>();
        int start=-1,end=0,depth=0,n=sql.length();
        boolean routine=false,create=false;
        for(int i=0;i<n;){
            char ch=sql.charAt(i);
            if(Character.isWhitespace(ch)){i++;continue;}
            int after=comment(sql,i);
            if(after>i){i=after;continue;}
            if(ch==';' && depth==0){
                if(start>=0)result.add(new Range(start,end));
                start=-1;routine=false;create=false;
                i++;
                continue;
            }
            if(start<0)start=i;
            after=quoted(sql,i);
            if(after>i){i=end=after;continue;}
            if(Character.isLetter(ch) || ch=='_'){
                int word=i;
                while(i<n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i)=='_' || sql.charAt(i)=='$'))i++;
                switch(sql.substring(word,i).toUpperCase(Locale.ROOT)){
                    case "CREATE"->create|=word==start;
                    case "TRIGGER","FUNCTION","PROCEDURE"->routine|=create;
                    case "BEGIN","CASE"->{if(routine)depth++;}
                    case "END"->{if(depth>0)depth--;}
                    default->{}
                }
                end=i;
                continue;
            }
            end=++i;
        }
        if(start>=0)result.add(new Range(start,end));
        return result;
    }
    /** Whether a text can be a part of a statement: it has no semicolon but in strings, quoted names and comments. */
    static boolean expression(String sql){
        for(int i=0;i<sql.length();){
            if(sql.charAt(i)==';')return false;
            int after=Math.max(comment(sql,i),quoted(sql,i));
            i=after>i?after:i+1;
        }
        return true;
    }
    /** The statement at a caret: the one around it, else the one that ends before it on its line, else the next or the last one. */
    static Range at(String sql,int caret){
        Range before=null;
        for(var range:statements(sql)){
            if(caret>=range.start && caret<=range.end)return range;
            if(range.start>caret){
                boolean sameLine=before!=null && sql.substring(before.end,caret).indexOf('\n')<0;
                return sameLine?before:range;
            }
            before=range;
        }
        return before;
    }
    /** The end of the comment at {@code i}, or {@code i}. */
    private static int comment(String sql,int i){
        if(sql.startsWith("--",i)){
            int end=sql.indexOf('\n',i);
            return end<0?sql.length():end+1;
        }
        if(!sql.startsWith("/*",i))return i;
        int end=sql.indexOf("*/",i+2);
        return end<0?sql.length():end+2;
    }
    /** The end of the string, quoted name or dollar-quoted body at {@code i}, or {@code i}. */
    private static int quoted(String sql,int i){
        char ch=sql.charAt(i);
        if(ch=='\'' || ch=='"' || ch=='`'){
            boolean escapes=ch=='\'' && i>0 && (sql.charAt(i-1)=='E' || sql.charAt(i-1)=='e') && (i==1 || !Character.isLetterOrDigit(sql.charAt(i-2)));
            for(int j=i+1;j<sql.length();j++){
                if(escapes && sql.charAt(j)=='\\'){j++;continue;}
                if(sql.charAt(j)==ch)return j+1; // a doubled quote starts the next quoted part at once
            }
            return sql.length();
        }
        if(ch!='$' || i>0 && Character.isLetterOrDigit(sql.charAt(i-1)))return i;
        int tag=i+1;
        while(tag<sql.length() && (Character.isLetterOrDigit(sql.charAt(tag)) || sql.charAt(tag)=='_'))tag++;
        if(tag>=sql.length() || sql.charAt(tag)!='$' || tag>i+1 && Character.isDigit(sql.charAt(i+1)))return i;
        String mark=sql.substring(i,tag+1);
        int end=sql.indexOf(mark,tag+1);
        return end<0?sql.length():end+mark.length();
    }
    /** How a statement ends the transaction: true when it commits, false when it rolls back, null when it does neither. */
    static Boolean ends(String statement){
        return switch(verb(statement)){
            case "COMMIT","END"->true;
            // Back to a savepoint, the transaction goes on.
            case "ROLLBACK","ABORT"->statement.toUpperCase(Locale.ROOT).matches("(?s).*\\bTO\\b.*")?null:false;
            default->null;
        };
    }
    /** The first word of a statement in upper case, or empty. */
    static String verb(String statement){
        int i=0;
        while(i<statement.length() && !Character.isLetter(statement.charAt(i))){
            int after=comment(statement,i);
            i=after>i?after:i+1;
        }
        int start=i;
        while(i<statement.length() && Character.isLetter(statement.charAt(i)))i++;
        return statement.substring(start,i).toUpperCase(Locale.ROOT);
    }
}
