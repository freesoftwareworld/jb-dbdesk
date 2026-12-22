package dev.dbdesk;

import com.intellij.icons.AllIcons;
import com.intellij.ide.PowerSaveMode;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.fileChooser.*;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.InputValidatorEx;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.ui.JBColor;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;

/**
 * What the shared Swing code asks of the IDE: its colors, scale, dialogs and popups. Only {@link Ui} and code that runs
 * inside the IDE use it, so the grid and the desk also work in tests, without the IDE's classes.
 */
final class Ide {
    private Ide(){}
    static int scale(int size){return JBUI.scale(size);}
    /**
     * Whether motion is on: the plugin's own setting, and off in Power Save Mode. The IDE's settings for animated windows
     * and scrolling do not say: on macOS they are off by default.
     */
    static boolean animations(){return DeskOptions.now().animate && !PowerSaveMode.isEnabled();}
    static Color editorBackground(){return EditorColorsManager.getInstance().getGlobalScheme().getDefaultBackground();}
    static Color editorText(){return EditorColorsManager.getInstance().getGlobalScheme().getDefaultForeground();}
    static final Color BORDER=JBColor.border(),
        TIME=JBColor.namedColor("Label.infoForeground",new JBColor(0x6C707E,0x868A91)),
        LINK=JBUI.CurrentTheme.Link.Foreground.ENABLED,
        ERROR=JBColor.namedColor("Label.errorForeground",new JBColor(0xC7222D,0xF75464)),
        SUCCESS=JBColor.namedColor("Label.successForeground",new JBColor(0x368746,0x5FAD65)),
        ACCENT=JBColor.namedColor("ProgressBar.progressColor",new JBColor(0x3574F0,0x548AF7));
    static Color hover(boolean pressed){return pressed?JBUI.CurrentTheme.ActionButton.pressedBackground():JBUI.CurrentTheme.ActionButton.hoverBackground();}
    static Icon errorIcon(){return AllIcons.General.Error;}

    static boolean confirm(Component parent,String title,String message,String yes,String no){
        return MessageDialogBuilder.yesNo(title,message).yesText(yes).noText(no).ask(parent);
    }
    static Boolean choose(Component parent,String title,String message,String yes,String no){
        int answer=MessageDialogBuilder.yesNoCancel(title,message).yesText(yes).noText(no).show(parent);
        return answer==Messages.YES?Boolean.TRUE:answer==Messages.NO?Boolean.FALSE:null;
    }
    /** Shows a progress dialog, once it takes a moment, until {@code work} is done or the user stops waiting. */
    static void await(Component parent,String title,java.util.concurrent.Future<?> work){
        new Task.Modal(project(parent),SwingUtilities.getRootPane(parent),title,true){
            @Override public void run(ProgressIndicator indicator){
                indicator.setIndeterminate(true);
                while(!work.isDone()){
                    indicator.checkCanceled();
                    java.util.concurrent.locks.LockSupport.parkNanos(10_000_000);
                }
            }
        }.queue();
    }
    static com.intellij.openapi.project.Project project(Component where){
        return CommonDataKeys.PROJECT.getData(com.intellij.ide.DataManager.getInstance().getDataContext(where));
    }
    static void error(Component parent,String title,String message){Messages.showErrorDialog(parent,message,title);}
    static String input(Component parent,String title,String label,String initial){
        return Messages.showInputDialog(parent,label,title,null,initial,null);
    }
    /** Asks for a whole number from 1 to {@code max}; OK stays disabled for anything else. */
    static Integer number(Component parent,String title,String label,int initial,int max){
        String text=Messages.showInputDialog(parent,label,title,null,String.valueOf(initial),new InputValidatorEx(){
            @Override public String getErrorText(String input){return parse(input)==null?"Enter a number from 1 to "+max:null;}
            @Override public boolean checkInput(String input){return parse(input)!=null;}
            @Override public boolean canClose(String input){return checkInput(input);}
            private Integer parse(String input){
                try{
                    int n=Integer.parseInt(input.strip());
                    return n>0 && n<=max?n:null;
                }catch(NumberFormatException e){return null;}
            }
        });
        if(text==null)return null;
        try{return Integer.valueOf(text.strip());}catch(NumberFormatException e){return null;}
    }
    /** Asks where to save a file; the dialog itself asks before it replaces one. */
    static Path save(Component parent,String title,String description,String name,String... extensions){
        var descriptor=new FileSaverDescriptor(title,description);
        descriptor.withExtensionFilter(String.join(", ",extensions).toUpperCase(java.util.Locale.ROOT),extensions);
        var chosen=FileChooserFactory.getInstance().createSaveFileDialog(descriptor,parent)
            .save((Path)null,name);
        return chosen==null?null:chosen.getFile().toPath();
    }
    static Path open(Component parent,boolean folder,String current){
        var descriptor=folder?FileChooserDescriptorFactory.singleDir():FileChooserDescriptorFactory.singleFile();
        var start=current.isBlank()?null:LocalFileSystem.getInstance().findFileByPath(current);
        var chosen=FileChooser.chooseFile(descriptor,parent,null,start);
        return chosen==null?null:chosen.toNioPath();
    }
    /** Runs an action on a key while the focus is in {@code where}, before the IDE's own use of that key. */
    static void shortcut(JComponent where,KeyStroke key,java.util.function.BooleanSupplier when,Runnable run){
        shortcut(where,new CustomShortcutSet(key),when,run);
    }
    /** The same, on the keys the user has for an action of the IDE, such as Find. */
    static void shortcut(JComponent where,String action,java.util.function.BooleanSupplier when,Runnable run){
        var known=ActionManager.getInstance().getAction(action);
        if(known!=null)shortcut(where,known.getShortcutSet(),when,run);
    }
    private static void shortcut(JComponent where,ShortcutSet keys,java.util.function.BooleanSupplier when,Runnable run){
        new DumbAwareAction(){
            @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.EDT;}
            @Override public void update(AnActionEvent e){e.getPresentation().setEnabled(when.getAsBoolean());}
            @Override public void actionPerformed(AnActionEvent e){run.run();}
        }.registerCustomShortcutSet(keys,where);
    }
    /** Shows {@code content} in a popup under a point of {@code owner}; the result closes it. */
    static Runnable popup(JComponent content,JComponent focus,JComponent owner,int x,int y){
        var popup=JBPopupFactory.getInstance().createComponentPopupBuilder(content,focus).setRequestFocus(true)
            .setCancelOnClickOutside(true).setMovable(false).setResizable(true).createPopup();
        popup.show(new RelativePoint(owner,new Point(x,y)));
        return popup::cancel;
    }
    /** A cell's whole text in a dialog, with its line breaks; returns the edited text, or null when it was not edited. */
    static String value(Component parent,String title,String text,boolean editable){
        var area=new JBTextArea(text);
        area.setEditable(editable);
        area.setFont(Ui.mono());
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setMargin(JBUI.insets(8,10));
        area.setCaretPosition(0);
        var dialog=new DialogWrapper(parent,true){
            {
                setTitle(title);
                if(!editable){setOKButtonText("Close");}
                init();
            }
            @Override protected String getDimensionServiceKey(){return "dev.dbdesk.Value";}
            @Override public JComponent getPreferredFocusedComponent(){return area;}
            @Override protected Action[] createActions(){return editable?super.createActions():new Action[]{getOKAction()};}
            @Override protected JComponent createCenterPanel(){
                var pane=new JBScrollPane(area);
                pane.setBorder(JBUI.Borders.customLine(JBColor.border(),1));
                pane.setPreferredSize(JBUI.size(520,300));
                return pane;
            }
        };
        return dialog.showAndGet() && editable && !area.getText().equals(text)?area.getText():null;
    }
}
