package dev.dbdesk;

import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.*;
import com.intellij.openapi.vfs.*;

/** Asks what to do with changes that are not committed before a console closes, alone or with its project. */
public final class ConsoleCloseCheck implements VirtualFilePreCloseCheck, ProjectCloseHandler {
    @Override public boolean canCloseFile(VirtualFile file){
        if(file instanceof DbEditorProvider.Tab)for(var project:ProjectManager.getInstance().getOpenProjects())
            if(!settled(project,file))return false;
        return true;
    }
    @Override public boolean canClose(Project project){
        for(var file:FileEditorManager.getInstance(project).getOpenFiles())
            if(file instanceof DbEditorProvider.Tab && !settled(project,file))return false;
        return true;
    }
    private static boolean settled(Project project,VirtualFile file){
        for(var editor:FileEditorManager.getInstance(project).getAllEditors(file))
            if(editor instanceof DbEditorProvider.Editor ed && !ed.desk.settled())return false;
        return true;
    }
}
