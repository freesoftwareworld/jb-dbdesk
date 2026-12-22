package dev.dbdesk;

import com.intellij.ide.FileIconProvider;
import com.intellij.openapi.project.*;
import com.intellij.openapi.vfs.VirtualFile;
import javax.swing.Icon;

public final class TabIcon implements FileIconProvider, DumbAware {
    public Icon getIcon(VirtualFile file,int flags,Project project){
        if(!(file instanceof DbEditorProvider.Tab t))return null;
        return Ui.icon(t.table==null?(t.source.postgres()?"postgres":"sqlite"):t.table.view()?"view":"table");
    }
}
