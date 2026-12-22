package dev.dbdesk;

import com.intellij.icons.AllIcons;
import com.intellij.ide.highlighter.custom.*;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.colors.*;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.editor.ex.util.LexerEditorHighlighter;
import com.intellij.openapi.editor.markup.*;
import com.intellij.openapi.fileTypes.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.psi.CustomHighlighterTokenType;
import com.intellij.psi.tree.IElementType;
import javax.swing.*;
import java.awt.event.*;
import java.util.*;

final class SqlEditor implements Desk.SqlInput {
    private final com.intellij.openapi.Disposable lifetime=com.intellij.openapi.util.Disposer.newDisposable();
    private final EditorEx editor;
    private final Project project;
    private final Desk desk;
    private RangeHighlighter executed;
    /** Where the last {@link #query} is in the text. */
    private int asked;
    private String askedText="";

    SqlEditor(Project project,Desk desk){
        this.project=project;
        this.desk=desk;
        var factory=EditorFactory.getInstance();
        var doc=factory.createDocument(desk.consoleText());
        var type=FileTypeManager.getInstance().getFileTypeByExtension("sql");
        boolean fallback=type==UnknownFileType.INSTANCE || type==PlainTextFileType.INSTANCE;
        editor=(EditorEx)factory.createEditor(doc,project,fallback?PlainTextFileType.INSTANCE:type,false);
        if(fallback)editor.setHighlighter(new LexerEditorHighlighter(highlighter(),editor.getColorsScheme()));
        var settings=editor.getSettings();
        settings.setLineNumbersShown(true);
        settings.setLineMarkerAreaShown(true);
        settings.setGutterIconsShown(true);
        settings.setFoldingOutlineShown(true);
        settings.setAdditionalLinesCount(2);
        desk.console.removeAll();
        desk.console.add(editor.getComponent());
        doc.addDocumentListener(new DocumentListener(){
            @Override public void beforeDocumentChange(DocumentEvent event){clearMark();}
            @Override public void documentChanged(DocumentEvent event){desk.textChanged.run();}
        },lifetime);
        shortcut(KeyEvent.VK_ENTER,InputEvent.META_DOWN_MASK,desk.execute::doClick);
        shortcut(KeyEvent.VK_ENTER,InputEvent.CTRL_DOWN_MASK,desk.execute::doClick);
        shortcut(KeyEvent.VK_SPACE,InputEvent.CTRL_DOWN_MASK,this::complete);
        var menu=new DeskMenu();
        menu.add("Execute","connect",desk.execute::doClick,KeyStroke.getKeyStroke(KeyEvent.VK_ENTER,java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
        menu.add("Explain Plan","plan",desk.plan::doClick);
        menu.add("Query History","history",desk::history);
        menu.add("Complete Code","",this::complete,KeyStroke.getKeyStroke(KeyEvent.VK_SPACE,InputEvent.CTRL_DOWN_MASK));
        menu.separator();
        for(String id:List.of("$Cut","$Copy","$Paste","$Delete","$SelectAll"))menu.nativeAction(id);
        menu.separator();
        for(String id:List.of("Find","Replace","FoldingGroup","EditorToggleShowWhitespaces"))menu.nativeAction(id);
        menu.installEditor(editor);
    }
    private void shortcut(int key,int mask,Runnable task){
        DumbAwareAction.create(e->task.run()).registerCustomShortcutSet(
            new CustomShortcutSet(KeyStroke.getKeyStroke(key,mask)),focus(),lifetime);
    }
    /** A read-only editor with the console's SQL highlighting, released with {@code parent}. */
    static EditorEx viewer(Project project,com.intellij.openapi.Disposable parent){
        var factory=EditorFactory.getInstance();
        var doc=factory.createDocument("");
        var type=FileTypeManager.getInstance().getFileTypeByExtension("sql");
        boolean fallback=type==UnknownFileType.INSTANCE || type==PlainTextFileType.INSTANCE;
        var viewer=(EditorEx)factory.createEditor(doc,project,fallback?PlainTextFileType.INSTANCE:type,true);
        if(fallback)viewer.setHighlighter(new LexerEditorHighlighter(highlighter(),viewer.getColorsScheme()));
        var settings=viewer.getSettings();
        settings.setLineNumbersShown(false);
        settings.setLineMarkerAreaShown(false);
        settings.setFoldingOutlineShown(false);
        settings.setGutterIconsShown(false);
        settings.setAdditionalLinesCount(0);
        settings.setCaretRowShown(false);
        settings.setUseSoftWraps(true);
        viewer.getContentComponent().setBorder(com.intellij.util.ui.JBUI.Borders.empty(6,10));
        viewer.setBorder(null);
        com.intellij.openapi.util.Disposer.register(parent,()->factory.releaseEditor(viewer));
        return viewer;
    }
    /** An editable SQL editor for a dialog field, without the console's gutter, released with {@code parent}. */
    static EditorEx input(Project project,com.intellij.openapi.Disposable parent,String text){
        var factory=EditorFactory.getInstance();
        var doc=factory.createDocument(text.replace("\r\n","\n").replace('\r','\n'));
        var type=FileTypeManager.getInstance().getFileTypeByExtension("sql");
        boolean fallback=type==UnknownFileType.INSTANCE || type==PlainTextFileType.INSTANCE;
        var input=(EditorEx)factory.createEditor(doc,project,fallback?PlainTextFileType.INSTANCE:type,false);
        if(fallback)input.setHighlighter(new LexerEditorHighlighter(highlighter(),input.getColorsScheme()));
        var settings=input.getSettings();
        settings.setLineNumbersShown(true);
        settings.setLineMarkerAreaShown(false);
        settings.setFoldingOutlineShown(false);
        settings.setGutterIconsShown(false);
        settings.setAdditionalLinesCount(1);
        settings.setUseSoftWraps(true);
        input.setBorder(null);
        com.intellij.openapi.util.Disposer.register(parent,()->factory.releaseEditor(input));
        return input;
    }
    /** Replaces a viewer's text. */
    static void show(EditorEx viewer,String text){
        var doc=viewer.getDocument();
        doc.setReadOnly(false);
        com.intellij.openapi.application.WriteAction.run(()->doc.setText(text.replace("\r\n","\n").replace('\r','\n')));
        viewer.getCaretModel().moveToOffset(0);
    }
    private static SyntaxHighlighter highlighter(){
        var table=new SyntaxTable();
        table.setIgnoreCase(true);
        table.setLineComment("--");table.setStartComment("/*");table.setEndComment("*/");
        table.setHasParens(true);
        for(String word:("SELECT FROM WHERE AS DISTINCT ORDER BY DESC ASC LIMIT OFFSET INSERT INTO VALUES UPDATE SET DELETE "+
            "CREATE ALTER DROP TABLE VIEW INDEX UNIQUE PRIMARY KEY NOT NULL DEFAULT REFERENCES AND OR IN IS BETWEEN LIKE ILIKE "+
            "JOIN CROSS LEFT RIGHT OUTER INNER FULL ON GROUP HAVING UNION ALL WITH RECURSIVE CASE WHEN THEN ELSE END EXISTS "+
            "RETURNING CONFLICT DO EXPLAIN ANALYZE BEGIN COMMIT ROLLBACK TRUE FALSE CAST OVER PARTITION PRAGMA").split(" "))
            table.addKeyword1(word);
        return new CustomFileHighlighter(table){
            @Override public TextAttributesKey[] getTokenHighlights(IElementType t){
                if(t==CustomHighlighterTokenType.KEYWORD_1)return pack(DefaultLanguageHighlighterColors.KEYWORD);
                if(t==CustomHighlighterTokenType.SINGLE_QUOTED_STRING)return pack(DefaultLanguageHighlighterColors.STRING);
                if(t==CustomHighlighterTokenType.NUMBER)return pack(DefaultLanguageHighlighterColors.NUMBER);
                if(t==CustomHighlighterTokenType.LINE_COMMENT)return pack(DefaultLanguageHighlighterColors.LINE_COMMENT);
                if(t==CustomHighlighterTokenType.MULTI_LINE_COMMENT)return pack(DefaultLanguageHighlighterColors.BLOCK_COMMENT);
                return TextAttributesKey.EMPTY_ARRAY;
            }
        };
    }
    private void complete(){
        int end=editor.getCaretModel().getOffset(),start=end;
        var doc=editor.getDocument();
        var chars=doc.getCharsSequence();
        while(start>0 && Character.isJavaIdentifierPart(chars.charAt(start-1)))start--;
        int from=start;
        String prefix=chars.subSequence(from,end).toString();
        var choices=desk.words.stream().filter(s->s.regionMatches(true,0,prefix,0,prefix.length())).toList();
        if(choices.isEmpty())return;
        long stamp=doc.getModificationStamp();
        JBPopupFactory.getInstance().createPopupChooserBuilder(choices).setItemChosenCallback(word->{
            if(editor.isDisposed() || doc.getModificationStamp()!=stamp)return;
            WriteCommandAction.runWriteCommandAction(project,()->doc.replaceString(from,end,word));
            editor.getCaretModel().moveToOffset(from+word.length());
        }).createPopup().showInBestPositionFor(editor);
    }
    public void setText(String text){
        WriteCommandAction.runWriteCommandAction(project,()->editor.getDocument().setText(text.replace("\r\n","\n").replace('\r','\n')));
    }
    public String query(){
        var selection=editor.getSelectionModel();
        String text=text();
        if(selection.hasSelection()){
            asked=selection.getSelectionStart();
            askedText=text.substring(asked,selection.getSelectionEnd());
        }else{
            var at=SqlText.at(text,editor.getCaretModel().getOffset());
            asked=at==null?0:at.start();
            askedText=at==null?"":text.substring(at.start(),at.end());
        }
        return askedText;
    }
    public String text(){return editor.getDocument().getText();}
    public JComponent focus(){return editor.getContentComponent();}
    public void clearMark(){
        if(executed!=null){executed.dispose();executed=null;}
    }
    /** Whether the text still has the last query where it was. */
    private boolean unmoved(){return text().startsWith(askedText,asked) && !askedText.isBlank();}
    public void success(){
        clearMark();
        if(!unmoved())return;
        int start=asked+askedText.length()-askedText.stripLeading().length(),end=asked+askedText.stripTrailing().length();
        if(editor.getDocument().getCharsSequence().charAt(end-1)==';')end--;
        if(end<=start)return;
        var attrs=new TextAttributes();
        attrs.setEffectType(EffectType.BOXED);
        attrs.setEffectColor(new com.intellij.ui.JBColor(0x71a36a,0x457647));
        executed=editor.getMarkupModel().addRangeHighlighter(start,end,HighlighterLayer.ADDITIONAL_SYNTAX,attrs,HighlighterTargetArea.EXACT_RANGE);
        executed.setGutterIconRenderer(new ExecutionMark());
    }
    /** Underlines the word the database stopped at, and puts the caret there. */
    public void failure(int offset){
        clearMark();
        String text=text();
        int start=Math.min(asked+offset,text.length()),end=start;
        if(!unmoved() || offset<0)return;
        while(end<text.length() && (Character.isJavaIdentifierPart(text.charAt(end)) ||
            text.charAt(end)=='.' && end>start && end+1<text.length() && Character.isJavaIdentifierStart(text.charAt(end+1))))end++;
        if(end==start)end=Math.min(text.length(),start+1);
        if(end==start && start>0)start--;
        if(end<=start)return;
        executed=editor.getMarkupModel().addRangeHighlighter(CodeInsightColors.ERRORS_ATTRIBUTES,start,end,HighlighterLayer.ERROR,HighlighterTargetArea.EXACT_RANGE);
        editor.getSelectionModel().removeSelection();
        editor.getCaretModel().moveToOffset(start);
        editor.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
    }
    private static final class ExecutionMark extends GutterIconRenderer implements DumbAware {
        public Icon getIcon(){return AllIcons.General.GreenCheckmark;}
        public String getTooltipText(){return "Executed successfully";}
        public boolean equals(Object other){return other instanceof ExecutionMark;}
        public int hashCode(){return ExecutionMark.class.hashCode();}
    }
    public void dispose(){com.intellij.openapi.util.Disposer.dispose(lifetime);EditorFactory.getInstance().releaseEditor(editor);}
}
