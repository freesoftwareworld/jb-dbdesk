package dev.dbdesk;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent;
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.util.Disposer;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.util.concurrent.TimeUnit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.ContentFactory;

public final class DeskFactory implements ToolWindowFactory, DumbAware {
    private static final Logger LOG=Logger.getInstance(DeskFactory.class);
    private static final String GLOBAL_KEY="dev.dbdesk.globalSources";
    private static final class Globals {
        static final PropertiesComponent settings=PropertiesComponent.getInstance();
        static final SourceProfiles.Shared profiles=new SourceProfiles.Shared(
            settings.getValue(GLOBAL_KEY,"[]"),json->settings.setValue(GLOBAL_KEY,json));
    }
    /**
     * After a restart, creates the content at once when the last session had connected data sources or tabs,
     * so that they come back without opening the tool window.
     */
    @Override public void init(ToolWindow window){
        Project project=window.getProject();
        if(DeskSession.read(PropertiesComponent.getInstance(project).getValue(DeskSession.KEY)).isEmpty())return;
        // getContentManager() creates the content of a tool window that has not been shown yet.
        ApplicationManager.getApplication().invokeLater(()->window.getContentManager(),project.getDisposed());
    }
    /**
     * The project's own data sources, in .idea/openjb-datasources. Those found in the workspace settings
     * move there the first time. Without a project folder, or when the file cannot be written, they stay in the workspace.
     */
    private static SourceProfiles projectProfiles(Project project,SourceFile file){
        var settings=PropertiesComponent.getInstance(project);
        String key="dev.dbdesk.sources";
        if(file!=null){
            try{
                String json=file.load(settings.getValue(key));
                settings.unsetValue(key);
                refresh(file);
                return new SourceProfiles(json,next->{
                    try{file.save(next);refresh(file);}
                    catch(IOException e){
                        LOG.warn("Cannot save the data sources to "+file.path,e);
                        settings.setValue(key,next);
                    }
                },Globals.profiles);
            }catch(IOException e){
                LOG.warn("Cannot read the data sources from "+file.path,e);
            }
        }
        return new SourceProfiles(settings.getValue(key,"[]"),json->settings.setValue(key,json),Globals.profiles);
    }
    /**
     * Reloads the profiles when the file changes outside DB Desk: a git pull, an edit in another program, or in the
     * IDE's editor once saved. The IDE's file events report changes made through the IDE at once; the IDE takes in
     * changes from other programs only when its window is active again, so the file's time and size are also checked
     * every 2 seconds. A burst of changes (a checkout deletes the file and writes it again) is read once, half a
     * second after the last. The changes DB Desk writes itself read back equal and change nothing.
     */
    private static void watch(Project project,SourceFile file,Explorer desk,Disposable parent){
        String path=independent(file.path.toString());
        var reload=new javax.swing.Timer(500,e->{
            try{desk.reloadProfiles(file.read());}
            catch(IOException ex){desk.error("Reading "+SourceFile.NAME+" failed · "+Ui.message(ex));}
        });
        reload.setRepeats(false);
        Disposer.register(parent,reload::stop);
        Runnable changed=()->ApplicationManager.getApplication().invokeLater(()->{if(!desk.disposed)reload.restart();},project.getDisposed());
        var seen=new java.util.concurrent.atomic.AtomicReference<>(stamp(file.path));
        var poll=AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay(()->{
            var now=stamp(file.path);
            if(!now.equals(seen.getAndSet(now)))changed.run();
        },2,2,TimeUnit.SECONDS);
        Disposer.register(parent,()->poll.cancel(false));
        ApplicationManager.getApplication().getMessageBus().connect(parent).subscribe(VirtualFileManager.VFS_CHANGES,new BulkFileListener(){
            @Override public void after(List<? extends VFileEvent> events){
                for(var event:events)if(touches(event,path)){
                    changed.run();
                    return;
                }
            }
        });
        // The IDE reports changes of files it has seen: load the .idea folder's entries, the file among them.
        ApplicationManager.getApplication().executeOnPooledThread(()->{
            var folder=LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file.path.getParent());
            if(folder!=null)ApplicationManager.getApplication().runReadAction(()->{folder.getChildren();});
        });
    }
    /** The file's modification time and size, or "none" when it cannot be read. */
    private static Object stamp(Path path){
        try{
            var attributes=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class);
            return List.of(attributes.lastModifiedTime(),attributes.size());
        }catch(IOException|RuntimeException e){
            return "none";
        }
    }
    /** Whether the event is about the file at this path: changed, created, deleted, or moved or renamed to it. */
    private static boolean touches(VFileEvent event,String path){
        if(path.equals(event.getPath()))return true;
        if(event instanceof VFileMoveEvent move)return path.equals(move.getNewPath());
        return event instanceof VFilePropertyChangeEvent change && change.isRename() && path.equals(change.getNewPath());
    }
    /** A path the way the IDE's file events give it: with forward slashes. */
    private static String independent(String path){return path.replace('\\','/');}

    /**
     * Lets the IDE see the file soon: the project view, version control. An asynchronous refresh from a pooled
     * thread, since a synchronous one needs a write-safe context that a profile change on the EDT does not have.
     */
    private static void refresh(SourceFile file){
        ApplicationManager.getApplication().executeOnPooledThread(()->
            LocalFileSystem.getInstance().refreshNioFiles(List.of(file.path),true,false,null));
    }

    @Override public void createToolWindowContent(Project project, ToolWindow window) {
        String base=project.getBasePath();
        var file=base==null?null:new SourceFile(Path.of(base,Project.DIRECTORY_STORE_FOLDER));
        Explorer desk = new Explorer(project,projectProfiles(project,file));
        var watching=Disposer.newDisposable("DB Desk data source file");
        if(file!=null)watch(project,file,desk,watching);
        var content = ContentFactory.getInstance().createContent(desk, "", false);
        window.setTitleActions(java.util.List.of(
            DumbAwareAction.create("Scroll from Editor",AllIcons.General.Locate,e->desk.locateEditor()),
            DumbAwareAction.create("Expand All",AllIcons.Actions.Expandall,e->{
                for(int i=0;i<desk.tree.getRowCount();i++){
                    var selected=desk.selection(desk.tree.getPathForRow(i));
                    if(selected.instance()!=null && desk.passwords.containsKey(selected.instance()) &&
                        desk.schemas.containsKey(selected.database()))desk.tree.expandRow(i);
                }
            }),
            DumbAwareAction.create("Collapse All",AllIcons.Actions.Collapseall,e->{
                for(int i=desk.tree.getRowCount()-1;i>=0;i--)desk.tree.collapseRow(i);
            })
        ));
        content.setDisposer(()->{
            Disposer.dispose(watching);
            desk.dispose();
        });
        window.getContentManager().addContent(content);
    }
}
